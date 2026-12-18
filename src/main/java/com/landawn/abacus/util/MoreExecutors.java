/*
 * Copyright (C) 2007 The Guava Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */
package com.landawn.abacus.util;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Factory and utility methods for {@link java.util.concurrent.Executor}, {@link ExecutorService},
 * and {@link ThreadFactory}.
 *
 * <p>This class provides utilities for creating executor services that automatically shut down
 * when the JVM exits, preventing threads from keeping the JVM alive unnecessarily. The executors
 * created by this class use daemon threads and register shutdown hooks for graceful termination.
 * Only threads created after conversion use the replacement daemon thread factory; callers should
 * therefore convert an executor before submitting work.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ThreadPoolExecutor executor = new ThreadPoolExecutor(
 *     1, 1, 0L, TimeUnit.MILLISECONDS,
 *     new java.util.concurrent.LinkedBlockingQueue<Runnable>()
 * );
 * ExecutorService exitingExecutor = MoreExecutors.getExitingExecutorService(executor);
 * // The executor will now shut down automatically when the JVM exits
 * }</pre>
 *
 * <p>Note: This class is adapted from Google Guava.</p>
 *
 * @author Eric Fellheimer
 * @author Kyle Littlefield
 * @author Justin Mahoney
 */
public final class MoreExecutors {

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private MoreExecutors() {
        // utility class
    }

    /**
     * Converts the given ThreadPoolExecutor into an ExecutorService that exits when the JVM exits.
     * Uses a default termination timeout of 120 seconds.
     *
     * <p>This method performs the following actions:</p>
     * <ul>
     *   <li>Installs a thread factory that makes <i>subsequently created</i> threads daemon threads; worker
     *       threads the executor has already started are unaffected and will still keep the JVM alive, so
     *       convert the executor before submitting any work</li>
     *   <li>Wraps it in an unconfigurable executor service</li>
     *   <li>Registers a shutdown hook to terminate the executor on JVM exit</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ThreadPoolExecutor threadPool = new ThreadPoolExecutor(
     *     5, 10, 60L, TimeUnit.SECONDS,
     *     new LinkedBlockingQueue<>()
     * );
     * ExecutorService exitingService = MoreExecutors.getExitingExecutorService(threadPool);
     * }</pre>
     *
     * @param executor the executor to modify
     * @return an unconfigurable ExecutorService that shuts down on JVM exit, provided all of its threads were
     *         created after this call
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws IllegalStateException if the virtual machine is already in the process of shutting down, so the
     *         shutdown hook cannot be registered.
     * @see #getExitingExecutorService(ThreadPoolExecutor, long, TimeUnit)
     */
    public static ExecutorService getExitingExecutorService(final ThreadPoolExecutor executor) throws IllegalArgumentException, IllegalStateException {
        return getExitingExecutorService(executor, 120, TimeUnit.SECONDS);
    }

    /**
     * Converts the given ThreadPoolExecutor into an ExecutorService that exits when the JVM exits,
     * with a custom termination timeout.
     *
     * <p>This method performs the following actions:</p>
     * <ul>
     *   <li>Installs a thread factory that makes <i>subsequently created</i> threads daemon threads; worker
     *       threads the executor has already started are unaffected and will still keep the JVM alive, so
     *       convert the executor before submitting any work</li>
     *   <li>Wraps it in an unconfigurable executor service</li>
     *   <li>Registers a shutdown hook to terminate the executor on JVM exit</li>
     * </ul>
     *
     * <p>The shutdown hook will call {@code shutdown()} on the executor and then wait up to
     * the specified timeout for termination. If the executor doesn't terminate within
     * the timeout, the shutdown hook will exit anyway.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ThreadPoolExecutor threadPool = new ThreadPoolExecutor(
     *     1, 1, 0L, TimeUnit.MILLISECONDS,
     *     new java.util.concurrent.LinkedBlockingQueue<Runnable>()
     * );
     * ExecutorService exitingService = MoreExecutors.getExitingExecutorService(
     *     threadPool, 30, TimeUnit.SECONDS
     * );
     * }</pre>
     *
     * <p>If installation or shutdown hook registration fails, this method attempts to restore the
     * original thread factory. A distinct rollback failure is suppressed on the original exception.
     * Avoid reconfiguring the executor concurrently.</p>
     *
     * @param executor the executor to modify
     * @param terminationTimeout the maximum time to wait for the executor to terminate
     * @param timeUnit the time unit for the termination timeout
     * @return an unconfigurable ExecutorService that shuts down on JVM exit, provided all of its threads were
     *         created after this call
     * @throws IllegalArgumentException if {@code executor} or {@code timeUnit} is {@code null}, or
     *         {@code terminationTimeout} is negative.
     * @throws IllegalStateException if the virtual machine is already in the process of shutting down, so the
     *         shutdown hook cannot be registered.
     */
    public static ExecutorService getExitingExecutorService(final ThreadPoolExecutor executor, final long terminationTimeout, final TimeUnit timeUnit)
            throws IllegalArgumentException, IllegalStateException {
        return exitingService(executor, terminationTimeout, timeUnit, Executors::unconfigurableExecutorService);
    }

