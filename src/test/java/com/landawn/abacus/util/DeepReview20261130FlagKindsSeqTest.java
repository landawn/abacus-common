package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-30, round 11 (group f1, E9: flag kinds of distinct() and split(..), audit a1-F14). Seq and the
 * iterator-backed Stream now follow the policy round 10 used for flatmap/flatMapArray/mapMulti: plain flags on the
 * per-element path, and a volatile {@code closeRequested}, set by the close hook, read once per 1024 source elements
 * only inside a loop that reads the source without emitting: distinct() skipping duplicates, and a split chunk or group
 * that is being read.
 * <ul>
 * <li>Results, element reads and callbacks are unchanged when nothing is closed. The default {@code split(1)}
 * uses one fewer source probe per chunk.</li>
 * <li>A close() made on the traversing thread is seen at once by distinct() and between chunks/groups (also on the
 * base); a chunk/group of at most 1024 elements that is being read when the sequence is closed is completed, as
 * before.</li>
 * <li>New: a longer chunk/group that is being read when the sequence is closed is cut at the next multiple of 1024
 * elements and returned with the elements read so far; it used to be read to its end (forever, on an endless
 * source).</li>
 * <li>A close() from another thread is seen within 1024 further source elements by distinct() skipping duplicates
 * (pinned, also on the base) and by a split chunk/group being read (new).</li>
 * </ul>
 */
