package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiConsumer;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.Stream;

@Tag("unit")
public class FutureTerminalOutcomeTest extends TestBase {
    @Test
    void callbackAndPollingKeepAnExecutionExceptionSuppliedByTheComputation() throws Exception {
        for (boolean wrap : new boolean[] { false, true }) {
            for (boolean pending : new boolean[] { false, true }) {
                final ExecutionException taskFailure = new ExecutionException(new IOException("task"));
                final CompletableFuture<Integer> source = new CompletableFuture<>();
                if (!pending) {
                    source.completeExceptionally(taskFailure);
                }

                final Future<Integer> input = wrap ? ContinuableFuture.wrap(source) : source;
                final ContinuableFuture<Integer> any = Futures.anyOf(input);
                final ObjIterator<Exception> errors = Futures.iterate(List.of(input), 5, TimeUnit.SECONDS, Result::getException);
                if (pending) {
                    // Register the listener without keeping a separate waiter thread alive.
                    assertThrows(TimeoutException.class, () -> any.get(1, TimeUnit.NANOSECONDS));
                    source.completeExceptionally(taskFailure);
                }

                final ContinuableFuture<Integer> polled = Futures.anyOf(input);
                assertSame(taskFailure, assertThrows(ExecutionException.class, () -> polled.get(0, TimeUnit.NANOSECONDS)).getCause());
                assertSame(taskFailure, assertThrows(ExecutionException.class, () -> any.get(5, TimeUnit.SECONDS)).getCause());
                assertSame(taskFailure, errors.next());
                assertFalse(errors.hasNext());
            }
        }
    }

    @Test
    void pollingDoesNotInspectACompletionCauseTwice() {
        final AtomicInteger accesses = new AtomicInteger();
        final CompletionException malformed = new CompletionException("missing", null) {
            @Override
            public Throwable getCause() {
                return accesses.getAndIncrement() == 0 ? null : new AssertionError("different cause");
            }
        };
        final ContinuableFuture<Integer> any = Futures.anyOf(CompletableFuture.failedFuture(malformed));

        assertSame(malformed, assertThrows(ExecutionException.class, () -> any.get(0, TimeUnit.NANOSECONDS)).getCause());
        assertEquals(1, accesses.get());
    }

    @Test
    void mixedGetFormsAndIsDoneRetainTheFirstObservedSuccessIncludingNull() throws Exception {
        for (boolean nullValue : new boolean[] { false, true }) {
            CompletableFuture<Integer> first = new CompletableFuture<>();
            CompletableFuture<Integer> second = new CompletableFuture<>();
            ContinuableFuture<Integer> any = Futures.anyOf(first, second);
            assertFalse(any.isDone());
            second.complete(nullValue ? null : 2);
            assertTrue(any.isDone());
            first.complete(1);
            Integer expected = nullValue ? null : 2;
            assertEquals(expected, any.get());
            assertEquals(expected, any.get(0, TimeUnit.NANOSECONDS));
            assertEquals(expected, any.get(-1, TimeUnit.SECONDS));
            assertEquals(expected, any.get(1, TimeUnit.SECONDS));
        }
    }

