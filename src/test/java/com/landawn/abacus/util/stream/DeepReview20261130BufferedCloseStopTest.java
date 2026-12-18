package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.MutableBoolean;

/**
 * Round 17 of the deep review 2026-11-30: the reading thread of {@code buffered(..)}, {@code parallelConcatIterators(..)}
 * and {@code parallelConcat(Collection<Stream>, ..)} stops at the first element it reads after the buffer was closed.
 * {@code close()} sets the buffer's {@code closed} flag before it clears {@code onGoing}; a reader that saw
 * {@code closed} cleared the queue it fills and went on while {@code onGoing} still read {@code true}, so nothing held it
 * back: it read its source on without bound until {@code close()} got to {@code onGoing} (the cause of the rare
 * overruns of {@code DeepReview20261130PredicateSplitCloseTest#testCloseFromTheConsumerOfABufferedStageStopsTheProducer}).
 *
 * <p>The window between the two writes of {@code close()} is a few instructions wide, so the tests stand in for the
 * closing thread held up there: they set the buffer's own {@code closed} flag (found by reflection), as {@code close()}
 * does first, while the reader is inside its second read of an endless source, and leave {@code onGoing} alone.
 */
public class DeepReview20261130BufferedCloseStopTest extends TestBase {

    /** An endless source 1, 2, 3, ...; its second read waits for {@link #release}. */
    static final class GatedSource implements Iterator<Integer> {
        final AtomicInteger reads = new AtomicInteger();
        final CountDownLatch inSecondRead = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public boolean hasNext() {
            return true;
        }

        @Override
        public Integer next() {
            final int n = reads.incrementAndGet();

            if (n == 2) {
                inSecondRead.countDown();

                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            return n;
        }
    }

    /**
     * The first object reachable from {@code root} through the fields of abacus objects, arrays and collections that
     * {@code isTarget} accepts.
     */
    static Object find(final Object root, final Predicate<Object> isTarget) throws IllegalAccessException {
        final Object found = findOrNull(root, isTarget);

        if (found == null) {
            throw new AssertionError("not reachable from " + root);
        }

        return found;
    }

    private static Object findOrNull(final Object root, final Predicate<Object> isTarget) throws IllegalAccessException {
        final Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        final ArrayDeque<Object> queue = new ArrayDeque<>();
        queue.add(root);

        while (!queue.isEmpty() && seen.size() < 100_000) {
            final Object o = queue.poll();

            if (!seen.add(o)) {
                continue;
            }

            if (isTarget.test(o)) {
                return o;
            }

            final Class<?> cls = o.getClass();

            if (cls.isArray()) {
                if (!cls.getComponentType().isPrimitive()) {
                    for (final Object e : (Object[]) o) {
                        if (e != null) {
                            queue.add(e);
                        }
                    }
                }

                continue;
            }

            if (o instanceof final AtomicReference<?> ref) {
                final Object value = ref.get();
                if (value != null) {
                    queue.add(value);
                }
            } else if (o instanceof final Collection<?> c) {
                for (final Object e : c.toArray()) {
                    if (e != null) {
                        queue.add(e);
                    }
                }
            } else if (o instanceof final Map<?, ?> m) {
                for (final Object e : m.values().toArray()) {
                    if (e != null) {
                        queue.add(e);
                    }
                }
            }

            for (Class<?> k = cls; k != null && k.getName().startsWith("com.landawn."); k = k.getSuperclass()) {
                for (final Field f : k.getDeclaredFields()) {
                    if (!Modifier.isStatic(f.getModifiers()) && !f.getType().isPrimitive()) {
                        f.setAccessible(true);
                        final Object v = f.get(o);

                        if (v != null) {
                            queue.add(v);
                        }
                    }
                }
            }
        }

        assertTrue(queue.isEmpty(), "inspection reached its safety limit");
        return null;
    }