    /**
     * Converts the given ScheduledThreadPoolExecutor into a ScheduledExecutorService that exits
     * when the JVM exits. Uses a default termination timeout of 120 seconds.
     *
     * <p>This method performs the following actions:</p>
     * <ul>
     *   <li>Installs a thread factory that makes <i>subsequently created</i> threads daemon threads; worker
     *       threads the executor has already started are unaffected and will still keep the JVM alive, so
     *       convert the executor before submitting any work</li>
     *   <li>Wraps it in an unconfigurable scheduled executor service</li>
     *   <li>Registers a shutdown hook to terminate the executor on JVM exit</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(3);
     * ScheduledExecutorService exitingScheduler =
     *     MoreExecutors.getExitingScheduledExecutorService(scheduler);
     * }</pre>
     *
     * @param executor the scheduled executor to modify
     * @return an unconfigurable ScheduledExecutorService that shuts down on JVM exit, provided all of its
     *         threads were created after this call
     * @throws IllegalArgumentException if {@code executor} is {@code null}.
     * @throws IllegalStateException if the virtual machine is already in the process of shutting down, so the
     *         shutdown hook cannot be registered.
     * @see #getExitingScheduledExecutorService(ScheduledThreadPoolExecutor, long, TimeUnit)
     */
    public static ScheduledExecutorService getExitingScheduledExecutorService(final ScheduledThreadPoolExecutor executor)
            throws IllegalArgumentException, IllegalStateException {
        return getExitingScheduledExecutorService(executor, 120, TimeUnit.SECONDS);
    }

    /**
     * Converts the given ScheduledThreadPoolExecutor into a ScheduledExecutorService that exits
     * when the JVM exits, with a custom termination timeout.
     *
     * <p>This method performs the following actions:</p>
     * <ul>
     *   <li>Installs a thread factory that makes <i>subsequently created</i> threads daemon threads; worker
     *       threads the executor has already started are unaffected and will still keep the JVM alive, so
     *       convert the executor before submitting any work</li>
     *   <li>Wraps it in an unconfigurable scheduled executor service</li>
     *   <li>Registers a shutdown hook to terminate the executor on JVM exit</li>
     * </ul>
     *
     * <p>The shutdown hook will call {@code shutdown()} on the executor and then wait up to
     * the specified timeout for termination. If the executor doesn't terminate within
     * the timeout, the shutdown hook will exit anyway.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(3);
     * ScheduledExecutorService exitingScheduler =
     *     MoreExecutors.getExitingScheduledExecutorService(scheduler, 30, TimeUnit.SECONDS);
     * }</pre>
     *
     * <p>If installation or shutdown hook registration fails, this method attempts to restore the
     * original thread factory. A distinct rollback failure is suppressed on the original exception.
     * Avoid reconfiguring the executor concurrently.</p>
     *
     * @param executor the scheduled executor to modify
     * @param terminationTimeout the maximum time to wait for the executor to terminate
     * @param timeUnit the time unit for the termination timeout
     * @return an unconfigurable ScheduledExecutorService that shuts down on JVM exit, provided all of its
     *         threads were created after this call
     * @throws IllegalArgumentException if {@code executor} or {@code timeUnit} is {@code null}, or
     *         {@code terminationTimeout} is negative.
     * @throws IllegalStateException if the virtual machine is already in the process of shutting down, so the
     *         shutdown hook cannot be registered.
     */
    public static ScheduledExecutorService getExitingScheduledExecutorService(final ScheduledThreadPoolExecutor executor, final long terminationTimeout,
            final TimeUnit timeUnit) throws IllegalArgumentException, IllegalStateException {
        return exitingService(executor, terminationTimeout, timeUnit, Executors::unconfigurableScheduledExecutorService);
    }