    @Test
    void failuresAndCancellationAreStableButCallerTimeoutAndInterruptionAreNotCached() throws Exception {
        IllegalArgumentException first = new IllegalArgumentException("first");
        IllegalStateException second = new IllegalStateException("second");
        ContinuableFuture<Integer> failed = Futures.anyOf(CompletableFuture.<Integer> failedFuture(first), CompletableFuture.<Integer> failedFuture(second));
        ExecutionException published = assertThrows(ExecutionException.class, () -> failed.get(0, TimeUnit.NANOSECONDS));
        int suppression = first.getSuppressed().length + second.getSuppressed().length;
        assertEquals(1, suppression);
        assertSame(published, assertThrows(ExecutionException.class, failed::get));
        assertSame(published, assertThrows(ExecutionException.class, () -> failed.get(1, TimeUnit.SECONDS)));
        assertEquals(suppression, first.getSuppressed().length + second.getSuppressed().length);
        CompletableFuture<Integer> cancelled = new CompletableFuture<>();
        cancelled.cancel(false);
        ContinuableFuture<Integer> allCancelled = Futures.anyOf(cancelled, cancelled);
        CancellationException cancellation = assertThrows(CancellationException.class, allCancelled::get);
        assertSame(cancellation, assertThrows(CancellationException.class, () -> allCancelled.get(0, TimeUnit.NANOSECONDS)));
        assertTrue(allCancelled.isCancelled());
        CompletableFuture<Integer> pending = new CompletableFuture<>();
        ContinuableFuture<Integer> eventual = Futures.anyOf(cancelled, pending);
        assertThrows(TimeoutException.class, () -> eventual.get(1, TimeUnit.MILLISECONDS));
        try {
            Thread.currentThread().interrupt();
            assertThrows(InterruptedException.class, eventual::get);
        } finally {
            Thread.interrupted();
        }
        pending.complete(7);
        assertEquals(7, eventual.get(1, TimeUnit.SECONDS));
    }

    @Test
    void ordinaryFailuresPublishWithoutProbingCancellationEvenAfterAnEarlierCancellation() {
        for (boolean cancelFirst : new boolean[] { false, true }) {
            AtomicInteger probes = new AtomicInteger();
            CompletableFuture<Integer> first = new CompletableFuture<>() {
                @Override
                public boolean isCancelled() {
                    probes.incrementAndGet();
                    throw new IllegalStateException("unavailable");
                }
            };
            CompletableFuture<Integer> last = new CompletableFuture<>();
            ContinuableFuture<Integer> any = Futures.anyOf(first, ContinuableFuture.wrap(last));
            // Register both listeners before either input settles. Throwing out of whenComplete would otherwise
            // suppress the probe failure on the last input and leave every blocking getter waiting indefinitely.
            assertThrows(TimeoutException.class, () -> any.get(1, TimeUnit.NANOSECONDS));
            RuntimeException firstFailure = cancelFirst ? new CancellationException() : new IllegalArgumentException("first");
            IllegalStateException secondFailure = new IllegalStateException("second");
            first.completeExceptionally(firstFailure);
            last.completeExceptionally(secondFailure);

            assertTrue(any.isDone());
            ExecutionException failure = assertThrows(ExecutionException.class, () -> any.get(1, TimeUnit.SECONDS));
            assertSame(firstFailure, failure.getCause());
            assertSame(failure, assertThrows(ExecutionException.class, () -> any.get(0, TimeUnit.NANOSECONDS)));
            assertFalse(any.isCancelled());
            assertEquals(0, probes.get());
            assertEquals(1, firstFailure.getSuppressed().length);
            assertSame(secondFailure, firstFailure.getSuppressed()[0]);
            assertEquals(0, secondFailure.getSuppressed().length);
        }
    }

