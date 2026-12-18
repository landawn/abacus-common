package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

@Tag("unit")
public class AsyncAdmissionTest extends TestBase {
    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static void until(BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() - deadline < 0, "condition timed out");
            Thread.onSpinWait();
        }
    }

    private static class Exposed extends AsyncExecutor {
        Exposed(Executor executor) {
            super(executor);
        }

        void submit(FutureTask<?> task) {
            execute(task);
        }
    }

    private static class Paused extends AsyncExecutor {
        final CountDownLatch selected = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);

        Paused(Executor executor) {
            super(executor);
        }

        @Override
        public Executor getExecutor() {
            Executor result = super.getExecutor();
            selected.countDown();
            await(resume);
            return result;
        }
    }

    // Check the command retained by the executor directly. No reliance on GC timing.
    private static void assertDetached(final Runnable command) throws IllegalAccessException {
        for (final Field field : command.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                field.setAccessible(true);
                assertNull(field.get(command), field::toString);
            }
        }
    }

    @Test
    void rejectingAfterQueueingDetachesTheTaskWithoutCancellingIt() throws Exception {
        final AtomicReference<Runnable> queued = new AtomicReference<>();
        final RejectedExecutionException failure = new RejectedExecutionException();
        final AsyncExecutor executor = new AsyncExecutor(command -> {
            queued.set(command);
            throw failure;
        });
        final AtomicInteger calls = new AtomicInteger();
        final FutureTask<Integer> supplied = new FutureTask<>(calls::incrementAndGet) {
            @Override
            public boolean cancel(final boolean mayInterruptIfRunning) {
                throw new AssertionError("Rejection must leave a caller-owned task reusable");
            }
        };

        assertSame(failure, assertThrows(RejectedExecutionException.class, () -> executor.execute(supplied)));
        executor.shutdown();
        assertTrue(executor.isTerminated());
        assertDetached(queued.get());
        queued.get().run();
        assertEquals(0, calls.get());
        assertFalse(supplied.isDone());

        supplied.run();
        assertEquals(1, supplied.get());
    }

    @Test
    void throwingAfterDispatchKeepsTheRunningReservationAndDetachesTheQueueEntry() throws Exception {
        final AtomicReference<Runnable> queued = new AtomicReference<>();
        final RuntimeException failure = new IllegalStateException("after dispatch");
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            final AsyncExecutor executor = new AsyncExecutor(command -> {
                queued.set(command);
                worker.execute(command);
                await(started);
                throw failure;
            });
            final FutureTask<Integer> supplied = new FutureTask<>(() -> {
                started.countDown();
                await(release);
                return calls.incrementAndGet();
            });

            try {
                assertSame(failure, assertThrows(IllegalStateException.class, () -> executor.execute(supplied)));
                executor.shutdown();
                assertFalse(executor.isTerminated());
                assertDetached(queued.get());
                queued.get().run();
                assertEquals(0, calls.get());
            } finally {
                release.countDown();
            }
            executor.shutdownAndAwait(5, TimeUnit.SECONDS);
            assertTrue(executor.isTerminated());
            assertEquals(1, supplied.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void completedQueueEntryCannotPinTheResultOrReplayTheTask() throws Exception {
        final AtomicReference<Runnable> queued = new AtomicReference<>();
        final AsyncExecutor executor = new AsyncExecutor(queued::set);
        final Object result = new Object();
        final ContinuableFuture<Object> future = executor.execute(() -> result);

        queued.get().run();
        assertDetached(queued.get());
        queued.get().run();
        assertSame(result, future.get(5, TimeUnit.SECONDS));
        executor.shutdown();
        assertTrue(executor.isTerminated());
    }

    @FunctionalInterface
    private interface Submission {
        void submit(Executor executor, Callable<Integer> action);
    }

    private static List<Submission> submissions() {
        return List.of((ex, action) -> ContinuableFuture.call(action, ex), (ex, action) -> ContinuableFuture.run(action::call, ex),
                (ex, action) -> ContinuableFuture.completed(1).thenUse(ex).thenCallAsync(action), (ex, action) -> N.callAsync(List.of(action), ex),
                (ex, action) -> N.runAsync(List.<Throwables.Runnable<Exception>> of(action::call), ex),
                (ex, action) -> N.callInParallel(List.of(() -> 0, action), ex));
    }

    @Test
    void rejectedLibraryOwnedTasksReleaseTheirCallablesAndCannotBeReplayed() {
        for (final Submission submission : submissions()) {
            final AtomicReference<Runnable> retained = new AtomicReference<>();
            final AtomicInteger calls = new AtomicInteger();
            final RejectedExecutionException failure = new RejectedExecutionException();
            final Executor executor = command -> {
                retained.set(command);
                throw failure;
            };

            assertSame(failure, assertThrows(RejectedExecutionException.class, () -> submission.submit(executor, calls::incrementAndGet)));
            assertTrue(assertInstanceOf(FutureTask.class, retained.get()).isCancelled());
            retained.get().run();
            assertEquals(0, calls.get());
        }
    }

    @Test
    void aFailedSubmissionDoesNotCancelAnEarlierAcceptedCompletionTask() throws Exception {
        final List<Runnable> commands = new ArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final Executor executor = command -> {
            commands.add(command);
            if (commands.size() == 2) {
                throw new RejectedExecutionException();
            }
        };

        assertThrows(RejectedExecutionException.class,
                () -> N.callAsync(List.<Callable<Integer>> of(calls::incrementAndGet, calls::incrementAndGet), executor));
        assertEquals(2, commands.size());
        commands.forEach(Runnable::run);
        assertEquals(1, ((FutureTask<?>) commands.getFirst()).get(5, TimeUnit.SECONDS));
        assertTrue(((FutureTask<?>) commands.getLast()).isCancelled());
        assertEquals(1, calls.get());
    }

    @Test
    void aWorkerThatStartedBeforeSubmissionFailedKeepsItsResult() throws Exception {
        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            for (final Submission submission : submissions()) {
                final AtomicReference<Runnable> retained = new AtomicReference<>();
                final CountDownLatch started = new CountDownLatch(1);
                final CountDownLatch release = new CountDownLatch(1);
                final AtomicInteger calls = new AtomicInteger();
                final IllegalStateException failure = new IllegalStateException();
                final Executor executor = command -> {
                    retained.set(command);
                    worker.execute(command);
                    await(started);
                    throw failure;
                };

                try {
                    assertSame(failure, assertThrows(IllegalStateException.class, () -> submission.submit(executor, () -> {
                        started.countDown();
                        await(release);
                        return calls.incrementAndGet();
                    })));
                    assertFalse(((FutureTask<?>) retained.get()).isDone());
                } finally {
                    release.countDown();
                }
                ((FutureTask<?>) retained.get()).get(5, TimeUnit.SECONDS);
                retained.get().run();
                assertEquals(1, calls.get());
            }
        }
    }

    @Test
    void failedOwnedTasksStillExposeAnImmediateResultWithoutFormattingUserFailures() {
        final RuntimeException marker = new IllegalStateException() {
            private static final long serialVersionUID = 1L;

            @Override
            public String toString() {
                throw new AssertionError("A stored failure need not be formatted");
            }
        };
        final ContinuableFuture<Object> failure = ContinuableFuture.call(() -> {
            throw marker;
        }, Runnable::run);

        assertTrue(failure.hasInstantOutcome());
        assertSame(marker, assertThrows(java.util.concurrent.ExecutionException.class, failure::get).getCause());
    }

    @Test
    void rejectedParallelWorkerReleasesItsInputBeforeAQueueCanReplayIt() throws Exception {
        final AtomicReference<Runnable> retained = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final Executor executor = command -> {
            retained.set(command);
            throw new RejectedExecutionException();
        };
        assertThrows(RejectedExecutionException.class,
                () -> N.forEachIndexedInParallel(List.of(1).iterator(), (index, value) -> calls.incrementAndGet(), Integer.MAX_VALUE, executor));
        assertDetached(retained.get());
        retained.get().run();
        assertEquals(0, calls.get());
    }

    @Test
    void parallelTraversalWaitsForRunningWorkersWhenTheExecutorThrowsAfterDispatch() throws Exception {
        // In the second case, the rejected command ran entirely inline while an earlier
        // worker was active. A second decrement for that command would lose the sibling.
        for (final boolean inlineSibling : new boolean[] { false, true }) {
            final CountDownLatch started = new CountDownLatch(1);
            final CountDownLatch rejecting = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final AtomicInteger attempts = new AtomicInteger();
            final IllegalStateException failure = new IllegalStateException("submission");
            final IllegalArgumentException secondary = new IllegalArgumentException("worker");
            final AtomicReference<Throwable> observed = new AtomicReference<>();

            try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
                final Executor executor = command -> {
                    if (attempts.getAndIncrement() == 0) {
                        worker.execute(command);
                        await(started);
                        if (inlineSibling) {
                            return;
                        }
                    } else {
                        command.run();
                    }
                    rejecting.countDown();
                    throw failure;
                };
                final Thread submitter = Thread.ofPlatform().start(() -> {
                    try {
                        N.forEachIndexedInParallel(List.of(1).iterator(), (index, value) -> {
                            started.countDown();
                            await(release);
                            throw secondary;
                        }, 2, executor);
                    } catch (final Throwable error) {
                        observed.set(error);
                    }
                });
                try {
                    await(rejecting);
                    until(() -> submitter.getState() == Thread.State.WAITING || !submitter.isAlive());
                    assertTrue(submitter.isAlive());
                } finally {
                    release.countDown();
                    submitter.join(5_000);
                }

                assertFalse(submitter.isAlive());
                assertSame(failure, observed.get());
                assertEquals(List.of(secondary), List.of(failure.getSuppressed()));
            }
        }
    }

    @Test
    void cancelledBeforeStartReleasesBorrowedReservationsEvenWhenTheQueueNeverDrains() throws Exception {
        final List<Runnable> queued = new ArrayList<>();
        final AsyncExecutor executor = new AsyncExecutor(queued::add);
        final AtomicInteger calls = new AtomicInteger();
        final ContinuableFuture<Integer> direct = executor.execute((Callable<Integer>) calls::incrementAndGet);
        final ContinuableFuture<Integer> throughView = executor.execute((Callable<Integer>) calls::incrementAndGet);
        assertFalse(direct.hasInstantOutcome());

        assertTrue(direct.cancel(false));
        assertFalse(direct.cancel(true));
        assertTrue(direct.hasInstantOutcome());
        assertTrue(throughView.map(i -> i).cancelAll(false));
        executor.shutdown();
        assertTrue(executor.isTerminated());
        assertTrue(throughView.isCancelled());

        for (final Runnable command : queued) {
            assertDetached(command);
            command.run();
        }
        assertEquals(0, calls.get());
        assertTrue(executor.isTerminated());
    }

    @Test
    void cancellingARunningCommandKeepsItsReservationUntilUserCodeReturns() {
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            final AsyncExecutor executor = new AsyncExecutor(pool);
            final ContinuableFuture<Integer> running = executor.execute(() -> {
                started.countDown();
                await(release);
                return 1;
            });
            try {
                await(started);
                assertTrue(running.cancel(false));
                executor.shutdown();
                assertFalse(executor.isTerminated());
            } finally {
                release.countDown();
            }
            executor.shutdownAndAwait(5, TimeUnit.SECONDS);
            assertTrue(executor.isTerminated());
            assertTrue(running.isCancelled());
        }
    }

    @Test
    void cancellationAndWorkerStartRaceForOneReservation() throws Exception {
        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            for (int i = 0; i < 100; i++) {
                final AtomicReference<Runnable> queued = new AtomicReference<>();
                final AsyncExecutor executor = new AsyncExecutor(queued::set);
                final CyclicBarrier race = new CyclicBarrier(2);
                final CountDownLatch release = new CountDownLatch(1);
                final AtomicInteger calls = new AtomicInteger();
                final ContinuableFuture<Void> command = executor.execute(() -> {
                    calls.incrementAndGet();
                    await(release);
                });
                final var dispatch = worker.submit(() -> {
                    race.await(5, TimeUnit.SECONDS);
                    queued.get().run();
                    return null;
                });
                executor.shutdown();
                race.await(5, TimeUnit.SECONDS);
                try {
                    assertTrue(command.cancel(false));
                    if (calls.get() != 0) {
                        assertFalse(executor.isTerminated());
                    }
                } finally {
                    release.countDown();
                }
                dispatch.get(5, TimeUnit.SECONDS);
                assertTrue(executor.isTerminated());
                assertTrue(command.isCancelled());
                assertTrue(calls.get() <= 1);
            }
        }
    }

    @Test
    void onlyKnownCompletedTasksQualifyForImmediateReads() {
        final AsyncExecutor executor = new AsyncExecutor(Runnable::run);
        assertTrue(executor.execute(() -> 1).hasInstantOutcome());
        assertFalse(executor.execute(new FutureTask<>(() -> 2) {
        }).hasInstantOutcome());
        executor.shutdown();
    }

    @Test
    void exceptionalDoneStillReleasesACancelledSubmission() {
        final AsyncExecutor executor = new AsyncExecutor(task -> {
            // Accept the task without running it.
        });
        final Error marker = new AssertionError("done");
        final ContinuableFuture<Integer> held = executor.execute(new FutureTask<>(() -> 1) {
            @Override
            protected void done() {
                throw marker;
            }
        });
        assertSame(marker, assertThrows(Error.class, () -> held.cancel(false)));
        assertTrue(held.isCancelled());
        executor.shutdown();
        assertTrue(executor.isTerminated());
    }

    @Test
    void shutdownCannotMissSelectedBorrowedWork() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Paused executor = new Paused(pool);
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread submit = new Thread(() -> {
            try {
                executor.execute((Callable<Integer>) calls::incrementAndGet).get(5, TimeUnit.SECONDS);
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        Thread shutdown = new Thread(() -> executor.shutdownAndAwait(5, TimeUnit.SECONDS));
        try {
            submit.start();
            await(executor.selected);
            shutdown.start();
            // Hold selection before the reservation. Shutdown must block on that same admission lock.
            until(() -> shutdown.getState() == Thread.State.BLOCKED || !shutdown.isAlive());
            assertTrue(shutdown.isAlive());
            executor.resume.countDown();
            submit.join(6000);
            shutdown.join(6000);
            assertFalse(submit.isAlive());
            assertFalse(shutdown.isAlive());
            assertNull(failure.get());
            assertEquals(1, calls.get());
            assertTrue(executor.isTerminated());
            assertFalse(pool.isShutdown());
            assertThrows(IllegalStateException.class, () -> executor.execute(() -> {
            }));
        } finally {
            executor.resume.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void inlineDoneErrorAndDispatchRejectionReleaseExactlyOnce() throws Exception {
        Exposed direct = new Exposed(Runnable::run);
        Error marker = new AssertionError("done");
        FutureTask<Integer> task = new FutureTask<>(() -> 7) {
            @Override
            protected void done() {
                throw marker;
            }
        };
        assertSame(marker, assertThrows(Error.class, () -> direct.submit(task)));
        direct.shutdown();
        assertTrue(direct.isTerminated());
        assertEquals(7, task.get());
        Exposed rejected = new Exposed(command -> {
            throw new RejectedExecutionException();
        });
        assertThrows(RejectedExecutionException.class, () -> rejected.submit(new FutureTask<>(() -> 1)));
        rejected.shutdown();
        assertTrue(rejected.isTerminated());
    }

    @Test
    void ownedReservationRemainsVisibleUntilLateDispatchRejects() throws Exception {
        CountDownLatch dispatch = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        AtomicReference<ExecutorService> ownedPool = new AtomicReference<>();
        AsyncExecutor executor = new AsyncExecutor() {
            @Override
            public Executor getExecutor() {
                Executor real = super.getExecutor();
                ownedPool.set((ExecutorService) real);
                return command -> {
                    dispatch.countDown();
                    await(resume);
                    real.execute(command);
                };
            }
        };
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread submit = new Thread(() -> {
            try {
                executor.execute(() -> {
                });
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        try {
            submit.start();
            await(dispatch);
            executor.shutdown();
            // Once the owned pool has terminated, only the held admission can prevent wrapper termination.
            assertTrue(ownedPool.get().awaitTermination(5, TimeUnit.SECONDS));
            assertFalse(executor.isTerminated());
            resume.countDown();
            submit.join(6000);
            assertFalse(submit.isAlive());
            executor.shutdownAndAwait(5, TimeUnit.SECONDS);
            assertInstanceOf(RejectedExecutionException.class, failure.get());
            assertTrue(executor.isTerminated());
        } finally {
            resume.countDown();
            executor.shutdownAndAwait(5, TimeUnit.SECONDS);
        }
    }
}
