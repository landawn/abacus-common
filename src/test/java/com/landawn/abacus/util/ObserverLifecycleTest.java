package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.UndeclaredThrowableException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Delayed;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ObserverLifecycleTest extends TestBase {
    @Test
    void completedSourcesDetachInputsAndCallbacksEvenWhenTheHandleIsRetained() throws Exception {
        final Iterator<Integer> input = List.of(1, 2, 3).iterator();
        final Observer<Integer> source = Observer.of(input);
        final Observer<String> stage = source.limit(1).map(Object::toString);
        final Signals<String> signals = new Signals<>();
        signals.subscribe(stage);
        signals.normal(stage, List.of("1"));
        assertDetached(source, input);
        assertThrows(IllegalStateException.class, () -> signals.subscribe(stage));

        final PollQueue<Integer> queue = new PollQueue<>();
        queue.add(7);
        final Observer<Integer> failed = Observer.of(queue).filter(value -> {
            throw new IllegalArgumentException("stop");
        });
        final Signals<Integer> failedSignals = new Signals<>();
        failedSignals.subscribe(failed);
        await(failedSignals.done);
        settled(failed);
        assertEquals(1, failedSignals.errors.size());
        assertDetached(failed, queue);
        queue.add(42);
        assertEquals(42, queue.remove());
    }

    private static void assertDetached(Observer<?> source, Object input) throws Exception {
        // Inspect completed ownership deterministically, without relying on GC scheduling.
        for (Class<?> type = source.getClass(); type != null; type = type.getSuperclass()) {
            for (final Field field : type.getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                    field.setAccessible(true);
                    assertNotSame(input, field.get(source), field::toString);
                }
            }
        }
        assertNull(source.dispatcher.downDispatcher, "the callback chain must be detached");
        assertNull(observerField(source, "lastOperator"));
        assertNull(observerField(source, "terminalFailure"));
    }

    @Test
    void failingTaskCancellationStillReleasesAllTasksAndPreservesTheFirstFailure() throws Exception {
        final PollQueue<Integer> queue = new PollQueue<>();
        final Observer<Integer> observer = Observer.of(queue);
        final Signals<Integer> signals = new Signals<>();
        signals.subscribe(observer);
        await(queue.waiting);

        final RuntimeException first = new UndeclaredThrowableException(new IOException("first"));
        final RuntimeException second = new IllegalStateException("second");

        class Task extends FutureTask<Void> implements ScheduledFuture<Void> {
            final RuntimeException failure;

            Task(RuntimeException failure) {
                super(() -> null);
                this.failure = failure;
            }

            @Override
            public boolean cancel(boolean interrupt) {
                final boolean cancelled = super.cancel(interrupt);
                if (failure != null) {
                    throw failure;
                }
                return cancelled;
            }

            @Override
            public int compareTo(Delayed other) {
                return 0;
            }

            @Override
            public long getDelay(TimeUnit unit) {
                return 0;
            }
        }

        final List<Task> tasks = List.of(new Task(first), new Task(second), new Task(null));
        synchronized (observerField(observer, "eventGate")) {
            tasks.forEach(task -> observer.scheduledFutures.put(task, 1L));
        }

        final InvocationTargetException failure = assertThrows(InvocationTargetException.class, () -> finish(observer));
        await(queue.exited);
        assertTrue(tasks.stream().allMatch(Future::isCancelled));
        assertTrue(observer.scheduledFutures.isEmpty());
        assertSame(first, failure.getCause());
        assertArrayEquals(new Throwable[] { second }, first.getSuppressed());
        assertDetached(observer, queue);
        assertEquals(1, signals.completions.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    void failingCleanupDoesNotReplayEarlierActionsAndLaterFailuresAreSuppressed() throws Exception {
        final PollQueue<Integer> queue = new PollQueue<>();
        final Observer<Integer> observer = Observer.of(queue);
        final Signals<Integer> signals = new Signals<>();
        signals.subscribe(observer);
        await(queue.waiting);

        final List<Integer> calls = new ArrayList<>();
        final RuntimeException first = new IllegalStateException("first");
        final Error second = new AssertionError("second");
        synchronized (observerField(observer, "eventGate")) {
            final List<Runnable> actions = (List<Runnable>) observerField(observer, "terminationActions");
            actions.add(() -> calls.add(1));
            actions.add(() -> {
                calls.add(2);
                throw first;
            });
            actions.add(() -> {
                calls.add(3);
                throw second;
            });
            actions.add(() -> calls.add(4));
        }

        final InvocationTargetException failure = assertThrows(InvocationTargetException.class, () -> finish(observer));
        assertSame(first, failure.getCause());
        assertArrayEquals(new Throwable[] { second }, first.getSuppressed());
        await(queue.exited);
        finish(observer);
        assertEquals(List.of(1, 2, 3, 4), calls);
        assertEquals(1, signals.completions.get());
        assertDetached(observer, queue);
    }

    @Test
    void countCompletedWindowsStopMappingAtDownstreamLimit() throws Exception {
        PollQueue<Integer> queue = new PollQueue<>();
        AtomicInteger mappedWindows = new AtomicInteger();
        Observer<List<Integer>> observer = Observer.of(queue).buffer(2, 1, TimeUnit.DAYS, 1).map(window -> {
            if (mappedWindows.incrementAndGet() > 1) {
                throw new IllegalStateException("Mapped a full window after the downstream limit was reached");
            }
            return window;
        }).limit(1);
        Signals<List<Integer>> signals = new Signals<>();
        signals.subscribe(observer);

        try {
            await(queue.waiting);
            fire(observer, "startWindow");
            queue.add(10);
            signals.normal(observer, List.of(List.of(10)));
            await(queue.exited);
            assertEquals(1, mappedWindows.get());
        } finally {
            finish(observer);
        }
    }

    @Test
    void countTimedAndFinalBuffersAreIndependentlyMutable() throws Exception {
        final PollQueue<Integer> queue = new PollQueue<>();
        final CountDownLatch firstBatch = new CountDownLatch(1);
        final CountDownLatch thirdItem = new CountDownLatch(1);
        final Observer<List<Integer>> observer = Observer.of(queue).map(value -> {
            if (value == 3) {
                thirdItem.countDown();
            }
            return value;
        }).buffer(1, TimeUnit.DAYS, 2).map(batch -> {
            batch.add(99);
            firstBatch.countDown();
            return batch;
        });
        final Signals<List<Integer>> signals = new Signals<>();
        signals.subscribe(observer);

        try {
            await(queue.waiting);
            queue.add(1);
            queue.add(2);
            await(firstBatch);
            fire(observer, "emitPeriodically");
            queue.add(3);
            await(thirdItem);
            fire(observer, "emitPeriodically");
            queue.add(4);
            Observer.complete(queue);
            signals.normal(observer, List.of(List.of(1, 2, 99), List.of(99), List.of(3, 99), List.of(4, 99)));
        } finally {
            finish(observer);
        }
    }

    @Test
    void completedOverlappingWindowsCanBeMutatedWithoutChangingOtherWindows() throws Exception {
        PollQueue<Integer> queue = new PollQueue<>();
        CountDownLatch fullWindows = new CountDownLatch(2);
        Observer<List<Integer>> observer = Observer.of(queue).buffer(2, 1, TimeUnit.DAYS, 2).map(window -> {
            window.add(99);
            fullWindows.countDown();
            return window;
        });
        Signals<List<Integer>> signals = new Signals<>();
        signals.subscribe(observer);

        try {
            await(queue.waiting);
            fire(observer, "startWindow");
            queue.add(10);
            queue.add(20);
            await(fullWindows);
            fire(observer, "startWindow");
            queue.add(30);
            Observer.complete(queue);
            signals.normal(observer, List.of(List.of(10, 20, 99), List.of(10, 20, 99), List.of(30, 99)));
        } finally {
            finish(observer);
        }
    }

    @Test
    void expiredWindowCanBeMutatedWhileAnotherWindowRemainsActive() throws Exception {
        PollQueue<Integer> queue = new PollQueue<>();
        CountDownLatch firstItem = new CountDownLatch(1);
        Observer<List<Integer>> observer = Observer.of(queue).map(value -> {
            firstItem.countDown();
            return value;
        }).buffer(2, 1, TimeUnit.DAYS, 10).map(window -> {
            window.add(99);
            return window;
        });
        Signals<List<Integer>> signals = new Signals<>();
        signals.subscribe(observer);

        try {
            await(queue.waiting);
            fire(observer, "startWindow");
            queue.add(10);
            await(firstItem);
            final Object buffer = operator(observer, "emitWindow");
            final Object expired;
            final List<?> windowTasks;
            synchronized (observerField(observer, "eventGate")) {
                expired = ((List<?>) field(buffer, "windows")).get(0);
                windowTasks = new ArrayList<>(((Map<?, ?>) field(buffer, "windowFutures")).values());
            }
            fire(observer, "emitWindow", expired);
            assertEquals(List.of(List.of(10, 99)), signals.values);
            // A callback already queued when its future was cancelled must not emit the same window twice.
            fire(observer, "emitWindow", expired);
            queue.add(20);
            Observer.complete(queue);
            signals.normal(observer, List.of(List.of(10, 99), List.of(10, 20, 99)));
            assertTrue(windowTasks.stream().allMatch(task -> ((Future<?>) task).isCancelled()));
        } finally {
            finish(observer);
        }
    }

    @Test
    void timedLimitWakesEmptyQueueAndPreservesLaterItems() throws Exception {
        PollQueue<Integer> queue = new PollQueue<>();
        Observer<List<Integer>> observer = Observer.of(queue).buffer(1, TimeUnit.DAYS).limit(1);
        Signals<List<Integer>> signals = new Signals<>();
        signals.subscribe(observer);
        await(queue.waiting);
        List<ScheduledFuture<?>> tasks = new ArrayList<>(owner(observer).scheduledFutures.keySet());
        final Object scheduled = operator(observer, "emitPeriodically");
        fire(observer, "emitPeriodically");
        signals.normal(observer, List.of(List.of()));
        await(queue.exited);
        assertTrue(tasks.stream().allMatch(Future::isCancelled));
        queue.add(99);
        assertEquals(99, queue.peek());
        assertEquals(1, queue.polls.get());
        // A callback already submitted to the scheduler may still hold its operator after detachment.
        fireCaptured(observer, scheduled, "emitPeriodically");
        assertEquals(1, signals.completions.get());
        assertEquals(1, signals.values.size());
    }

    @Test
    void debounceFlushesTheDispatchersInitialValueExactlyOnce() throws Exception {
        // A custom dispatcher can read its protected holder and use that object as ordinary data.
        final Object value = new Observer.Dispatcher<>().holder.value();
        final Observer<Object> observer = Observer.of(List.of("older", value)).debounce(1, TimeUnit.DAYS);
        final Signals<Object> signals = new Signals<>();
        signals.subscribe(observer);
        signals.normal(observer, List.of(value));
        assertSame(value, signals.values.get(0));
    }

    @Test
    void timedEmissionsIncludeTheDispatchersInitialValueAndNull() throws Exception {
        for (final boolean debounce : List.of(false, true)) {
            for (final Object value : java.util.Arrays.asList(new Observer.Dispatcher<>().holder.value(), null)) {
                final PollQueue<Integer> queue = new PollQueue<>();
                queue.add(1);
                queue.add(2);
                final Observer<Object> mapped = Observer.of(queue).map(i -> i == 1 ? "older" : value);
                final Observer<Object> observer = debounce ? mapped.debounce(1, TimeUnit.DAYS) : mapped.throttleLast(1, TimeUnit.DAYS);
                final Signals<Object> signals = new Signals<>();
                signals.subscribe(observer);

                try {
                    await(queue.waiting);
                    fire(observer, "emitPending");
                    Observer.complete(queue);
                    signals.normal(observer, java.util.Collections.singletonList(value));
                    assertSame(value, signals.values.get(0));
                } finally {
                    finish(observer);
                }
            }
        }
    }

    @Test
    void observeDoesNotWaitForAnImmediateTimerCallbackToReturn() throws Exception {
        for (final Observer<Long> source : List.of(Observer.timer(0), Observer.interval(0, 1, TimeUnit.DAYS))) {
            final Observer<Long> observer = source.limit(1);
            final Signals<Long> signals = new Signals<>();
            final FutureTask<Void> subscribe = new FutureTask<>(() -> signals.subscribe(observer), null);

            // Hold the callback gate as a zero-delay onNext waiting for observe() to return would.
            // Starting the source must be able to publish its future without reacquiring this gate.
            synchronized (observerField(observer, "eventGate")) {
                Thread.ofPlatform().daemon().start(subscribe);
                subscribe.get(5, TimeUnit.SECONDS);
            }

            signals.normal(observer, List.of(0L));
            assertTrue(((Future<?>) observerField(observer, "sourceFuture")).isCancelled());
        }
    }

    @Test
    void cancellationDuringReschedulingDoesNotLeaveALongDelayQueued() {
        final Observer.ObserverScheduler pool = new Observer.ObserverScheduler("observer-test-");

        try {
            final ScheduledFuture<?> live = pool.scheduleAtFixedRate(() -> {
            }, 1, 1, TimeUnit.DAYS);
            final ScheduledFuture<?> cancelled = pool.scheduleAtFixedRate(() -> {
            }, 1, 1, TimeUnit.DAYS);
            assertTrue(cancelled.cancel(false));
            assertFalse(pool.getQueue().contains(cancelled));

            // Reproduce the executor's requeue after cancellation without racing a real timer.
            pool.getQueue().add((Runnable) cancelled);
            pool.afterExecute((Runnable) cancelled, null);
            pool.afterExecute((Runnable) live, null);

            assertFalse(pool.getQueue().contains(cancelled));
            assertTrue(pool.getQueue().contains(live));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void timedFailuresCancelPendingOperatorsAndDeliverOneError() throws Exception {
        for (String kind : List.of("buffer", "debounce", "throttle")) {
            PollQueue<String> queue = new PollQueue<>();
            queue.add("日本語🙂");
            Observer<?> observer = switch (kind) {
                case "buffer" -> Observer.of(queue).debounce(1, TimeUnit.DAYS).buffer(1, TimeUnit.DAYS);
                case "debounce" -> Observer.of(queue).debounce(1, TimeUnit.DAYS);
                default -> Observer.of(queue).throttleLast(1, TimeUnit.DAYS);
            };
            RuntimeException failure = new IllegalStateException(kind);
            List<Exception> errors = new CopyOnWriteArrayList<>();
            AtomicInteger completed = new AtomicInteger();
            CountDownLatch done = new CountDownLatch(1);
            observer.observe(value -> {
                throw failure;
            }, error -> {
                errors.add(error);
                done.countDown();
            }, completed::incrementAndGet);
            await(queue.waiting);
            Object pendingOperator = operator(observer, "emitPending");
            ScheduledFuture<?> pending = (ScheduledFuture<?>) field(pendingOperator, "future");
            fire(observer, kind.equals("buffer") ? "emitPeriodically" : "emitPending");
            await(done);
            settled(observer);
            await(queue.exited);
            assertEquals(List.of(failure), errors);
            assertEquals(0, completed.get());
            if (kind.equals("buffer")) {
                assertTrue(pending.isCancelled());
                assertNotEquals("日本語🙂", ((Observer.Dispatcher<?>) pendingOperator).holder.value());
            }
            finish(observer);
            assertEquals(0, completed.get());
        }
    }

    @Test
    void timersCancelImmediatelyAndZeroLimitStartsNoSourceWork() throws Exception {
        for (boolean interval : List.of(false, true)) {
            Observer<List<Long>> observer = (interval ? Observer.interval(1, 1, TimeUnit.DAYS) : Observer.timer(1, TimeUnit.DAYS)).buffer(1, TimeUnit.DAYS)
                    .limit(1);
            Signals<List<Long>> signals = new Signals<>();
            signals.subscribe(observer);
            ScheduledFuture<?> source = (ScheduledFuture<?>) observerField(observer, "sourceFuture");
            fire(observer, "emitPeriodically");
            signals.normal(observer, List.of(List.of()));
            assertTrue(source.isCancelled());
        }
        PollQueue<Integer> queue = new PollQueue<>();
        Observer<List<Integer>> zero = Observer.of(queue).buffer(1, TimeUnit.DAYS).limit(0);
        Signals<List<Integer>> signals = new Signals<>();
        signals.subscribe(zero);
        signals.normal(zero, List.of());
        assertEquals(0, queue.polls.get());
    }

    @Test
    void normalCompletionFlushesDownstreamAndHonorsOperatorPolicies() throws Exception {
        Signals<List<String>> limited = new Signals<>();
        Observer<List<String>> observer = Observer.of(List.of("é🙂", "remaining")).limit(1).buffer(1, TimeUnit.DAYS);
        limited.subscribe(observer);
        limited.normal(observer, List.of(List.of("é🙂")));
        Signals<String> debounce = new Signals<>();
        Observer<String> debounced = Observer.of(List.of("é🙂")).debounce(1, TimeUnit.DAYS);
        debounce.subscribe(debounced);
        debounce.normal(debounced, List.of("é🙂"));
        Signals<String> throttle = new Signals<>();
        Observer<String> throttled = Observer.of(List.of("é🙂")).throttleLast(1, TimeUnit.DAYS);
        throttle.subscribe(throttled);
        throttle.normal(throttled, List.of());
        Signals<List<Integer>> window = new Signals<>();
        Observer<List<Integer>> windows = Observer.of(List.of(1)).buffer(2, 1, TimeUnit.DAYS);
        window.subscribe(windows);
        window.normal(windows, List.of(List.of(1)));
    }

    @Test
    void externalInterruptRemainsAnErrorAndBlockedIteratorStopsCooperatively() throws Exception {
        PollQueue<Integer> queue = new PollQueue<>();
        Observer<Integer> observer = Observer.of(queue);
        Signals<Integer> signals = new Signals<>();
        signals.subscribe(observer);
        await(queue.waiting);
        queue.worker.interrupt();
        await(signals.done);
        settled(observer);
        assertInstanceOf(InterruptedException.class, signals.errors.get(0));
        assertEquals(0, signals.completions.get());

        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), returned = new CountDownLatch(1);
        AtomicInteger next = new AtomicInteger();
        Iterator<Integer> iterator = new Iterator<>() {
            @Override
            public boolean hasNext() {
                entered.countDown();
                await(release);
                returned.countDown();
                return true;
            }

            @Override
            public Integer next() {
                next.incrementAndGet();
                return 1;
            }
        };
        Observer<List<Integer>> blocked = Observer.of(iterator).buffer(1, TimeUnit.DAYS).limit(1);
        Signals<List<Integer>> stopped = new Signals<>();
        stopped.subscribe(blocked);
        await(entered);
        try {
            fire(blocked, "emitPeriodically");
            stopped.normal(blocked, List.of(List.of()));
        } finally {
            release.countDown();
        }
        await(returned);
        finish(blocked);
        assertEquals(0, next.get());
    }

    @Test
    void scheduledErrorWinsAgainstCompetingCompletionWithoutInterruptingCallback() throws Exception {
        PollQueue<Integer> queue = new PollQueue<>();
        Observer<List<Integer>> observer = Observer.of(queue).buffer(1, TimeUnit.DAYS);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), done = new CountDownLatch(1);
        AtomicInteger errors = new AtomicInteger(), completed = new AtomicInteger();
        List<Throwable> threadErrors = new CopyOnWriteArrayList<>();
        observer.observe(value -> {
            entered.countDown();
            await(release);
            assertFalse(Thread.currentThread().isInterrupted());
            throw new IllegalArgumentException("scheduled failure");
        }, error -> {
            errors.incrementAndGet();
            done.countDown();
        }, () -> {
            completed.incrementAndGet();
            done.countDown();
        });
        await(queue.waiting);
        Thread callback = new Thread(() -> {
            try {
                fire(observer, "emitPeriodically");
            } catch (Throwable error) {
                threadErrors.add(error);
            }
        });
        Thread completion = new Thread(() -> {
            try {
                finish(observer);
            } catch (Throwable error) {
                threadErrors.add(error);
            }
        });
        callback.start();
        await(entered);
        completion.start();
        release.countDown();
        await(done);
        callback.join(5000);
        completion.join(5000);
        assertFalse(callback.isAlive());
        assertFalse(completion.isAlive());
        assertTrue(threadErrors.isEmpty(), threadErrors.toString());
        settled(observer);
        await(queue.exited);
        assertEquals(1, errors.get());
        assertEquals(0, completed.get());
    }

    @Test
    void failingCompletionCallbackStillCleansUpWithoutSecondTerminal() throws Exception {
        PollQueue<Integer> queue = new PollQueue<>();
        Observer<Integer> observer = Observer.of(queue).debounce(1, TimeUnit.DAYS);
        RuntimeException failure = new IllegalStateException("completion");
        AtomicInteger errors = new AtomicInteger(), completed = new AtomicInteger();
        observer.observe(value -> {
        }, error -> errors.incrementAndGet(), () -> {
            completed.incrementAndGet();
            throw failure;
        });
        await(queue.waiting);
        InvocationTargetException actual = assertThrows(InvocationTargetException.class, () -> finish(observer));
        assertSame(failure, actual.getCause());
        settled(observer);
        await(queue.exited);
        finish(observer);
        assertEquals(1, completed.get());
        assertEquals(0, errors.get());
    }

    @Test
    void realScheduledWindowAndStartupRacesHaveOneTerminal() throws Exception {
        for (int i = 0; i < 30; i++) {
            Observer<Long> observer = Observer.interval(0, 1, TimeUnit.DAYS).limit(1);
            Signals<Long> signals = new Signals<>();
            signals.subscribe(observer);
            signals.normal(observer, List.of(0L));
            assertTrue(((Future<?>) observerField(observer, "sourceFuture")).isCancelled());
        }
        PollQueue<Integer> queue = new PollQueue<>();
        Observer<List<Integer>> timed = Observer.of(queue).buffer(20, 10, TimeUnit.MILLISECONDS).limit(1);
        Signals<List<Integer>> signals = new Signals<>();
        signals.subscribe(timed);
        signals.normal(timed, List.of(List.of()));
    }

    @Test
    void fatalSourceCallbacksAndIteratorReadsStopWithoutTerminalSignals() throws Exception {
        for (String mode : List.of("map", "action", "hasNext", "next")) {
            AssertionError fatal = new AssertionError(mode);
            CountDownLatch escaped = new CountDownLatch(1);
            List<Throwable> uncaught = new CopyOnWriteArrayList<>();
            Runnable fail = () -> {
                Thread.currentThread().setUncaughtExceptionHandler((thread, error) -> {
                    uncaught.add(error);
                    escaped.countDown();
                });
                throw fatal;
            };
            Iterator<Integer> source = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    if (mode.equals("hasNext")) {
                        fail.run();
                    }
                    return true;
                }

                @Override
                public Integer next() {
                    if (mode.equals("next")) {
                        fail.run();
                    }
                    return 1;
                }
            };
            Observer<Integer> observer = Observer.of(source);
            if (mode.equals("map")) {
                observer = observer.map(value -> {
                    fail.run();
                    return value;
                });
            }
            Observer<List<Integer>> buffered = observer.buffer(1, TimeUnit.DAYS, 1);
            AtomicInteger terminals = new AtomicInteger();
            buffered.observe(value -> {
                if (mode.equals("action")) {
                    fail.run();
                }
            }, error -> terminals.incrementAndGet(), terminals::incrementAndGet);
            await(escaped);
            assertEquals(List.of(fatal), uncaught);
            settled(buffered);
            assertTrue(((List<?>) observerField(buffered, "terminationActions")).isEmpty());
            finish(buffered);
            assertEquals(0, terminals.get());
        }
    }

    @Test
    void fatalTimedCallbacksWakeQueueAndDiscardPendingState() throws Exception {
        for (String kind : List.of("buffer", "debounce", "throttle")) {
            PollQueue<String> queue = new PollQueue<>();
            queue.add("\u65e5\u672c\u8a9e\ud83d\ude42");
            Observer<?> observer = switch (kind) {
                case "buffer" -> Observer.of(queue).debounce(1, TimeUnit.DAYS).buffer(1, TimeUnit.DAYS);
                case "debounce" -> Observer.of(queue).debounce(1, TimeUnit.DAYS);
                default -> Observer.of(queue).throttleLast(1, TimeUnit.DAYS);
            };
            AssertionError fatal = new AssertionError(kind);
            AtomicInteger terminals = new AtomicInteger();
            observer.observe(value -> {
                throw fatal;
            }, error -> terminals.incrementAndGet(), terminals::incrementAndGet);
            await(queue.waiting);
            Object pending = operator(observer, "emitPending");
            Future<?> future = (Future<?>) field(pending, "future");
            InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                    () -> fire(observer, kind.equals("buffer") ? "emitPeriodically" : "emitPending"));
            assertSame(fatal, thrown.getCause());
            settled(observer);
            await(queue.exited);
            assertTrue(future.isCancelled());
            assertTrue(((List<?>) observerField(observer, "terminationActions")).isEmpty());
            finish(observer);
            assertEquals(0, terminals.get());
        }
    }

    @Test
    void fatalTerminalCallbacksCleanUpWithoutAnotherSignal() throws Exception {
        for (boolean errorSignal : List.of(false, true)) {
            PollQueue<Integer> queue = new PollQueue<>();
            Observer<List<Integer>> observer = Observer.of(queue).buffer(1, TimeUnit.DAYS);
            AssertionError fatal = new AssertionError("terminal");
            AtomicInteger terminals = new AtomicInteger();
            Runnable callback = () -> {
                terminals.incrementAndGet();
                throw fatal;
            };
            observer.observe(value -> {
            }, error -> callback.run(), callback);
            await(queue.waiting);
            Method finish = Observer.class.getDeclaredMethod("finishSubscription", Exception.class);
            finish.setAccessible(true);
            InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                    () -> finish.invoke(owner(observer), new Object[] { errorSignal ? new IllegalArgumentException("source") : null }));
            assertSame(fatal, thrown.getCause());
            settled(observer);
            await(queue.exited);
            finish(observer);
            assertEquals(1, terminals.get());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void failedStartupAndSubmissionReleaseAllStateAndPreserveOriginalFailure() throws Exception {
        for (boolean fatalFailure : List.of(false, true)) {
            Throwable failure = fatalFailure ? new AssertionError("startup") : new IllegalStateException("startup");
            Runnable fail = () -> {
                if (failure instanceof Error error) {
                    throw error;
                }
                throw (RuntimeException) failure;
            };
            Observer<List<Integer>> starting = Observer.of(new LinkedBlockingQueue<Integer>()).buffer(1, TimeUnit.DAYS);
            // Inject failure after the buffer's deferred initializer on the lifecycle owner.
            ((List<Runnable>) observerField(starting, "subscriptionActions")).add(fail);
            AtomicInteger terminals = new AtomicInteger();
            assertSame(failure, assertThrows(Throwable.class, () -> starting.observe(value -> {
            }, error -> terminals.incrementAndGet(), terminals::incrementAndGet)));
            settled(starting);

            PollQueue<Integer> queue = new PollQueue<>();
            Observer<List<Integer>> active = Observer.of(queue).buffer(1, TimeUnit.DAYS);
            active.observe(value -> {
            }, error -> terminals.incrementAndGet(), terminals::incrementAndGet);
            await(queue.waiting);
            AssertionError secondary = new AssertionError("cleanup");
            AtomicInteger lastCleanup = new AtomicInteger();
            synchronized (observerField(active, "eventGate")) {
                List<Runnable> cleanups = (List<Runnable>) observerField(active, "terminationActions");
                cleanups.add(0, () -> {
                    throw secondary;
                });
                cleanups.add(lastCleanup::incrementAndGet);
            }
            Method submit = Observer.class.getDeclaredMethod("startSource", Runnable.class);
            submit.setAccessible(true);
            InvocationTargetException thrown = assertThrows(InvocationTargetException.class, () -> submit.invoke(owner(active), fail));
            assertSame(failure, thrown.getCause());
            assertArrayEquals(new Throwable[] { secondary }, failure.getSuppressed());
            assertEquals(1, lastCleanup.get());
            settled(active);
            await(queue.exited);
            assertTrue(((List<?>) observerField(active, "terminationActions")).isEmpty());
            assertEquals(0, terminals.get());
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for a lifecycle transition");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static Object observerField(Observer<?> observer, String name) throws Exception {
        Field field = Observer.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner(observer));
    }

    // Typed handles share a pipeline but intentionally do not own its lifecycle fields.
    private static Observer<?> owner(Observer<?> observer) throws Exception {
        Field field = Observer.class.getDeclaredField("pipelineOwner");
        field.setAccessible(true);
        return (Observer<?>) field.get(observer);
    }

    private static void settled(Observer<?> observer) throws Exception {
        synchronized (observerField(observer, "eventGate")) {
            assertFalse(owner(observer).hasMore);
            assertTrue(owner(observer).scheduledFutures.isEmpty());
        }
    }

    private static Object operator(Observer<?> observer, String methodName) throws Exception {
        Object node = observer.dispatcher;
        Field downstream = Observer.Dispatcher.class.getDeclaredField("downDispatcher");
        downstream.setAccessible(true);
        while (node != null) {
            for (Method method : node.getClass().getDeclaredMethods()) {
                if (method.getName().equals(methodName)) {
                    return node;
                }
            }
            node = downstream.get(node);
        }
        throw new AssertionError("Missing operator " + methodName);
    }

    // Fire the scheduled body through the production event gate; no sleeps or scheduler replacement.
    private static void fire(Observer<?> observer, String methodName, Object... arguments) throws Exception {
        fireCaptured(observer, operator(observer, methodName), methodName, arguments);
    }

    private static void fireCaptured(Observer<?> observer, Object node, String methodName, Object... arguments) throws Exception {
        Method callback = java.util.Arrays.stream(node.getClass().getDeclaredMethods()).filter(m -> m.getName().equals(methodName)).findFirst().orElseThrow();
        callback.setAccessible(true);
        Method event = Observer.class.getDeclaredMethod("runEvent", Runnable.class);
        event.setAccessible(true);
        if (methodName.equals("emitPending")) {
            // This test runs a one-shot callback early; remove the real scheduled invocation it replaces.
            ((Future<?>) field(node, "future")).cancel(false);
        }
        event.invoke(owner(observer), (Runnable) () -> {
            try {
                if (callback.getParameterCount() == 0) {
                    callback.invoke(node);
                } else {
                    final Object argument = arguments.length == 0 ? field(node, "generation") : arguments[0];
                    if (methodName.equals("emitWindow")) {
                        final Future<?> future = (Future<?>) ((Map<?, ?>) field(node, "windowFutures")).get(argument);
                        if (future != null) {
                            future.cancel(false);
                        }
                    }
                    callback.invoke(node, argument);
                }
            } catch (InvocationTargetException error) {
                if (error.getCause() instanceof Error fatal) {
                    throw fatal;
                }
                if (error.getCause() instanceof RuntimeException failure) {
                    throw failure;
                }
                throw new AssertionError(error.getCause());
            } catch (Exception error) {
                throw new AssertionError(error);
            }
        });
    }

    @Test
    void jvmExitIsNotStalledByASubscriptionParkedOnAnEmptyQueue() throws Exception {
        // Measured in a child JVM because JVM exit time is the only place this shows: the observer pools used
        // to be stopped by a hook that calls shutdown() and then awaits termination for 120 seconds, and
        // shutdown() never interrupts a running emission, so a subscription parked in poll(Long.MAX_VALUE)
        // held the JVM open for the hook's full two minutes after main returned.
        final String javaCommand = ProcessHandle.current()
                .info()
                .command()
                .orElse(System.getProperty("java.home") + File.separator + "bin" + File.separator + "java");
        final ProcessBuilder builder = new ProcessBuilder(javaCommand, "-Xmx256m", "-cp", System.getProperty("java.class.path"), JvmExitProbe.class.getName());
        builder.redirectErrorStream(true);

        final StringBuilder out = new StringBuilder();
        final long started = System.currentTimeMillis();
        final Process child = builder.start();
        // The child's output must be drained while it runs: reading it to EOF would itself wait for the exit
        // this test is timing.
        final Thread drain = new Thread(() -> {
            try (java.io.BufferedReader lines = new java.io.BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                    synchronized (out) {
                        out.append(line).append('\n');
                    }
                }
            } catch (IOException ignored) {
                // The child is gone; whatever was read before that is enough to judge the run.
            }
        });
        drain.setDaemon(true);
        drain.start();

        final boolean exited;

        try {
            exited = child.waitFor(40, TimeUnit.SECONDS);
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly();
                child.waitFor(20, TimeUnit.SECONDS);
            }
        }

        final long elapsed = System.currentTimeMillis() - started;
        drain.join(2_000);

        final String output;

        synchronized (out) {
            output = out.toString();
        }

        // There is nothing to measure if this JVM's class path cannot launch the probe at all.
        assumeTrue(output.contains(JvmExitProbe.PARKED), () -> "the probe JVM did not start: " + output);
        assertTrue(exited, () -> "JVM exit was stalled by the observer shutdown hooks: still running " + elapsed + " ms after launch; output=" + output);
        assertFalse(output.contains("Exception in thread"),
                () -> "the shutdown interrupt escaped as a source failure instead of stopping the subscription: " + output);
    }

    public static final class JvmExitProbe {
        static final String PARKED = "OBSERVER-PARKED-AND-MAIN-RETURNED";

        public static void main(final String[] args) throws Exception {
            final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>();
            final CountDownLatch received = new CountDownLatch(1);
            // No onError on purpose: an interrupt reported as a source failure reaches ON_ERROR_MISSING, which
            // rethrows it out of a pool thread and prints an uncaught stack trace as the JVM exits.
            Observer.of(queue).observe(item -> received.countDown());
            queue.offer(1);
            received.await(10, TimeUnit.SECONDS);
            // The emission loop is now parked in poll(Long.MAX_VALUE) and nothing will ever complete it.
            System.out.println(PARKED);
            System.out.flush();
        }
    }

    private static void finish(Observer<?> observer) throws Exception {
        Method method = Observer.class.getDeclaredMethod("finishSubscription", Exception.class);
        method.setAccessible(true);
        method.invoke(owner(observer), new Object[] { null });
    }

    private static final class PollQueue<E> extends LinkedBlockingQueue<E> {
        final CountDownLatch waiting = new CountDownLatch(1), exited = new CountDownLatch(1);
        final AtomicInteger polls = new AtomicInteger();
        volatile Thread worker;

        @Override
        public E poll(long timeout, TimeUnit unit) throws InterruptedException {
            polls.incrementAndGet();
            if (!isEmpty()) {
                return super.poll(timeout, unit);
            }
            worker = Thread.currentThread();
            waiting.countDown();
            try {
                return super.poll(timeout, unit);
            } finally {
                exited.countDown();
            }
        }
    }

    private static final class Signals<T> {
        final List<T> values = new CopyOnWriteArrayList<>();
        final List<Exception> errors = new CopyOnWriteArrayList<>();
        final AtomicInteger completions = new AtomicInteger();
        final CountDownLatch done = new CountDownLatch(1);

        void subscribe(Observer<T> observer) {
            observer.observe(values::add, error -> {
                errors.add(error);
                done.countDown();
            }, () -> {
                completions.incrementAndGet();
                done.countDown();
            });
        }

        void normal(Observer<?> observer, List<T> expected) throws Exception {
            await(done);
            settled(observer);
            assertEquals(List.of(), errors);
            assertEquals(1, completions.get());
            assertEquals(expected, values);
        }
    }
}