    @Test
    void closeBeforeStartupReleasesInputSnapshotsWithoutReadingThem() throws Exception {
        final List<Integer> other = List.of(2, 3);

        for (final Function<Iterator<Integer>, Stream<?>> factory : List.<Function<Iterator<Integer>, Stream<?>>> of(
                it -> Stream.parallelConcatIterators(List.of(it), 1, 4), it -> Stream.parallelZip(it, other.iterator(), Integer::sum, 2),
                it -> Stream.parallelZip(it, other.iterator(), 0, 0, Integer::sum, 2),
                it -> Stream.parallelZip(it, other.iterator(), other.iterator(), (a, b, c) -> a + b + c, 2),
                it -> Stream.parallelZip(it, other.iterator(), other.iterator(), 0, 0, 0, (a, b, c) -> a + b + c, 2),
                it -> Stream.parallelZipIterators(List.of(it, other.iterator()), row -> row, 2),
                it -> Stream.parallelZipIterators(List.of(it, other.iterator()), List.of(0, 0), row -> row, 2),
                it -> Stream.parallelMergeIterators(List.of(it, other.iterator(), other.iterator(), other.iterator()), (a, b) -> MergeResult.TAKE_FIRST, 2),
                it -> Stream.parallelMerge(List.of(Stream.of(it), Stream.of(other), Stream.of(other), Stream.of(other)), (a, b) -> MergeResult.TAKE_FIRST,
                        2))) {
            final Iterator<Integer> source = List.of(1).iterator();
            final Stream<?> stream = factory.apply(source);
            final Iterator<?> view = stream.iteratorEx();
            try (stream) {
                assertSame(source, find(view, value -> value == source));
            }
            // Inspect before probing again. A later hasNext() could itself drop the stale child.
            assertNull(findOrNull(view, value -> value == source));
            assertFalse(view.hasNext());
            assertEquals(1, source.next());
        }
    }

    @Test
    void startingWorkersDetachesFactoryEvenWhenSubmissionFails() throws Exception {
        final RejectedExecutionException failure = new RejectedExecutionException();
        for (final boolean reject : List.of(false, true)) {
            final AsyncExecutor executor = new AsyncExecutor(command -> {
                if (reject) {
                    throw failure;
                }
                command.run();
            });
            final Iterator<Integer> source = List.of(1, 2).iterator();
            final Stream<Integer> stream = Stream.parallelZip(source, List.of(3, 4).iterator(), Integer::sum, 2, executor);
            final Iterator<Integer> view = stream.iteratorEx();
            try (stream) {
                if (reject) {
                    assertSame(failure, assertThrows(RejectedExecutionException.class, view::hasNext));
                    assertNull(findOrNull(view, value -> value == source));
                    assertFalse(view.hasNext());
                } else {
                    assertEquals(4, view.next());
                }
            }
            assertNull(findOrNull(view, value -> value == source));
            assertFalse(view.hasNext());
            assertEquals(reject ? 1 : 2, source.next());
        }
    }

    static <T> List<T> fieldValues(final Object owner, final Class<T> type) throws IllegalAccessException {
        final List<T> ret = new ArrayList<>();

        for (final Field f : owner.getClass().getDeclaredFields()) {
            if (f.getType() == type) {
                f.setAccessible(true);
                final Object v = f.get(owner);

                if (v != null) {
                    ret.add(type.cast(v));
                }
            }
        }

        return ret;
    }

    static boolean declares(final Class<?> cls, final Class<?> type) {
        for (final Field f : cls.getDeclaredFields()) {
            if (f.getType() == type) {
                return true;
            }
        }

        return false;
    }

    /** The buffer of the stream: the reader's queue, its closed flag and its onGoing flag, all in one object. */
    static boolean isBuffer(final Object o) {
        return o instanceof ObjIteratorEx.BufferedIterator && declares(o.getClass(), AtomicBoolean.class) && declares(o.getClass(), MutableBoolean.class)
                && declares(o.getClass(), BlockingQueue.class);
    }