    private static <E extends ThreadPoolExecutor, S extends ExecutorService> S exitingService(final E executor, final long terminationTimeout,
            final TimeUnit timeUnit, final Function<E, S> wrap) {
        N.checkArgNotNull(executor, cs.executor);
        N.checkArgNotNegative(terminationTimeout, cs.terminationTimeout);
        N.checkArgNotNull(timeUnit, cs.timeUnit);

        final ThreadFactory originalThreadFactory = executor.getThreadFactory();
        final ThreadFactory daemonThreadFactory = daemonThreadFactory(originalThreadFactory);

        try {
            executor.setThreadFactory(daemonThreadFactory);
            final S service = wrap.apply(executor);
            addDelayedShutdownHook(service, terminationTimeout, timeUnit);
            return service;
        } catch (final RuntimeException | Error e) {
            final Throwable rollback = restoreThreadFactory(executor, daemonThreadFactory, originalThreadFactory);
            if (rollback != null && rollback != e) {
                e.addSuppressed(rollback);
            }
            throw e;
        }
    }

    /**
     * Adds a shutdown hook that will attempt to shut down the given ExecutorService when the JVM exits.
     *
     * <p>The shutdown hook will:</p>
     * <ol>
     *   <li>Call {@code shutdown()} on the executor service</li>
     *   <li>Wait up to the specified timeout for the service to terminate</li>
     *   <li>Exit regardless of whether termination completed</li>
     * </ol>
     *
     * <p>The hook retains a reference to the service until JVM shutdown. Use it for
     * application-wide services. Logging from a shutdown hook may fail if the logging
     * system has already shut down.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ExecutorService service = Executors.newFixedThreadPool(5);
     * MoreExecutors.addDelayedShutdownHook(service, 60, TimeUnit.SECONDS);
     * }</pre>
     *
     * @param service the executor service to shut down on JVM exit
     * @param terminationTimeout the maximum time to wait for the executor to terminate
     * @param timeUnit the time unit for the termination timeout
     * @throws IllegalArgumentException if {@code service} or {@code timeUnit} is {@code null}, or
     *         {@code terminationTimeout} is negative.
     * @throws IllegalStateException if the virtual machine is already in the process of shutting down, so the
     *         shutdown hook cannot be registered.
     */
    public static void addDelayedShutdownHook(final ExecutorService service, final long terminationTimeout, final TimeUnit timeUnit)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(service, cs.service);
        N.checkArgNotNegative(terminationTimeout, cs.terminationTimeout);
        N.checkArgNotNull(timeUnit, cs.timeUnit);

        // Naming a hook must not invoke arbitrary executor toString() or hashCode() implementations.
        addShutdownHook(newThread("DelayedShutdownHook-for-" + Objects.toIdentityString(service), () -> {
            try {
                service.shutdown();
                //noinspection ResultOfMethodCallIgnored
                service.awaitTermination(terminationTimeout, timeUnit);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
    }

    /**
     * Adds a shutdown hook thread to the runtime.
     * This is a package-private utility method.
     *
     * @param hook the thread to add as a shutdown hook
     * @throws SecurityException if a security manager is installed and denies the
     *         {@code RuntimePermission("shutdownHooks")} needed to register shutdown hooks
     * @throws IllegalStateException if the virtual machine is already shutting down
     * @throws IllegalArgumentException if {@code hook} has already been registered or started
     */
    static void addShutdownHook(final Thread hook) throws SecurityException, IllegalStateException, IllegalArgumentException {
        Runtime.getRuntime().addShutdownHook(hook);
    }

    private static ThreadFactory daemonThreadFactory(final ThreadFactory original) {
        return r -> {
            N.checkArgNotNull(r, cs.r);
            final Thread worker = original.newThread(r);

            // A ThreadFactory may decline a request by returning null.
            if (worker != null) {
                worker.setDaemon(true);
            }

            return worker;
        };
    }

    // A custom setter can install the new factory before failing. Roll it back only if
    // it is still installed, leaving any intervening change by the caller alone.
    static Throwable restoreThreadFactory(final ThreadPoolExecutor executor, final ThreadFactory installed, final ThreadFactory original) {
        try {
            if (executor.getThreadFactory() == installed) {
                executor.setThreadFactory(original);
            }

            return null;
        } catch (final RuntimeException | Error rollback) {
            return rollback;
        }
    }

    /**
     * Creates a new thread with the specified name and runnable.
     * This package-private utility creates shutdown hooks and shared workers. Either can outlive
     * the caller, so it must not copy the caller's inheritable thread-local values.
     *
     * @param name the desired name for the thread
     * @param runnable the runnable to execute in the thread
     * @return a new thread configured with the given name and runnable
     * @throws IllegalArgumentException if {@code name} or {@code runnable} is {@code null}.
     */
    static Thread newThread(final String name, final Runnable runnable) throws IllegalArgumentException {
        N.checkArgNotNull(name, cs.name);
        N.checkArgNotNull(runnable, cs.runnable);

        return Thread.ofPlatform().name(name).daemon(false).priority(Thread.NORM_PRIORITY).inheritInheritableThreadLocals(false).unstarted(runnable);
    }
}
