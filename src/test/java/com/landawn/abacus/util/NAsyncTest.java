package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

public class NAsyncTest extends NTestSupport {

    @Test
    public void initializingNDoesNotInstallBackgroundServices() throws Exception {
        final IsolatedAbacusClassLoader isolated = new IsolatedAbacusClassLoader(NAsyncTest.class.getClassLoader());
        final Class<?> api = Class.forName(N.class.getName(), true, isolated);

        assertTrue(api != N.class);
        assertFalse(isolated.hasLoaded(AsyncExecutor.class));
        assertFalse(isolated.hasLoaded(MoreExecutors.class));
        assertFalse(isolated.hasLoaded(com.landawn.abacus.logging.LoggerFactory.class));
    }

    // asyncExecute

    @Test
    public void testAsyncExecute_delayAndCollection() throws Exception {
        long start = System.currentTimeMillis();
        N.asyncExecute(() -> {
        }, 50).get();
        assertTrue(System.currentTimeMillis() - start >= 50);

        AtomicInteger counter = new AtomicInteger();
        List<ContinuableFuture<Void>> futures = N.asyncExecute(
                Arrays.asList((Throwables.Runnable<Exception>) counter::incrementAndGet, (Throwables.Runnable<Exception>) counter::incrementAndGet),
                executorService);
        for (ContinuableFuture<Void> future : futures) {
            future.get();
        }
        assertEquals(2, counter.get());

        Collection<Throwables.Runnable<Exception>> commands = new LinkedHashSet<>();
        commands.add(() -> counter.addAndGet(1));
        commands.add(() -> counter.addAndGet(10));
        int before = counter.get();
        for (ContinuableFuture<Void> future : N.asyncExecuteAll(commands)) {
            future.get();
        }
        assertEquals(before + 11, counter.get());

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            List<Integer> executed = Collections.synchronizedList(new ArrayList<>());
            Collection<Throwables.Runnable<Exception>> ordered = new LinkedHashSet<>();
            ordered.add(() -> executed.add(1));
            ordered.add(() -> executed.add(2));
            ordered.add(() -> executed.add(3));
            for (ContinuableFuture<Void> future : N.asyncExecuteAll(ordered, executor)) {
                future.get();
            }
            assertEquals(Arrays.asList(1, 2, 3), executed);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void testAsyncExecute_nullEmptyRetryCancel() throws Exception {
        assertTrue(N.asyncExecuteAll((Collection<Throwables.Runnable<Exception>>) null).isEmpty());
        assertTrue(N.asyncExecuteAll(Collections.emptySet(), executorService).isEmpty());
        assertTrue(N.asyncExecute((List<Throwables.Runnable<Exception>>) null).isEmpty());
        assertTrue(N.asyncExecute((Collection<Callable<String>>) null).isEmpty());
        assertTrue(N.asyncExecute(Collections.<Throwables.Runnable<Exception>> emptyList()).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> N.asyncExecute(() -> {
        }, null));

        AtomicInteger attempts = new AtomicInteger();
        assertEquals("success", N.asyncExecute(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw new RuntimeException("Retry");
            }
            return "success";
        }, 3, 10, (result, exception) -> exception != null).get());
        assertEquals(3, attempts.get());

        AtomicInteger failures = new AtomicInteger();
        assertThrows(ExecutionException.class, () -> N.asyncExecute(() -> {
            failures.incrementAndGet();
            throw new RuntimeException("Always fails");
        }, 3, 10, e -> true).get());
        assertEquals(4, failures.get());