    /**
     * Reads the first element, stands in for {@code close()} held up after its first write while the reader is inside
     * its second read, and returns the number of source reads once the reader has come to rest.
     */
    static int readsAfterClosedIsSet(final GatedSource src, final Function<Iterator<Integer>, Stream<Integer>> build) throws Exception {
        final Stream<Integer> s = build.apply(src);
        Object buffer = null;

        try {
            final Iterator<Integer> it = s.iterator();
            assertEquals(1, it.next());
            assertTrue(src.inSecondRead.await(10, TimeUnit.SECONDS));

            buffer = find(s, DeepReview20261130BufferedCloseStopTest::isBuffer);
            final List<AtomicBoolean> closed = fieldValues(buffer, AtomicBoolean.class);
            assertEquals(1, closed.size());
            closed.get(0).set(true); // close()'s first write; onGoing still reads true

            src.release.countDown();

            int last = src.reads.get();

            for (int stable = 0; stable < 5 && last < 10_000;) {
                Thread.sleep(20);
                final int now = src.reads.get();
                stable = now == last ? stable + 1 : 0;
                last = now;
            }

            assertFalse(it.hasNext());
            return last;
        } finally {
            src.release.countDown();

            if (buffer != null) {
                // close()'s second write, which r169 needed to stop the reader
                for (final MutableBoolean b : fieldValues(buffer, MutableBoolean.class)) {
                    b.setFalse();
                }
            }

            s.close();
        }
    }

    @Test
    public void testBufferedReaderStopsAtClosed() throws Exception {
        // the reader read the second element and stops there; r169: it read on without bound
        final GatedSource src = new GatedSource();
        assertEquals(2, readsAfterClosedIsSet(src, it -> Stream.of(it).buffered(4)));
    }

    @Test
    public void testBufferedIntoACallersQueueStopsAtClosed() throws Exception {
        // r169: the reader did not clear a queue it does not own, so it filled it (4) and then waited: 6 reads
        final GatedSource src = new GatedSource();
        assertEquals(2, readsAfterClosedIsSet(src, it -> Stream.of(it).buffered(new ArrayBlockingQueue<>(4))));
    }

    @Test
    public void testParallelConcatIteratorsReaderStopsAtClosed() throws Exception {
        final GatedSource src = new GatedSource();
        final List<Iterator<Integer>> iterators = List.of(src);
        assertEquals(2, readsAfterClosedIsSet(src, it -> Stream.parallelConcatIterators(iterators, 1, 4)));
    }

    @Test
    public void testParallelConcatReaderStopsAtClosed() throws Exception {
        final GatedSource src = new GatedSource();
        final AtomicInteger sourceCloses = new AtomicInteger();
        assertEquals(2, readsAfterClosedIsSet(src, it -> Stream.parallelConcat(List.of(Stream.of(it).onClose(sourceCloses::incrementAndGet)), 1, 4)));
        // the source left part-way is closed once, by the close() of the result
        assertEquals(1, sourceCloses.get());
    }

    // Unchanged: an ordinary close() stops the reader, and a drained buffer delivers everything.
    @Test
    public void testOrdinaryCloseAndDrainUnchanged() throws Exception {
        final AtomicInteger reads = new AtomicInteger();
        final Iterator<Integer> endless = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                return reads.incrementAndGet();
            }
        };

        final Stream<Integer> s = Stream.of(endless).buffered(4);
        final Iterator<Integer> it = s.iterator();
        assertEquals(1, it.next());
        assertEquals(2, it.next());
        s.close();

        int last = reads.get();

        for (int stable = 0; stable < 5;) {
            Thread.sleep(20);
            final int now = reads.get();
            stable = now == last ? stable + 1 : 0;
            last = now;
        }

        assertTrue(last <= 2 + 4 + 2, "reads: " + last);
        assertFalse(it.hasNext());

        assertEquals(List.of(1, 2, 3, 4, 5), Stream.of(List.of(1, 2, 3, 4, 5).iterator()).buffered(2).toList());
        assertEquals(15, Stream.parallelConcat(List.of(Stream.of(1, 2, 3), Stream.of(4, 5)), 2, 2).mapToInt(x -> x).sum());
        assertEquals(15, Stream.parallelConcatIterators(List.of(List.of(1, 2, 3).iterator(), List.of(4, 5).iterator()), 2, 2).mapToInt(x -> x).sum());
    }
}
