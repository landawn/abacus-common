package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.IntConsumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntFunctions;

/**
 * Deep review 2026-11-30 (round 2, split/sliding after close): the iterators of the iterator-backed
 * {@code Stream.split(int, IntFunction | Collector)} and {@code Stream.sliding(int, int, IntFunction | Collector)} end
 * when the stream is closed, as the ones of {@code Seq} do since r169: an iterator obtained before {@code close()}
 * reports no further chunk/window, reads nothing more from the source, {@code count()} is 0 and {@code advance(n)} does
 * nothing. Before, such an iterator kept reading the closed source and emitting.
 */
public class DeepReview20261130SplitSlidingCloseTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** One chunking stage: split(n, ..) is described as windowSize == increment == n. */
    private static final class Kind {
        final String name;
        final int windowSize;
        final int increment;
        final Function<Stream<Integer>, Stream<? extends Collection<Integer>>> stage;

        Kind(final String name, final int windowSize, final int increment, final Function<Stream<Integer>, Stream<? extends Collection<Integer>>> stage) {
            this.name = name;
            this.windowSize = windowSize;
            this.increment = increment;
            this.stage = stage;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private static List<Kind> splitKinds(final int n) {
        final List<Kind> ret = new ArrayList<>();
        ret.add(new Kind("split(" + n + ")", n, n, s -> s.split(n)));
        ret.add(new Kind("split(" + n + ", ofLinkedList)", n, n, s -> s.split(n, IntFunctions.<Integer> ofLinkedList())));
        ret.add(new Kind("split(" + n + ", Collector)", n, n, s -> s.split(n, Collectors.<Integer> toList())));
        return ret;
    }

    private static List<Kind> slidingKinds(final int w, final int inc) {
        final List<Kind> ret = new ArrayList<>();
        ret.add(new Kind("sliding(" + w + ", " + inc + ")", w, inc, s -> s.sliding(w, inc)));
        ret.add(new Kind("sliding(" + w + ", " + inc + ", ofLinkedList)", w, inc, s -> s.sliding(w, inc, IntFunctions.<Integer> ofLinkedList())));
        ret.add(new Kind("sliding(" + w + ", " + inc + ", Collector)", w, inc, s -> s.sliding(w, inc, Collectors.<Integer> toList())));
        return ret;
    }

    /** split, and sliding with increment less than, equal to and greater than the window size (short and long gap). */
    private static List<Kind> closeKinds() {
        final List<Kind> ret = new ArrayList<>();
        ret.addAll(splitKinds(3));
        ret.addAll(slidingKinds(4, 2));
        ret.addAll(slidingKinds(3, 3));
        ret.addAll(slidingKinds(2, 5));
        ret.addAll(slidingKinds(2, 3000));
        return ret;
    }

    /** A source of 0, 1, 2, ... (len elements) that counts its reads and can run a hook before a read or a hasNext(). */
    private static final class Source implements Iterator<Integer> {
        final AtomicInteger reads = new AtomicInteger();
        private final int len;
        private int next = 0;
        IntConsumer beforeRead = null;
        IntConsumer onHasNext = null;

        Source(final int len) {
            this.len = len;
        }

        @Override
        public boolean hasNext() {
            if (onHasNext != null) {
                onHasNext.accept(next);
            }

            return next < len;
        }

        @Override
        public Integer next() {
            if (next >= len) {
                throw new NoSuchElementException();
            }

            if (beforeRead != null) {
                beforeRead.accept(next);
            }

            reads.incrementAndGet();
            return next++;
        }
    }

    private static List<Integer> range(final int from, final int to) {
        final List<Integer> ret = new ArrayList<>(to - from);

        for (int i = from; i < to; i++) {
            ret.add(i);
        }

        return ret;
    }

    /** The documented windows of 0 .. len-1: a window is emitted only if it holds an element no earlier window held. */
    private static List<List<Integer>> expected(final int len, final int windowSize, final int increment) {
        final List<List<Integer>> ret = new ArrayList<>();
        int consumed = 0;

        for (long start = 0; start < len; start += increment) {
            if (start > 0 && increment < windowSize && consumed >= len) {
                break;
            }

            final int end = (int) Math.min(len, start + windowSize);
            ret.add(range((int) start, end));
            consumed = end;
        }

        return ret;
    }

    private static List<List<Integer>> copy(final List<? extends Collection<Integer>> windows) {
        final List<List<Integer>> ret = new ArrayList<>(windows.size());

        for (final Collection<Integer> w : windows) {
            ret.add(new ArrayList<>(w));
        }

        return ret;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // an iterator obtained before close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testIteratorObtainedBeforeCloseReportsNoFurtherChunk() {
        for (final boolean parallel : new boolean[] { false, true }) {
            for (final boolean publicIterator : new boolean[] { false, true }) {
                for (final Kind kind : closeKinds()) {
                    final String msg = kind + ", parallel=" + parallel + ", iterator()=" + publicIterator;
                    final Source source = new Source(20_000);
                    final Stream<Integer> src = parallel ? Stream.of(source).parallel(2) : Stream.of(source);
                    final Stream<? extends Collection<Integer>> s = kind.stage.apply(src);
                    final Iterator<? extends Collection<Integer>> iter = publicIterator ? s.iterator() : s.iteratorEx();

                    assertTrue(iter.hasNext(), msg);
                    assertEquals(range(0, kind.windowSize), new ArrayList<>(iter.next()), msg);
                    assertTrue(iter.hasNext(), msg);

                    final int readsBeforeClose = source.reads.get();
                    s.close();

                    assertFalse(iter.hasNext(), msg);
                    assertThrows(NoSuchElementException.class, iter::next, msg);
                    assertFalse(iter.hasNext(), msg);
                    assertEquals(readsBeforeClose, source.reads.get(), msg + ": the closed source was read");
                }
            }
        }
    }

    @Test
    public void testCountIsZeroAfterClose() {
        for (final boolean parallel : new boolean[] { false, true }) {
            for (final Kind kind : closeKinds()) {
                final String msg = kind + ", parallel=" + parallel;
                final Source source = new Source(20_000);
                final Stream<? extends Collection<Integer>> s = kind.stage.apply(parallel ? Stream.of(source).parallel(2) : Stream.of(source));
                final ObjIteratorEx<? extends Collection<Integer>> iter = s.iteratorEx();

                iter.next();
                final int readsBeforeClose = source.reads.get();
                s.close();

                assertEquals(0, iter.count(), msg);
                assertEquals(readsBeforeClose, source.reads.get(), msg + ": the closed source was read");
                assertFalse(iter.hasNext(), msg);
                assertEquals(0, iter.count(), msg);
            }
        }
    }

    @Test
    public void testAdvanceDoesNothingAfterClose() {
        for (final boolean parallel : new boolean[] { false, true }) {
            for (final Kind kind : closeKinds()) {
                final String msg = kind + ", parallel=" + parallel;
                final Source source = new Source(20_000);
                final Stream<? extends Collection<Integer>> s = kind.stage.apply(parallel ? Stream.of(source).parallel(2) : Stream.of(source));
                final ObjIteratorEx<? extends Collection<Integer>> iter = s.iteratorEx();

                iter.next();
                final int readsBeforeClose = source.reads.get();
                s.close();

                iter.advance(2);
                iter.advance(Long.MAX_VALUE);
                assertEquals(readsBeforeClose, source.reads.get(), msg + ": the closed source was read");
                assertFalse(iter.hasNext(), msg);
            }
        }
    }

    // An iterator that was never used before close() behaves the same (nothing is read at all).
    @Test
    public void testUntouchedIteratorAfterClose() {
        for (final Kind kind : closeKinds()) {
            final Source source = new Source(100);
            final Stream<? extends Collection<Integer>> s = kind.stage.apply(Stream.of(source));
            final ObjIteratorEx<? extends Collection<Integer>> iter = s.iteratorEx();
            s.close();

            assertFalse(iter.hasNext(), kind.name);
            assertEquals(0, iter.count(), kind.name);
            iter.advance(1);
            assertThrows(NoSuchElementException.class, iter::next, kind.name);
            assertEquals(0, source.reads.get(), kind.name);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // close() while a chunk/window is being read
    // ---------------------------------------------------------------------------------------------------------------

    // The stream is closed (by a callback of the source, on the pulling thread) while the second chunk/window is being
    // read. These windows fit within one cancellation check interval, so they finish before the iterator stops.
    @Test
    public void testCloseWhileAChunkIsBeingRead() {
        for (final Kind kind : closeKinds()) {
            final int w = kind.windowSize;
            final int inc = kind.increment;
            final Source source = new Source(20_000);
            final Stream<? extends Collection<Integer>> s = kind.stage.apply(Stream.of(source));
            final ObjIteratorEx<? extends Collection<Integer>> iter = s.iteratorEx();
            final List<List<Integer>> expected = expected(20_000, w, inc);

            // the last but one element of the second window; the last one is read after close()
            final int closeAt = inc + w - 2;
            source.beforeRead = i -> {
                if (i == closeAt) {
                    s.close();
                }
            };

            assertEquals(expected.get(0), new ArrayList<>(iter.next()), kind.name);
            assertTrue(iter.hasNext(), kind.name);
            assertEquals(expected.get(1), new ArrayList<>(iter.next()), kind.name);
            assertEquals(inc + w, source.reads.get(), kind.name);

            assertFalse(iter.hasNext(), kind.name);
            assertEquals(0, iter.count(), kind.name);
            iter.advance(3);
            assertThrows(NoSuchElementException.class, iter::next, kind.name);
            assertEquals(inc + w, source.reads.get(), kind.name + ": the closed source was read");
        }
    }

    // The same, with close() called by another thread while the pulling thread is blocked in the source in the middle of
    // the second chunk/window (the latch makes the close visible to the pulling thread).
    @Test
    public void testCloseFromAnotherThreadWhileAChunkIsBeingRead() throws Exception {
        final ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            for (final Kind kind : closeKinds()) {
                final int w = kind.windowSize;
                final int inc = kind.increment;
                final Source source = new Source(20_000);
                final Stream<? extends Collection<Integer>> s = kind.stage.apply(Stream.of(source));
                final ObjIteratorEx<? extends Collection<Integer>> iter = s.iteratorEx();
                final List<List<Integer>> expected = expected(20_000, w, inc);
                final CountDownLatch reached = new CountDownLatch(1);
                final CountDownLatch release = new CountDownLatch(1);
                final int blockAt = inc + w - 2;

                source.beforeRead = i -> {
                    if (i == blockAt) {
                        reached.countDown();

                        try {
                            assertTrue(release.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS));
                        } catch (final InterruptedException e) {
                            throw new IllegalStateException(e);
                        }
                    }
                };

                final Future<List<Object>> pulled = executor.submit(() -> {
                    final List<Object> ret = new ArrayList<>();
                    ret.add(new ArrayList<>(iter.next()));
                    ret.add(new ArrayList<>(iter.next())); // blocks in the source until the stream has been closed
                    ret.add(iter.hasNext());
                    ret.add(iter.count());
                    ret.add(source.reads.get());
                    return ret;
                });

                assertTrue(reached.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS), kind.name);
                s.close();
                release.countDown();

                final List<Object> result = pulled.get(TIMEOUT.getSeconds(), TimeUnit.SECONDS);
                assertEquals(expected.get(0), result.get(0), kind.name);
                assertEquals(expected.get(1), result.get(1), kind.name);
                assertEquals(Boolean.FALSE, result.get(2), kind.name);
                assertEquals(0L, result.get(3), kind.name);
                assertEquals(inc + w, result.get(4), kind.name);
                assertEquals(inc + w, source.reads.get(), kind.name);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    // The stream is closed by the source's hasNext() (an upstream callback) that the stage's own hasNext() calls: the
    // source says "more", the closed stage does not. A short gap (increment > window size) is still skipped without a
    // check, a long one in steps of 1024 elements (round 1).
    @Test
    public void testCloseFromTheSourceHasNext() {
        for (final Kind kind : closeKinds()) {
            final int w = kind.windowSize;
            final int inc = kind.increment;
            final Source source = new Source(20_000);
            final Stream<? extends Collection<Integer>> s = kind.stage.apply(Stream.of(source));
            final ObjIteratorEx<? extends Collection<Integer>> iter = s.iteratorEx();

            assertEquals(range(0, w), new ArrayList<>(iter.next()), kind.name);
            assertEquals(w, source.reads.get(), kind.name);

            // The first hasNext() of the source after the first window comes from the stage's hasNext().
            source.onHasNext = i -> {
                if (i == w) {
                    s.close();
                }
            };

            assertFalse(iter.hasNext(), kind.name);
            final int gapReads = source.reads.get() - w;
            assertTrue(gapReads <= Math.min(Math.max(0, inc - w), 1024), kind.name + ": " + gapReads + " reads after close()");

            final int readsAfterClose = source.reads.get();
            assertEquals(0, iter.count(), kind.name);
            assertFalse(iter.hasNext(), kind.name);
            assertEquals(readsAfterClose, source.reads.get(), kind.name);
        }
    }

    // close() during a long gap, then count(): no further read (the count used to read the closed source to its end).
    @Test
    public void testCountAfterCloseInsideALongGap() {
        for (final Kind kind : slidingKinds(2, 5000)) {
            final Source source = new Source(100_000);
            final Stream<? extends Collection<Integer>> s = kind.stage.apply(Stream.of(source));
            final ObjIteratorEx<? extends Collection<Integer>> iter = s.iteratorEx();

            iter.next();
            // closes while the gap is being skipped, by the count() below
            source.beforeRead = i -> {
                if (i == 10) {
                    s.close();
                }
            };

            assertEquals(0, iter.count(), kind.name);
            assertTrue(source.reads.get() <= 2 + 1024, kind.name + ": " + source.reads.get() + " reads");
            assertFalse(iter.hasNext(), kind.name);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // a downstream stage that pulls the iterator on another thread
    // ---------------------------------------------------------------------------------------------------------------

    private static int awaitNoMoreReads(final AtomicInteger reads) throws InterruptedException {
        final long deadline = System.nanoTime() + TIMEOUT.toNanos();
        int last = reads.get();
        int stableFor = 0;

        while (stableFor < 10) {
            assertTrue(System.nanoTime() < deadline, "the source is still being read: " + last);
            Thread.sleep(20);
            final int now = reads.get();
            stableFor = now == last ? stableFor + 1 : 0;
            last = now;
        }

        return last;
    }

    private static Iterator<Integer> endless(final AtomicInteger reads) {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                return reads.incrementAndGet();
            }
        };
    }

    // close() by the consumer of a downstream buffered() stops the producer thread: the endless source is read for the
    // chunks consumed, the 4 buffered ones and the few in flight, and then no more.
    @Test
    public void testCloseFromTheConsumerOfABufferedStageStopsTheProducer() {
        final List<Kind> kinds = new ArrayList<>();
        kinds.addAll(splitKinds(8));
        kinds.addAll(slidingKinds(4, 1));
        kinds.addAll(slidingKinds(4, 4));
        kinds.addAll(slidingKinds(2, 6));

        for (final Kind kind : kinds) {
            assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
                final AtomicInteger reads = new AtomicInteger();
                final Stream<? extends Collection<Integer>> s = kind.stage.apply(Stream.of(endless(reads))).buffered(4);
                final Iterator<? extends Collection<Integer>> iter = s.iterator();

                for (int i = 0; i < 3; i++) {
                    assertEquals(kind.windowSize, iter.next().size(), kind.name);
                }

                s.close();

                final int total = awaitNoMoreReads(reads);
                // 3 consumed + 4 buffered + a few in flight, each at most max(windowSize, increment) source elements
                assertTrue(total <= 16 * Math.max(kind.windowSize, kind.increment), kind.name + ": " + total + " reads");
                assertFalse(iter.hasNext(), kind.name);
            }, kind.name);
        }
    }

    // The same with a parallel downstream stage, whose workers pull the split/sliding iterator.
    @Test
    public void testCloseFromTheConsumerOfAParallelStageStopsTheWorkers() {
        final List<Kind> kinds = new ArrayList<>();
        kinds.addAll(splitKinds(8));
        kinds.addAll(slidingKinds(4, 1));
        kinds.addAll(slidingKinds(4, 4));
        kinds.addAll(slidingKinds(2, 6));

        for (final Kind kind : kinds) {
            assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
                final AtomicInteger reads = new AtomicInteger();
                final Stream<Integer> s = kind.stage.apply(Stream.of(endless(reads))).parallel(2).map(Collection::size);
                final Iterator<Integer> iter = s.iterator();

                for (int i = 0; i < 3; i++) {
                    assertEquals(kind.windowSize, iter.next().intValue(), kind.name);
                }

                s.close();

                // No bound is asserted here (how far the workers read ahead before close() depends on timing): the
                // endless source just has to come to rest, which awaitNoMoreReads fails on if it does not.
                assertTrue(awaitNoMoreReads(reads) >= kind.windowSize, kind.name);
            }, kind.name);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // close handlers
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testCloseHandlersRunExactlyOnce() {
        for (final Kind kind : closeKinds()) {
            // mode 0: a terminal operation closes; 1: close() twice, nothing read; 2: iterator, close() twice, iterator again
            for (int mode = 0; mode < 3; mode++) {
                final String msg = kind + ", mode=" + mode;
                final AtomicInteger upstream = new AtomicInteger();
                final AtomicInteger downstream = new AtomicInteger();
                final List<String> order = new ArrayList<>();
                final Stream<Integer> src = Stream.of(new Source(50)).onClose(() -> {
                    upstream.incrementAndGet();
                    order.add("upstream");
                });
                final Stream<? extends Collection<Integer>> s = kind.stage.apply(src).onClose(() -> {
                    downstream.incrementAndGet();
                    order.add("downstream");
                });

                if (mode == 0) {
                    assertEquals(expected(50, kind.windowSize, kind.increment), copy(s.toList()), msg);
                } else if (mode == 1) {
                    s.close();
                    s.close();
                } else {
                    final Iterator<? extends Collection<Integer>> iter = s.iterator();
                    iter.next();
                    s.close();
                    assertFalse(iter.hasNext(), msg);
                    s.close();
                    assertFalse(iter.hasNext(), msg);
                }

                assertEquals(1, upstream.get(), msg);
                assertEquals(1, downstream.get(), msg);
                assertEquals(2, order.size(), msg);
                assertThrows(IllegalStateException.class, src::count, msg);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // a stream that is not closed early gives the results it gave
    // ---------------------------------------------------------------------------------------------------------------

    private static final int[] LENGTHS = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 16, 17, 24, 25 };

    private static void assertResults(final Kind kind, final int len) {
        final String msg = kind + ", len=" + len;
        final List<List<Integer>> expected = expected(len, kind.windowSize, kind.increment);
        final Integer[] a = range(0, len).toArray(new Integer[0]);

        // the reference agrees with the array-backed stream, whose code this round did not touch
        assertEquals(expected, copy(kind.stage.apply(Stream.of(a)).toList()), msg);

        for (final boolean parallel : new boolean[] { false, true }) {
            final String m = msg + ", parallel=" + parallel;
            final Function<Integer, Stream<? extends Collection<Integer>>> stream = n -> kind.stage
                    .apply(parallel ? Stream.of(new Source(n)).parallel(2) : Stream.of(new Source(n)));

            assertEquals(expected, copy(stream.apply(len).toList()), m);
            assertEquals(expected.size(), stream.apply(len).count(), m);

            // hasNext()/next() by hand, with redundant hasNext() calls
            final Source source = new Source(len);
            final Stream<? extends Collection<Integer>> s = kind.stage.apply(parallel ? Stream.of(source).parallel(2) : Stream.of(source));
            final Iterator<? extends Collection<Integer>> iter = s.iterator();
            final List<List<Integer>> pulled = new ArrayList<>();

            while (iter.hasNext()) {
                assertTrue(iter.hasNext(), m);
                pulled.add(new ArrayList<>(iter.next()));
            }

            assertEquals(expected, pulled, m);
            assertEquals(len, source.reads.get(), m);
            assertThrows(NoSuchElementException.class, iter::next, m);
            s.close();
            assertFalse(iter.hasNext(), m);

            // skip (advance) and count after a partial read
            for (int skip = 1; skip <= 3; skip++) {
                final List<List<Integer>> rest = skip >= expected.size() ? new ArrayList<>() : expected.subList(skip, expected.size());
                assertEquals(rest, copy(stream.apply(len).skip(skip).toList()), m + ", skip=" + skip);
                assertEquals(rest.size(), stream.apply(len).skip(skip).count(), m + ", skip=" + skip);

                final ObjIteratorEx<? extends Collection<Integer>> partial = stream.apply(len).iteratorEx();
                int taken = 0;

                while (taken < skip && partial.hasNext()) {
                    partial.next();
                    taken++;
                }

                assertEquals(rest.size(), partial.count(), m + ", count after " + skip);
                assertFalse(partial.hasNext(), m);
            }
        }
    }

    @Test
    public void testSplitResultsAreUnchanged() {
        for (final int chunkSize : new int[] { 1, 2, 3, 4, 5, 8, 100 }) {
            for (final Kind kind : splitKinds(chunkSize)) {
                for (final int len : LENGTHS) {
                    assertResults(kind, len);
                }
            }
        }

        assertTrue(Stream.of(new Source(5)).split(2, IntFunctions.<Integer> ofLinkedList()).first().get() instanceof LinkedList);
        assertEquals(List.of("0,1", "2,3", "4"),
                Stream.of(new Source(5)).split(2, Collectors.mapping((Integer i) -> String.valueOf(i), Collectors.joining(","))).toList());
    }

    @Test
    public void testSlidingResultsAreUnchanged() {
        for (int windowSize = 1; windowSize <= 5; windowSize++) {
            for (int increment = 1; increment <= 7; increment++) {
                for (final Kind kind : slidingKinds(windowSize, increment)) {
                    for (final int len : LENGTHS) {
                        assertResults(kind, len);
                    }
                }
            }
        }

        // a gap longer than the interval of the close check of the gap skip
        for (final Kind kind : slidingKinds(2, 1030)) {
            for (final int len : new int[] { 0, 1, 2, 1029, 1030, 1031, 1032, 2060, 2061, 2062, 5000 }) {
                assertResults(kind, len);
            }
        }

        assertTrue(Stream.of(new Source(5)).sliding(3, 2, IntFunctions.<Integer> ofLinkedList()).first().get() instanceof LinkedList);
        assertEquals(List.of("0,1,2", "2,3,4"),
                Stream.of(new Source(5)).sliding(3, 2, Collectors.mapping((Integer i) -> String.valueOf(i), Collectors.joining(","))).toList());
    }

    // null elements pass through the overlap queue of sliding(increment < windowSize) and a chunk of split
    @Test
    public void testNullElements() {
        final List<Integer> in = new ArrayList<>();
        in.add(null);
        in.add(1);
        in.add(null);
        in.add(null);
        in.add(4);

        final List<List<Integer>> split = new ArrayList<>();
        split.add(in.subList(0, 2));
        split.add(in.subList(2, 4));
        split.add(in.subList(4, 5));
        assertEquals(split, Stream.of(in.iterator()).split(2).toList());
        assertEquals(split, Stream.of(in.iterator()).split(2, Collectors.toList()).toList());

        final List<List<Integer>> sliding = new ArrayList<>();
        sliding.add(in.subList(0, 3));
        sliding.add(in.subList(1, 4));
        sliding.add(in.subList(2, 5));
        assertEquals(sliding, Stream.of(in.iterator()).sliding(3, 1).toList());
        assertEquals(sliding, Stream.of(in.iterator()).sliding(3, 1, Collectors.toList()).toList());
    }
}
