package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

@Tag("unit")
public class AsyncBulkBehaviorTest extends TestBase {
    @Test
    void replayingCancelledCommandsCannotReleaseAnotherReservation() throws Exception {
        final List<Runnable> commands = new ArrayList<>();
        final AsyncExecutor executor = new AsyncExecutor(commands::add);
        final AtomicInteger calls = new AtomicInteger();
        final Callable<Integer> action = calls::incrementAndGet;
        final List<ContinuableFuture<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            tasks.add(executor.execute(action));
        }
        executor.shutdown();
        for (int i = 1; i < tasks.size(); i++) {
            assertTrue(tasks.get(i).cancel(false));
            commands.get(i).run();
            commands.get(i).run();
        }
        assertFalse(executor.isTerminated());
        commands.getFirst().run();
        assertTrue(executor.isTerminated());
        assertEquals(1, tasks.getFirst().get(0, TimeUnit.SECONDS));
    }

    @Test
    void overriddenExecutorSelectionReclaimsOnlyTheAbandonedSubmission() throws Exception {
        final ThreadPoolExecutor stopped = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
                new ThreadPoolExecutor.DiscardPolicy());
        stopped.shutdown();
        final List<Runnable> pending = new ArrayList<>();
        final AsyncExecutor executor = new AsyncExecutor(pending::add) {
            private boolean first = true;

            @Override
            public Executor getExecutor() {
                if (first) {
                    first = false;
                    return stopped;
                }
                return super.getExecutor();
            }
        };
        final ContinuableFuture<Integer> abandoned = executor.execute(() -> 1);
        final ContinuableFuture<Integer> accepted = executor.execute(() -> 2);
        executor.shutdown();
        assertFalse(executor.isTerminated());
        assertTrue(abandoned.isCancelled());
        pending.getFirst().run();
        assertTrue(executor.isTerminated());
        assertEquals(2, accepted.get(0, TimeUnit.SECONDS));
    }

    @Test
    void reentrantCancellationOfAnAliasVisitsTheLeafOncePerCall() {
        final AtomicInteger cancels = new AtomicInteger();
        final AtomicInteger probes = new AtomicInteger();
        final FutureTask<Integer> task = new FutureTask<>(() -> 1) {
            @Override
            public boolean cancel(final boolean interrupt) {
                if (cancels.incrementAndGet() == 1) {
                    ContinuableFuture.wrap(this).cancelAll(interrupt);
                }
                return false;
            }

            @Override
            public boolean isCancelled() {
                if (probes.incrementAndGet() == 1) {
                    ContinuableFuture.wrap(this).isAllCancelled();
                }
                return false;
            }
        };
        final ContinuableFuture<Integer> leaf = ContinuableFuture.wrap(task);
        for (int i = 1; i <= 2; i++) {
            assertFalse(leaf.cancelAll(false));
            assertFalse(leaf.isAllCancelled());
            assertEquals(i, cancels.get());
            assertEquals(i, probes.get());
        }
    }

    @Test
    void changingExecutorsPreservesMapperReplayAndTimeoutNormalization() throws Exception {
        final AtomicInteger reads = new AtomicInteger();
        final CompletableFuture<Integer> input = new CompletableFuture<>() {
            @Override
            public Integer get(final long timeout, final TimeUnit unit) {
                assertEquals(0, timeout);
                assertSame(TimeUnit.NANOSECONDS, unit);
                return join();
            }
        };
        input.complete(5);
        final List<Runnable> commands = new ArrayList<>();
        final ContinuableFuture<Integer> pair = ContinuableFuture.wrap(input).map(i -> i + reads.incrementAndGet()).map(i -> i * 2).thenUse(Runnable::run);
        final ContinuableFuture<Integer> triple = pair.map(i -> i - 1);
        final ContinuableFuture<Integer> switched = triple.thenUse(commands::add);
        assertNotSame(triple, switched);
        assertEquals(0, reads.get());
        assertEquals(12, pair.get());
        assertEquals(13, switched.get(-1, TimeUnit.DAYS));
        final ContinuableFuture<Integer> next = switched.thenCallAsync(i -> i + 10);
        assertFalse(next.isDone());
        commands.getFirst().run();
        assertEquals(25, next.get(0, TimeUnit.SECONDS));
        assertEquals(17, triple.get());
    }

    @Test
    void aFailureInTheMiddleOfThreeLazyMapsStopsOnlyThatRead() throws Exception {
        final IllegalStateException failure = new IllegalStateException();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger last = new AtomicInteger();
        final ContinuableFuture<Integer> chain = ContinuableFuture.completed(1).map(i -> i + 1).map(i -> {
            if (reads.incrementAndGet() == 1) {
                throw failure;
            }
            return i + 1;
        }).map(i -> i + last.incrementAndGet());
        assertSame(failure, assertThrows(ExecutionException.class, chain::get).getCause());
        assertEquals(0, last.get());
        assertEquals(4, chain.get());
    }

    @Test
    void aggregatesValidateNullableImmutableListsBeforeObservingAnyInput() {
        final CompletableFuture<Integer> input = new CompletableFuture<>();
        final List<Future<Integer>> inputs = Stream.<Future<Integer>> of(input, null).toList();
        assertThrows(NullPointerException.class, () -> Futures.allOf(inputs));
        assertThrows(NullPointerException.class, () -> Futures.anyOf(inputs));
        assertThrows(NullPointerException.class, () -> Futures.iterate(inputs));
        assertThrows(NullPointerException.class, () -> Futures.combine(input, input, (Future<Integer>) null));
        assertEquals(0, input.getNumberOfDependents());
    }

    @Test
    void publicVarargsAreSnapshottedAndResultsRemainIndependent() throws Exception {
        final CompletableFuture<?>[] inputs = { CompletableFuture.completedFuture(7), CompletableFuture.completedFuture(9) };
        final ContinuableFuture<List<Object>> aggregate = Futures.allOf(inputs);
        final ContinuableFuture<Object> first = Futures.anyOf(inputs);
        inputs[0] = null;
        aggregate.get().clear();
        assertEquals(List.of(7, 9), aggregate.get(0, TimeUnit.SECONDS));
        assertEquals(7, first.get());
    }

    @Test
    void elapsedWindowsReplayTheOriginalReadAndAnyIntermediateMappings() throws Exception {
        final AtomicInteger reads = new AtomicInteger();
        final ContinuableFuture<Integer> chain = ContinuableFuture.completed(10)
                .map(v -> v + reads.incrementAndGet())
                .thenDelay(1, TimeUnit.NANOSECONDS)
                .thenDelay(1, TimeUnit.NANOSECONDS)
                .thenDelay(1, TimeUnit.NANOSECONDS);
        assertEquals(11, chain.get());
        assertEquals(12, chain.get(0, TimeUnit.SECONDS));
        final ContinuableFuture<Integer> mapped = chain.map(n -> n * 2).thenDelay(1, TimeUnit.NANOSECONDS);
        assertEquals(26, mapped.get());
        assertEquals(28, mapped.get(0, TimeUnit.SECONDS));
    }

    @Test
    void repeatedSuccessKeepsMutableResultsAndAWinnerStillForwardsCancellation() throws Exception {
        final Object value = new Object();
        final ContinuableFuture<Object> completed = ContinuableFuture.completed(value);
        final ContinuableFuture<List<Object>> aggregate = Futures.allOf(Collections.nCopies(4096, completed));
        final List<Object> values = aggregate.get();
        assertSame(value, values.getLast());
        values.clear();
        assertEquals(Collections.nCopies(4096, value), aggregate.get(0, TimeUnit.SECONDS));

        final CompletableFuture<Object> pending = new CompletableFuture<>();
        final ContinuableFuture<Object> winner = Futures.anyOf(completed, pending);
        assertSame(value, winner.get());
        assertFalse(winner.cancel(false));
        assertTrue(pending.isCancelled());
        assertSame(value, winner.get());
    }

    @Test
    void preInterruptedConsumerStopsEvenWhenAllResultsAreAvailable() {
        final List<Future<Integer>> done = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            done.add(ContinuableFuture.completed(i));
        }
        final ObjIterator<Exception> results = Futures.iterate(done, Result::getException);
        Thread.currentThread().interrupt();
        try {
            assertTrue(results.next() instanceof InterruptedException);
            assertTrue(Thread.currentThread().isInterrupted());
            assertFalse(results.hasNext());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void repeatedCustomResultsAreObservedAtEveryPosition() throws Exception {
        final AtomicInteger reads = new AtomicInteger();
        final FutureTask<Integer> task = new FutureTask<>(() -> 1) {
            @Override
            public Integer get() {
                return reads.incrementAndGet();
            }
        };
        task.run();
        final List<Integer> results = Futures.allOf(Collections.nCopies(1025, task)).get();
        assertEquals(1, results.getFirst());
        assertEquals(1025, results.getLast());
    }

    @Test
    void immediatelyDeliveredCallbacksPrecedeCompletedPlainTasksAcrossBatchSizes() {
        for (final int size : new int[] { 3, 64, 65, 130 }) {
            final List<Future<Integer>> inputs = new ArrayList<>();
            final List<Integer> callbacks = new ArrayList<>();
            final List<Integer> plain = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                if (i == 2 || i == 63 || i == 127) {
                    callbacks.add(i);
                    inputs.add(CompletableFuture.completedFuture(i));
                } else {
                    plain.add(i);
                    inputs.add(ContinuableFuture.completed(i));
                }
            }
            callbacks.addAll(plain);
            assertEquals(callbacks, Futures.iterate(List.copyOf(inputs)).toList());
        }
    }

    @Test
    void repeatedReadsOfElapsedWindowsStillObserveTheirSource() throws Exception {
        final CompletableFuture<Integer> source = CompletableFuture.completedFuture(7);
        final ContinuableFuture<Integer> delayed = ContinuableFuture.wrap(source)
                .thenDelay(1, TimeUnit.NANOSECONDS)
                .thenDelay(1, TimeUnit.NANOSECONDS)
                .thenDelay(1, TimeUnit.NANOSECONDS);
        assertEquals(7, delayed.get());
        final IllegalStateException failure = new IllegalStateException();
        source.obtrudeException(failure);
        assertSame(failure, assertThrows(ExecutionException.class, () -> delayed.get(0, TimeUnit.SECONDS)).getCause());
        source.obtrudeValue(11);
        assertEquals(11, delayed.get());
    }

    @Test
    void aRepeatedCompletedTaskReturnsFreshMutableLists() throws Exception {
        final Object value = new Object();
        final FutureTask<Object> task = new FutureTask<>(() -> value);
        task.run();
        final Future<List<Object>> all = Futures.allOf(Collections.nCopies(1025, ContinuableFuture.wrap(task)));
        all.get().clear();
        final List<Object> fresh = all.get(0, TimeUnit.DAYS);
        assertEquals(1025, fresh.size());
        assertSame(value, fresh.getLast());
        assertThrows(NullPointerException.class, () -> all.get(0, null));
    }

    @Test
    void aStoredNullWinnerPreservesCancellationOfTheOriginalInputs() throws Exception {
        final CompletableFuture<Integer> pending = new CompletableFuture<>();
        final CompletableFuture<Integer> replacement = new CompletableFuture<>();
        final Future<?>[] inputs = { ContinuableFuture.completed(null), pending };
        final Future<?> any = Futures.anyOf(inputs);
        inputs[1] = replacement;
        assertNull(any.get());
        assertEquals(0, pending.getNumberOfDependents());
        assertFalse(any.cancel(false));
        assertTrue(pending.isCancelled());
        assertFalse(replacement.isDone());
        assertNull(any.get(0, TimeUnit.SECONDS));
    }

    @Test
    void iterationSnapshotsVarargsBeforeRegisteringCallbacks() {
        final CompletableFuture<?>[] inputs = new CompletableFuture<?>[2];
        final CompletableFuture<Integer> first = new CompletableFuture<>() {
            @Override
            public CompletableFuture<Integer> whenComplete(final BiConsumer<? super Integer, ? super Throwable> action) {
                inputs[1] = CompletableFuture.completedFuture(99);
                return super.whenComplete(action);
            }
        };
        first.complete(1);
        inputs[0] = first;
        inputs[1] = CompletableFuture.completedFuture(2);
        assertEquals(List.of(1, 2), Futures.iterate(inputs).toList());
    }

    @Test
    void timedRepeatedViewsRemainStableAsSparsePagesAreFilled() throws Exception {
        final Future<Integer> task = CompletableFuture.completedFuture(7);
        for (final int size : new int[] { 33, 97, Integer.MAX_VALUE }) {
            final List<Future<Integer>> inputs = Collections.nCopies(size, task);
            final Future<List<Future<? extends Integer>>> composed = Futures.compose(inputs, list -> list);
            final List<Future<? extends Integer>> views = composed.get(0, TimeUnit.NANOSECONDS);
            final Future<? extends Integer> near = views.get(13);
            final Future<? extends Integer> far = views.getLast();
            assertNotSame(near, far);
            assertNotSame(task, near);
            assertNotSame(views.get(12), near);
            assertNotSame(views.get(size - 2), far);
            assertSame(near, views.get(13));
            assertSame(far, views.getLast());
            assertEquals(7, far.get());
            assertNotSame(near, composed.get(0, TimeUnit.NANOSECONDS).get(13));
            assertThrows(IndexOutOfBoundsException.class, () -> views.get(size));
        }
    }

    @Test
    void customCompletionSourcesRegisterEveryOccurrenceInOrder() {
        final List<BiConsumer<? super Integer, ? super Throwable>> callbacks = new ArrayList<>();
        final CompletableFuture<Integer> custom = new CompletableFuture<>() {
            @Override
            public CompletableFuture<Integer> whenComplete(final BiConsumer<? super Integer, ? super Throwable> action) {
                callbacks.add(action);
                return new CompletableFuture<>();
            }
        };
        final ObjIterator<Integer> values = Futures.iterate(List.of(custom, CompletableFuture.completedFuture(1), custom), 5, TimeUnit.SECONDS);
        assertEquals(2, callbacks.size());
        callbacks.getLast().accept(2, null);
        callbacks.getFirst().accept(3, null);
        assertEquals(List.of(1, 2, 3), values.toList());
    }

    @Test
    void completedBatchesKeepTheirOrderAcrossRepeatedHasNextCalls() {
        for (final int size : new int[] { 1, 64, 65, 4096, 4097 }) {
            final List<Future<Integer>> values = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                values.add(ContinuableFuture.completed(i));
            }
            final ObjIterator<Integer> iterator = Futures.iterate(values);
            for (int i = 0; i < size; i++) {
                assertTrue(iterator.hasNext());
                assertTrue(iterator.hasNext());
                assertEquals(i, iterator.next());
            }
            assertFalse(iterator.hasNext());
        }
    }
}
