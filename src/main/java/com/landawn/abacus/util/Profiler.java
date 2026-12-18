/*
 * Copyright (c) 2015, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.landawn.abacus.util;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;

/**
 * Samples the duration of repeated command invocations, optionally on several threads.
 * The final round can be queried by method name or written as text, HTML, or XML.
 * Earlier rounds are measured and printed to standard output.
 *
 * <pre>{@code
 * java.util.concurrent.atomic.AtomicLong counter = new java.util.concurrent.atomic.AtomicLong();
 * Profiler.MultiLoopsStatistics round = Profiler.run(4, 1000, 2, "increment", counter::incrementAndGet);
 * round.printResult();
 * double averageMillis = round.getMethodAverageElapsedTimeInMillis("increment");
 * }</pre>
 *
 * <p>Each round retains one timing record per invocation, so memory use grows with the
 * product of worker count and loop count. To retain fewer records, run several operations
 * inside each command and interpret the measurements as batch durations.</p>
 *
 * <p>These are observations from the current JVM. Each ordinary round requests garbage collection,
 * waits one second and starts a fresh pool. There is no separate warmup, compiler control or
 * protection against dead-code elimination. Very short commands can be dominated by sampling
 * overhead. For controlled microbenchmarks, consider a harness such as
 * <a href="https://openjdk.org/projects/code-tools/jmh/">JMH</a>.</p>
 *
 * <p>Concurrent runs keep separate statistics but share the global {@link #suspend()} setting.
 * GC requests and other activity in the same JVM can affect every run. The statistics objects
 * are mutable and are not thread-safe.</p>
 *
 * @see #run(int, long, int, long, int, String, Throwables.Runnable)
 * @see MultiLoopsStatistics
 */
@SuppressWarnings({ "java:S1244", "java:S1943" })
public final class Profiler {

    private static final Logger logger = LoggerFactory.getLogger(Profiler.class);

    /** Numbers the per-run thread pools so that a worker's thread name identifies the run it belongs to. */
    private static final AtomicInteger POOL_INDEX = new AtomicInteger();

    private static final int MAX_INITIAL_SAMPLES = 65_536;

    private static final ThreadLocal<DecimalFormat> elapsedTimeFormat = ThreadLocal
            .withInitial(() -> new DecimalFormat("#0.000", DecimalFormatSymbols.getInstance(Locale.ROOT)));

    /** Failure percentages were rendered as raw doubles ("33.33333333333333%") while every other figure was formatted. */
    private static final ThreadLocal<DecimalFormat> errorRateFormat = ThreadLocal
            .withInitial(() -> new DecimalFormat("#0.00", DecimalFormatSymbols.getInstance(Locale.ROOT)));

    private Profiler() {
        // Utility class - prevent instantiation
    }

    /**
     * Measures a command under the method name {@code "run"}, with no delays between worker
     * submissions or between invocations. See {@link #run(int, long, int, long, int, String, Throwables.Runnable)}
     * for failure, interruption and round handling.
     *
     * <pre>{@code
     * java.util.concurrent.atomic.AtomicLong counter = new java.util.concurrent.atomic.AtomicLong();
     * Profiler.MultiLoopsStatistics stats = Profiler.run(1, 1000, 1, counter::incrementAndGet);
     * int recorded = stats.getMethodInvocationCount("run");
     * }</pre>
     *
     * @param threadNum the positive worker count
     * @param loopNum the positive invocation count per worker per round
     * @param roundNum the number of measured rounds, with values below one treated as one
     * @param command the command shared by the workers
     * @return the final round's statistics, including failed invocations
     * @throws IllegalArgumentException if the command is {@code null}, a worker or loop count is nonpositive,
     *         or an unsuspended round would require more than {@code Integer.MAX_VALUE - 8} samples
     * @throws UncheckedInterruptedException if the caller is interrupted during a delay or while waiting for workers
     * @throws UncheckedIOException if printing an earlier round fails
     * @see #run(int, int, int, String, Throwables.Runnable)
     */
    public static MultiLoopsStatistics run(final int threadNum, final int loopNum, final int roundNum, final Throwables.Runnable<? extends Exception> command)
            throws IllegalArgumentException, UncheckedInterruptedException {

        return run(threadNum, loopNum, roundNum, "run", command);
    }

    /**
     * Measures a command under the given label, with no delays between worker submissions or
     * between invocations. See {@link #run(int, long, int, long, int, String, Throwables.Runnable)}
     * for failure, interruption and round handling.
     *
     * <pre>{@code
     * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
     * Profiler.MultiLoopsStatistics stats = Profiler.run(4, 500, 1, "increment", counter::increment);
     * double maxMillis = stats.getMethodMaxElapsedTimeInMillis("increment");
     * }</pre>
     *
     * @param threadNum the positive worker count
     * @param loopNum the positive invocation count per worker per round
     * @param roundNum the number of measured rounds, with values below one treated as one
     * @param label the method name used in reports and queries, with {@code null} stored as the string {@code "null"}
     * @param command the command shared by the workers
     * @return the final round's statistics, including failed invocations
     * @throws IllegalArgumentException if the command is {@code null}, a worker or loop count is nonpositive,
     *         or an unsuspended round would require more than {@code Integer.MAX_VALUE - 8} samples
     * @throws UncheckedInterruptedException if the caller is interrupted during a delay or while waiting for workers
     * @throws UncheckedIOException if printing an earlier round fails
     * @see #run(int, int, int, Throwables.Runnable)
     */
    public static MultiLoopsStatistics run(final int threadNum, final int loopNum, final int roundNum, final String label,
            final Throwables.Runnable<? extends Exception> command) throws IllegalArgumentException, UncheckedInterruptedException {

        return run(threadNum, 0, loopNum, 0, roundNum, label, command);
    }

    /**
     * Measures a shared command on one or more workers. Each round starts a new pool.
     * The caller waits between worker submissions and each worker waits between its own invocations.
     * These delays contribute to the round's elapsed time and are outside individual invocation timings.
     * There is no delay after the last submission or the last invocation.
     *
     * <p>The command must support concurrent calls when there are several workers.
     * The profiler records any {@link Throwable} from the command as that invocation's result.
     * A worker that finishes an invocation with its interrupt flag set ends its loop early.
     * Interrupting the caller while it waits requests cancellation of the workers.
     * An in-progress command may continue if it ignores interruption.</p>
     *
     * <p>The profiler prints each completed round before starting the next. Call
     * {@link MultiLoopsStatistics#printResult()} to print the returned final round.
     * Suspension is sampled once at entry, as described by {@link #suspend()}.</p>
     *
     * <pre>{@code
     * java.util.concurrent.atomic.LongAdder requests = new java.util.concurrent.atomic.LongAdder();
     * // Wait 20 ms between worker submissions and 5 ms between calls on each worker.
     * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 20L, 10, 5L, 1, "request", requests::increment);
     * stats.printResult();
     * }</pre>
     *
     * @param threadNum the positive worker count
     * @param threadDelay the nonnegative delay in milliseconds between worker submissions
     * @param loopNum the positive invocation count per worker per round
     * @param loopDelay the nonnegative delay in milliseconds between invocations on each worker
     * @param roundNum the number of measured rounds, with values below one treated as one
     * @param label the method name used in reports and queries, with {@code null} stored as the string {@code "null"}
     * @param command the command shared by the workers
     * @return the final round's statistics, including failed invocations
     * @throws IllegalArgumentException if the command is {@code null}, a worker or loop count is nonpositive, a delay is negative,
     *         or an unsuspended round would require more than {@code Integer.MAX_VALUE - 8} samples
     * @throws UncheckedInterruptedException if the caller is interrupted during a delay or while waiting for workers
     * @throws UncheckedIOException if printing an earlier round fails
     * @see #run(int, int, int, String, Throwables.Runnable)
     */
    public static MultiLoopsStatistics run(final int threadNum, final long threadDelay, final int loopNum, final long loopDelay, final int roundNum,
            final String label, final Throwables.Runnable<? extends Exception> command) throws IllegalArgumentException, UncheckedInterruptedException {
        N.checkArgNotNull(command, cs.command);

        return run(command, label, null, arg -> command::run, null, null, null, null, null, threadNum, threadDelay, loopNum, loopDelay, roundNum);
    }