    @Test
    void unavailableCancellationStatusCannotStrandAListenerOrMaskAnInputFailure() {
        for (boolean poll : new boolean[] { false, true }) {
            CompletableFuture<Integer> unavailable = new CompletableFuture<>() {
                @Override
                public boolean isCancelled() {
                    throw new AssertionError("unavailable");
                }
            };
            ContinuableFuture<Integer> any = Futures.anyOf(unavailable);
            if (!poll) {
                assertThrows(TimeoutException.class, () -> any.get(1, TimeUnit.NANOSECONDS));
            }
            CancellationException cancellation = new CancellationException();
            unavailable.completeExceptionally(cancellation);
            ExecutionException failure = assertThrows(ExecutionException.class, () -> any.get(poll ? 0 : 1, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof CancellationException);
            assertSame(failure, assertThrows(ExecutionException.class, any::get));
            assertFalse(any.isCancelled());
            assertEquals(0, cancellation.getSuppressed().length);
        }

        IllegalArgumentException problem = new IllegalArgumentException("first");
        CompletableFuture<Integer> failed = new CompletableFuture<>() {
            @Override
            public boolean isCancelled() {
                throw new IllegalStateException("unavailable");
            }
        };
        failed.completeExceptionally(problem);
        assertSame(problem, assertThrows(ExecutionException.class, () -> Futures.allOf(failed).get()).getCause());

        CompletableFuture<Integer> cancelled = new CompletableFuture<>();
        cancelled.cancel(false);
        var mixed = Futures.allOf(failed, cancelled);
        assertTrue(mixed.isCancelled());
        CancellationException cancelledResult = assertThrows(CancellationException.class, () -> mixed.get(1, TimeUnit.SECONDS));
        assertSame(problem, cancelledResult.getSuppressed()[0]);

        CompletableFuture<Integer> unknown = new CompletableFuture<>() {
            @Override
            public boolean isDone() {
                throw new IllegalStateException("unavailable");
            }
        };
        var pending = Futures.allOf(failed, cancelled, unknown);
        assertFalse(pending.isCancelled());
        assertSame(problem, assertThrows(ExecutionException.class, () -> pending.get(0, TimeUnit.NANOSECONDS)).getCause());
        assertEquals(0, problem.getSuppressed().length);
    }

    // A Future implemented in another JVM language may throw a checked exception from a Java callback.
    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException unchecked(final Throwable failure) throws E {
        throw (E) failure;
    }

    @Test
    void undeclaredStatusAndCauseFailuresCannotStrandCompletion() {
        CompletableFuture<Integer> cancelled = new CompletableFuture<>() {
            @Override
            public boolean isCancelled() {
                throw unchecked(new IOException("status"));
            }
        };
        ContinuableFuture<Integer> any = Futures.anyOf(cancelled);
        assertThrows(TimeoutException.class, () -> any.get(1, TimeUnit.NANOSECONDS));
        CancellationException cancellation = new CancellationException();
        cancelled.completeExceptionally(cancellation);
        assertSame(cancellation, assertThrows(ExecutionException.class, () -> any.get(1, TimeUnit.SECONDS)).getCause());
        assertFalse(any.isCancelled());
        assertEquals(0, cancellation.getSuppressed().length);

        CompletableFuture<Integer> failed = new CompletableFuture<>();
        ContinuableFuture<Integer> allFailed = Futures.anyOf(failed);
        assertThrows(TimeoutException.class, () -> allFailed.get(1, TimeUnit.NANOSECONDS));
        ObjIterator<Result<Integer, Exception>> results = Futures.iterate(List.of(failed), 2, TimeUnit.SECONDS, result -> result);
        ExecutionException problem = new ExecutionException("upstream", null) {
            @Override
            public Throwable getCause() {
                throw unchecked(new IOException("cause"));
            }
        };
        failed.completeExceptionally(problem);
        assertSame(problem, assertThrows(ExecutionException.class, () -> allFailed.get(1, TimeUnit.SECONDS)).getCause());
        assertSame(problem, results.next().getException());
        assertFalse(results.hasNext());
        assertEquals(0, problem.getSuppressed().length);

        CompletableFuture<Integer> unknown = new CompletableFuture<>() {
            @Override
            public boolean isDone() {
                throw unchecked(new IOException("unknown"));
            }
        };
        assertFalse(Futures.allOf(cancelled, unknown).isCancelled());
    }

    @Test
    void reportingFailuresPreservesTheCauseEvenWhenItsDiagnosticMethodsFail() {
        RuntimeException problem = new RuntimeException("mapping") {
            @Override
            public String toString() {
                throw new AssertionError("failure formatting must not mask the original exception");
            }
        };
        ContinuableFuture<Integer> mapped = ContinuableFuture.completed(1).map(value -> {
            throw problem;
        });
        assertSame(problem, assertThrows(ExecutionException.class, mapped::get).getCause());
        assertSame(problem, assertThrows(CompletionException.class, mapped.toCompletableFuture(Runnable::run)::join).getCause());

        ExecutionException malformed = new ExecutionException("unknown cause", null) {
            @Override
            public Throwable getCause() {
                throw new IllegalStateException("unavailable");
            }
        };
        FutureTask<Integer> task = new FutureTask<>(() -> 1) {
            @Override
            public Integer get() throws ExecutionException {
                throw malformed;
            }
        };
        CompletableFuture<Integer> converted = ContinuableFuture.wrap(task).toCompletableFuture(Runnable::run);
        assertSame(malformed, assertThrows(CompletionException.class, converted::join).getCause());
    }

    @Test
    void interruptedCompletableFutureRetrievalRestoresTheWorkerFlagAndCause() throws Exception {
        final InterruptedException problem = new InterruptedException("retrieval");
        final FutureTask<Integer> task = new FutureTask<>(() -> 1) {
            @Override
            public Integer get() throws InterruptedException {
                throw problem;
            }
        };

        final FutureTask<Boolean> worker = new FutureTask<>(() -> {
            final CompletableFuture<Integer> converted = ContinuableFuture.wrap(task).toCompletableFuture(Runnable::run);
            assertSame(problem, assertThrows(CompletionException.class, converted::join).getCause());
            return Thread.currentThread().isInterrupted();
        });
        Thread.ofVirtual().start(worker);
        assertTrue(worker.get(10, TimeUnit.SECONDS));
    }

    @Test
    void plainFailedTasksAndTheirContinuationsKeepTheCauseWithoutFormattingIt() {
        final AtomicInteger descriptions = new AtomicInteger();
        final RuntimeException problem = new RuntimeException("action") {
            @Override
            public String toString() {
                descriptions.incrementAndGet();
                throw new IllegalStateException("formatter");
            }
        };
        final FutureTask<Integer> task = new FutureTask<>(() -> {
            throw problem;
        });
        task.run();
        final ContinuableFuture<Integer> called = ContinuableFuture.call(() -> {
            throw problem;
        }, Runnable::run);
        final ContinuableFuture<Integer> composed = Futures.compose(task, task, (a, b) -> {
            throw problem;
        });

        final ContinuableFuture<Integer> sequence = Seq.just(1).callAsync(source -> {
            throw problem;
        }, Runnable::run);
        final ContinuableFuture<Integer> stream = Stream.of(1).callAsync(source -> {
            throw problem;
        }, Runnable::run);

        for (final Future<Integer> input : List.of(task, CompletableFuture.<Integer> failedFuture(problem), called, composed, sequence, stream)) {
            final ContinuableFuture<Integer> wrapped = ContinuableFuture.wrap(input);
            assertSame(problem, assertThrows(ExecutionException.class, wrapped::get).getCause());
            assertSame(problem, assertThrows(ExecutionException.class, () -> wrapped.get(0, TimeUnit.NANOSECONDS)).getCause());
            assertSame(problem, wrapped.getAsResult().getException());
            assertSame(problem, assertThrows(ExecutionException.class, () -> wrapped.thenUse(Runnable::run).thenCallAsync(v -> v).get()).getCause());
            assertSame(problem, assertThrows(ExecutionException.class, () -> Futures.allOf(input).get()).getCause());
            assertSame(problem, assertThrows(ExecutionException.class, () -> Futures.allOf(input).get(1, TimeUnit.SECONDS)).getCause());
            assertSame(problem, assertThrows(ExecutionException.class, () -> Futures.anyOf(input).get(2, TimeUnit.SECONDS)).getCause());
            assertSame(problem, assertThrows(ExecutionException.class, () -> Futures.anyOf(input).get(0, TimeUnit.SECONDS)).getCause());
            assertSame(problem, Futures.iterate(List.of(input), 2, TimeUnit.SECONDS, Result::getException).next());
        }

        assertEquals(0, descriptions.get(), "Reading a stored outcome must not invoke the failure's toString");
    }

    @Test
    void failedTerminalReportsItsOriginalCauseAndCleanupEvenIfFormattingFails() {
        for (final boolean checked : new boolean[] { false, true }) {
            final AtomicInteger descriptions = new AtomicInteger();
            final RuntimeException primary = new RuntimeException("terminal") {
                @Override
                public String toString() {
                    descriptions.incrementAndGet();
                    throw new AssertionError("formatter");
                }
            };
            final IllegalStateException cleanup = new IllegalStateException("close");
            final Runnable close = () -> {
                throw cleanup;
            };
            final ContinuableFuture<Void> task = checked ? Seq.just(1).onClose(close).runAsync(source -> {
                throw primary;
            }, Runnable::run) : Stream.of(1).onClose(close).runAsync(source -> {
                throw primary;
            }, Runnable::run);

            assertTrue(Futures.hasInstantOutcome(task));
            assertSame(primary, assertThrows(ExecutionException.class, task::get).getCause());
            assertSame(primary, assertThrows(ExecutionException.class, () -> task.get(0, TimeUnit.SECONDS)).getCause());
            final ContinuableFuture<String> mapped = task.map(value -> {
                throw new AssertionError("A failed input cannot supply a mapped value");
            });
            assertFalse(Futures.hasInstantOutcome(mapped));
            assertSame(primary, assertThrows(ExecutionException.class, mapped::get).getCause());
            assertEquals(List.of(cleanup), List.of(primary.getSuppressed()));
            assertEquals(0, descriptions.get());
        }
    }

    @Test
    void taskThatFailsAfterTheGetterParksKeepsItsOriginalCause() throws Exception {
        final IllegalStateException problem = new IllegalStateException("original") {
            @Override
            public String toString() {
                throw new AssertionError("formatter failed");
            }
        };

        for (final boolean timed : new boolean[] { false, true }) {
            final FutureTask<Integer> task = new FutureTask<>(() -> {
                throw problem;
            });
            assertParkedFailure(task, ContinuableFuture.wrap(task), problem, timed);

            final AtomicReference<Runnable> submitted = new AtomicReference<>();
            final ContinuableFuture<Integer> terminal = Stream.of(1).callAsync(source -> {
                throw problem;
            }, submitted::set);
            assertParkedFailure(submitted.get(), terminal, problem, timed);
        }
    }

    private static void assertParkedFailure(final Runnable task, final ContinuableFuture<?> wrapped, final Throwable problem, final boolean timed)
            throws Exception {
        final AtomicReference<Throwable> observed = new AtomicReference<>();
        final Thread reader = Thread.ofPlatform().daemon().start(() -> {
            try {
                if (timed) {
                    wrapped.get(10, TimeUnit.SECONDS);
                } else {
                    wrapped.get();
                }
            } catch (final Throwable failure) {
                observed.set(failure);
            }
        });

        try {
            // Complete only after the initial state check, while FutureTask.get is waiting.
            final long started = System.nanoTime();
            Object blocker = LockSupport.getBlocker(reader);
            while (blocker != task && reader.isAlive() && System.nanoTime() - started < TimeUnit.SECONDS.toNanos(5)) {
                Thread.sleep(1);
                blocker = LockSupport.getBlocker(reader);
            }
            assertSame(task, blocker);
            task.run();
            reader.join(5000);
            assertFalse(reader.isAlive());
            assertTrue(observed.get() instanceof ExecutionException);
            assertSame(problem, observed.get().getCause());
        } finally {
            wrapped.cancel(true);
            reader.interrupt();
        }
    }

    @Test
    void pendingCompletionPublishesMalformedFailuresWithoutFailingTheCompletingThread() {
        final CompletionException problem = new CompletionException("unavailable", null) {
            @Override
            public Throwable getCause() {
                throw new IllegalStateException("cannot unwrap");
            }
        };
        final CompletableFuture<Integer> task = new CompletableFuture<>();
        final ContinuableFuture<Integer> wrapped = ContinuableFuture.wrap(task);
        final ObjIterator<Exception> results = Futures.iterate(List.of(wrapped), 2, TimeUnit.SECONDS, Result::getException);

        assertTrue(task.completeExceptionally(problem));
        assertSame(problem, results.next());
        assertSame(problem, assertThrows(ExecutionException.class, wrapped::get).getCause());
        assertSame(problem, assertThrows(ExecutionException.class, () -> Futures.anyOf(wrapped).get()).getCause());
    }

    @Test
    void aRelayPublishesEvenABareThrowable() {
        Throwable problem = new Throwable("relay");
        FutureTask<Integer> input = new FutureTask<>(() -> 1) {
            @Override
            public Integer get() {
                throw unchecked(problem);
            }

            @Override
            public Integer get(long timeout, TimeUnit unit) {
                return get();
            }
        };
        input.run();
        ObjIterator<Result<Integer, Exception>> results = Futures.iterate(List.of(input), 2, TimeUnit.SECONDS, result -> result);
        assertSame(problem, results.next().getException().getCause());
        assertFalse(results.hasNext());
        for (int timeout : new int[] { 0, 2 }) {
            ContinuableFuture<Integer> any = Futures.anyOf(input);
            assertSame(problem, assertThrows(ExecutionException.class, () -> any.get(timeout, TimeUnit.SECONDS)).getCause());
        }
    }

    @Test
    void detachedCallbacksDoNotInspectLateFailures() throws Exception {
        for (final boolean wrapped : new boolean[] { false, true }) {
            final CompletableFuture<Integer> source = new CompletableFuture<>();
            final Future<Integer> input = wrapped ? ContinuableFuture.wrap(source) : source;
            final ContinuableFuture<Integer> any = Futures.anyOf(input, CompletableFuture.completedFuture(5));
            final ObjIterator<Integer> iterator = Futures.iterate(List.of(input));
            assertEquals(5, any.get(2, TimeUnit.SECONDS));
            Futures.cancelPendingRelays(iterator);

            final AtomicInteger accesses = new AtomicInteger();
            final CompletionException failure = new CompletionException("late", null) {
                @Override
                public Throwable getCause() {
                    accesses.incrementAndGet();
                    return null;
                }
            };

            assertTrue(source.completeExceptionally(failure));
            assertEquals(0, accesses.get(), "A stale callback must not run user code on the completing thread");
            assertFalse(iterator.hasNext());
            assertEquals(5, any.get());
        }
    }

    @Test
    void anyOfKeepsTheFirstCauseWhenAnErrorCarrierChanges() {
        final AssertionError problem = new AssertionError("task");
        final AtomicInteger accesses = new AtomicInteger();
        final CompletionException failure = new CompletionException("broken accessor", null) {
            @Override
            public Throwable getCause() {
                return accesses.getAndIncrement() == 0 ? problem : null;
            }
        };

        final CompletableFuture<Integer> pending = new CompletableFuture<>();
        final ContinuableFuture<Integer> any = Futures.anyOf(pending);
        assertThrows(TimeoutException.class, () -> any.get(1, TimeUnit.NANOSECONDS));
        assertTrue(pending.completeExceptionally(failure));
        assertSame(problem, assertThrows(ExecutionException.class, () -> any.get(2, TimeUnit.SECONDS)).getCause());
        assertEquals(1, accesses.get());
    }

    @Test
    void anInFlightCallbackFromFailedRegistrationCannotPublishForItsRetry() throws Exception {
        final CountDownLatch converting = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        final AtomicReference<Thread> callback = new AtomicReference<>();
        final CompletionException stale = new CompletionException("aborted", null) {
            @Override
            public Throwable getCause() {
                converting.countDown();
                try {
                    if (!resume.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("Callback never released");
                    }
                } catch (final InterruptedException e) {
                    throw unchecked(e);
                }
                return new IllegalStateException("stale");
            }
        };
        final IllegalStateException registrationFailure = new IllegalStateException("register");
        final CompletableFuture<Integer> source = new CompletableFuture<>() {
            @Override
            public CompletableFuture<Integer> whenComplete(final BiConsumer<? super Integer, ? super Throwable> action) {
                if (callback.get() == null) {
                    // A custom registration can start work before it reports failure to the caller.
                    callback.set(Thread.startVirtualThread(() -> action.accept(null, stale)));
                    try {
                        assertTrue(converting.await(5, TimeUnit.SECONDS));
                    } catch (final InterruptedException e) {
                        throw unchecked(e);
                    }
                    throw registrationFailure;
                }
                return super.whenComplete(action);
            }
        };

        final ContinuableFuture<Integer> any = Futures.anyOf(source);
        try {
            assertSame(registrationFailure, assertThrows(IllegalStateException.class, () -> any.get(1, TimeUnit.SECONDS)));
            assertThrows(TimeoutException.class, () -> any.get(1, TimeUnit.NANOSECONDS));
        } finally {
            resume.countDown();
        }
        callback.get().join(5_000);
        assertFalse(callback.get().isAlive());

        assertTrue(source.complete(17));
        assertEquals(17, any.get(2, TimeUnit.SECONDS));
    }

    @Test
    void failureInspectionPreservesTheCompletingThreadsInterrupt() {
        final IllegalArgumentException problem = new IllegalArgumentException("value");
        final CompletionException failure = new CompletionException("clearing accessor", null) {
            @Override
            public Throwable getCause() {
                Thread.interrupted();
                return problem;
            }
        };
        final CompletableFuture<Integer> source = new CompletableFuture<>();
        final ContinuableFuture<Integer> any = Futures.anyOf(source);
        assertThrows(TimeoutException.class, () -> any.get(1, TimeUnit.NANOSECONDS));

        try {
            Thread.currentThread().interrupt();
            assertTrue(source.completeExceptionally(failure));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertSame(problem, assertThrows(ExecutionException.class, () -> any.get(2, TimeUnit.SECONDS)).getCause());
    }

    @Test
    void aCompletedCallbackSurvivesAFollowingRegistrationFailure() throws Exception {
        final IllegalStateException rejected = new IllegalStateException("after delivery");
        final CompletableFuture<Integer> source = new CompletableFuture<>() {
            @Override
            public CompletableFuture<Integer> whenComplete(final BiConsumer<? super Integer, ? super Throwable> action) {
                super.whenComplete(action);
                throw rejected;
            }
        };
        assertTrue(source.complete(7));
        final ContinuableFuture<Integer> any = Futures.anyOf(source);

        assertSame(rejected, assertThrows(IllegalStateException.class, () -> any.get(1, TimeUnit.SECONDS)));
        assertEquals(7, any.get(1, TimeUnit.SECONDS));
    }

    @Test
    void registrationIsRetryableAfterAnUndeclaredException() throws Exception {
        IOException problem = new IOException("cannot register");
        AtomicInteger registrations = new AtomicInteger();
        CompletableFuture<Integer> input = new CompletableFuture<>() {
            @Override
            public CompletableFuture<Integer> whenComplete(BiConsumer<? super Integer, ? super Throwable> action) {
                if (registrations.getAndIncrement() == 0) {
                    throw unchecked(problem);
                }

                return super.whenComplete(action);
            }
        };
        ContinuableFuture<Integer> any = Futures.anyOf(input);
        assertSame(problem, assertThrows(IOException.class, () -> any.get(1, TimeUnit.SECONDS)));
        input.complete(17);
        assertEquals(17, any.get(1, TimeUnit.SECONDS));
        assertEquals(2, registrations.get());
    }

    @Test
    void competingSuccessPublicationsConverge() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<Integer> slowRead = new Future<>() {
            @Override
            public boolean cancel(boolean interrupt) {
                return false;
            }

            @Override
            public boolean isCancelled() {
                return false;
            }

            @Override
            public boolean isDone() {
                return true;
            }

            @Override
            public Integer get() throws InterruptedException {
                entered.countDown();
                assertTrue(release.await(5, TimeUnit.SECONDS));
                return 2;
            }

            @Override
            public Integer get(long timeout, TimeUnit unit) throws InterruptedException {
                return get();
            }
        };
        CompletableFuture<Integer> first = new CompletableFuture<>();
        ContinuableFuture<Integer> any = Futures.anyOf(first, slowRead);
        AtomicReference<Object> observed = new AtomicReference<>();
        Thread slower = new Thread(() -> {
            try {
                observed.set(any.get(0, TimeUnit.NANOSECONDS));
            } catch (Throwable error) {
                observed.set(error);
            }
        });
        try {
            slower.start();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            // The first caller has selected the second input but has not published it yet.
            first.complete(1);
            assertEquals(1, any.get(0, TimeUnit.NANOSECONDS));
            release.countDown();
            slower.join(6000);
            assertFalse(slower.isAlive());
            assertEquals(1, observed.get());
        } finally {
            release.countDown();
        }
    }
}
