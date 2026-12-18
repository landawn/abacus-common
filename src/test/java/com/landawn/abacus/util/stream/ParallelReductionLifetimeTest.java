package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.InternalUtil;

@Tag("unit")
class ParallelReductionLifetimeTest {
    // Run both submissions in order after the second has been accepted. This makes the second
    // worker start after the first one has failed without depending on a particular scheduler.
    private static final class PairedExecutor implements Executor {
        private Runnable first;

        @Override
        public void execute(final Runnable command) {
            if (first == null) {
                first = command;
            } else {
                first.run();
                command.run();
            }
        }
    }

    @Test
    @Timeout(10)
    void queuedCollectWorkerSkipsSupplierOnceTheOperationHasFailed() {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("first container");
        final Supplier<List<Integer>> factory = () -> {
            calls.incrementAndGet();
            throw failure;
        };

        final Stream<Integer> stream = Stream.of(1, 2).onClose(closes::incrementAndGet).parallel(2, new PairedExecutor());
        assertSame(failure, assertThrows(IllegalStateException.class, () -> stream.collect(factory, List::add, List::addAll)));
        assertEquals(1, calls.get());
        assertEquals(1, closes.get());
    }

    @Test
    @Timeout(10)
    void queuedMapWorkerSkipsFactoryAfterTheFirstWorkerFailsDuringTraversal() {
        final AtomicInteger factories = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("key");
        final Stream<Integer> stream = Stream.of(List.of(1, 2).iterator()).onClose(closes::incrementAndGet).parallel(2, new PairedExecutor());
        assertSame(failure, assertThrows(IllegalStateException.class, () -> stream.toMap(v -> {
            throw failure;
        }, v -> v, Integer::sum, () -> {
            factories.incrementAndGet();
            return new HashMap<>();
        })));

        assertEquals(1, factories.get());
        assertEquals(1, closes.get());
    }