    /**
     * Runs a performance test for the specified method with the given number of threads, loops, and rounds.
     *
     * <p>The no-argument method is resolved by name in this order: the public method of that exact name that a
     * normal call on {@code instance} would run (including an inherited interface {@code default} method); otherwise
     * the first method declared by the instance's class or, most-derived first, one of its superclasses (any
     * visibility, exact name preferred over a name differing only by case); otherwise an inherited public
     * method whose name differs only by case.</p>
     *
     * @param instance the instance on which the method is invoked
     * @param method the name of the method to be tested
     * @param threadNum the number of threads to use
     * @param loopNum the number of loops to run in each thread
     * @param roundNum the number of rounds to repeat the test
     * @return the statistics of the performance test
     * @throws IllegalArgumentException if {@code instance} or {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive, or the named method cannot be found
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final String method, final int threadNum, final int loopNum, final int roundNum)
            throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, getMethod(instance, method), threadNum, loopNum, roundNum);
    }

    /**
     * Runs a performance test for the specified method with the given number of threads, loops, and rounds.
     *
     * @param instance the instance on which the method is invoked
     * @param method the method to be tested
     * @param threadNum the number of threads to use
     * @param loopNum the number of loops to run in each thread
     * @param roundNum the number of rounds to repeat the test
     * @return the statistics of the performance test
     * @throws IllegalArgumentException if {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final Method method, final int threadNum, final int loopNum, final int roundNum)
            throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, method, (Object) null, threadNum, loopNum, roundNum);
    }

    /**
     * Runs a performance test for the specified method with the given number of threads, loops, and rounds.
     *
     * @param instance the instance on which the method is invoked
     * @param method the method to be tested
     * @param arg the argument to be passed to the method
     * @param threadNum the number of threads to use
     * @param loopNum the number of loops to run in each thread
     * @param roundNum the number of rounds to repeat the test
     * @return the statistics of the performance test
     * @throws IllegalArgumentException if {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final Method method, final Object arg, final int threadNum, final int loopNum, final int roundNum)
            throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, method, arg, threadNum, 0, loopNum, 0, roundNum);
    }

    /**
     * Runs a performance test for the specified method with the given number of threads, thread delay, loops, loop delay, and rounds.
     *
     * @param instance the instance on which the method is invoked
     * @param method the method to be tested
     * @param arg the argument to be passed to the method
     * @param threadNum the number of threads to use
     * @param threadDelay the delay between starting each thread
     * @param loopNum the number of loops to run in each thread
     * @param loopDelay the delay between each loop
     * @param roundNum the number of rounds to repeat the test
     * @return the statistics of the performance test
     * @throws IllegalArgumentException if {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive, or either delay is negative
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final Method method, final Object arg, final int threadNum, final long threadDelay,
            final int loopNum, final long loopDelay, final int roundNum) throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, method, ((arg == null) ? null : Array.asList(arg)), null, null, null, null, threadNum, threadDelay, loopNum, loopDelay, roundNum);
    }

    /**
     * Runs a performance test for the specified method with the given number of threads, loops, and rounds.
     *
     * @param instance the instance on which the method is invoked
     * @param method the method to be tested
     * @param arguments the arguments to be passed to the method. The size of {@code arguments} can be 0, 1, or same size with {@code threadNum}. It's the input argument for every loop in each thread.
     * @param threadNum the number of threads to use
     * @param loopNum the number of loops to run in each thread
     * @param roundNum the number of rounds to repeat the test
     * @return the statistics of the performance test
     * @throws IllegalArgumentException if {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive, or {@code arguments} has a size other than zero, one, or the thread count
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final Method method, final List<?> arguments, final int threadNum, final int loopNum,
            final int roundNum) throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, method, arguments, null, null, null, null, threadNum, 0, loopNum, 0, roundNum);
    }

    /**
     * Runs a performance test for the specified {@code method} with the specified {@code threadNum} and {@code loopNum} for each thread.
     * The performance test is repeated the number of times specified by {@code roundNum}.
     *
     * @param instance the instance on which to invoke the method, may be {@code null} for static methods
     * @param method the method to be profiled
     * @param arguments the size of {@code arguments} can be 0, 1, or same size with {@code threadNum}. It's the input argument for every loop in each thread.
     * @param setUpForMethod the setup method to be executed before the profiled method, may be {@code null}
     * @param tearDownForMethod the teardown method to be executed after the profiled method, may be {@code null}
     * @param setUpForLoop the setup method to be executed before each loop iteration, may be {@code null}
     * @param tearDownForLoop the teardown method to be executed after each loop iteration, may be {@code null}
     * @param threadNum the number of threads to use for the performance test
     * @param threadDelay the delay in milliseconds between starting each thread
     * @param loopNum the number of loop iterations to execute in each thread
     * @param loopDelay the delay in milliseconds between each loop iteration
     * @param roundNum the number of rounds to repeat the entire performance test
     * @return the performance statistics from multiple loop executions
     * @throws IllegalArgumentException if {@code method} is {@code null}, or if {@code threadNum} or {@code loopNum} is not positive, or either delay is negative, or {@code arguments} has a size other than zero, one, or the thread count
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final Method method, final List<?> arguments, final Method setUpForMethod,
            final Method tearDownForMethod, final Method setUpForLoop, final Method tearDownForLoop, final int threadNum, final long threadDelay,
            final int loopNum, final long loopDelay, final int roundNum) throws IllegalArgumentException, UncheckedInterruptedException {
        N.checkArgNotNull(method, cs.method);

        return run(instance, method.getName(), method, arguments, setUpForMethod, tearDownForMethod, setUpForLoop, tearDownForLoop, threadNum, threadDelay,
                loopNum, loopDelay, roundNum);
    }

    /**
     * Runs a performance test for the specified {@code method} with the specified {@code threadNum} and {@code loopNum} for each thread.
     * The performance test is repeated the number of times specified by {@code roundNum}.
     *
     * @param instance it can be {@code null} if the specified {@code method} is a static method
     * @param methodName the name of the method being profiled
     * @param method the method to be profiled
     * @param arguments the size of {@code arguments} can be 0, 1, or same size with {@code threadNum}. It's the input argument for every loop in each thread.
     * @param setUpForMethod the setup method to be executed before the profiled method, may be {@code null}
     * @param tearDownForMethod the teardown method to be executed after the profiled method, may be {@code null}
     * @param setUpForLoop the setup method to be executed before each loop iteration, may be {@code null}
     * @param tearDownForLoop the teardown method to be executed after each loop iteration, may be {@code null}
     * @param threadNum the number of threads to use for the performance test
     * @param threadDelay the delay in milliseconds between starting each thread
     * @param loopNum the number of loops run by each thread
     * @param loopDelay the delay in milliseconds between each loop iteration
     * @param roundNum the number of rounds to repeat the entire performance test
     * @return the performance statistics from multiple loop executions
     * @throws IllegalArgumentException if {@code threadNum} or {@code loopNum} is not positive, or either delay is negative, or {@code arguments} has a size other than zero, one, or the thread count, or if {@code method} is {@code null}
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    static MultiLoopsStatistics run(final Object instance, final String methodName, final Method method, final List<?> arguments, final Method setUpForMethod,
            final Method tearDownForMethod, final Method setUpForLoop, final Method tearDownForLoop, final int threadNum, final long threadDelay,
            final int loopNum, final long loopDelay, final int roundNum) throws IllegalArgumentException, UncheckedInterruptedException {
        return run(instance, methodName, method, null, arguments, setUpForMethod, tearDownForMethod, setUpForLoop, tearDownForLoop, threadNum, threadDelay,
                loopNum, loopDelay, roundNum);
    }

    /**
     * Shared implementation behind the {@code run(..)} overloads: runs {@code threadNum} threads, each looping
     * {@code loopNum} times, and repeats the whole thing {@code roundNum} times. Every round but the last is
     * printed and then discarded, so the statistics returned are the LAST round's. When the profiler is
     * suspended a single round is run regardless of {@code roundNum}.
     *
     * @param instance the receiver, or {@code null} when the profiled method is static
     * @param methodName the name the results are reported under
     * @param method the reflective target, or {@code null} when {@code invocationFactory} is supplied directly
     * @param invocationFactory the invocation strategy; {@code null} means "invoke {@code method} reflectively"
     * @param arguments the per-loop arguments; its size can be 0, 1, or {@code threadNum}
     * @param setUpForMethod run before the profiled method, may be {@code null}
     * @param tearDownForMethod run after the profiled method, may be {@code null}
     * @param setUpForLoop run before each loop iteration, may be {@code null}
     * @param tearDownForLoop run after each loop iteration, may be {@code null}
     * @param threadNum the number of threads
     * @param threadDelay the delay in milliseconds between starting each thread
     * @param loopNum the number of loops run by each thread
     * @param loopDelay the delay in milliseconds between loop iterations
     * @param roundNum the number of rounds; a value {@code <= 0} is treated as 1
     * @return the last round's statistics
     * @throws IllegalArgumentException if {@code threadNum} or {@code loopNum} is not positive, or either delay is negative, or {@code arguments} has a size other than zero, one, or the thread count, or if {@code method} and {@code invocationFactory} are both {@code null}
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    private static MultiLoopsStatistics run(final Object instance, final String methodName, final Method method, final InvocationFactory invocationFactory,
            final List<?> arguments, final Method setUpForMethod, final Method tearDownForMethod, final Method setUpForLoop, final Method tearDownForLoop,
            final int threadNum, final long threadDelay, final int loopNum, final long loopDelay, final int roundNum)
            throws IllegalArgumentException, UncheckedInterruptedException {
        final int actualRoundNum = roundNum <= 0 ? 1 : roundNum;

        if ((threadNum <= 0) || (loopNum <= 0) || (threadDelay < 0) || (loopDelay < 0)) {
            throw new IllegalArgumentException("threadNum=" + threadNum + ", loopNum=" + loopNum + ", threadDelay=" + threadDelay + ", loopDelay=" + loopDelay); //NOSONAR
        }

        if (N.notEmpty(arguments) && arguments.size() != 1 && arguments.size() != threadNum) {
            throw new IllegalArgumentException("Expected no arguments, one shared argument or one argument per thread");
        }

        // Keep all rounds comparable even if another thread toggles suspension during a run.
        final boolean minimalExecution = suspended;
        final long samples = minimalExecution ? 1 : (long) threadNum * loopNum;

        // The final round list holds one entry per invocation, even when several threads collect it.
        if (samples > N.MAX_ARRAY_SIZE) {
            throw new IllegalArgumentException("Too many profiler samples per round: " + samples + " (maximum " + N.MAX_ARRAY_SIZE + ")");
        }

        if (!minimalExecution && samples > (long) IOUtil.MAX_MEMORY_IN_MB * 1000) {
            logger.warn("Retaining {} profiler samples may affect measurements. Consider batching operations inside the command.", samples);
        }

        final String normalizedMethodName = String.valueOf(methodName);

        final int roundsToRun = minimalExecution ? 1 : actualRoundNum;
        MultiLoopsStatistics result = null;
        for (int i = 0; i < roundsToRun; i++) {
            if (result != null) {
                result.printResult();
                result = null; // Release the previous samples before collecting another round.
            }

            result = run(instance, normalizedMethodName, method, invocationFactory, arguments, setUpForMethod, tearDownForMethod, setUpForLoop, tearDownForLoop,
                    threadNum, threadDelay, loopNum, loopDelay, minimalExecution);
        }
        return result;
    }

    /**
     * Measures one round using the suspension mode captured at the start of the run.
     * @throws IllegalArgumentException if the reflective method is null and no invocation factory is supplied
     * @throws UncheckedInterruptedException if the calling thread is interrupted during the preparation delay, an inter-thread delay, or while awaiting workers
     */
    private static MultiLoopsStatistics run(final Object instance, final String methodName, final Method method, final InvocationFactory invocationFactory,
            final List<?> arguments, final Method setUpForMethod, final Method tearDownForMethod, final Method setUpForLoop, final Method tearDownForLoop,
            final int threadNum, final long threadDelay, final int loopNum, final long loopDelay, final boolean minimalExecution)
            throws IllegalArgumentException, UncheckedInterruptedException {
        final InvocationFactory invocationFactoryToUse;

        if (invocationFactory != null) {
            invocationFactoryToUse = invocationFactory;
        } else {
            N.checkArgNotNull(method, cs.method);
            setAccessibleIfNeeded(method);

            invocationFactoryToUse = reflectiveInvocation(instance, method);
        }

        // Bug fix: only the profiled method used to be made accessible, so a private (or otherwise inaccessible)
        // setup/teardown hook failed with IllegalAccessException when invoked. The hooks are now made accessible too.
        setAccessibleIfNeeded(setUpForMethod);
        setAccessibleIfNeeded(tearDownForMethod);
        setAccessibleIfNeeded(setUpForLoop);
        setAccessibleIfNeeded(tearDownForLoop);

        if (!minimalExecution) {
            Runtime.getRuntime().gc(); //NOSONAR
            N.sleep(1000);
        }

        final int actualThreadNum = minimalExecution ? 1 : threadNum;
        final int actualLoopNum = minimalExecution ? 1 : loopNum;
        final int poolIndex = POOL_INDEX.incrementAndGet();
        final AtomicInteger workerIndex = new AtomicInteger();
        // Daemon workers: run(..) joins every worker itself, so daemon status can only matter once the caller
        // has abandoned the run - and an orphaned profiling worker must not keep the JVM alive after that.
        final ExecutorService asyncExecutor = Executors.newFixedThreadPool(actualThreadNum, r -> {
            final Thread t = new Thread(r, "abacus-profiler-" + poolIndex + "-" + workerIndex.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        // shutdownNow() only sets the workers' interrupt flag, and a profiled command routinely consumes it
        // (Thread.sleep and friends clear it when they throw, and runLoop records that throw without
        // restoring it), so cancellation is published through this token instead of through the flag.
        final AtomicBoolean cancelled = new AtomicBoolean();
        boolean completed = false;

        try {
            @SuppressWarnings("unchecked")
            final List<LoopStatistics>[] perThreadResults = new List[actualThreadNum];
            final int perThreadInitialCapacity = Math.min(actualLoopNum, MAX_INITIAL_SAMPLES);
            final PrintStream ps = System.out; //NOSONAR
            final long startTimeInMillis = System.currentTimeMillis();
            final long startTimeInNano = System.nanoTime();

            for (int threadIndex = 0; threadIndex < actualThreadNum; threadIndex++) {
                final List<LoopStatistics> threadLoopStatisticsList = new ArrayList<>(perThreadInitialCapacity);
                perThreadResults[threadIndex] = threadLoopStatisticsList;
                final Object arg = (N.isEmpty(arguments)) ? null : ((arguments.size() == 1) ? arguments.get(0) : arguments.get(threadIndex));
                asyncExecutor.execute(() -> runLoops(instance, methodName, invocationFactoryToUse, invocationFactory == null, arg, setUpForMethod,
                        tearDownForMethod, setUpForLoop, tearDownForLoop, actualLoopNum, loopDelay, cancelled, threadLoopStatisticsList, ps));

                if (threadIndex + 1 < actualThreadNum) {
                    N.sleep(threadDelay);
                }
            }

            asyncExecutor.shutdown();

            try {
                while (!asyncExecutor.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)) {
                    // Keep waiting; the practically unbounded timeout is permitted to return spuriously.
                }
            } catch (final InterruptedException e) {
                // The finally block cancels all workers, including those that clear their interrupt flag.
                throw ExceptionUtil.toRuntimeException(e, true);
            }

            final long endTimeInNano = System.nanoTime();
            final long endTimeInMillis = System.currentTimeMillis();

            final List<LoopStatistics> loopStatisticsList;
            if (actualThreadNum == 1) {
                loopStatisticsList = perThreadResults[0];
            } else {
                int totalSize = 0;
                for (final List<LoopStatistics> threadResults : perThreadResults) {
                    totalSize += threadResults.size();
                }

                loopStatisticsList = new ArrayList<>(totalSize);
                for (final List<LoopStatistics> threadResults : perThreadResults) {
                    // These are our own ArrayLists. addAll would copy each worker's samples to a temporary array.
                    for (int i = 0, size = threadResults.size(); i < size; i++) {
                        loopStatisticsList.add(threadResults.get(i));
                    }
                }
            }

            final MultiLoopsStatistics result = new MultiLoopsStatistics(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano, actualThreadNum,
                    loopStatisticsList);
            // Every worker recorded the same method once per retained loop. A caller-built
            // group can instead be sparse, or contain several methods in each loop.
            result.recordedSamples = loopStatisticsList.size();
            completed = true;
            return result;
        } finally {
            if (!completed) {
                cancelled.set(true);
                asyncExecutor.shutdownNow();
            }
        }
    }

    private static void runLoops(final Object instance, final String methodName, final InvocationFactory invocationFactory, final boolean reflective,
            final Object arg, final Method setUpForMethod, final Method tearDownForMethod, final Method setUpForLoop, final Method tearDownForLoop,
            final int loopNum, final long loopDelay, final AtomicBoolean cancelled, final List<LoopStatistics> loopStatisticsList,
            final PrintStream printStream) {
        final Invocation invocation = invocationFactory.forArg(arg);

        for (int loopIndex = 0; loopIndex < loopNum; loopIndex++) {
            // The caller gave up on this run (or the profiled command left its own interrupt flag set): end
            // this thread's remaining loops, the same way the interrupted inter-loop delay below does. Without
            // this, shutdownNow() was a no-op for every entry point that passes loopDelay == 0 - i.e. all of
            // them but the 7-arg run(..) - and a cancelled run kept executing every remaining iteration.
            if (cancelled.get() || Thread.currentThread().isInterrupted()) {
                logger.warn("Profiler cancelled for method {} at loop {}. Skipping this thread's remaining loops", methodName, loopIndex);

                return;
            }

            if (setUpForLoop != null) {
                try {
                    setUpForLoop.invoke(instance);
                } catch (final Exception e) {
                    reportFailure(printStream, e, "Profiler loop setup failed for method " + methodName + " at loop " + loopIndex);
                }
            }

            final long startTimeInMillis = System.currentTimeMillis();
            final long startTimeInNano = System.nanoTime();
            final MethodStatistics methodStatistics = runLoop(instance, methodName, invocation, reflective, setUpForMethod, tearDownForMethod, printStream);
            final long endTimeInNano = System.nanoTime();
            final long endTimeInMillis = System.currentTimeMillis();

            if (tearDownForLoop != null) {
                try {
                    tearDownForLoop.invoke(instance);
                } catch (final Exception e) {
                    reportFailure(printStream, e, "Profiler loop teardown failed for method " + methodName + " at loop " + loopIndex);
                }
            }

            final SingleLoopStatistics loopStatistics = new SingleLoopStatistics(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano);
            loopStatistics.internalSample = methodStatistics;
            loopStatisticsList.add(loopStatistics);

            // A command can consume shutdownNow's interrupt before it returns. Never start
            // another delay in that case, even if the caller requested a very long one.
            if (cancelled.get()) {
                return;
            }

            if (loopDelay > 0 && loopIndex + 1 < loopNum) {
                try {
                    N.sleep(loopDelay);
                } catch (final RuntimeException e) {
                    // Every other failure inside the loop is caught, logged and recorded. An interrupted
                    // inter-loop delay used to escape here instead, killing the worker with no record of
                    // the loops it never ran - the report then showed a lower, silently truncated loop
                    // count. Restore the flag, report it, and end this thread's remaining loops.
                    if (e.getCause() instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }

                    reportFailure(printStream, e, "Profiler loop delay failed for " + methodName + " after loop " + loopIndex);

                    return;
                }
            }
        }
    }

    /**
     * Execute a single loop iteration for performance testing.
     *
     * @param instance the instance on which to invoke the setup/teardown methods, may be {@code null} for static methods
     * @param methodName the name of the method being profiled
     * @param invocation the invocation, already bound to this thread's argument so that no dispatch
     *        bookkeeping lands inside the measured window (see the comment at the timing call below)
     * @param reflective whether invocation uses Method.invoke and adds its own exception wrapper
     * @param setUpForMethod the setup method to be executed before the profiled method, may be {@code null}
     * @param tearDownForMethod the teardown method to be executed after the profiled method, may be {@code null}
     * @param printStream the PrintStream for output
     * @return the statistics for this single profiled invocation
     */
    private static MethodStatistics runLoop(final Object instance, final String methodName, final Invocation invocation, final boolean reflective,
            final Method setUpForMethod, final Method tearDownForMethod, final PrintStream printStream) {
        if (setUpForMethod != null) {
            try {
                setUpForMethod.invoke(instance);
            } catch (final Exception e) {
                reportFailure(printStream, e, "Profiler method setup failed for " + methodName);
            }
        }

        Throwable failure = null;
        final long startTimeInMillis = System.currentTimeMillis();
        final long startTimeInNano = System.nanoTime();
        final long endTimeInNano;
        final long endTimeInMillis;

        try {
            invocation.invoke();
        } catch (final Throwable e) { //NOSONAR - capture any failure of the profiled command, including an Error.
            failure = e;
        } finally {
            endTimeInNano = System.nanoTime();
            endTimeInMillis = System.currentTimeMillis();
        }

        if (failure != null) {
            // Unwrap only Method.invoke's wrapper. A command can itself throw an InvocationTargetException.
            if (reflective && failure instanceof InvocationTargetException ite) {
                failure = ite.getTargetException();
            }

            reportFailure(printStream, failure, "Profiled invocation failed for " + methodName);
        }

        if (tearDownForMethod != null) {
            try {
                tearDownForMethod.invoke(instance);
            } catch (final Exception e) {
                reportFailure(printStream, e, "Profiler method teardown failed for " + methodName);
            }
        }

        return new MethodStatistics(methodName, startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano, failure);
    }

    private static void reportFailure(final PrintStream output, final Throwable failure, final String context) {
        // User exceptions can throw from getMessage() or printStackTrace(). Keep a
        // broken diagnostic from aborting the worker before it records the sample.
        try {
            failure.printStackTrace(output);
            logger.warn(failure, context);
        } catch (final Throwable ignored) { //NOSONAR - diagnostics can fail with an Error just like the profiled command.
            // The original failure is still available from the recorded invocation.
        }
    }

    /**
     * Marks the given {@code method} accessible when it is non-{@code null} and not already accessible,
     * suppressing any accessibility failure.
     *
     * @param method the method to make accessible; ignored if {@code null}
     */
    @SuppressWarnings("deprecation")
    private static void setAccessibleIfNeeded(final Method method) {
        if (method != null && !method.isAccessible()) {
            ClassUtil.setAccessibleQuietly(method, true);
        }
    }

    /**
     * Resolves a no-argument method, preferring the target of a public virtual call.
     * @throws IllegalArgumentException if {@code instance} or {@code methodName} is {@code null}, or if no method with the specified name can be found
     */
    private static Method getMethod(final Object instance, final String methodName) throws IllegalArgumentException {
        N.checkArgNotNull(instance, cs.instance);
        N.checkArgNotNull(methodName, cs.methodName);

        final Class<?> instanceClass = instance.getClass();
        // A public interface default can coexist with a private superclass method of
        // the same name. Resolve the virtual call before inspecting private declarations.
        try {
            return instanceClass.getMethod(methodName);
        } catch (final NoSuchMethodException e) {
            // Fall through to declared methods, including nonpublic ones.
        }

        // An exact spelling in a base class beats a case-insensitive match in a subclass.
        Method firstAlias = null;
        for (Class<?> cls = instanceClass; cls != null; cls = cls.getSuperclass()) {
            // The invocation may change accessibility. Leave shared ClassUtil cache entries alone.
            final Method candidate = ClassUtil.lookupDeclaredMethod(cls, methodName);
            if (candidate != null) {
                if (candidate.getName().equals(methodName)) {
                    return candidate;
                }
                if (firstAlias == null) {
                    firstAlias = candidate;
                }
            }
        }

        if (firstAlias != null) {
            return firstAlias;
        }

        final Method inherited = ClassUtil.findMethodIgnoringCase(instanceClass.getMethods(), methodName, null);
        if (inherited == null) {
            throw new IllegalArgumentException("No method found by name: " + methodName);
        }
        return inherited;
    }

    /**
     * One profiled invocation, already bound to its thread's argument. Introduced so the
     * {@link Throwables.Runnable} entry points can call the command directly instead of reflecting on it:
     * {@link ClassUtil#getDeclaredMethod} only looks at methods <i>declared</i> by the class, so a
     * {@code Runnable} implementation that inherits {@code run()} from a superclass was rejected with
     * "No method found by name: run". Calling it directly also keeps {@code Method.invoke} dispatch out of
     * the measured window.
     */
    @FunctionalInterface
    private interface Invocation {
        /**
         * Invokes the profiled command with its bound argument.
         * @throws Throwable if the profiled invocation throws; the profiling loop records this failure
         */
        void invoke() throws Throwable; //NOSONAR - a profiled target may throw anything; recording it is the point
    }

    /**
     * Binds an invocation to one profiling thread's fixed argument. Resolved once per thread so that the
     * measured window contains nothing but the call itself.
     */
    @FunctionalInterface
    private interface InvocationFactory {
        Invocation forArg(Object arg);
    }

    /**
     * Invokes {@code method} reflectively; {@code InvocationTargetException} is left for {@code runLoop} to unwrap.
     *
     * @param instance the receiver, or {@code null} when {@code method} is static
     * @param method the method to invoke
     * @return a factory that binds one argument per thread and invokes {@code method} with it
     */
    private static InvocationFactory reflectiveInvocation(final Object instance, final Method method) {
        final boolean hasParameter = method.getParameterCount() > 0;

        return arg -> {
            // The argument array is built ONCE per thread. It must also be built explicitly rather than
            // relying on Method.invoke's varargs: an argument that is itself an Object[] would otherwise be
            // spread across several parameters instead of passed as the single argument it is.
            final Object[] invocationArgs = hasParameter ? new Object[] { arg } : N.EMPTY_OBJECT_ARRAY;

            return () -> method.invoke(instance, invocationArgs);
        };
    }

    private static volatile boolean suspended = false;

    /**
     * Makes subsequent runs execute a single invocation on one worker in one round.
     * Suspended runs skip the GC request, preparation delay and pauses between calls.
     * They still validate the command, individual counts and delays. They retain the
     * single sample and record failures normally.
     *
     * <p>This setting affects all callers in this JVM. Changing it leaves an active run's
     * rounds unchanged. Restore the previous state when using it temporarily.</p>
     *
     * <pre>{@code
     * boolean wasSuspended = Profiler.isSuspended();
     * Profiler.suspend();
     * try {
     *     java.util.concurrent.atomic.AtomicLong counter = new java.util.concurrent.atomic.AtomicLong();
     *     Profiler.run(4, 1000, 3, counter::incrementAndGet);
     *     // A suspended run increments counter once.
     * } finally {
     *     if (!wasSuspended) {
     *         Profiler.resume();
     *     }
     * }
     * }</pre>
     *
     * @see #resume()
     * @see #isSuspended()
     */
    public static void suspend() {
        suspended = true;
    }

    /**
     * Restores normal execution for subsequent runs in this JVM.
     *
     * @see #suspend()
     * @see #isSuspended()
     */
    public static void resume() {
        suspended = false;
    }

    /**
     * Returns the global setting used when a run starts.
     *
     * @return {@code true} if subsequent runs are restricted to one invocation
     * @see #suspend()
     * @see #resume()
     */
    public static boolean isSuspended() {
        return suspended;
    }

    /**
     * Pauses the caller unless profiling is suspended.
     * @throws UncheckedInterruptedException if the current thread is interrupted during the delay and profiling is not suspended
     */
    static void sleep(final long millis) throws UncheckedInterruptedException {
        if (suspended) {
            return;
        }

        N.sleep(millis);
    }

    /**
     * Timing and outcome shared by an individual method invocation and a group of invocations.
     * Millisecond timestamps locate the execution on the wall clock. Elapsed time uses the
     * nanosecond readings, which retain fractional milliseconds and have an arbitrary origin.
     *
     * <p>These values are mutable. Finish recording a sample before using it in an aggregate
     * or generating a report. Setting one time field leaves the other fields unchanged.</p>
     *
     * <pre>{@code
     * Profiler.Statistics sample = new Profiler.MethodStatistics("parse", 100, 102, 0, 2_500_000);
     * double elapsedMillis = sample.getElapsedTimeInMillis();  // 2.5
     * }</pre>
     *
     * @see MethodStatistics
     * @see LoopStatistics
     * @see MultiLoopsStatistics
     */
    public interface Statistics {

        /**
         * Returns the result recorded for this sample. The profiler records {@code null}
         * on a successful method call and the thrown {@link Throwable} on failure.
         * A caller may supply another success value. For a group, individual method
         * failures are available from {@link LoopStatistics#getAllFailedMethodStatisticsList()}.
         *
         * @return the recorded result, possibly {@code null}
         */
        Object getResult();

        /**
         * Records a result for this sample. This does not modify any nested samples.
         *
         * @param result a {@link Throwable} for a failed invocation, or a success value that may be {@code null}
         */
        void setResult(Object result);

        /**
         * Gets the start time in milliseconds since epoch.
         *
         * @return the start time in milliseconds
         */
        long getStartTimeInMillis();

        /**
         * Sets the start time in milliseconds since epoch.
         *
         * @param startTimeInMillis the start time in milliseconds since epoch
         */
        void setStartTimeInMillis(long startTimeInMillis);

        /**
         * Gets the end time in milliseconds since epoch.
         *
         * @return the end time in milliseconds since epoch
         */
        long getEndTimeInMillis();

        /**
         * Sets the end time in milliseconds since epoch.
         *
         * @param endTimeInMillis the end time in milliseconds since epoch
         */
        void setEndTimeInMillis(long endTimeInMillis);

        /**
         * Gets the start time in nanoseconds, as returned by {@link System#nanoTime()}.
         *
         * @return the start time in nanoseconds
         */
        long getStartTimeInNano();

        /**
         * Sets the start time in nanoseconds, as returned by {@link System#nanoTime()}.
         *
         * @param startTimeInNano the start time in nanoseconds
         */
        void setStartTimeInNano(long startTimeInNano);

        /**
         * Gets the end time in nanoseconds, as returned by {@link System#nanoTime()}.
         *
         * @return the end time in nanoseconds
         */
        long getEndTimeInNano();

        /**
         * Sets the end time in nanoseconds, as returned by {@link System#nanoTime()}.
         *
         * @param endTimeInNano the end time in nanoseconds
         */
        void setEndTimeInNano(long endTimeInNano);

        /**
         * Calculates and returns the elapsed time in milliseconds.
         * The value is derived from the nanosecond timestamps for sub-millisecond precision.
         *
         * @return the elapsed time in milliseconds (computed as
         *         {@code (endTimeInNano - startTimeInNano) / 1,000,000.0})
         */
        double getElapsedTimeInMillis();
    }

    /**
     * Interface for loop-level statistics, providing aggregate information
     * about multiple method executions within loops.
     *
     * @version $Revision: 0.8 $
     */
    public interface LoopStatistics extends Statistics {

        /**
         * Gets the distinct names of the methods that were executed, in the order they were first recorded.
         *
         * @return a new, never-{@code null} (possibly empty) list of method names without duplicates
         */
        List<String> getMethodNameList();

        /**
         * Returns the method execution with the minimum elapsed time across all tracked executions.
         *
         * @return the {@link MethodStatistics} with the smallest elapsed time,
         *         or {@code null} if no method executions have been recorded
         */
        MethodStatistics getMinElapsedTimeMethod();

        /**
         * Returns the method execution with the maximum elapsed time across all tracked executions.
         *
         * @return the {@link MethodStatistics} with the largest elapsed time,
         *         or {@code null} if no method executions have been recorded
         */
        MethodStatistics getMaxElapsedTimeMethod();

        /**
         * Gets the total elapsed time for all executions of the specified method.
         *
         * @param methodName the name of the method
         * @return the total elapsed time in milliseconds, or {@code 0} if the method was never executed
         */
        double getMethodTotalElapsedTimeInMillis(String methodName);

        /**
         * Gets the maximum elapsed time among all executions of the specified method.
         *
         * @param methodName the name of the method
         * @return the maximum elapsed time in milliseconds, or {@code 0} if the method was never executed
         */
        double getMethodMaxElapsedTimeInMillis(String methodName);

        /**
         * Gets the minimum elapsed time among all executions of the specified method.
         *
         * @param methodName the name of the method
         * @return the minimum elapsed time in milliseconds, or {@code 0} if the method was never executed
         */
        double getMethodMinElapsedTimeInMillis(String methodName);

        /**
         * Gets the average elapsed time for all executions of the specified method.
         *
         * @param methodName the name of the method
         * @return the average elapsed time in milliseconds, or {@code 0} if the method was never executed
         */
        double getMethodAverageElapsedTimeInMillis(String methodName);

        /**
         * Gets the total elapsed time summed over every recorded method execution, regardless of method name.
         *
         * @return the total elapsed time in milliseconds, or {@code 0} if nothing was recorded
         */
        double getTotalElapsedTimeInMillis();

        /**
         * Gets the number of times the specified method was invoked.
         *
         * @param methodName the name of the method
         * @return the invocation count, or {@code 0} if the method was never executed
         */
        int getMethodInvocationCount(String methodName);

        /**
         * Gets all statistics for executions of the specified method.
         *
         * @param methodName the name of the method
         * @return a new, never-{@code null} (possibly empty) list of the {@link MethodStatistics} recorded
         *         for {@code methodName}; modifying it does not affect this statistics object
         */
        List<MethodStatistics> getMethodStatisticsList(String methodName);

        /**
         * Gets statistics for the failed executions of the specified method, that is, those for which
         * {@link MethodStatistics#isFailed()} returns {@code true}.
         *
         * @param methodName the name of the method
         * @return a new, never-{@code null} (possibly empty) list of the failed {@link MethodStatistics}
         *         recorded for {@code methodName}
         */
        List<MethodStatistics> getFailedMethodStatisticsList(String methodName);

        /**
         * Gets all failed method executions across all methods.
         *
         * @return a new, never-{@code null} (possibly empty) list of every failed {@link MethodStatistics}
         *         recorded, in the order the executions were recorded
         */
        List<MethodStatistics> getAllFailedMethodStatisticsList();
    }

    /**
     * Abstract base class for statistics implementations.
     *
     * @version $Revision: 0.8 $
     */
    abstract static class AbstractStatistics implements Statistics {

        /** The start time in millis. */
        private long startTimeInMillis;

        /** The end time in millis. */
        private long endTimeInMillis;

        /** The start time in nano. */
        private long startTimeInNano;

        /** The end time in nano. */
        private long endTimeInNano;

        /** The execution result, or a captured failure. */
        private Object result;

        /**
         * Constructs an {@code AbstractStatistics} with all timing fields set to zero.
         */
        protected AbstractStatistics() {
            this(0, 0, 0, 0);
        }

        /**
         * Constructs an {@code AbstractStatistics} with the specified timing information.
         *
         * @param startTimeInMillis the start time in milliseconds since epoch
         * @param endTimeInMillis the end time in milliseconds since epoch
         * @param startTimeInNano the start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the end time in nanoseconds (from {@link System#nanoTime()})
         */
        protected AbstractStatistics(final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano, final long endTimeInNano) {
            this.startTimeInMillis = startTimeInMillis;
            this.endTimeInMillis = endTimeInMillis;
            this.startTimeInNano = startTimeInNano;
            this.endTimeInNano = endTimeInNano;
        }

        @Override
        public long getStartTimeInMillis() {
            return startTimeInMillis;
        }

        @Override
        public void setStartTimeInMillis(final long startTimeInMillis) {
            this.startTimeInMillis = startTimeInMillis;
        }

        @Override
        public long getEndTimeInMillis() {
            return endTimeInMillis;
        }

        @Override
        public void setEndTimeInMillis(final long endTimeInMillis) {
            this.endTimeInMillis = endTimeInMillis;
        }

        @Override
        public long getStartTimeInNano() {
            return startTimeInNano;
        }

        @Override
        public void setStartTimeInNano(final long startTimeInNano) {
            this.startTimeInNano = startTimeInNano;
        }

        @Override
        public long getEndTimeInNano() {
            return endTimeInNano;
        }

        @Override
        public void setEndTimeInNano(final long endTimeInNano) {
            this.endTimeInNano = endTimeInNano;
        }

        @Override
        public double getElapsedTimeInMillis() {
            return (endTimeInNano - startTimeInNano) / 1000000.0d; // convert to milliseconds.
        }

        @Override
        public Object getResult() {
            return result;
        }

        @Override
        public void setResult(final Object result) {
            this.result = result;
        }

        /**
         * Converts a time value in milliseconds since epoch to a formatted date-time string.
         *
         * @param timeInMillis the time in milliseconds since epoch
         * @return the formatted date-time string using {@code Dates.ISO_LOCAL_DATE_TIME_FORMAT}
         *         (e.g., {@code "2023-01-01T10:00:00"})
         */
        protected String timeToString(final long timeInMillis) {
            final Timestamp timestamp = Dates.createTimestamp(timeInMillis);
            return Dates.format(timestamp, Dates.ISO_LOCAL_DATE_TIME_FORMAT);
        }
    }

    /**
     * Statistics for individual method executions.
     * This class captures timing information and results for a single method call.
     *
     * @version $Revision: 0.8 $
     */
    public static class MethodStatistics extends AbstractStatistics {

        /** The method name. */
        private final String methodName;

        /**
         * Creates a new MethodStatistics instance with the specified method name.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * Profiler.MethodStatistics stats = new Profiler.MethodStatistics("sort");
         * int[] values = { 3, 1, 2 };
         * stats.setStartTimeInNano(System.nanoTime());
         * java.util.Arrays.sort(values);
         * stats.setEndTimeInNano(System.nanoTime());
         * double elapsed = stats.getElapsedTimeInMillis();
         * }</pre>
         *
         * @param methodName the name of the method; {@code null} is stored as the string {@code "null"}
         */
        public MethodStatistics(final String methodName) {
            this.methodName = String.valueOf(methodName);
        }

        /**
         * Creates a new MethodStatistics instance with timing information.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * int[] values = { 3, 1, 2 };
         * long startMillis = System.currentTimeMillis();
         * long startNano = System.nanoTime();
         * java.util.Arrays.sort(values);
         * long endNano = System.nanoTime();
         * long endMillis = System.currentTimeMillis();
         * Profiler.MethodStatistics stats = new Profiler.MethodStatistics("sort", startMillis, endMillis, startNano, endNano);
         * double elapsed = stats.getElapsedTimeInMillis();
         * }</pre>
         *
         * @param methodName the name of the method; {@code null} is stored as the string {@code "null"}
         * @param startTimeInMillis the start time in milliseconds since epoch
         * @param endTimeInMillis the end time in milliseconds since epoch
         * @param startTimeInNano the start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the end time in nanoseconds (from {@link System#nanoTime()})
         */
        public MethodStatistics(final String methodName, final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano,
                final long endTimeInNano) {
            this(methodName, startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano, null);
        }

        /**
         * Creates a new MethodStatistics instance with complete information.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * Throwable failure = null;
         * long startMillis = System.currentTimeMillis();
         * long startNano = System.nanoTime();
         * try {
         *     Integer.parseInt("invalid");
         * } catch (NumberFormatException ex) {
         *     failure = ex;
         * }
         * long endNano = System.nanoTime();
         * long endMillis = System.currentTimeMillis();
         * Profiler.MethodStatistics stats = new Profiler.MethodStatistics("parse", startMillis, endMillis, startNano, endNano, failure);
         * boolean failed = stats.isFailed();  // true
         * }</pre>
         *
         * @param methodName the name of the method; {@code null} is stored as the string {@code "null"}
         * @param startTimeInMillis the start time in milliseconds since epoch
         * @param endTimeInMillis the end time in milliseconds since epoch
         * @param startTimeInNano the start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the end time in nanoseconds (from {@link System#nanoTime()})
         * @param result the execution result ({@code null} for success, a {@link Throwable} instance for failure)
         */
        public MethodStatistics(final String methodName, final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano,
                final long endTimeInNano, final Object result) {
            super(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano);
            this.methodName = String.valueOf(methodName);
            super.setResult(result);
        }

        /**
         * Gets the name of the method that was executed. For runs started from a
         * {@link Throwables.Runnable}, this is the label passed to {@code Profiler.run(...)}
         * ({@code "run"} when no label was given).
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * Profiler.MethodStatistics sample = new Profiler.MethodStatistics("increment");
         * String name = sample.getMethodName();  // "increment"
         * }</pre>
         *
         * @return the method name; never {@code null} (a {@code null} name given to the constructor
         *         is stored as the string {@code "null"})
         */
        public String getMethodName() {
            return methodName;
        }

        /**
         * Returns the recorded result. A profiler run stores {@code null} on success and the
         * thrown exception or error on failure. A manually constructed sample may store
         * an arbitrary success value.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * Profiler.MethodStatistics sample = new Profiler.MethodStatistics("parse");
         * sample.setResult(new NumberFormatException("invalid"));
         * Object result = sample.getResult();  // the NumberFormatException
         * }</pre>
         *
         * @return the recorded result, possibly {@code null}
         */
        @Override
        public Object getResult() {
            return super.getResult();
        }

        /**
         * Sets the execution result for this method invocation.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * Profiler.MethodStatistics stats = new Profiler.MethodStatistics("test");
         * stats.setResult(new RuntimeException("simulated failure"));
         * boolean failed = stats.isFailed();  // true
         * }</pre>
         *
         * @param result the result to record, with any {@link Throwable} indicating failure
         */
        @Override
        public void setResult(final Object result) {
            super.setResult(result);
        }

        /**
         * Tests whether the recorded result is a {@link Throwable}. A successful invocation
         * made by the profiler has a {@code null} result. Manually supplied non-throwable
         * results also represent success.
         *
         * <pre>{@code
         * Profiler.MethodStatistics sample = new Profiler.MethodStatistics("parse");
         * sample.setResult(new IllegalArgumentException("invalid"));
         * boolean failed = sample.isFailed();  // true
         * sample.setResult(null);
         * boolean succeeded = !sample.isFailed();  // true
         * }</pre>
         *
         * @return {@code true} if the result is a {@code Throwable}, {@code false} otherwise
         */
        public boolean isFailed() {
            return getResult() instanceof Throwable;
        }

        /**
         * Returns a string representation of this method statistics.
         * Failed executions include the exception class and message. If rendering the
         * message fails, the result identifies the exception class alone.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * Profiler.MethodStatistics sample = new Profiler.MethodStatistics("parse");
         * sample.setResult(new NumberFormatException("invalid"));
         * String description = sample.toString();
         * }</pre>
         *
         * @return a string representation of the statistics
         */
        @Override
        public String toString() {
            final Object value = getResult();
            final String prefix = "method=" + methodName + ", startTime=" + timeToString(getStartTimeInMillis()) + ", endTime="
                    + timeToString(getEndTimeInMillis()) + ", result=";

            if (value instanceof Throwable failure) {
                try {
                    return prefix + ClassUtil.getSimpleClassName(failure.getClass()) + ": " + failure.getMessage() + ".";
                } catch (final Throwable ignored) { //NOSONAR - keep the report usable if a diagnostic throws.
                    return prefix + failure.getClass().getName() + " (message unavailable).";
                }
            }

            return prefix + value + ".";
        }
    }

    /** Keep the winning duration next to its sample. Re-reading a mutable timing can change the comparison. */
    private static final class Extremum implements Consumer<MethodStatistics> {
        private final boolean maximum;
        private MethodStatistics selected;
        private double duration;

        Extremum(final boolean maximum) {
            this.maximum = maximum;
        }

        @Override
        public void accept(final MethodStatistics method) {
            final double elapsed = method.getElapsedTimeInMillis();

            if (!Double.isNaN(elapsed) && (selected == null || (maximum ? elapsed > duration : elapsed < duration))) {
                selected = method;
                duration = elapsed;
            }
        }

        void acceptLoop(final LoopStatistics loop) {
            final MethodStatistics method = maximum ? loop.getMaxElapsedTimeMethod() : loop.getMinElapsedTimeMethod();

            if (method != null) {
                accept(method);
            }
        }
    }

    /** Almost all runs record one label, so defer the membership index until a second label appears. */
    private static final class MethodNames {
        private final List<String> names = new ArrayList<>(1);
        private Set<String> seen;

        void add(final String name) {
            if (names.isEmpty()) {
                names.add(name);
            } else if (seen == null) {
                if (!Objects.equals(names.getFirst(), name)) {
                    seen = new HashSet<>();
                    seen.add(names.getFirst());
                    seen.add(name);
                    names.add(name);
                }
            } else if (seen.add(name)) {
                names.add(name);
            }
        }
    }

    /**
     * Statistics for a single loop iteration, aggregating all {@link MethodStatistics} recorded
     * during that loop. Instances of this class are created internally by the profiler for each
     * loop iteration and are later aggregated into a {@link MultiLoopsStatistics}.
     */
    static class SingleLoopStatistics extends AbstractStatistics implements LoopStatistics {

        private List<MethodStatistics> methodStatisticsList;

        // A worker records exactly one invocation per loop. Keep it directly until a caller
        // requests the mutable list. Caller-supplied lists always retain their own identity.
        private MethodStatistics internalSample;

        /**
         * Constructs a new {@code SingleLoopStatistics}.
         */
        public SingleLoopStatistics() {
        }

        /**
         * Constructs a new {@code SingleLoopStatistics}.
         *
         * @param startTimeInMillis the start time in milliseconds since epoch
         * @param endTimeInMillis the end time in milliseconds since epoch
         * @param startTimeInNano the start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the end time in nanoseconds (from {@link System#nanoTime()})
         */
        public SingleLoopStatistics(final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano, final long endTimeInNano) {
            this(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano, null);
        }

        /**
         * Constructs a new {@code SingleLoopStatistics}.
         *
         * @param startTimeInMillis the start time in milliseconds since epoch
         * @param endTimeInMillis the end time in milliseconds since epoch
         * @param startTimeInNano the start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the end time in nanoseconds (from {@link System#nanoTime()})
         * @param methodStatisticsList the list of method statistics for this loop
         */
        public SingleLoopStatistics(final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano, final long endTimeInNano,
                final List<MethodStatistics> methodStatisticsList) {
            super(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano);
            this.methodStatisticsList = methodStatisticsList;
        }

        /**
         * {@inheritDoc}
         * <p>Names are returned in first-seen order for this loop; duplicates are omitted.</p>
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public List<String> getMethodNameList() throws NullPointerException {
            final MethodNames names = new MethodNames();
            visitMethods(method -> names.add(method.getMethodName()));
            return names.names;
        }

        private void visitMethods(final Consumer<MethodStatistics> visitor) {
            MethodStatistics method = internalSample;

            if (method == null) {
                if (methodStatisticsList == null) {
                    return;
                }

                if (methodStatisticsList.size() != 1) {
                    methodStatisticsList.forEach(visitor);
                    return;
                }

                method = methodStatisticsList.getFirst();
            }

            visitor.accept(method);
        }

        /**
         * Returns the list of all {@link MethodStatistics} recorded in this loop iteration.
         * Lazily initializes the list if it has not been set.
         *
         * @return a non-{@code null} (possibly empty) list of method statistics in this loop
         */
        public List<MethodStatistics> getMethodStatisticsList() {
            if (methodStatisticsList == null) {
                if (internalSample == null) {
                    methodStatisticsList = new ArrayList<>();
                } else {
                    methodStatisticsList = new ArrayList<>(1);
                    methodStatisticsList.add(internalSample);
                    internalSample = null;
                }
            }

            return methodStatisticsList;
        }

        /**
         * Sets the method statistics list.
         *
         * @param methodStatisticsList the new method statistics list
         */
        public void setMethodStatisticsList(final List<MethodStatistics> methodStatisticsList) {
            this.methodStatisticsList = methodStatisticsList;
            internalSample = null;
        }

        /**
         * Adds the method statistics to this loop's statistics list.
         *
         * @param methodStatistics the method statistics to add
         * @throws UnsupportedOperationException if the configured statistics list rejects insertion
         */
        public void addMethodStatistics(final MethodStatistics methodStatistics) throws UnsupportedOperationException {
            getMethodStatisticsList().add(methodStatistics);
        }

        /**
         * {@inheritDoc}
         * <p>Among all executions recorded in this single loop, returns the one with the largest elapsed time.
         * An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         * @throws NullPointerException if the stored method-statistics list contains a {@code null} entry
         */
        @Override
        public MethodStatistics getMaxElapsedTimeMethod() throws NullPointerException {
            final Extremum extremum = new Extremum(true);
            visitMethods(extremum);
            return extremum.selected;
        }

        /**
         * {@inheritDoc}
         * <p>Among all executions recorded in this single loop, returns the one with the smallest elapsed time.
         * An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         * @throws NullPointerException if the stored method-statistics list contains a {@code null} entry
         */
        @Override
        public MethodStatistics getMinElapsedTimeMethod() throws NullPointerException {
            final Extremum extremum = new Extremum(false);
            visitMethods(extremum);
            return extremum.selected;
        }

        /**
         * Gets the method total elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @param methodName the name of the method
         * @return the total elapsed time in milliseconds
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public double getMethodTotalElapsedTimeInMillis(final String methodName) throws NullPointerException {
            return elapsedTime(methodName, false, false);
        }

        private double elapsedTime(final String methodName, final boolean allMethods, final boolean average) {
            if (internalSample != null) {
                // A worker-created sample uses the numeric clock fields and always has a finite duration.
                return allMethods || internalSample.getMethodName().equals(methodName) ? internalSample.getElapsedTimeInMillis() : 0;
            }

            double total = 0;
            int count = 0;

            if (methodStatisticsList != null) {
                for (final MethodStatistics method : methodStatisticsList) {
                    if (allMethods || method.getMethodName().equals(methodName)) {
                        final double elapsed = method.getElapsedTimeInMillis();

                        if (!Double.isNaN(elapsed)) {
                            total += elapsed;
                            count++;
                        }
                    }
                }
            }

            return average && count > 0 ? total / count : total;
        }

        /**
         * Gets the method max elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @param methodName the name of the method
         * @return the maximum elapsed time in milliseconds, or {@code 0} if the method was never executed
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public double getMethodMaxElapsedTimeInMillis(final String methodName) throws NullPointerException {
            final double result = methodExtremumOrNaN(methodName, true);
            return Double.isNaN(result) ? 0 : result;
        }

        /**
         * Gets the method min elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @param methodName the name of the method
         * @return the minimum elapsed time in milliseconds, or {@code 0} if the method was never executed
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public double getMethodMinElapsedTimeInMillis(final String methodName) throws NullPointerException {
            final double result = methodExtremumOrNaN(methodName, false);
            return Double.isNaN(result) ? 0 : result;
        }

        // NaN marks "no measurement" so zero, negative values and both infinities are valid extrema.
        private double methodExtremumOrNaN(final String methodName, final boolean maximum) {
            if (internalSample != null) {
                return internalSample.getMethodName().equals(methodName) ? internalSample.getElapsedTimeInMillis() : Double.NaN;
            }

            double result = Double.NaN;
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    if (methodStatistics.getMethodName().equals(methodName)) {
                        final double elapsedTime = methodStatistics.getElapsedTimeInMillis();
                        if (!Double.isNaN(elapsedTime) && (Double.isNaN(result) || (maximum ? elapsedTime > result : elapsedTime < result))) {
                            result = elapsedTime;
                        }
                    }
                }
            }
            return result;
        }

        /**
         * Gets the method average elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded: the average is
         * taken over the other executions, and is {@code 0} if there are none.</p>
         *
         * @param methodName the name of the method
         * @return the average elapsed time in milliseconds
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public double getMethodAverageElapsedTimeInMillis(final String methodName) throws NullPointerException {
            return elapsedTime(methodName, false, true);
        }

        /**
         * {@inheritDoc}
         * <p>Sums the elapsed time of every method execution recorded in this single loop. An execution whose elapsed
         * time is {@code NaN} is ignored, as if it had not been recorded.</p>
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public double getTotalElapsedTimeInMillis() throws NullPointerException {
            return elapsedTime(null, true, false);
        }

        /**
         * {@inheritDoc}
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public int getMethodInvocationCount(final String methodName) throws NullPointerException {
            if (internalSample != null) {
                return internalSample.getMethodName().equals(methodName) ? 1 : 0;
            }

            int methodSize = 0;
            if (methodStatisticsList != null) {
                for (final MethodStatistics methodStatistics : methodStatisticsList) {
                    if (methodStatistics.getMethodName().equals(methodName)) {
                        methodSize++;
                    }
                }
            }
            return methodSize;
        }

        /**
         * {@inheritDoc}
         * <p>Returns the executions of {@code methodName} recorded in this single loop, in recording order.</p>
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public List<MethodStatistics> getMethodStatisticsList(final String methodName) throws NullPointerException {
            final int capacity = internalSample != null ? 1 : methodStatisticsList == null ? 0 : Math.min(methodStatisticsList.size(), 8);
            final List<MethodStatistics> result = new ArrayList<>(capacity);
            visitMethods(method -> {
                if (method.getMethodName().equals(methodName)) {
                    result.add(method);
                }
            });
            return result;
        }

        /**
         * {@inheritDoc}
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public List<MethodStatistics> getFailedMethodStatisticsList(final String methodName) throws NullPointerException {
            final List<MethodStatistics> result = new ArrayList<>();
            visitMethods(method -> {
                if (method.isFailed() && method.getMethodName().equals(methodName)) {
                    result.add(method);
                }
            });
            return result;
        }

        /**
         * {@inheritDoc}
         * @throws NullPointerException if the stored statistics list contains a {@code null} element
         */
        @Override
        public List<MethodStatistics> getAllFailedMethodStatisticsList() throws NullPointerException {
            final List<MethodStatistics> result = new ArrayList<>();
            visitMethods(method -> {
                if (method.isFailed()) {
                    result.add(method);
                }
            });
            return result;
        }
    }

    /**
     * Comprehensive statistics for multiple loops across multiple threads.
     * This class aggregates all loop statistics and provides methods to analyze
     * the overall performance test results, including percentile calculations
     * and various output formats.
     *
     * <p>Instances of this class are produced by the {@code Profiler.run(...)} methods and
     * represent the final test round. Use {@link #printResult()}, {@link #writeResult(Writer)},
     * {@link #writeHtmlResult(Writer)}, or {@link #writeXmlResult(Writer)} to render the
     * collected metrics.</p>
     *
     * <p>Groups may be nested. A group referenced twice contributes twice in list order.
     * A cycle through built-in groups causes aggregate queries and reports to throw
     * {@link IllegalStateException}. A subclass that inherits all {@link LoopStatistics}
     * queries is also a built-in group. Custom loops supply their own aggregate statistics.
     * Do not mutate a group or its samples during a query or report.</p>
     *
     * @see Profiler#run(int, int, int, Throwables.Runnable)
     */
    public static class MultiLoopsStatistics extends AbstractStatistics implements LoopStatistics {

        /** The Constant SEPARATOR_LINE. */
        private static final String SEPARATOR_LINE = "========================================================================================================================";

        /** The thread num. */
        private final int threadNum;

        /** The loop statistics list. */
        private List<LoopStatistics> loopStatisticsList;
        private int recordedSamples;

        private enum Aggregates {
            INHERITED, CUSTOM, CUSTOM_TOTAL, CUSTOM_COUNT
        }

        // Inherited queries can traverse nested groups directly. Treating a plain subclass
        // as an opaque loop would include its NaN samples in the average and recurse on cycles.
        // A real override must still supply its own statistics, even when called through a parent.
        private static final ClassValue<Aggregates> AGGREGATES = new ClassValue<>() {
            @Override
            protected Aggregates computeValue(final Class<?> cls) {
                Aggregates result = Aggregates.INHERITED;

                try {
                    for (final Method query : LoopStatistics.class.getDeclaredMethods()) {
                        if (cls.getMethod(query.getName(), query.getParameterTypes()).getDeclaringClass() != MultiLoopsStatistics.class) {
                            if (query.getName().equals("getMethodInvocationCount")) {
                                return Aggregates.CUSTOM_COUNT;
                            }

                            if (query.getName().equals("getMethodTotalElapsedTimeInMillis")) {
                                result = Aggregates.CUSTOM_TOTAL;
                            } else if (result == Aggregates.INHERITED) {
                                result = Aggregates.CUSTOM;
                            }
                        }
                    }
                } catch (final NoSuchMethodException | SecurityException | LinkageError e) {
                    // If inspection is unavailable, continue to dispatch through the public getters.
                    return Aggregates.CUSTOM;
                }

                return result;
            }
        };

        private static boolean isBuiltInGroup(final LoopStatistics loop) {
            return loop.getClass() == MultiLoopsStatistics.class
                    || (loop instanceof MultiLoopsStatistics && AGGREGATES.get(loop.getClass()) == Aggregates.INHERITED);
        }

        /**
         * Creates a round with the given start and end times and an empty list of invocations.
         * Add entries with {@link #addLoopStatistics(LoopStatistics)}.
         *
         * <pre>{@code
         * Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(100, 102, 0, 2_000_000, 1);
         * double elapsedMillis = stats.getElapsedTimeInMillis();  // 2.0
         * int samples = stats.getLoopStatisticsList().size();  // 0
         * }</pre>
         *
         * @param startTimeInMillis the overall start time in milliseconds since epoch
         * @param endTimeInMillis the overall end time in milliseconds since epoch
         * @param startTimeInNano the overall start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the overall end time in nanoseconds (from {@link System#nanoTime()})
         * @param threadNum the positive number of threads used in the test
         * @throws IllegalArgumentException if {@code threadNum} is not positive.
         */
        public MultiLoopsStatistics(final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano, final long endTimeInNano,
                final int threadNum) throws IllegalArgumentException {
            this(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano, threadNum, null);
        }

        /**
         * Creates a round backed by the supplied list. The list is retained directly,
         * including any restrictions on modification. A {@code null} list creates an empty
         * modifiable list.
         *
         * <pre>{@code
         * java.util.List<Profiler.LoopStatistics> loops = new java.util.ArrayList<>();
         * Profiler.MultiLoopsStatistics stats = new Profiler.MultiLoopsStatistics(100, 102, 0, 2_000_000, 1, loops);
         * boolean shared = stats.getLoopStatisticsList() == loops;  // true
         * }</pre>
         *
         * @param startTimeInMillis the overall start time in milliseconds since epoch
         * @param endTimeInMillis the overall end time in milliseconds since epoch
         * @param startTimeInNano the overall start time in nanoseconds (from {@link System#nanoTime()})
         * @param endTimeInNano the overall end time in nanoseconds (from {@link System#nanoTime()})
         * @param threadNum the positive number of threads used in the test
         * @param loopStatisticsList the list of loop statistics from all threads; {@code null} is treated as empty
         * @throws IllegalArgumentException if {@code threadNum} is not positive.
         */
        public MultiLoopsStatistics(final long startTimeInMillis, final long endTimeInMillis, final long startTimeInNano, final long endTimeInNano,
                final int threadNum, final List<LoopStatistics> loopStatisticsList) throws IllegalArgumentException {
            super(startTimeInMillis, endTimeInMillis, startTimeInNano, endTimeInNano);
            N.checkArgPositive(threadNum, cs.threadNum);

            this.threadNum = threadNum;
            this.loopStatisticsList = loopStatisticsList == null ? new ArrayList<>() : loopStatisticsList;
        }

        /**
         * Gets the number of threads used in the performance test.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * int workers = stats.getThreadNum();
         * }</pre>
         *
         * @return the thread count
         */
        public int getThreadNum() {
            return threadNum;
        }

        /**
         * Gets the distinct names of the methods that were executed across all loops and threads,
         * in the order they were first recorded.
         *
         * <p>Each name appears at most once. The returned list is a new, never-{@code null}
         * (possibly empty) snapshot; modifying it does not affect this statistics object.</p>
         *
         * @return a new list of distinct method names without duplicates
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public List<String> getMethodNameList() throws NullPointerException {
            final MethodNames names = new MethodNames();
            visitMethods(method -> names.add(method.getMethodName()), loop -> loop.getMethodNameList().forEach(names::add));
            return names.names;
        }

        private void visitMethods(final Consumer<MethodStatistics> visitor, final Consumer<LoopStatistics> customLoop) {
            visitLoops(loop -> {
                if (loop.getClass() == SingleLoopStatistics.class) {
                    ((SingleLoopStatistics) loop).visitMethods(visitor);
                } else {
                    customLoop.accept(loop);
                }
            });
        }

        private void visitLoops(final Consumer<LoopStatistics> visitor) {
            // Most runs are flat. Dispatch each loop directly, keeping aggregate frames
            // and cycle tracking off the per-sample path.
            for (final LoopStatistics loop : loopStatisticsList) {
                if (isBuiltInGroup(loop)) {
                    ((MultiLoopsStatistics) loop).collectLoops(this, () -> visitor, Consumer::accept, (parent, child) -> {
                        // A single visitor sees every leaf in order, so groups have no subtotal.
                    });
                } else {
                    visitor.accept(loop);
                }
            }
        }

        /**
         * Walks built-in groups without using the call stack. Totals must be combined group by group
         * because a NaN subtotal is skipped and each group's invocation count saturates separately.
         * Only active children have parent frames. Shared groups are visited again on later branches.
         */
        private <A> A collectLoops(final MultiLoopsStatistics enclosing, final Supplier<A> factory, final BiConsumer<A, LoopStatistics> add,
                final BiConsumer<A, A> merge) {
            record Parent<A>(MultiLoopsStatistics group, Iterator<LoopStatistics> remaining, A subtotal) {
            }

            if (this == enclosing) {
                throw new IllegalStateException("Cycle in profiler loop statistics");
            }

            MultiLoopsStatistics group = this;
            Iterator<LoopStatistics> remaining = loopStatisticsList.iterator();
            A subtotal = factory.get();
            IdentityHashMap<MultiLoopsStatistics, Parent<A>> parents = null;

            while (true) {
                if (remaining.hasNext()) {
                    final LoopStatistics loop = remaining.next();

                    // Subclasses may override any aggregate getter. Retain their public behavior.
                    if (!isBuiltInGroup(loop)) {
                        add.accept(subtotal, loop);
                        continue;
                    }

                    if (parents == null) {
                        parents = new IdentityHashMap<>();
                    }

                    final MultiLoopsStatistics child = (MultiLoopsStatistics) loop;
                    if (child == this || child == enclosing || parents.put(child, new Parent<>(group, remaining, subtotal)) != null) {
                        throw new IllegalStateException("Cycle in profiler loop statistics");
                    }

                    group = child;
                    remaining = child.loopStatisticsList.iterator();
                    subtotal = factory.get();
                } else if (group == this) {
                    return subtotal;
                } else {
                    final Parent<A> parent = parents.remove(group);
                    merge.accept(parent.subtotal(), subtotal);
                    group = parent.group();
                    remaining = parent.remaining();
                    subtotal = parent.subtotal();
                }
            }
        }

        /**
         * Returns the live list of loops. A run groups loops by worker submission order,
         * then by invocation order within each worker. Changes to the list affect subsequent
         * queries and reports. The list may be unmodifiable if supplied by the caller.
         *
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * for (Profiler.LoopStatistics loop : stats.getLoopStatisticsList()) {
         *     double elapsedMillis = loop.getElapsedTimeInMillis();
         * }
         * }</pre>
         *
         * @return the never-{@code null} (possibly empty) list of loop statistics from all threads
         */
        public List<LoopStatistics> getLoopStatisticsList() {
            return loopStatisticsList;
        }

        /**
         * Replaces the backing list without copying it. A {@code null} list creates a fresh,
         * empty, modifiable list. Keep entries non-null and avoid cycles between groups.
         *
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * java.util.List<Profiler.LoopStatistics> filtered = new java.util.ArrayList<>(stats.getLoopStatisticsList());
         * filtered.removeIf(loop -> loop.getElapsedTimeInMillis() >= 100);
         * stats.setLoopStatisticsList(filtered);
         * }</pre>
         *
         * @param loopStatisticsList the new loop statistics list; {@code null} is treated as empty
         */
        public void setLoopStatisticsList(final List<LoopStatistics> loopStatisticsList) {
            this.loopStatisticsList = loopStatisticsList == null ? new ArrayList<>() : loopStatisticsList;
            recordedSamples = 0;
        }

        /**
         * Appends an individual loop or a nested group. The group must not create a cycle.
         * The start and end times and worker count are unchanged.
         *
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * Profiler.MultiLoopsStatistics combined = new Profiler.MultiLoopsStatistics(
         *         stats.getStartTimeInMillis(), stats.getEndTimeInMillis(),
         *         stats.getStartTimeInNano(), stats.getEndTimeInNano(), stats.getThreadNum());
         * combined.addLoopStatistics(stats);
         * int calls = combined.getMethodInvocationCount("increment");
         * }</pre>
         *
         * @param loopStatistics the loop statistics to add; must not be {@code null}
         * @throws IllegalArgumentException if {@code loopStatistics} is {@code null}.
         * @throws UnsupportedOperationException if the configured statistics list rejects insertion
         */
        public void addLoopStatistics(final LoopStatistics loopStatistics) throws IllegalArgumentException, UnsupportedOperationException {
            getLoopStatisticsList().add(N.checkArgNotNull(loopStatistics, cs.loopStatistics));
        }

        /**
         * Returns the method execution with the maximum elapsed time across all loops and threads.
         *
         * <p>Compares each loop's own max-elapsed execution and returns the slowest among them.
         * An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @return the {@link MethodStatistics} with the largest elapsed time,
         *         or {@code null} if no method executions have been recorded
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public MethodStatistics getMaxElapsedTimeMethod() throws NullPointerException {
            final Extremum extremum = new Extremum(true);
            visitMethods(extremum, extremum::acceptLoop);
            return extremum.selected;
        }

        /**
         * Returns the method execution with the minimum elapsed time across all loops and threads.
         *
         * <p>Compares each loop's own min-elapsed execution and returns the fastest among them.
         * An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @return the {@link MethodStatistics} with the smallest elapsed time,
         *         or {@code null} if no method executions have been recorded
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public MethodStatistics getMinElapsedTimeMethod() throws NullPointerException {
            final Extremum extremum = new Extremum(false);
            visitMethods(extremum, extremum::acceptLoop);
            return extremum.selected;
        }

        /**
         * Gets the method total elapsed time in millis.
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * double totalMillis = stats.getMethodTotalElapsedTimeInMillis("increment");
         * }</pre>
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * @param methodName the name of the method
         * @return the total elapsed time in milliseconds
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public double getMethodTotalElapsedTimeInMillis(final String methodName) throws NullPointerException {
            return sumLoops(loop -> loop.getMethodTotalElapsedTimeInMillis(methodName));
        }

        /**
         * Gets the method max elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * double maxMillis = stats.getMethodMaxElapsedTimeInMillis("increment");
         * }</pre>
         *
         * @param methodName the name of the method
         * @return the maximum elapsed time in milliseconds, or {@code 0} if the method was never executed
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public double getMethodMaxElapsedTimeInMillis(final String methodName) throws NullPointerException {
            return methodExtremum(methodName, true);
        }

        /**
         * Gets the method min elapsed time in millis.
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded.</p>
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * double minMillis = stats.getMethodMinElapsedTimeInMillis("increment");
         * }</pre>
         *
         * @param methodName the name of the method
         * @return the minimum elapsed time in milliseconds, or {@code 0} if the method was never executed
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public double getMethodMinElapsedTimeInMillis(final String methodName) throws NullPointerException {
            return methodExtremum(methodName, false);
        }

        private double methodExtremum(final String methodName, final boolean maximum) {
            final double[] result = { Double.NaN };
            visitLoops(loop -> {
                final double value;

                if (loop.getClass() == SingleLoopStatistics.class) {
                    // The public zero for an absent or NaN-only method must not win over an actual measurement.
                    value = ((SingleLoopStatistics) loop).methodExtremumOrNaN(methodName, maximum);
                } else if (loop.getMethodInvocationCount(methodName) > 0) {
                    value = maximum ? loop.getMethodMaxElapsedTimeInMillis(methodName) : loop.getMethodMinElapsedTimeInMillis(methodName);
                } else {
                    return;
                }

                if (!Double.isNaN(value) && (Double.isNaN(result[0]) || (maximum ? value > result[0] : value < result[0]))) {
                    result[0] = value;
                }
            });
            return Double.isNaN(result[0]) ? 0 : result[0];
        }

        private static final ThreadLocal<AverageQuery> ACTIVE_AVERAGE = new ThreadLocal<>();

        private record AverageQuery(MultiLoopsStatistics group, String name, AverageQuery parent) {
            boolean contains(final MultiLoopsStatistics owner, final String methodName) {
                for (AverageQuery query = this; query != null; query = query.parent) {
                    if (query.group == owner && Objects.equals(query.name, methodName)) {
                        return true;
                    }
                }

                return false;
            }
        }

        /**
         * Returns the mean duration of all measurements for the named method. A built-in loop
         * excludes {@code NaN} measurements from both the total and the number of measurements.
         * A custom loop contributes its reported total and invocation count, unless its total
         * is {@code NaN}.
         *
         * <p>When a subclass overrides the method total or invocation count, this implementation
         * uses those getters just as an enclosing group does. An override that calls back
         * into this method for the same group and name gets the average of the underlying
         * loops, so it can use that value to compute its total.</p>
         *
         * <p><b>Usage Example:</b></p>
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * double averageMillis = stats.getMethodAverageElapsedTimeInMillis("increment");
         * }</pre>
         *
         * @param methodName the name of the method
         * @return the average elapsed time in milliseconds, or {@code 0} if there were no usable measurements
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public double getMethodAverageElapsedTimeInMillis(final String methodName) throws NullPointerException {
            final class Average {
                private double total;
                private long count;

                void add(final MethodStatistics method) {
                    if (method.getMethodName().equals(methodName)) {
                        final double elapsed = method.getElapsedTimeInMillis();

                        if (!Double.isNaN(elapsed)) {
                            total += elapsed;
                            count++;
                        }
                    }
                }

                void addLoop(final LoopStatistics loop) {
                    final double elapsed = loop.getMethodTotalElapsedTimeInMillis(methodName);

                    if (!Double.isNaN(elapsed)) {
                        total += elapsed;
                        count += loop.getMethodInvocationCount(methodName);
                    }
                }
            }

            final Average average = new Average();
            final Aggregates aggregates = getClass() == MultiLoopsStatistics.class ? Aggregates.INHERITED : AGGREGATES.get(getClass());

            if (aggregates == Aggregates.CUSTOM_COUNT || aggregates == Aggregates.CUSTOM_TOTAL) {
                final AverageQuery previous = ACTIVE_AVERAGE.get();

                if (previous != null && previous.contains(this, methodName)) {
                    visitMethods(average::add, average::addLoop);
                } else {
                    ACTIVE_AVERAGE.set(new AverageQuery(this, methodName, previous));
                    try {
                        average.addLoop(this);
                    } finally {
                        if (previous == null) {
                            ACTIVE_AVERAGE.remove();
                        } else {
                            ACTIVE_AVERAGE.set(previous);
                        }
                    }
                }
            } else {
                visitMethods(average::add, average::addLoop);
            }

            return average.count > 0 ? average.total / average.count : 0;
        }

        /**
         * Gets the total elapsed time of all recorded method executions across all loops and threads.
         *
         * <p>This is the sum of each loop's {@link LoopStatistics#getTotalElapsedTimeInMillis()},
         * not wall-clock time for the overall test (which may overlap concurrent threads).</p>
         *
         * <p>An execution whose elapsed time is {@code NaN} is ignored, as if it had not been recorded; so is a loop
         * whose own total is {@code NaN}.</p>
         *
         * @return the summed elapsed time in milliseconds, or {@code 0} if nothing was recorded
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public double getTotalElapsedTimeInMillis() throws NullPointerException {
            return sumLoops(LoopStatistics::getTotalElapsedTimeInMillis);
        }

        private double sumLoops(final ToDoubleFunction<LoopStatistics> elapsed) {
            class Total {
                double value;

                void add(final double time) {
                    if (!Double.isNaN(time)) {
                        value += time;
                    }
                }
            }

            return collectLoops(null, Total::new, (total, loop) -> total.add(elapsed.applyAsDouble(loop)), (parent, child) -> parent.add(child.value)).value;
        }

        /**
         * Gets the number of times the specified method was invoked across all loops and threads.
         * If the combined count across loops exceeds {@code int} bounds, the returned value saturates
         * at {@link Integer#MAX_VALUE} (or {@link Integer#MIN_VALUE}).
         *
         * @param methodName the name of the method
         * @return the total invocation count (saturated to {@code int} bounds), or {@code 0} if the method was never executed
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public int getMethodInvocationCount(final String methodName) throws NullPointerException {
            class Count {
                long value;

                int saturated() {
                    return Math.clamp(value, Integer.MIN_VALUE, Integer.MAX_VALUE);
                }
            }

            return collectLoops(null, Count::new, (count, loop) -> count.value += loop.getMethodInvocationCount(methodName),
                    (parent, child) -> parent.value += child.saturated()).saturated();
        }

        /**
         * Gets all statistics for executions of the specified method across all loops and threads.
         *
         * <p>Results from each loop are concatenated in loop order. The returned list is a new,
         * never-{@code null} (possibly empty) snapshot; modifying it does not affect this statistics object.</p>
         *
         * @param methodName the name of the method
         * @return a new list of the {@link MethodStatistics} recorded for {@code methodName}
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public List<MethodStatistics> getMethodStatisticsList(final String methodName) throws NullPointerException {
            final List<MethodStatistics> result = new ArrayList<>(Math.min(loopStatisticsList.size(), MAX_INITIAL_SAMPLES));
            visitMethods(method -> {
                if (method.getMethodName().equals(methodName)) {
                    result.add(method);
                }
            }, loop -> result.addAll(loop.getMethodStatisticsList(methodName)));
            return result;
        }

        /**
         * Gets statistics for the failed executions of the specified method across all loops and threads,
         * that is, those for which {@link MethodStatistics#isFailed()} returns {@code true}.
         *
         * <p>The returned list is a new, never-{@code null} (possibly empty) snapshot.</p>
         *
         * @param methodName the name of the method
         * @return a new list of the failed {@link MethodStatistics} recorded for {@code methodName}
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public List<MethodStatistics> getFailedMethodStatisticsList(final String methodName) throws NullPointerException {
            final List<MethodStatistics> result = new ArrayList<>();
            visitMethods(method -> {
                if (method.isFailed() && method.getMethodName().equals(methodName)) {
                    result.add(method);
                }
            }, loop -> result.addAll(loop.getFailedMethodStatisticsList(methodName)));
            return result;
        }

        /**
         * Gets all failed method executions across all methods, loops, and threads.
         *
         * <p>The returned list is a new, never-{@code null} (possibly empty) snapshot of every failed
         * {@link MethodStatistics}, in the order the executions were recorded within each loop.</p>
         *
         * @return a new list of every failed {@link MethodStatistics} recorded
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        @Override
        public List<MethodStatistics> getAllFailedMethodStatisticsList() throws NullPointerException {
            final List<MethodStatistics> result = new ArrayList<>();
            visitMethods(method -> {
                if (method.isFailed()) {
                    result.add(method);
                }
            }, loop -> result.addAll(loop.getAllFailedMethodStatisticsList()));
            return result;
        }

        /** The percentile cut-offs rendered by every report format, in the order they appear. */
        private static final double[] PERCENTILES = { 0.0001d, 0.001d, 0.01d, 0.1d, 0.2d, 0.5d, 0.8d, 0.9d, 0.99d, 0.999d, 0.9999d };

        /**
         * XML element names for {@link #PERCENTILES}, kept as literals rather than derived from the values:
         * {@code String.valueOf(0.0001d)} is {@code "1.0E-4"}, which would silently rename the first element.
         */
        private static final String[] PERCENTILE_XML_TAGS = { "_0.0001", "_0.001", "_0.01", "_0.1", "_0.2", "_0.5", "_0.8", "_0.9", "_0.99", "_0.999",
                "_0.9999" };

        /** All report formats share the same timing summaries, including any custom loop weights. */
        private record MethodSummary(double avgTime, double minTime, double maxTime, double[] percentiles) {
        }

        private static final class Samples {
            private final int capacity;
            private final int initialCapacity;
            private double firstTime;
            private long firstCount;
            private DoubleList times;
            private double total;
            private long count;

            Samples(final int capacity, final int recordedSamples) {
                this.capacity = capacity;
                initialCapacity = Math.min(capacity, Math.max(MAX_INITIAL_SAMPLES, recordedSamples));
            }

            // One sample, identical durations and empty rows need no sortable buffer. Delay
            // allocating it until a different duration appears, preserving the sign of zero.
            private void record(final double elapsed) {
                if (times == null) {
                    if (firstCount == 0 || Double.compare(firstTime, elapsed) == 0) {
                        firstTime = elapsed;
                        firstCount++;
                        return;
                    }

                    // A user-supplied list can represent millions of empty loops in constant
                    // space. Reserve a bounded prefix until there are actual samples to store.
                    final double[] values = new double[Math.max(initialCapacity, N.checkedResultSize(firstCount + 1))];
                    N.fill(values, 0, (int) firstCount, firstTime);
                    times = DoubleList.of(values, (int) firstCount);
                } else if (times.size() < capacity && capacity - times.size() <= (1 << 20)) {
                    // Reserve the remaining estimate in one copy when it needs at most 8 MiB
                    // of additional storage. Sparse groups keep normal geometric growth.
                    times.reserveIfFull(capacity);
                }

                times.add(elapsed);
            }

            void add(final MethodStatistics method) {
                final double elapsed = method.getElapsedTimeInMillis();

                if (!Double.isNaN(elapsed)) {
                    record(elapsed);
                    total += elapsed;
                    count++;
                }
            }

            // A custom loop can expose only a sample of its invocations. Use the exposed durations for
            // order statistics and the same weighted totals as getMethodAverageElapsedTimeInMillis.
            long addLoop(final LoopStatistics loop, final String name) {
                for (final MethodStatistics method : loop.getMethodStatisticsList(name)) {
                    final double elapsed = method.getElapsedTimeInMillis();

                    if (!Double.isNaN(elapsed)) {
                        record(elapsed);
                    }
                }

                final double elapsed = loop.getMethodTotalElapsedTimeInMillis(name);
                final int calls = loop.getMethodInvocationCount(name);

                if (!Double.isNaN(elapsed)) {
                    total += elapsed;
                    count += calls;
                }

                return calls;
            }

            MethodSummary summarize(final double average) {
                final double[] percentiles = new double[PERCENTILES.length];

                if (times == null) {
                    // A custom loop may advertise a method with no samples, which gets a row of zeros.
                    N.fill(percentiles, firstTime);
                    return new MethodSummary(firstCount == 0 ? 0 : average, firstTime, firstTime, percentiles);
                }

                times.sort();
                final int count = times.size();

                for (int i = 0; i < PERCENTILES.length; i++) {
                    // The report shows the fraction meeting or exceeding each threshold, slowest first.
                    percentiles[i] = times.get(count - 1 - (int) (count * PERCENTILES[i]));
                }

                return new MethodSummary(average, times.get(0), times.get(count - 1), percentiles);
            }
        }

        private record Report(Map<String, MethodSummary> summaries, List<MethodStatistics> failures, long calls) {
            String failureSummary() {
                final String rate = calls <= 0 ? "n/a" : errorRateFormat.get().format(failures.size() * 100D / calls) + "%";
                return failures.size() + " (" + rate + ")";
            }
        }

        private Report summarize() {
            final Map<String, MethodSummary> result = new LinkedHashMap<>();

            if (!isBuiltInGroup(this)) {
                // A subclass may override the public aggregate getters used to construct this report.
                for (final String name : getMethodNameList()) {
                    final List<MethodStatistics> methods = getMethodStatisticsList(name);
                    final Samples samples = new Samples(methods.size(), 0);

                    for (final MethodStatistics method : methods) {
                        samples.add(method);
                    }

                    result.put(name, samples.summarize(samples.firstCount == 0 ? 0 : getMethodAverageElapsedTimeInMillis(name)));
                }

                final List<MethodStatistics> failed = getAllFailedMethodStatisticsList();
                return new Report(result, failed, failed.isEmpty() ? 0 : getTotalCall(result.keySet()));
            }

            // Group once for all columns. Read failure status in the same pass, including calls
            // with no usable timing. They still belong in the failure-rate denominator.
            final Map<String, Samples> groups = new LinkedHashMap<>();
            final List<MethodStatistics> failed = new ArrayList<>();
            final long[] calls = { 0 };
            visitMethods(method -> {
                final String name = method.getMethodName();
                Samples samples = groups.get(name);

                if (samples == null) {
                    samples = new Samples(groups.isEmpty() ? loopStatisticsList.size() : 8, recordedSamples);
                    groups.put(name, samples);
                }

                samples.add(method);
                calls[0]++;
                if (method.isFailed()) {
                    failed.add(method);
                }
            }, loop -> {
                for (final String name : loop.getMethodNameList()) {
                    calls[0] += groups.computeIfAbsent(name, key -> new Samples(8, 0)).addLoop(loop, name);
                }

                final List<MethodStatistics> failures = loop.getAllFailedMethodStatisticsList();

                if (!failures.isEmpty()) {
                    failed.addAll(failures);
                }
            });

            for (final Map.Entry<String, Samples> group : groups.entrySet()) {
                final Samples samples = group.getValue();
                result.put(group.getKey(), samples.summarize(samples.count > 0 ? samples.total / samples.count : 0));
            }

            return new Report(result, failed, calls[0]);
        }

        /**
         * Gets the total number of recorded method invocations across all loops.
         *
         * @param names the distinct method names in a custom report
         * @return the total invocation count
         * @throws NullPointerException if a stored loop-statistics entry is {@code null}, or a loop contains a null method-statistics entry
         */
        private long getTotalCall(final Set<String> names) throws NullPointerException {
            if (AGGREGATES.get(getClass()) == Aggregates.CUSTOM_COUNT) {
                long total = 0;
                for (final String name : names) {
                    total += getMethodInvocationCount(name);
                }
                return total;
            }

            // The inherited count saturates per method. Sum the leaf counts directly to
            // retain the denominator even when one method has over Integer.MAX_VALUE calls.
            final long[] count = { 0 };
            visitMethods(method -> {
                Objects.requireNonNull(method);
                count[0]++;
            }, loop -> {
                for (final String name : loop.getMethodNameList()) {
                    count[0] += loop.getMethodInvocationCount(name);
                }
            });
            return count[0];
        }

        /**
         * Prints the round as a text table on {@link System#out}. Includes worker and loop
         * counts, start and end timestamps, the round duration, one row per method name and
         * details of failed invocations. The reported loop count is the recorded loop count
         * divided by the worker count, rounded down if a worker stopped early.
         *
         * <p>The round duration is {@link #getElapsedTimeInMillis()}. The sum of individual
         * invocation durations returned by {@link #getTotalElapsedTimeInMillis()} can be
         * larger when workers run concurrently.</p>
         *
         * <p>Each method row shows the average, minimum, maximum and eleven thresholds in
         * milliseconds, rounded to three decimal places. For a column labeled {@code X% >=},
         * sort the non-{@code NaN} durations from slowest to fastest and take the entry at
         * zero-based index {@code floor(count * X / 100)}. The 50% column gives the shorter
         * of the two middle durations for an even sample count. The 0.01% column is near the
         * slowest end and 99.99% is near the fastest. Ties and rounding to an observed sample
         * can make the fraction meeting or exceeding the threshold larger than the label.</p>
         *
         * <p>A method with no usable durations has a row of zeros. All recorded invocations,
         * including failures and those with a {@code NaN} duration, count toward the failure rate.</p>
         *
         * <p>Built-in loops supply one timing per invocation. Custom loops may expose only a subset
         * of their timings. Their reported totals and invocation counts contribute to the average
         * for each advertised method, while the available samples determine the other columns.</p>
         *
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * stats.printResult();
         * }</pre>
         *
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a loop or sample used by the report is {@code null}
         * @throws UncheckedIOException if the destination reports a write or flush failure
         * @see #writeResult(Writer)
         * @see #writeHtmlResult(Writer)
         * @see #writeXmlResult(Writer)
         */
        public void printResult() throws NullPointerException {
            writeResult(new ReportOutput(System.out)); //NOSONAR
        }

        /**
         * Writes the text report described by {@link #writeResult(Writer)} in UTF-8.
         * The stream is flushed on success and remains open.
         *
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
         * stats.writeResult(bytes);
         * String report = bytes.toString(java.nio.charset.StandardCharsets.UTF_8);
         * }</pre>
         *
         * @param output the destination stream
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a loop or sample used by the report is {@code null}
         * @throws UncheckedIOException if the destination reports a write or flush failure
         * @see #writeResult(Writer)
         */
        public void writeResult(final OutputStream output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeResult(new ReportOutput(output));
        }

        /**
         * Writes the same text table as {@link #printResult()}, including the round
         * duration, per-method thresholds and failed invocations.
         *
         * <p>The writer is flushed on success and remains open.</p>
         *
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * java.io.StringWriter text = new java.io.StringWriter();
         * stats.writeResult(text);
         * String report = text.toString();
         * }</pre>
         *
         * @param output the destination writer
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a loop or sample used by the report is {@code null}
         * @throws UncheckedIOException if the destination reports a write or flush failure
         * @see #writeResult(OutputStream)
         * @see #printResult()
         */
        public void writeResult(final Writer output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeResult(new ReportOutput(output));
        }

        // A PrintWriter wrapper silently discards IOExceptions from a caller's stream or writer.
        // Write through directly so report failures include their cause and leave the destination open.
        private static final class ReportOutput {
            private final Writer writer;

            ReportOutput(final Writer output) {
                writer = output;
            }

            ReportOutput(final OutputStream output) {
                // Wrap PrintStream with checkedOutput so OutputStreamWriter.flush() translates to a
                // single checkError() call instead of flushing the PrintStream twice.
                writer = IOUtil.newOutputStreamWriter(InternalUtil.checkedOutput(output));
            }

            void println() {
                println("");
            }

            void println(final Object line) {
                try {
                    writer.write(String.valueOf(line));
                    writer.write(System.lineSeparator());
                } catch (final IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }

            void flush() {
                try {
                    InternalUtil.flushWriter(writer);
                } catch (final IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }
        }

        private void writeResult(final ReportOutput output) {
            final Report report = summarize();
            final DecimalFormat timeFormat = elapsedTimeFormat.get();
            output.println();
            output.println(SEPARATOR_LINE);
            output.println("(unit: milliseconds)");
            output.println("threadNum=" + threadNum + "; loops=" + (loopStatisticsList.size() / threadNum));
            output.println("startTime: " + timeToString(getStartTimeInMillis()));
            output.println("endTime:   " + timeToString(getEndTimeInMillis()));
            output.println("totalElapsedTime: " + timeFormat.format(getElapsedTimeInMillis()));
            output.println();
            final String methodNameTitle = "<method name>";
            final Map<String, MethodSummary> summaries = report.summaries();
            int maxMethodNameLength = methodNameTitle.length();
            for (final String methodName : summaries.keySet()) {
                maxMethodNameLength = Math.max(maxMethodNameLength, String.valueOf(methodName).length());
            }
            output.println();
            maxMethodNameLength += 3;
            output.println(Strings.padEnd(methodNameTitle + ",  ", maxMethodNameLength)
                    + "|avg time|, |min time|, |max time|, |0.01% >=|, |0.1% >=|,  |1% >=|,    |10% >=|,   |20% >=|,   |50% >=|,   |80% >=|,   |90% >=|,   |99% >=|,   |99.9% >=|, |99.99% >=|");
            for (final Map.Entry<String, MethodSummary> entry : summaries.entrySet()) {
                final String methodName = entry.getKey();
                final MethodSummary summary = entry.getValue();
                final int minLen = 12;
                final StringBuilder line = new StringBuilder(Strings.padEnd(methodName + ",  ", maxMethodNameLength))
                        .append(Strings.padEnd(timeFormat.format(summary.avgTime()) + ",  ", minLen))
                        .append(Strings.padEnd(timeFormat.format(summary.minTime()) + ",  ", minLen))
                        .append(Strings.padEnd(timeFormat.format(summary.maxTime()) + ",  ", minLen));

                for (final double percentile : summary.percentiles()) {
                    line.append(Strings.padEnd(timeFormat.format(percentile) + ",  ", minLen));
                }

                output.println(line);
            }
            output.println();

            if (!report.failures().isEmpty()) {
                output.println();
                output.println("Errors:" + report.failureSummary());
                for (final MethodStatistics failure : report.failures()) {
                    output.println("--------------------------------------------------------------------------------");
                    // Call toString() explicitly so a null failure entry throws NPE consistently with HTML and XML reports.
                    output.println(failure.toString());
                }
            }

            output.println(SEPARATOR_LINE);
            output.flush();
        }

        /**
         * Writes the HTML report described by {@link #writeHtmlResult(Writer)} in UTF-8.
         * The stream is flushed on success and remains open.
         *
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
         * stats.writeHtmlResult(bytes);
         * String report = bytes.toString(java.nio.charset.StandardCharsets.UTF_8);
         * }</pre>
         *
         * @param output the destination stream
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a loop or sample used by the report is {@code null}
         * @throws UncheckedIOException if the destination reports a write or flush failure
         * @see #writeHtmlResult(Writer)
         */
        public void writeHtmlResult(final OutputStream output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeHtmlResult(new ReportOutput(output));
        }

        /**
         * Writes an HTML fragment with round metadata, a table of method timings and
         * details of failures. Method labels and error text are escaped as HTML.
         * The table uses the units and percentile rules of {@link #printResult()}.
         * A caller embedding the fragment in a page supplies the surrounding document.
         *
         * <p>The writer is flushed on success and remains open.</p>
         *
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * java.io.StringWriter text = new java.io.StringWriter();
         * stats.writeHtmlResult(text);
         * String report = text.toString();
         * }</pre>
         *
         * @param output the destination writer
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a loop or sample used by the report is {@code null}
         * @throws UncheckedIOException if the destination reports a write or flush failure
         * @see #writeHtmlResult(OutputStream)
         * @see #printResult()
         */
        public void writeHtmlResult(final Writer output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeHtmlResult(new ReportOutput(output));
        }

        private void writeHtmlResult(final ReportOutput output) {
            final Report report = summarize();
            final DecimalFormat timeFormat = elapsedTimeFormat.get();
            output.println("<hr/>");
            output.println("<br/>" + "(unit: milliseconds)"); //NOSONAR
            output.println("<br/>" + "threadNum=" + threadNum + "; loops=" + (loopStatisticsList.size() / threadNum));
            output.println("<br/>" + "startTime: " + timeToString(getStartTimeInMillis()));
            output.println("<br/>" + "endTime:   " + timeToString(getEndTimeInMillis()));
            output.println("<br/>" + "totalElapsedTime: " + timeFormat.format(getElapsedTimeInMillis()));
            output.println("<br/>"); //NOSONAR

            output.println("<br/>");
            output.println("<table width=\"1200\" border=\"1\">");
            output.println("<tr>");
            output.println("<th>method name</th>");
            output.println("<th>avg time</th>");
            output.println("<th>min time</th>");
            output.println("<th>max time</th>");
            output.println("<th>0.01% &gt;=</th>");
            output.println("<th>0.1% &gt;=</th>");
            output.println("<th>1% &gt;=</th>");
            output.println("<th>10% &gt;=</th>");
            output.println("<th>20% &gt;=</th>");
            output.println("<th>50% &gt;=</th>");
            output.println("<th>80% &gt;=</th>");
            output.println("<th>90% &gt;=</th>");
            output.println("<th>99% &gt;=</th>");
            output.println("<th>99.9% &gt;=</th>");
            output.println("<th>99.99% &gt;=</th>");
            output.println("</tr>");
            for (final Map.Entry<String, MethodSummary> entry : report.summaries().entrySet()) {
                final String methodName = entry.getKey();
                final MethodSummary summary = entry.getValue();
                output.println("<tr>");
                output.println("<td>" + EscapeUtil.escapeHtml4(methodName) + "</td>"); //NOSONAR
                output.println("<td>" + timeFormat.format(summary.avgTime()) + "</td>");
                output.println("<td>" + timeFormat.format(summary.minTime()) + "</td>");
                output.println("<td>" + timeFormat.format(summary.maxTime()) + "</td>");

                for (final double percentile : summary.percentiles()) {
                    output.println("<td>" + timeFormat.format(percentile) + "</td>");
                }

                output.println("</tr>");
            }
            output.println("</table>");

            if (!report.failures().isEmpty()) {
                output.println("<h4>Errors:" + report.failureSummary() + "</h4>");
                for (final MethodStatistics failure : report.failures()) {
                    output.println("<br/>--------------------------------------------------------------------------------");
                    output.println("<br/>" + EscapeUtil.escapeHtml4(failure.toString()));
                }
            }

            output.println("<hr/>");
            output.flush();
        }

        /**
         * Writes the XML report described by {@link #writeXmlResult(Writer)} in UTF-8.
         * The stream is flushed on success and remains open.
         *
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
         * stats.writeXmlResult(bytes);
         * String report = bytes.toString(java.nio.charset.StandardCharsets.UTF_8);
         * }</pre>
         *
         * @param output the destination stream
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a loop or sample used by the report is {@code null}
         * @throws UncheckedIOException if the destination reports a write or flush failure
         * @see #writeXmlResult(Writer)
         */
        public void writeXmlResult(final OutputStream output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeXmlResult(new ReportOutput(output));
        }

        /**
         * Writes an XML document rooted at {@code <result>}. Round metadata is followed by
         * a {@code <method name="...">} element for each method, then an optional
         * {@code <errors>} summary and one {@code <error>} per failure.
         *
         * <p>Timings are in milliseconds. Each method has {@code <avgTime>},
         * {@code <minTime>}, {@code <maxTime>} and eleven threshold elements.
         * A threshold name uses the fraction of executions, so {@code <_0.01>} represents
         * the 1% column of {@link #printResult()} and {@code <_0.5>} represents 50%.
         * Labels use XML 1.0 escaping with character references for tabs, line feeds and
         * carriage returns to preserve those characters in an attribute.</p>
         *
         * <p>The writer is flushed on success and remains open.</p>
         *
         * <pre>{@code
         * java.util.concurrent.atomic.LongAdder counter = new java.util.concurrent.atomic.LongAdder();
         * Profiler.MultiLoopsStatistics stats = Profiler.run(2, 100, 1, "increment", counter::increment);
         * java.io.StringWriter text = new java.io.StringWriter();
         * stats.writeXmlResult(text);
         * String report = text.toString();
         * }</pre>
         *
         * @param output the destination writer
         * @throws IllegalArgumentException if {@code output} is {@code null}
         * @throws IllegalStateException if the built-in loop groups form a cycle
         * @throws NullPointerException if a loop or sample used by the report is {@code null}
         * @throws UncheckedIOException if the destination reports a write or flush failure
         * @see #writeXmlResult(OutputStream)
         * @see #printResult()
         */
        public void writeXmlResult(final Writer output) throws IllegalArgumentException, NullPointerException {
            N.checkArgNotNull(output, cs.output);

            writeXmlResult(new ReportOutput(output));
        }

        private void writeXmlResult(final ReportOutput output) {
            final Report report = summarize();
            final DecimalFormat timeFormat = elapsedTimeFormat.get();
            output.println("<result>");
            output.println("<unit>milliseconds</unit>");
            output.println("<threadNum>" + threadNum + "</threadNum>");
            output.println("<loops>" + (loopStatisticsList.size() / threadNum) + "</loops>");
            output.println("<startTime>" + timeToString(getStartTimeInMillis()) + "</startTime>");
            output.println("<endTime>" + timeToString(getEndTimeInMillis()) + "</endTime>");
            output.println("<totalElapsedTime>" + timeFormat.format(getElapsedTimeInMillis()) + "</totalElapsedTime>");
            output.println();
            for (final Map.Entry<String, MethodSummary> entry : report.summaries().entrySet()) {
                final String methodName = entry.getKey();
                final MethodSummary summary = entry.getValue();
                // Literal XML attribute whitespace is normalized to spaces during parsing. Escape it only
                // after markup escaping so the character references preserve the original method label.
                final String escapedMethodName = String.valueOf(EscapeUtil.escapeXml10(methodName))
                        .replace("\t", "&#9;")
                        .replace("\n", "&#10;")
                        .replace("\r", "&#13;");
                output.println("<method name=\"" + escapedMethodName + "\">");
                output.println("<avgTime>" + timeFormat.format(summary.avgTime()) + "</avgTime>");
                output.println("<minTime>" + timeFormat.format(summary.minTime()) + "</minTime>");
                output.println("<maxTime>" + timeFormat.format(summary.maxTime()) + "</maxTime>");

                for (int i = 0; i < PERCENTILE_XML_TAGS.length; i++) {
                    // Element names keep their historical "_<cut-off>" spelling so existing consumers of this
                    // report still parse: "_" is a valid XML NameStartChar and "." a valid NameChar.
                    final String tag = PERCENTILE_XML_TAGS[i];
                    output.println("<" + tag + ">" + timeFormat.format(summary.percentiles()[i]) + "</" + tag + ">");
                }

                output.println("</method>");
            }

            if (!report.failures().isEmpty()) {
                output.println("<errors>" + report.failureSummary() + "</errors>");
                for (final MethodStatistics failure : report.failures()) {
                    output.println("<error>" + EscapeUtil.escapeXml10(failure.toString()) + "</error>");
                }
            }

            output.println("</result>");
            output.flush();
        }
    }
}