        CountDownLatch latch = new CountDownLatch(1);
        ContinuableFuture<Void> future = N.asyncExecute(() -> {
            try {
                latch.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertFalse(future.isDone());
        future.cancel(true);
        assertTrue(future.isCancelled());
        latch.countDown();

        assertEquals("Hello World!", N.asyncExecute(() -> "Hello").getThenApply(s -> s + " World!"));
        assertThrows(ExecutionException.class, () -> N.asyncExecute(() -> {
            throw new RuntimeException("Test exception");
        }).get());

        List<Object> mixed = new ArrayList<>();
        List<Callable<Object>> callables = Arrays.asList(() -> "string", () -> 42, () -> true, () -> null);
        for (ContinuableFuture<Object> item : N.asyncExecute(callables)) {
            mixed.add(item.get());
        }
        assertEquals(Arrays.asList("string", 42, true, null), mixed);
    }

    @Test
    public void testAsyncExecute_runnableAndCallable() throws Exception {
        AtomicBoolean executed = new AtomicBoolean(false);
        N.asyncExecute(() -> executed.set(true)).get();
        assertTrue(executed.get());

        assertEquals("result", N.asyncExecute(() -> "result").get());
        assertEquals("done", N.asyncExecute(() -> "done", executorService).get());

        List<Throwables.Runnable<Exception>> runnables = Arrays.asList(() -> executed.set(true), () -> executed.set(true));
        List<ContinuableFuture<Void>> futures = N.asyncExecute(runnables);
        assertEquals(2, futures.size());
        for (ContinuableFuture<Void> future : futures) {
            future.get();
        }

        List<Throwables.Runnable<RuntimeException>> one = CommonUtil.asList((Throwables.Runnable<RuntimeException>) () -> {
        });
        N.asyncExecute(one).get(0).get();

        List<Callable<Void>> callables = CommonUtil.toList((Callable<Void>) () -> null);
        assertNull(N.asyncExecute(callables).get(0).get());
    }

    @Test
    public void testAsyncExecuteWithRetry_invalidRetryArgumentsRejectedOnCallingThread() {
        assertThrows(IllegalArgumentException.class, () -> N.asyncExecute(() -> {
        }, -1, 0, e -> false));
        assertThrows(IllegalArgumentException.class, () -> N.asyncExecute(() -> {
        }, 1, -1, e -> false));
        assertThrows(IllegalArgumentException.class, () -> N.asyncExecute(() -> "x", -1, 0, (r, e) -> false));
        assertThrows(IllegalArgumentException.class, () -> N.asyncExecute(() -> "x", 1, -1, (r, e) -> false));
    }

    @Test
    public void canceledCommandsPublishOneCompletionEvenIfTheyNeverStarted() {
        final List<Runnable> pending = new ArrayList<>();
        final Executor executor = pending::add;
        final ObjIterator<String> calls = N.callAsync(List.of(() -> "first", () -> "canceled", () -> "last"), executor);
        final Future<?> canceled = (Future<?>) pending.get(1);

        pending.getFirst().run();
        assertTrue(canceled.cancel(false));
        assertFalse(canceled.cancel(true));
        pending.get(1).run();
        pending.getLast().run();
        assertEquals("first", calls.next());
        assertThrows(CancellationException.class, calls::hasNext);
        assertEquals("last", calls.next());
        assertFalse(calls.hasNext());

        pending.clear();
        final AtomicInteger ran = new AtomicInteger();
        final ObjIterator<Void> runs = N.runAsync(List.of(ran::incrementAndGet, ran::incrementAndGet), executor);
        assertTrue(((Future<?>) pending.getFirst()).cancel(true));
        pending.forEach(Runnable::run);
        assertThrows(CancellationException.class, runs::next);
        assertTrue(runs.hasNext());
        assertTrue(runs.hasNext());
        assertNull(runs.next());
        assertFalse(runs.hasNext());
        assertEquals(1, ran.get());
    }

    @Test
    public void cancelingARunningTaskWinsOverItsLaterReturnValue() {
        final List<Runnable> pending = new ArrayList<>();
        final ObjIterator<String> calls = N.callAsync(List.of(() -> {
            assertTrue(((Future<?>) pending.getFirst()).cancel(false));
            return "discarded";
        }, () -> "last"), pending::add);

        pending.forEach(Runnable::run);
        assertThrows(CancellationException.class, calls::next);
        assertEquals("last", calls.next());
        assertFalse(calls.hasNext());
    }

    @Test
    public void asyncResultsPreserveNullsAndOrdinaryObjectsAcrossFailures() {
        final Object key = ClassUtil.newNullSentinel();
        final IllegalStateException error = new IllegalStateException("middle");
        final ObjIterator<Object> calls = N.callAsync(List.of(() -> key, () -> {
            throw error;
        }, () -> null, () -> error), Runnable::run);

        assertSame(key, calls.next());
        assertSame(error, assertThrows(IllegalStateException.class, calls::next));
        assertTrue(calls.hasNext());
        assertNull(calls.next());
        assertSame(error, calls.next());
        assertFalse(calls.hasNext());
    }

    @Test
    public void unrepresentableCommandSnapshotsFailBeforeSubmission() {
        final Multiset<Callable<Integer>> calls = new Multiset<>();
        final Multiset<Throwables.Runnable<Exception>> runs = new Multiset<>();
        calls.add(() -> 1, Integer.MAX_VALUE);
        runs.add(() -> {
        }, Integer.MAX_VALUE);
        final Executor reject = task -> {
            throw new AssertionError("Cannot submit a partial command snapshot");
        };

        assertThrows(ArithmeticException.class, () -> N.callAsync(calls, reject));
        assertThrows(ArithmeticException.class, () -> N.runAsync(runs, reject));
        assertThrows(ArithmeticException.class, () -> N.callInParallel(calls, reject));
        assertThrows(ArithmeticException.class, () -> N.runInParallel(runs, reject));

        final List<Callable<Integer>> manyCalls = Collections.nCopies(Integer.MAX_VALUE, () -> 1);
        final List<Throwables.Runnable<Exception>> manyRuns = Collections.nCopies(Integer.MAX_VALUE, () -> {
        });
        assertThrows(ArithmeticException.class, () -> N.callAsync(manyCalls, reject));
        assertThrows(ArithmeticException.class, () -> N.runAsync(manyRuns, reject));
        assertThrows(ArithmeticException.class, () -> N.callInParallel(ImmutableList.wrap(manyCalls).reversed(), reject));
        assertThrows(ArithmeticException.class, () -> N.runInParallel(manyRuns, reject));
    }

    @Test
    public void compactCommandsValidateBeforeSubmissionAndPropagateEarlyRejection() {
        final RejectedExecutionException rejection = new RejectedExecutionException("first");
        final Executor reject = task -> {
            throw rejection;
        };
        final int n = Integer.MAX_VALUE - 9;
        final List<Callable<Integer>> calls = Collections.nCopies(n, () -> 1);
        final List<Throwables.Runnable<Exception>> runs = Collections.nCopies(n, () -> {
        });

        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.callAsync(calls, reject)));
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.runAsync(runs, reject)));
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.callInParallel(calls, reject)));
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.runInParallel(runs, reject)));

        final Multiset<Callable<Integer>> commands = new Multiset<>(LinkedHashMap.class);
        commands.add(() -> 1, n - 2);
        commands.add(() -> 2);
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.callAsync(commands, reject)));
        commands.add(null);
        final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> N.callAsync(commands, reject));
        assertTrue(failure.getMessage().contains("index " + (n - 1)));
        assertThrows(IllegalArgumentException.class, () -> N.runAsync(Collections.nCopies(Integer.MAX_VALUE, null), reject));
    }

    @Test
    public void compactCommandSnapshotsRemainIndependentDuringSubmission() {
        final AtomicInteger calls = new AtomicInteger();
        final Multiset<Callable<Integer>> commands = new Multiset<>(LinkedHashMap.class);
        commands.add(calls::incrementAndGet, 65_536);
        commands.add(() -> null, 2);
        final ObjIterator<Integer> results = N.callAsync(commands, task -> {
            if (calls.get() == 0) {
                commands.clear();
            }
            task.run();
        });

        assertTrue(commands.isEmpty());
        for (int i = 1; i <= 65_536; i++) {
            assertEquals(i, results.next());
        }
        assertNull(results.next());
        assertNull(results.next());
        assertFalse(results.hasNext());
    }

    @Test
    public void testCallAsync_collectionIteratorDecidesTheCompletionCount() {
        final java.util.concurrent.Executor direct = Runnable::run;
        final List<Callable<String>> twoCommands = Arrays.<Callable<String>> asList(() -> "a", () -> "b");

        // size() smaller than the traversal: no command's result may be discarded.
        final ObjIterator<String> iter = N.callAsync(new InconsistentSizeCollection<>(twoCommands, 1), direct);
        final List<String> results = new ArrayList<>();

        while (iter.hasNext()) {
            results.add(iter.next());
        }

        assertEquals(Arrays.asList("a", "b"), results);

        // size() larger than the traversal: the iterator must end rather than block on a missing completion.
        final List<Callable<String>> oneCommand = Arrays.<Callable<String>> asList(() -> "only");

        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> {
            final ObjIterator<String> it = N.callAsync(new InconsistentSizeCollection<>(oneCommand, 2), direct);
            final List<String> seen = new ArrayList<>();

            while (it.hasNext()) {
                seen.add(it.next());
            }

            assertEquals(Arrays.asList("only"), seen);
        });
    }

    @Test
    public void testCustomExecutorMayCompleteBeforeReturn() throws Exception {
        java.util.concurrent.Executor direct = Runnable::run;
        Thread caller = Thread.currentThread();
        List<Thread> executions = new ArrayList<>();
        Throwables.Runnable<Exception> runnable = () -> {
            executions.add(Thread.currentThread());
        };
        Callable<Thread> callable = () -> {
            executions.add(Thread.currentThread());
            return Thread.currentThread();
        };

        ContinuableFuture<Void> run = N.asyncExecute(runnable, direct);
        assertTrue(run.isDone());
        assertEquals(List.of(caller), executions);
        ContinuableFuture<Thread> call = N.asyncExecute(callable, direct);
        assertTrue(call.isDone());
        assertEquals(caller, call.get());
        assertTrue(N.asyncExecute(List.of(runnable), direct).get(0).isDone());
        assertTrue(N.asyncExecuteAll(List.of(runnable), direct).get(0).isDone());
        assertTrue(N.asyncExecute(List.of(callable), direct).get(0).isDone());
        ObjIterator<Void> runs = N.runAsync(List.of(runnable), direct);
        ObjIterator<Thread> calls = N.callAsync(List.of(callable), direct);

        assertEquals(Collections.nCopies(7, caller), executions);
        assertNull(runs.next());
        assertFalse(runs.hasNext());
        assertEquals(caller, calls.next());
        assertFalse(calls.hasNext());
    }

    @Test
    public void testForEachInParallel_directExecutorInterruptedExceptionRestoresInterrupt() {
        final Executor direct = Runnable::run;

        try {
            final RuntimeException e1 = assertThrows(RuntimeException.class, () -> N.forEachInParallel(Arrays.asList(1, 2, 3), v -> {
                throw new InterruptedException("caller");
            }, 2, direct));
            assertEquals("caller", e1.getCause().getMessage());
            assertTrue(Thread.interrupted());

            assertThrows(RuntimeException.class, () -> N.forEachIndexedInParallel(Arrays.asList(1, 2, 3), (idx, v) -> {
                throw new InterruptedException("caller");
            }, 2, direct));
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void testForEachInParallel_workerInterruptedExceptionDoesNotInterruptCaller() throws Exception {
        final ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Thread.interrupted();
            assertThrows(RuntimeException.class, () -> N.forEachInParallel(Arrays.asList(1, 2, 3), v -> {
                throw new InterruptedException("worker");
            }, 2, executor));
            assertFalse(Thread.currentThread().isInterrupted());

            assertThrows(RuntimeException.class, () -> N.forEachIndexedInParallel(Arrays.asList(1, 2, 3), (idx, v) -> {
                throw new InterruptedException("worker");
            }, 2, executor));
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
            executor.shutdown();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    // runAsync

    @Test
    public void testRunAsync_collectionIteratorDecidesTheCompletionCount() {
        final java.util.concurrent.Executor direct = Runnable::run;
        final AtomicInteger ran = new AtomicInteger();
        final List<Throwables.Runnable<? extends Exception>> twoCommands = Arrays.<Throwables.Runnable<? extends Exception>> asList(ran::incrementAndGet,
                ran::incrementAndGet);

        // size() smaller than the traversal: every command that ran must still publish its completion.
        final ObjIterator<Void> iter = N.runAsync(new InconsistentSizeCollection<>(twoCommands, 1), direct);
        int observed = 0;

        while (iter.hasNext()) {
            iter.next();
            observed++;
        }

        assertEquals(2, ran.get());
        assertEquals(2, observed);

        // size() larger than the traversal: the iterator must end instead of waiting forever for a completion
        // that is never published.
        final AtomicInteger ranOnce = new AtomicInteger();
        final List<Throwables.Runnable<? extends Exception>> oneCommand = Arrays.<Throwables.Runnable<? extends Exception>> asList(ranOnce::incrementAndGet);

        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> {
            final ObjIterator<Void> it = N.runAsync(new InconsistentSizeCollection<>(oneCommand, 2), direct);
            int seen = 0;

            while (it.hasNext()) {
                it.next();
                seen++;
            }

            assertEquals(1, seen);
            assertEquals(1, ranOnce.get());
        });
    }

    @Test
    public void testRunAsyncCallAsync_directExecutorInterruptedExceptionRestoresInterrupt() {
        final Executor direct = Runnable::run;

        try {
            final List<Throwables.Runnable<Exception>> commands = new ArrayList<>();
            commands.add(() -> {
                throw new InterruptedException("caller");
            });

            final ObjIterator<Void> runIter = N.runAsync(commands, direct);
            assertThrows(RuntimeException.class, () -> {
                while (runIter.hasNext()) {
                    runIter.next();
                }
            });
            assertTrue(Thread.interrupted());

            final List<Callable<String>> calls = new ArrayList<>();
            calls.add(() -> {
                throw new InterruptedException("caller");
            });

            final ObjIterator<String> callIter = N.callAsync(calls, direct);
            assertThrows(RuntimeException.class, () -> {
                while (callIter.hasNext()) {
                    callIter.next();
                }
            });
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void testRunAsyncCallAsync_workerInterruptedExceptionDoesNotInterruptConsumer() throws Exception {
        final ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            final List<Throwables.Runnable<Exception>> commands = new ArrayList<>();
            commands.add(() -> {
                throw new InterruptedException("worker");
            });

            Thread.interrupted();
            final ObjIterator<Void> runIter = N.runAsync(commands, executor);
            assertThrows(RuntimeException.class, () -> {
                while (runIter.hasNext()) {
                    runIter.next();
                }
            });
            assertFalse(Thread.currentThread().isInterrupted());

            final List<Callable<String>> calls = new ArrayList<>();
            calls.add(() -> {
                throw new InterruptedException("worker");
            });

            final ObjIterator<String> callIter = N.callAsync(calls, executor);
            assertThrows(RuntimeException.class, () -> {
                while (callIter.hasNext()) {
                    callIter.next();
                }
            });
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
            executor.shutdown();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    // Both delayed overloads must resolve a live continuation executor before scheduling the command.
    // Run against a private copy of the classes so this test can shut down its own executors safely.

    @Test
    public void testAsyncExecuteWithDelay_onShutDownExecutor_throwsAndSchedulesNothing() throws Exception {
        final IsolatedAbacusClassLoader isolated = new IsolatedAbacusClassLoader(NAsyncTest.class.getClassLoader());
        final Class<?> isolatedN = Class.forName(N.class.getName(), true, isolated);
        assertTrue(isolatedN != N.class);

        final Class<?> async = Class.forName(N.Async.class.getName(), true, isolated);
        final Field asyncExecutorField = async.getDeclaredField("EXECUTOR");
        asyncExecutorField.setAccessible(true);
        final Object isolatedAsyncExecutor = asyncExecutorField.get(null);
        assertFalse(isolated.hasLoaded(N.Scheduler.class));

        final Class<?> scheduler = Class.forName(N.Scheduler.class.getName(), true, isolated);
        final Field scheduledExecutorField = scheduler.getDeclaredField("EXECUTOR");
        scheduledExecutorField.setAccessible(true);
        final ScheduledExecutorService isolatedScheduledExecutor = (ScheduledExecutorService) scheduledExecutorField.get(null);

        final AtomicBoolean callableRan = new AtomicBoolean();
        final AtomicBoolean runnableRan = new AtomicBoolean();

        try {
            // Use the fresh scheduler before checking shutdown. A previously created worker could mask inheritance.
            assertCleanScheduledWorker(isolatedScheduledExecutor);
            isolatedAsyncExecutor.getClass().getMethod("shutdown").invoke(isolatedAsyncExecutor);

            final Method callableOverload = isolatedN.getMethod("asyncExecute", Callable.class, long.class);
            final Callable<String> callable = () -> {
                callableRan.set(true);
                return "ran";
            };
            final InvocationTargetException callableFailure = assertThrows(InvocationTargetException.class, () -> callableOverload.invoke(null, callable, 1L));
            assertTrue(callableFailure.getCause() instanceof IllegalStateException, String.valueOf(callableFailure.getCause()));

            final Class<?> isolatedRunnable = Class.forName(Throwables.Runnable.class.getName(), true, isolated);
            final Method runnableOverload = isolatedN.getMethod("asyncExecute", isolatedRunnable, long.class);
            final Object runnable = Proxy.newProxyInstance(isolated, new Class<?>[] { isolatedRunnable }, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "run":
                        runnableRan.set(true);
                        return null;
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == args[0];
                    default:
                        return "runnable";
                }
            });
            final InvocationTargetException runnableFailure = assertThrows(InvocationTargetException.class, () -> runnableOverload.invoke(null, runnable, 1L));
            assertTrue(runnableFailure.getCause() instanceof IllegalStateException, String.valueOf(runnableFailure.getCause()));
        } finally {
            // A ScheduledThreadPoolExecutor still runs already-queued delayed tasks after shutdown() by default, so a
            // command leaked onto the scheduler would run (1 ms delay) before the pool terminates.
            isolatedScheduledExecutor.shutdown();
            assertTrue(isolatedScheduledExecutor.awaitTermination(5, TimeUnit.SECONDS));
        }

        assertFalse(callableRan.get());
        assertFalse(runnableRan.get());
    }

    private static void assertCleanScheduledWorker(final ScheduledExecutorService scheduler) throws Exception {
        final AtomicInteger copies = new AtomicInteger();
        final InheritableThreadLocal<String> request = new InheritableThreadLocal<>() {
            @Override
            protected String childValue(final String value) {
                copies.incrementAndGet();
                return value;
            }
        };
        request.set("first request");
        try {
            final Thread worker = scheduler.schedule(() -> {
                assertNull(request.get());
                return Thread.currentThread();
            }, 1, TimeUnit.MILLISECONDS).get(10, TimeUnit.SECONDS);
            assertTrue(worker.isDaemon());
            assertEquals(0, copies.get());
        } finally {
            request.remove();
        }
    }

    /**
     * Child-first loader for {@code com.landawn.abacus.*} classes, defined from the parent's class files, so that the
     * test gets fresh static state (N's shared executors) without touching the JVM-wide copies.
     */
    private static final class IsolatedAbacusClassLoader extends ClassLoader {
        IsolatedAbacusClassLoader(final ClassLoader parent) {
            super(parent);
        }

        boolean hasLoaded(final Class<?> type) {
            return findLoadedClass(type.getName()) != null;
        }

        @Override
        protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("com.landawn.abacus.")) {
                return super.loadClass(name, resolve);
            }

            synchronized (getClassLoadingLock(name)) {
                Class<?> result = findLoadedClass(name);

                if (result == null) {
                    try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                        if (in == null) {
                            throw new ClassNotFoundException(name);
                        }

                        final byte[] bytes = in.readAllBytes();
                        result = defineClass(name, bytes, 0, bytes.length);
                    } catch (final IOException e) {
                        throw new ClassNotFoundException(name, e);
                    }
                }

                if (resolve) {
                    resolveClass(result);
                }

                return result;
            }
        }
    }

    /** A {@code Collection} whose {@code size()} deliberately disagrees with what its iterator yields. */
    private static final class InconsistentSizeCollection<T> extends java.util.AbstractCollection<T> {
        private final List<T> elements;

        private final int reportedSize;

        InconsistentSizeCollection(final List<T> elements, final int reportedSize) {
            this.elements = elements;
            this.reportedSize = reportedSize;
        }

        @Override
        public java.util.Iterator<T> iterator() {
            return elements.iterator();
        }

        @Override
        public int size() {
            return reportedSize;
        }
    }

}