public class DeepReview20261130FlagKindsSeqTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final int CHECK = 1024;

    private static final int[] SIZES = { 0, 1, 2, 3, 1023, 1024, 1025, 2047, 2048, 2049, 3000, 5000 };
    private static final int[] CHUNK_SIZES = { 1, 2, 3, 1023, 1024, 1025, 2048, 3000, Integer.MAX_VALUE };
    private static final int[] GROUP_LENGTHS = { 1, 3, 1023, 1024, 1025, 2048, 3000 };

    /**
     * A source of {@code value.apply(i)} for i = 0 .. size - 1 that counts its calls and can run a hook before a read
     * (with the 1-based number of that read).
     */
    private static final class Src implements Iterator<Integer> {
        private final int size;
        private final Function<Integer, Integer> value;
        int cursor = 0;
        int hasNextCalls = 0;
        int nextCalls = 0;
        IntConsumer beforeRead = null;

        Src(final int size, final Function<Integer, Integer> value) {
            this.size = size;
            this.value = value;
        }

        Src(final int size) {
            this(size, i -> i);
        }

        @Override
        public boolean hasNext() {
            hasNextCalls++;
            return cursor < size;
        }

        @Override
        public Integer next() {
            if (cursor >= size) {
                throw new NoSuchElementException();
            }

            nextCalls++;

            if (beforeRead != null) {
                beforeRead.accept(nextCalls);
            }

            return value.apply(cursor++);
        }
    }

    private static Seq<Integer, RuntimeException> seq(final Iterator<Integer> src) {
        return Seq.<Integer, RuntimeException> of(src);
    }

    /** Traverses with one hasNext() before every next() and one at the end, normalizing each element to a list. */
    private static List<Object> traverse(final Seq<?, RuntimeException> s) {
        final List<Object> ret = new ArrayList<>();
        final Throwables.Iterator<?, RuntimeException> it = s.iteratorEx();

        while (it.hasNext()) {
            ret.add(norm(it.next()));
        }

        return ret;
    }

    private static Object norm(final Object o) {
        return o instanceof Collection<?> c ? new ArrayList<>(c) : o;
    }

    private static List<Object> chunks(final int len, final int chunkSize) {
        final List<Object> ret = new ArrayList<>();

        for (int from = 0; from < len; from += (int) Math.min(chunkSize, (long) len - from)) {
            final List<Integer> c = new ArrayList<>();

            for (int i = from; i < len && i - from < chunkSize; i++) {
                c.add(i);
            }

            ret.add(c);
        }

        return ret;
    }

    private static List<Integer> range(final int from, final int to) {
        final List<Integer> l = new ArrayList<>();

        for (int i = from; i < to; i++) {
            l.add(i);
        }

        return l;
    }

    /** split(int, ..) in its three forms. */
    private static List<Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>>> splitByCount(final int n) {
        final List<Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>>> ret = new ArrayList<>();
        ret.add(s -> s.split(n));
        ret.add(s -> s.split(n, IntFunctions.<Integer> ofLinkedList()));
        ret.add(s -> s.split(n, Collectors.<Integer> toList()));
        return ret;
    }

    /** split(Predicate, ..) in its three forms. */
    private static List<Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>>> splitByPredicate(
            final Throwables.Predicate<Integer, RuntimeException> p) {
        final List<Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>>> ret = new ArrayList<>();
        ret.add(s -> s.split(p));
        ret.add(s -> s.split(p, Suppliers.<Integer> ofLinkedList()));
        ret.add(s -> s.split(p, Collectors.<Integer> toList()));
        return ret;
    }

    /** Source hasNext() calls made by the traversal above, including its final exhaustion check. */
    private static int splitHasNextCalls(final int len, final int chunkSize, final boolean defaultList) {
        if (defaultList && chunkSize == 1) {
            // The caller and next() each probe once. The singleton list needs no further fill probe.
            return 2 * len + 1;
        }

        final int full = len / chunkSize;
        final int partial = len % chunkSize;
        // per chunk: the hasNext() of the caller and the one of next(), then one per element read, and one more that
        // ends a partial chunk; at the end the caller's last hasNext()
        // Deep review 2026-11-30, round 21: a partial (last) chunk latches the end, so the caller's last hasNext()
        // no longer reaches the source after it (it did before: one call more).
        return full * (2 + chunkSize) + (partial > 0 ? 2 + partial + 1 : 1);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // no close: results, reads and callbacks are unchanged
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testSplitByCountResultsAndSourceCallsUnchanged() {
        for (final int len : SIZES) {
            for (final int n : CHUNK_SIZES) {
                int form = 0;

                for (final Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>> stage : splitByCount(n)) {
                    final String name = "split(" + n + ") form " + form + " over " + len;
                    final Src src = new Src(len);

                    assertEquals(chunks(len, n), traverse(stage.apply(seq(src))), name);
                    assertEquals(len, src.nextCalls, name);
                    assertEquals(splitHasNextCalls(len, n, form == 0), src.hasNextCalls, name);
                    form++;
                }
            }
        }
    }

    @Test
    public void testSplitByPredicateResultsAndCallsUnchanged() {
        for (final int len : SIZES) {
            for (final int g : GROUP_LENGTHS) {
                final long[] tests = new long[1];
                int form = 0;

                for (final Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>> stage : splitByPredicate(x -> {
                    tests[0]++;
                    return (x / g) % 2 == 0;
                })) {
                    final String name = "split(pred/" + g + ") form " + form++ + " over " + len;
                    final Src src = new Src(len);
                    tests[0] = 0;

                    assertEquals(chunks(len, g), traverse(stage.apply(seq(src))), name);
                    assertEquals(len, src.nextCalls, name);
                    assertEquals(len, tests[0], name + ": the predicate is evaluated once per element");
                }
            }
        }
    }

    @Test
    public void testDistinctResultsAndSourceCallsUnchanged() {
        final List<Function<Integer, Integer>> patterns = new ArrayList<>();
        patterns.add(i -> i);
        patterns.add(i -> i % 7);
        patterns.add(i -> i / 1500); // runs of equal elements longer than 1024
        patterns.add(i -> 42);
        patterns.add(i -> i % 3 == 0 ? null : i % 2000);

        for (final int len : SIZES) {
            int p = 0;

            for (final Function<Integer, Integer> pattern : patterns) {
                final String name = "pattern " + p++ + " over " + len;
                final Set<Integer> expected = new LinkedHashSet<>();

                for (int i = 0; i < len; i++) {
                    expected.add(pattern.apply(i));
                }

                final Src src = new Src(len, pattern);

                assertEquals(new ArrayList<>(expected), traverse(seq(src).distinct()), name);
                assertEquals(len, src.nextCalls, name);
                assertEquals(len + 1, src.hasNextCalls, name);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // close() on the traversing thread
    // ---------------------------------------------------------------------------------------------------------------

    // distinct() skipping duplicates is closed by the source (an upstream callback): the scan stops at once.
    @Test
    public void testDistinctClosedByTheSourceWhileSkippingDuplicates() {
        final Src src = new Src(100_000, i -> 7);
        final Seq<Integer, RuntimeException> s = seq(src).distinct();
        src.beforeRead = r -> {
            if (r == 3000) {
                s.close();
            }
        };
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

        assertEquals(7, it.next());
        assertFalse(it.hasNext());
        assertEquals(3000, src.nextCalls);
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        assertEquals(3000, src.nextCalls, "the closed source was read");
    }

    private static final class Key {
        private final int value;
        private final Runnable onHashCode;

        Key(final int value, final Runnable onHashCode) {
            this.value = value;
            this.onHashCode = onHashCode;
        }

        @Override
        public int hashCode() {
            onHashCode.run();
            return value;
        }

        @Override
        public boolean equals(final Object o) {
            return o instanceof Key k && k.value == value;
        }
    }

    // ... by hashCode() of an element: the scan stops at once, also when that element was not a duplicate.
    @Test
    public void testDistinctClosedByHashCodeOfAnElement() {
        final AtomicLong hashes = new AtomicLong();
        final List<Seq<?, ?>> holder = new ArrayList<>();
        final Runnable onHashCode = () -> {
            if (hashes.incrementAndGet() == 2500) {
                holder.get(0).close();
            }
        };
        final List<Key> keys = new ArrayList<>();

        for (int i = 0; i < 10_000; i++) {
            keys.add(new Key(i < 2 ? i : 1, onHashCode));
        }

        final AtomicLong reads = new AtomicLong();
        final Seq<Key, RuntimeException> s = Seq.<Key, RuntimeException> of(keys.iterator()).onEach(k -> reads.incrementAndGet()).distinct();
        holder.add(s);
        final Throwables.Iterator<Key, RuntimeException> it = s.iteratorEx();

        assertEquals(0, it.next().value);
        assertEquals(1, it.next().value);
        assertFalse(it.hasNext());
        assertEquals(2500, reads.get());
        assertEquals(2500, hashes.get());
    }

    // A chunk of at most 1024 elements that is being read when the sequence is closed is completed and returned, as
    // before; nothing follows it. (Passes on the base too.)
    @Test
    public void testShortChunkBeingReadWhenClosedIsCompleted() {
        for (final int n : new int[] { 3, 1000, 1024 }) {
            int form = 0;

            for (final Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>> stage : splitByCount(n)) {
                final String name = "split(" + n + ") form " + form++;
                final Src src = new Src(10_000);
                final Seq<?, RuntimeException> s = stage.apply(seq(src));
                src.beforeRead = r -> {
                    if (r == 2) {
                        s.close();
                    }
                };
                final Throwables.Iterator<?, RuntimeException> it = s.iteratorEx();

                assertEquals(range(0, n), norm(it.next()), name);
                assertEquals(n, src.nextCalls, name);
                assertFalse(it.hasNext(), name);
                assertEquals(0, it.count(), name);
                assertThrows(NoSuchElementException.class, it::next, name);
                assertEquals(n, src.nextCalls, name + ": the closed source was read");
            }
        }

        // a group of fewer than 1024 elements is completed too: the boundary element that ends it is read, as before
        for (final int g : new int[] { 3, 1000, 1023 }) {
            int form = 0;

            for (final Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>> stage : splitByPredicate(x -> x < g)) {
                final String name = "split(pred/" + g + ") form " + form++;
                final Src src = new Src(10_000);
                final Seq<?, RuntimeException> s = stage.apply(seq(src));
                src.beforeRead = r -> {
                    if (r == 2) {
                        s.close();
                    }
                };
                final Throwables.Iterator<?, RuntimeException> it = s.iteratorEx();

                assertEquals(range(0, g), norm(it.next()), name);
                assertEquals(g + 1, src.nextCalls, name);
                assertFalse(it.hasNext(), name);
                assertThrows(NoSuchElementException.class, it::next, name);
                assertEquals(g + 1, src.nextCalls, name + ": the closed source was read");
            }
        }
    }

    // New (round 11, E9): a longer chunk/group that is being read when the sequence is closed (here by the source, on the
    // traversing thread) is cut at the next multiple of 1024 elements and returned with the elements read so far;
    // nothing follows it. On the base it was read to its end.
    @Test
    public void testLongChunkBeingReadWhenClosedIsCut() {
        for (final int n : new int[] { 1025, 5000, Integer.MAX_VALUE }) {
            for (final int closeAt : new int[] { 2, 1024, 1025, 2047 }) {
                if (closeAt > n) {
                    continue;
                }

                int form = 0;

                for (final Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>> stage : splitByCount(n)) {
                    final String name = "split(" + n + ") form " + form++ + " closed at read " + closeAt;
                    final Src src = new Src(10_000);
                    final Seq<?, RuntimeException> s = stage.apply(seq(src));
                    src.beforeRead = r -> {
                        if (r == closeAt) {
                            s.close();
                        }
                    };
                    final Throwables.Iterator<?, RuntimeException> it = s.iteratorEx();
                    final int cut = Math.min((closeAt + CHECK - 1) / CHECK * CHECK, n);

                    assertEquals(range(0, cut), norm(it.next()), name);
                    assertEquals(cut, src.nextCalls, name);
                    assertFalse(it.hasNext(), name);
                    assertEquals(0, it.count(), name);
                    it.advance(3);
                    assertThrows(NoSuchElementException.class, it::next, name);
                    assertEquals(cut, src.nextCalls, name + ": the closed source was read");
                }
            }
        }

        // A group of exactly 1024 elements is complete when the check after its 1024th element sees the close: it is
        // returned without reading the element that would have ended it.
        for (final int g : new int[] { 1024, 1025, 5000 }) {
            for (final int closeAt : new int[] { 2, 1024, 1025 }) {
                if (closeAt > g) {
                    continue;
                }

                int form = 0;

                for (final Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>> stage : splitByPredicate(x -> x < g)) {
                    final String name = "split(pred/" + g + ") form " + form++ + " closed at read " + closeAt;
                    final Src src = new Src(10_000);
                    final Seq<?, RuntimeException> s = stage.apply(seq(src));
                    src.beforeRead = r -> {
                        if (r == closeAt) {
                            s.close();
                        }
                    };
                    final Throwables.Iterator<?, RuntimeException> it = s.iteratorEx();
                    final int cut = (closeAt + CHECK - 1) / CHECK * CHECK;

                    if (cut <= g) {
                        assertEquals(range(0, cut), norm(it.next()), name);
                        assertEquals(cut, src.nextCalls, name);
                    } else { // the group ends before the next check: completed, as a short one
                        assertEquals(range(0, g), norm(it.next()), name);
                        assertEquals(g + 1, src.nextCalls, name);
                    }

                    final int reads = src.nextCalls;
                    assertFalse(it.hasNext(), name);
                    assertEquals(0, it.count(), name);
                    assertThrows(NoSuchElementException.class, it::next, name);
                    assertEquals(reads, src.nextCalls, name + ": the closed source was read");
                }
            }
        }
    }

    // The cut releases what a closed split holds: the staging buffer of a non-default collection supplier.
    @Test
    public void testCutChunkReleasesTheStagingBuffer() throws Exception {
        final Src src = new Src(10_000);
        final Seq<Set<Integer>, RuntimeException> s = seq(src).split(5000, IntFunctions.<Integer> ofSet());
        src.beforeRead = r -> {
            if (r == 10) {
                s.close();
            }
        };
        final Throwables.Iterator<Set<Integer>, RuntimeException> it = s.iteratorEx();

        assertEquals(new HashSet<>(range(0, CHECK)), it.next());
        assertNull(readField(it, "reusableBuffer"));
        assertFalse(it.hasNext());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // close() from another thread while a non-emitting loop runs
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * A latch-driven source of {@code limit} equal elements: the 10,000th read counts {@code reading} down, and once
     * the limit is reached hasNext() waits for {@code released} (counted down after the close) before it reports the end.
     * The pulling thread therefore reads on, without waiting, until it sees the close or reaches the limit.
     */
    private static final class LatchedSource implements Iterator<Integer> {
        final AtomicLong reads = new AtomicLong();
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        private final long limit;

        LatchedSource(final long limit) {
            this.limit = limit;
        }

        @Override
        public boolean hasNext() {
            if (reads.get() < limit) {
                return true;
            }

            try {
                released.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            return false;
        }

        @Override
        public Integer next() {
            if (reads.incrementAndGet() == 10_000) {
                reading.countDown();
            }

            return 1;
        }
    }

    /**
     * Pulls on a new thread from {@code stage} applied to a latch-driven source of 5,000,000 equal elements, closes the
     * sequence from this thread once 10,000 elements have been read, and checks that the pulling thread stops within
     * 1024 further source elements and that the iterator then reports no further element. Returns the iterator.
     */
    private static Throwables.Iterator<?, RuntimeException> assertCloseFromAnotherThreadIsSeen(final String name,
            final Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>> stage, final boolean firstElementIsEmittedAtOnce) {
        return assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
            final LatchedSource src = new LatchedSource(5_000_000);
            final Seq<?, RuntimeException> s = stage.apply(seq(src));
            final Throwables.Iterator<?, RuntimeException> it = s.iteratorEx();

            if (firstElementIsEmittedAtOnce) {
                it.next(); // distinct(): the first element; the scan that follows skips duplicates only
            }

            final AtomicReference<Object> result = new AtomicReference<>();
            final AtomicReference<Throwable> failure = new AtomicReference<>();
            final Thread puller = new Thread(() -> {
                try {
                    result.set(firstElementIsEmittedAtOnce ? it.hasNext() : norm(it.next()));
                } catch (final Throwable e) {
                    failure.set(e);
                }
            });
            puller.setDaemon(true);
            puller.start();

            assertTrue(src.reading.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS), name);
            s.close();
            final long atClose = src.reads.get();
            src.released.countDown();
            puller.join(TIMEOUT.toMillis());

            assertFalse(puller.isAlive(), name + ": the pulling thread did not stop");
            assertNull(failure.get(), name);
            assertTrue(src.reads.get() - atClose <= CHECK, name + ": " + (src.reads.get() - atClose) + " reads after close()");

            if (firstElementIsEmittedAtOnce) {
                assertEquals(Boolean.FALSE, result.get(), name);
            }

            final long reads = src.reads.get();
            assertFalse(it.hasNext(), name);
            assertEquals(reads, src.reads.get(), name + ": the closed source was read");
            return it;
        });
    }

    @Test
    public void testDistinctSkippingDuplicatesSeesACloseFromAnotherThread() throws Exception {
        final Throwables.Iterator<?, RuntimeException> it = assertCloseFromAnotherThreadIsSeen("distinct()", Seq::distinct, true);

        assertNull(readField(it, "seen"));
    }

    // New (round 11, E9): on the base the chunk/group was read to the end of the source.
    @Test
    public void testLongChunkBeingReadSeesACloseFromAnotherThread() {
        final List<Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>>> stages = new ArrayList<>();
        stages.add(s -> s.split(Integer.MAX_VALUE));
        stages.add(s -> s.split(Integer.MAX_VALUE, IntFunctions.<Integer> ofSet()));
        stages.add(s -> s.split(Integer.MAX_VALUE, Collectors.<Integer> counting()));
        stages.add(s -> s.split(x -> true));
        stages.add(s -> s.split(x -> true, HashSet::new));
        stages.add(s -> s.split(x -> true, Collectors.<Integer> counting()));

        for (int i = 0; i < stages.size(); i++) {
            assertCloseFromAnotherThreadIsSeen("split stage " + i, stages.get(i), false);
        }
    }

    private static long awaitNoMoreReads(final AtomicLong reads) throws InterruptedException {
        final long deadline = System.nanoTime() + TIMEOUT.toNanos();
        long last = reads.get();
        int stableFor = 0;

        while (stableFor < 10) {
            assertTrue(System.nanoTime() < deadline, "the source is still being read: " + last);
            Thread.sleep(20);
            final long now = reads.get();
            stableFor = now == last ? stableFor + 1 : 0;
            last = now;
        }

        return last;
    }

    private static Iterator<Integer> endless(final AtomicLong reads) {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                reads.incrementAndGet();
                return 1;
            }
        };
    }

    // The consumer of a buffered() pipeline closes it while the producer thread scans an endless source in a
    // non-emitting loop (distinct() skipping duplicates: also on the base; a split chunk/group: new).
    @Test
    public void testCloseFromTheConsumerOfABufferedPipelineStopsTheProducer() {
        final List<Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>>> stages = new ArrayList<>();
        stages.add(Seq::distinct);
        stages.add(s -> s.split(Integer.MAX_VALUE, Collectors.<Integer> counting()));
        stages.add(s -> s.split(x -> true, Collectors.<Integer> counting()));

        for (int i = 0; i < stages.size(); i++) {
            final String name = "stage " + i;
            final Function<Seq<Integer, RuntimeException>, Seq<?, RuntimeException>> stage = stages.get(i);

            assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
                final AtomicLong reads = new AtomicLong();
                final Seq<?, RuntimeException> s = stage.apply(seq(endless(reads))).buffered(4);
                final Throwables.Iterator<?, RuntimeException> it = s.iteratorEx();
                final List<Object> consumed = new ArrayList<>();
                final AtomicReference<Throwable> failure = new AtomicReference<>();
                // The consumer starts the producer and waits for elements: distinct() delivers one, split none.
                final Thread consumer = new Thread(() -> {
                    try {
                        while (it.hasNext()) {
                            consumed.add(it.next());
                        }
                    } catch (final NoSuchElementException e) {
                        // closed between hasNext() and next(): an end as good as hasNext() == false
                    } catch (final Throwable e) {
                        failure.set(e);
                    }
                });
                consumer.setDaemon(true);
                consumer.start();

                while (reads.get() < 10_000) {
                    Thread.sleep(1);
                }

                s.close();

                awaitNoMoreReads(reads);
                consumer.join(TIMEOUT.toMillis());
                assertFalse(consumer.isAlive(), name + ": the consumer is still waiting");
                assertNull(failure.get(), name);
                assertTrue(consumed.size() <= 1, name + ": " + consumed);
                assertFalse(it.hasNext(), name);
            }, name);
        }
    }

    private static Object readField(final Object target, final String name) throws Exception {
        final java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
