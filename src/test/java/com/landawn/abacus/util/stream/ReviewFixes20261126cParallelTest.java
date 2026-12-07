package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.AbstractList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;

/**
 * Regression tests for the 2026-11-26 (review 2) parallel stream fixes: the object {@link ParallelIteratorStream}
 * stages stop their workers when the stream is closed, and the primitive iterator streams stop their workers on a
 * predicate or collection-iterator failure.
 */
public class ReviewFixes20261126cParallelTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** Daemon pool threads: a worker that never stops must not keep the test JVM alive. */
    private static ExecutorService newDaemonPool(final int threads) {
        return Executors.newFixedThreadPool(threads, r -> {
            final Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
    }

    private static final class Boom extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Boom(final String message) {
            super(message);
        }
    }

    /** The failure may reach the consumer wrapped; the Boom must be in its cause chain. */
    private static void assertBoom(final Throwable thrown, final String label) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (t instanceof Boom) {
                return;
            }
        }

        throw new AssertionError(label + ": unexpected " + thrown, thrown);
    }

    /**
     * Builds the stream with a callback the predicate/mapper calls on every element, blocks a consumer thread in
     * {@code hasNext()} (no element ever arrives), closes the stream once a worker is running, and then requires the
     * pool to terminate: a worker that keeps pulling from the infinite source would keep it alive forever.
     */
    private static void assertWorkersStopOnClose(final BiFunction<ExecutorService, Runnable, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> factory, final String label) {
        final ExecutorService pool = newDaemonPool(4);

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                final CountDownLatch started = new CountDownLatch(1);
                final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = factory.apply(pool, started::countDown);
                assertTrue(s instanceof ParallelIteratorStream, label + ": " + s.getClass().getName());
                final Iterator<?> iter = s.iterator();

                final Thread consumer = new Thread(() -> {
                    try {
                        iter.hasNext();
                    } catch (final Throwable e) {
                        // ignored: only the workers' termination is under test
                    }
                }, label + "-consumer");
                consumer.setDaemon(true);
                consumer.start();

                assertTrue(started.await(10, TimeUnit.SECONDS), label + ": no worker started");
                s.close();

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), label + ": a worker kept running after the stream was closed");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #9: ParallelIteratorStream.dropWhile stops its workers on close
    // ---------------------------------------------------------------------------------------------------------------

    // Every element matches, so the worker holding the source lock in the drop loop would never leave it.
    @Test
    public void testParallelIteratorObjectDropWhileWorkersStopOnClose() {
        assertWorkersStopOnClose((pool, touch) -> Stream.generate(() -> 1).parallel(2, pool).dropWhile(x -> {
            touch.run();
            return true;
        }), "dropWhile");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #56: object parallel iterator filter / flatMap / flatmap / flatMapArray / intersection stop their workers on close
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelIteratorObjectFilterWorkersStopOnClose() {
        assertWorkersStopOnClose((pool, touch) -> Stream.generate(() -> 1).parallel(2, pool).filter(x -> {
            touch.run();
            return false;
        }), "filter");
    }

    @Test
    public void testParallelIteratorObjectFlatMapWorkersStopOnClose() {
        assertWorkersStopOnClose((pool, touch) -> Stream.generate(() -> 1).parallel(2, pool).flatMap(x -> {
            touch.run();
            return Stream.<Integer> empty();
        }), "flatMap");
    }

    @Test
    public void testParallelIteratorObjectFlatmapWorkersStopOnClose() {
        assertWorkersStopOnClose((pool, touch) -> Stream.generate(() -> 1).parallel(2, pool).flatmap(x -> {
            touch.run();
            return Collections.<Integer> emptyList();
        }), "flatmap");
    }

    @Test
    public void testParallelIteratorObjectFlatMapArrayWorkersStopOnClose() {
        assertWorkersStopOnClose((pool, touch) -> Stream.generate(() -> 1).parallel(2, pool).flatMapArray(x -> {
            touch.run();
            return new Integer[0];
        }), "flatMapArray");
    }

    // A non-empty collection makes intersection run through the parallel filter; no element ever matches.
    @Test
    public void testParallelIteratorObjectIntersectionWorkersStopOnClose() {
        assertWorkersStopOnClose((pool, touch) -> Stream.generate(() -> 1).parallel(2, pool).intersection(x -> {
            touch.run();
            return x;
        }, List.of(2)), "intersection");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #58: ParallelIteratorIntStream.dropWhile rethrows a failure on the leading element; sibling workers stop when a
    // flatmap/flatmapToObj collection iterator fails (Long/Double/Char)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelIteratorIntDropWhilePredicateFailureAlwaysThrowsFromFirst() {
        final ExecutorService pool = newDaemonPool(4);
        final AtomicInteger laterElementTests = new AtomicInteger();

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                for (int round = 0; round < 200; round++) {
                    final IntStream s = IntStream.of(IntIterator.of(1, 2, 3, 4, 5, 6, 7, 8)).parallel(4, pool);
                    assertTrue(s instanceof ParallelIteratorIntStream, s.getClass().getName());
                    final int r = round;
                    assertBoom(assertThrows(RuntimeException.class, () -> s.dropWhile(x -> {
                        if (x == 1) {
                            throw new Boom("prefix boom");
                        }

                        laterElementTests.incrementAndGet();
                        return x < 2;
                    }).first(), () -> "round " + r + ": the predicate failure on the leading element was swallowed"), "round " + r);
                }

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "dropWhile workers must stop after the predicate failure");
                assertEquals(0, laterElementTests.get(), "a sibling worker resumed the prefix scan after the predicate failure");
            });
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Only the first collection created has an element, and reading it fails; all later ones are empty. The read waits
     * (up to 5 seconds) until a second worker thread has called the mapper, so the sibling worker is surely running when
     * the failure happens instead of possibly never being started.
     */
    private static <T> Function<Object, List<T>> failingFirstCollection() {
        final AtomicBoolean once = new AtomicBoolean(true);
        final Set<Thread> callers = ConcurrentHashMap.newKeySet();

        return ignored -> new AbstractList<>() {
            private final boolean failing = once.compareAndSet(true, false);

            {
                callers.add(Thread.currentThread());
            }

            @Override
            public T get(final int index) {
                final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

                while (callers.size() < 2 && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }

                throw new Boom("next");
            }

            @Override
            public int size() {
                return failing ? 1 : 0;
            }
        };
    }

    /**
     * No element is ever produced, so an unstopped sibling worker would loop inside hasNext() forever on the infinite
     * source; the stream is deliberately not closed.
     */
    private static void assertWorkersStopAfterFailure(final Function<ExecutorService, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> factory, final String label) {
        final ExecutorService pool = newDaemonPool(4);

        try {
            assertTimeoutPreemptively(TIMEOUT, () -> {
                final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = factory.apply(pool);

                try {
                    assertBoom(assertThrows(RuntimeException.class, () -> s.iterator().hasNext(), label), label);
                    pool.shutdown();
                    assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), label + ": a worker kept running after the failure");
                } finally {
                    s.close();
                }
            });
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testParallelIteratorLongFlatmapWorkersStopWhenTheCollectionIteratorFails() {
        final Function<Object, List<Long>> f1 = failingFirstCollection();
        assertWorkersStopAfterFailure(pool -> LongStream.generate(() -> 1L).parallel(2, pool).flatmap(f1::apply), "Long flatmap");
        final Function<Object, List<String>> f2 = failingFirstCollection();
        assertWorkersStopAfterFailure(pool -> LongStream.generate(() -> 1L).parallel(2, pool).flatmapToObj(f2::apply), "Long flatmapToObj");
    }

    @Test
    public void testParallelIteratorDoubleFlatmapWorkersStopWhenTheCollectionIteratorFails() {
        final Function<Object, List<Double>> f1 = failingFirstCollection();
        assertWorkersStopAfterFailure(pool -> DoubleStream.generate(() -> 1d).parallel(2, pool).flatmap(f1::apply), "Double flatmap");
        final Function<Object, List<String>> f2 = failingFirstCollection();
        assertWorkersStopAfterFailure(pool -> DoubleStream.generate(() -> 1d).parallel(2, pool).flatmapToObj(f2::apply), "Double flatmapToObj");
    }

    @Test
    public void testParallelIteratorCharFlatmapWorkersStopWhenTheCollectionIteratorFails() {
        final Function<Object, List<Character>> f1 = failingFirstCollection();
        assertWorkersStopAfterFailure(pool -> CharStream.generate(() -> 'a').parallel(2, pool).flatmap(f1::apply), "Char flatmap");
        final Function<Object, List<String>> f2 = failingFirstCollection();
        assertWorkersStopAfterFailure(pool -> CharStream.generate(() -> 'a').parallel(2, pool).flatmapToObj(f2::apply), "Char flatmapToObj");
    }
}
