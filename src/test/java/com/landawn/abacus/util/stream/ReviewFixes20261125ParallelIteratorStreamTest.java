package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Regression tests for the 2026-11-25 port of the primitive streams' stop-on-failure mechanism to the object
 * {@link ParallelIteratorStream}: when one worker fails, its sibling workers must stop pulling from the shared
 * (here infinite) source instead of spinning forever, even if the returned stream is never closed.
 */
public class ReviewFixes20261125ParallelIteratorStreamTest extends TestBase {

    private static final String BOOM = "boom-20261125";

    /** Records which threads called the mapper/predicate; the single failure waits until a sibling worker is running. */
    private static final class Tracker {
        private final Set<Thread> callers = ConcurrentHashMap.newKeySet();
        private final AtomicBoolean first = new AtomicBoolean(true);

        void touch() {
            callers.add(Thread.currentThread());
        }

        void awaitSibling() {
            touch();
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

            while (callers.size() < 2 && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
        }

        /** Throws only the first time it is called, after a sibling worker has started. */
        void failOnce() {
            if (first.getAndSet(false)) {
                awaitSibling();
                throw new IllegalStateException(BOOM);
            }
        }
    }

    private static ExecutorService newDaemonPool(final List<Thread> threads) {
        return Executors.newFixedThreadPool(4, r -> {
            final Thread t = new Thread(r, "ReviewFixes20261125ParallelIteratorStreamTest");
            t.setDaemon(true); // a never-ending worker (unfixed code) must not keep the JVM alive
            threads.add(t);
            return t;
        });
    }

    private static void assertCausedByBoom(final Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (BOOM.equals(t.getMessage())) {
                return;
            }
        }

        throw new AssertionError("unexpected failure", e);
    }

    /**
     * Builds the stream, asserts that its first hasNext() fails, then asserts that every pool thread finishes
     * WITHOUT the stream being closed (the failure alone must stop the sibling workers).
     */
    private static void assertSiblingWorkersStop(final Function<ExecutorService, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> factory) throws Exception {
        final ExecutorService pool = newDaemonPool(new CopyOnWriteArrayList<>());
        final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = factory.apply(pool);

        try {
            assertCausedByBoom(assertThrows(Throwable.class, () -> s.iterator().hasNext()));

            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "a sibling worker kept pulling from the infinite source after the failure");
        } finally {
            try {
                s.close();
            } catch (final Throwable ignored) {
                // irrelevant here
            }

            pool.shutdownNow();
        }
    }

    @Test
    public void testFilterStopsSiblingsOnPredicateFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).filter(v -> {
            tracker.touch();
            tracker.failOnce();
            return false;
        }));
    }

    @Test
    public void testFlatMapStopsSiblingsOnMappedStreamCloseFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatMap(v -> {
            tracker.touch();
            return Stream.<Integer> empty().onClose(tracker::failOnce);
        }));
    }

    @Test
    public void testFlatmapStopsSiblingsOnCollectionIteratorFailure() throws Exception {
        final Tracker tracker = new Tracker();
        final AtomicBoolean firstCollection = new AtomicBoolean(true);

        // Only the first collection is non-empty, and its get() always throws: no element is ever produced, so an
        // unstopped sibling loops forever over empty collections.
        final List<Integer> throwing = new AbstractList<>() {
            @Override
            public Integer get(final int index) {
                tracker.awaitSibling();
                throw new IllegalStateException(BOOM);
            }

            @Override
            public int size() {
                return 1;
            }
        };

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatmap(v -> {
            tracker.touch();
            return firstCollection.getAndSet(false) ? throwing : Collections.<Integer> emptyList();
        }));
    }

    @Test
    public void testFlatMapArrayStopsSiblingsOnMapperFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatMapArray(v -> {
            tracker.touch();
            tracker.failOnce();
            return new Integer[0];
        }));
    }

    @Test
    public void testFlatMapToCharStopsSiblingsOnMappedStreamCloseFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatMapToChar(v -> {
            tracker.touch();
            return CharStream.empty().onClose(tracker::failOnce);
        }));
    }

    @Test
    public void testFlatMapToByteStopsSiblingsOnMappedStreamCloseFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatMapToByte(v -> {
            tracker.touch();
            return ByteStream.empty().onClose(tracker::failOnce);
        }));
    }

    @Test
    public void testFlatMapToShortStopsSiblingsOnMappedStreamCloseFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatMapToShort(v -> {
            tracker.touch();
            return ShortStream.empty().onClose(tracker::failOnce);
        }));
    }

    @Test
    public void testFlatMapToIntStopsSiblingsOnMappedStreamCloseFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatMapToInt(v -> {
            tracker.touch();
            return IntStream.empty().onClose(tracker::failOnce);
        }));
    }

    @Test
    public void testFlatMapToLongStopsSiblingsOnMappedStreamCloseFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatMapToLong(v -> {
            tracker.touch();
            return LongStream.empty().onClose(tracker::failOnce);
        }));
    }

    @Test
    public void testFlatMapToFloatStopsSiblingsOnMappedStreamCloseFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatMapToFloat(v -> {
            tracker.touch();
            return FloatStream.empty().onClose(tracker::failOnce);
        }));
    }

    @Test
    public void testFlatMapToDoubleStopsSiblingsOnMappedStreamCloseFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatMapToDouble(v -> {
            tracker.touch();
            return DoubleStream.empty().onClose(tracker::failOnce);
        }));
    }

    @Test
    public void testFlatMapStopsSiblingsOnMapperFailure() throws Exception {
        final Tracker tracker = new Tracker();

        assertSiblingWorkersStop(pool -> Stream.generate(() -> 1).parallel(2, pool).flatMap(v -> {
            tracker.touch();
            tracker.failOnce();
            return Stream.<Integer> empty();
        }));
    }

    /**
     * dropWhile: the source's first next() fails while the sibling worker waits for the source lock. The failure must
     * set the shared 'failed' flag under that lock, so the sibling never pulls (and emits) a later element.
     */
    @Test
    public void testDropWhileSourceFailureStopsSiblings() throws Exception {
        final List<Thread> threads = new CopyOnWriteArrayList<>();
        final ExecutorService pool = newDaemonPool(threads);
        final AtomicInteger nextCalls = new AtomicInteger();

        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return nextCalls.get() < 5;
            }

            @Override
            public Integer next() {
                final int n = nextCalls.incrementAndGet();

                if (n == 1) {
                    awaitBlockedSibling(threads);
                    throw new IllegalStateException(BOOM);
                }

                return n;
            }
        };

        final Stream<Integer> s = Stream.of(source).parallel(2, pool).dropWhile(v -> false);

        try {
            assertCausedByBoom(assertThrows(Throwable.class, s::toList));

            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
            assertEquals(1, nextCalls.get(), "a sibling worker pulled a later element after the source failed");
        } finally {
            try {
                s.close();
            } catch (final Throwable ignored) {
                // irrelevant here
            }

            pool.shutdownNow();
        }
    }

    // Waits (up to 5 s) until another pool thread is blocked on a monitor, i.e. the sibling worker waits for the source lock.
    private static void awaitBlockedSibling(final List<Thread> threads) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

        while (System.nanoTime() < deadline) {
            for (final Thread t : threads) {
                if (t != Thread.currentThread() && t.getState() == Thread.State.BLOCKED) {
                    return;
                }
            }

            Thread.onSpinWait();
        }
    }
}