    @Test
    @Timeout(20)
    void rejectionAfterDispatchWaitsForTheActiveCallbackBeforeClosing() throws Exception {
        for (final boolean interrupt : new boolean[] { false, true }) {
            final CountDownLatch running = new CountDownLatch(1);
            final CountDownLatch rejecting = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final AtomicBoolean finished = new AtomicBoolean();
            final AtomicBoolean interrupted = new AtomicBoolean();
            final AtomicInteger closes = new AtomicInteger();
            final RejectedExecutionException rejection = new RejectedExecutionException();
            final IllegalStateException callbackFailure = new IllegalStateException();

            try (var pool = Executors.newFixedThreadPool(2)) {
                final Executor executor = command -> {
                    pool.execute(command);
                    try {
                        assertTrue(running.await(5, TimeUnit.SECONDS));
                    } catch (final InterruptedException e) {
                        throw new AssertionError(e);
                    }
                    if (interrupt) {
                        Thread.currentThread().interrupt();
                    }
                    rejecting.countDown();
                    throw rejection;
                };
                final var result = pool.submit(() -> {
                    try {
                        Stream.of(1, 2).onClose(() -> {
                            assertTrue(finished.get(), "closed while the callback still owned the input");
                            closes.incrementAndGet();
                        }).parallel(2, executor).forEach(v -> {
                            running.countDown();
                            assertTrue(release.await(5, TimeUnit.SECONDS));
                            finished.set(true);
                            throw callbackFailure;
                        });
                        return null;
                    } finally {
                        interrupted.set(Thread.interrupted());
                    }
                });

                try {
                    assertTrue(rejecting.await(5, TimeUnit.SECONDS));
                    assertThrows(TimeoutException.class, () -> result.get(50, TimeUnit.MILLISECONDS));
                    assertEquals(0, closes.get());
                } finally {
                    release.countDown();
                }
                assertSame(rejection, assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS)).getCause());
                assertTrue(List.of(rejection.getSuppressed()).contains(callbackFailure));
                assertEquals(interrupt, interrupted.get());
                assertEquals(1, closes.get());
            }
        }
    }

    @Test
    void completionFailuresPreserveTheFirstCauseAndReleaseEveryWorker() {
        for (final boolean collect : new boolean[] { false, true }) {
            for (final boolean cancelFirst : new boolean[] { false, true }) {
                final CancellationException cancellation = new CancellationException();
                final IllegalStateException execution = new IllegalStateException("execution");
                final IllegalStateException shutdown = new IllegalStateException("shutdown");
                final IllegalStateException cleanup = new IllegalStateException("cleanup");
                final AsyncExecutor temporary = new AsyncExecutor(Runnable::run) {
                    @Override
                    public void shutdown() {
                        throw shutdown;
                    }
                };
                final Stream<Integer> stream = Stream.of(1).onClose(() -> {
                    throw cleanup;
                });
                final List<ContinuableFuture<List<Integer>>> futures = new ArrayList<>();
                futures.add(InternalUtil.newContinuableFuture(CompletableFuture.failedFuture(cancelFirst ? cancellation : execution), Runnable::run));
                futures.add(InternalUtil.newContinuableFuture(CompletableFuture.failedFuture(cancelFirst ? execution : cancellation), Runnable::run));

                final RuntimeException failure = assertThrows(RuntimeException.class, () -> {
                    if (collect) {
                        StreamBase.completeAndCollectResult(futures, new Holder<>(), ArrayList::new, List::addAll, stream, null, temporary);
                    } else {
                        StreamBase.completeAndFinishResults(futures, new Holder<>(), values -> {
                            throw new AssertionError("finisher received incomplete results");
                        }, stream, null, temporary);
                    }
                });

                final Throwable[] suppressed = failure.getSuppressed();
                assertEquals(3, suppressed.length);
                // CompletableFuture.get() may create a cancellation with the original as its cause.
                final Throwable cancelled = assertInstanceOf(CancellationException.class, cancelFirst ? failure : suppressed[0]);
                assertTrue(cancelled == cancellation || cancelled.getCause() == cancellation);
                if (cancelFirst) {
                    assertSame(execution, assertInstanceOf(ExecutionException.class, suppressed[0]).getCause());
                } else {
                    assertSame(execution, failure);
                }
                assertSame(shutdown, suppressed[1]);
                assertSame(cleanup, suppressed[2]);
                assertTrue(stream.isClosed());
                futures.forEach(org.junit.jupiter.api.Assertions::assertNull);
            }
        }
    }

    // The terminal operation owns this list. Each completed future otherwise retains its worker's entire result.
    private static List<ContinuableFuture<List<Integer>>> partialResults() {
        final List<ContinuableFuture<List<Integer>>> futures = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            futures.add(ContinuableFuture.completed(new ArrayList<>(List.of(i))));
        }
        return futures;
    }

    @Test
    void finisherReceivesOrderedResultsWithoutTheCompletedFutures() {
        final var futures = partialResults();
        final Stream<Integer> stream = Stream.of(1);
        final List<List<Integer>> values = StreamBase.completeAndFinishResults(futures, new Holder<>(), results -> {
            futures.forEach(org.junit.jupiter.api.Assertions::assertNull);
            return results;
        }, stream, null, null);

        assertEquals(List.of(List.of(0), List.of(1), List.of(2)), values);
        assertTrue(stream.isClosed());
    }

    @Test
    void eachCollectStepReleasesAlreadyConsumedWorkers() {
        final var futures = partialResults();
        final Stream<Integer> stream = Stream.of(1);
        final List<Integer> values = StreamBase.completeAndCollectResult(futures, new Holder<>(), ArrayList::new, (left, right) -> {
            for (int i = 0; i < left.size(); i++) {
                assertNull(futures.get(i), "already combined worker " + i);
            }
            left.addAll(right);
        }, stream, null, null);

        assertEquals(List.of(0, 1, 2), values);
        assertTrue(stream.isClosed());
    }

    @Test
    void mergingReleasesSlotsWithoutClearingMapsSuppliedByTheCaller() {
        final List<Map<String, Integer>> parts = new ArrayList<>();
        parts.add(new HashMap<>(Map.of("k", 10)));
        final Map<String, Integer> second = new HashMap<>(Map.of("k", 3));
        parts.add(second);
        parts.add(new HashMap<>(Map.of("k", 5)));
        final var result = StreamBase.finishMappedResults(parts, (left, right) -> left * 10 + right, HashMap::new);
        assertEquals(Map.of("k", 1035), result);
        assertEquals(Map.of("k", 3), second);
        parts.forEach(org.junit.jupiter.api.Assertions::assertNull);

        final List<Map<String, Object>> groups = new ArrayList<>();
        groups.add(new HashMap<>(Map.of("k", "a")));
        final Map<String, Object> placeholder = new HashMap<>();
        placeholder.put("k", null);
        groups.add(placeholder);
        groups.add(new HashMap<>(Map.of("k", "b")));
        final Map<String, String> grouped = StreamBase.finishGroupedMaps(groups, (a, b) -> a.toString() + b, false, value -> value + "!", HashMap::new);
        assertEquals(Map.of("k", "ab!"), grouped);
        assertTrue(placeholder.containsKey("k"));
        groups.forEach(org.junit.jupiter.api.Assertions::assertNull);
    }

    @Test
    void failedCombinationStillWaitsForAllWorkersAndCloses() {
        final var futures = partialResults();
        final IllegalStateException failure = new IllegalStateException("combiner");
        final Stream<Integer> stream = Stream.of(1);
        final IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> StreamBase.completeAndCollectResult(futures, new Holder<>(), ArrayList::new, (left, right) -> {
                    throw failure;
                }, stream, null, null));

        assertSame(failure, thrown);
        assertTrue(stream.isClosed());
        futures.forEach(org.junit.jupiter.api.Assertions::assertNull);
    }
}
