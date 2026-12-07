/*
 * Copyright (C) 2019 HaiYang Li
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

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import com.landawn.abacus.annotation.Internal;

/**
 * Utility class providing access to Android-specific executors or fallback executors
 * when Android's {@code AsyncTask} executors are unavailable.
 *
 * <p>This class automatically detects whether it is running on Android and provides
 * access to Android's {@code AsyncTask} executors if available. On non-Android platforms,
 * or on Android platforms where {@code android.os.AsyncTask} or its {@code SERIAL_EXECUTOR} /
 * {@code THREAD_POOL_EXECUTOR} fields are unavailable or {@code null}, it provides equivalent
 * fallback executors using standard Java concurrency utilities: a single-threaded executor for
 * serial execution and a fixed-size thread pool (sized to {@link IOUtil#CPU_CORES CPU_CORES})
 * for parallel execution. The fallback executors use daemon worker threads so that idle
 * framework executors do not keep an otherwise-finished JVM alive.</p>
 *
 * <p>When fallback executors are created, a JVM shutdown hook is registered to gracefully
 * terminate the created executors on JVM exit. If this class is first initialized during
 * JVM shutdown, registration is no longer possible and the daemon executors remain usable
 * without a hook. A shutdown hook submitting work must await it before returning, since
 * daemon workers do not delay JVM exit.</p>
 *
 * <p>This class is marked {@link Internal} and is intended for framework use only.
 * It cannot be instantiated.</p>
 */
@Internal
public final class AndroidUtil {

    private static final Executor SERIAL_EXECUTOR;

    private static final Executor TP_EXECUTOR;

    static {
        Executor serial = null;
        Executor tp = null;

        if (IOUtil.IS_PLATFORM_ANDROID) {
            try {
                final Class<?> asyncTaskClass = Class.forName("android.os.AsyncTask");
                serial = (Executor) asyncTaskClass.getField("SERIAL_EXECUTOR").get(null); // android.os.AsyncTask.SERIAL_EXECUTOR;
                tp = (Executor) asyncTaskClass.getField("THREAD_POOL_EXECUTOR").get(null); // android.os.AsyncTask.THREAD_POOL_EXECUTOR;
            } catch (final ClassNotFoundException | IllegalArgumentException | IllegalAccessException | NoSuchFieldException | SecurityException ignored) {
                // Fall back to standard daemon executors if android.os.AsyncTask is unavailable.
            }
        }

        if (serial != null && tp != null) {
            SERIAL_EXECUTOR = serial;
            TP_EXECUTOR = tp;
        } else {
            // Wrap a single default factory instead of creating one per thread: every
            // Executors.defaultThreadFactory() call allocates a fresh factory that takes the next
            // JVM-wide pool number and starts its own thread counter, which would name every worker
            // pool-N-thread-1 under a different N and shift the names of unrelated pools.
            final ThreadFactory daemonThreadFactory = new ThreadFactory() {
                private final ThreadFactory delegate = Executors.defaultThreadFactory();

                @Override
                public Thread newThread(final Runnable runnable) {
                    final Thread thread = delegate.newThread(runnable);
                    thread.setDaemon(true);
                    return thread;
                }
            };
            final ExecutorService serialExecutor = Executors.newSingleThreadExecutor(daemonThreadFactory);
            final ExecutorService tpExecutor = Executors.newFixedThreadPool(Math.max(1, IOUtil.CPU_CORES), daemonThreadFactory);

            SERIAL_EXECUTOR = serialExecutor;
            TP_EXECUTOR = tpExecutor;

            final Thread shutdownHook = new Thread(() -> {
                serialExecutor.shutdown();
                tpExecutor.shutdown();

                boolean interrupted = false;
                try {
                    if (!serialExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                        serialExecutor.shutdownNow();
                    }
                } catch (final InterruptedException e) {
                    interrupted = true;
                    serialExecutor.shutdownNow();
                }

                try {
                    if (interrupted || !tpExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                        tpExecutor.shutdownNow();
                    }
                } catch (final InterruptedException e) {
                    interrupted = true;
                    tpExecutor.shutdownNow();
                }

                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            });

            try {
                Runtime.getRuntime().addShutdownHook(shutdownHook);
            } catch (final IllegalStateException ignored) {
                // First use may occur from another shutdown hook. The fallback workers are daemon
                // threads, so a missing cleanup hook must not make this class fail initialization.
            }
        }
    }

    /**
     * Private constructor. This class is not instantiable.
     */
    private AndroidUtil() {
        // utility class;
    }

    /**
     * Returns a serial executor that executes tasks one at a time in serial order.
     *
     * <p>On Android platforms where {@code android.os.AsyncTask} and its executor fields are available,
     * this returns {@code AsyncTask.SERIAL_EXECUTOR}. Otherwise (on non-Android platforms, or on Android
     * when {@code AsyncTask} is unavailable), this returns a single-threaded fallback executor whose
     * worker is a daemon thread.</p>
     *
     * <p>This executor is useful when tasks must be executed sequentially and
     * thread safety is a concern.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Executor serialExecutor = AndroidUtil.getSerialExecutor();
     * serialExecutor.execute(() -> {
     *     // Task executed serially
     * });
     * }</pre>
     *
     * @return a serial executor instance
     */
    @Internal
    public static Executor getSerialExecutor() {
        return SERIAL_EXECUTOR;
    }

    /**
     * Returns a thread pool executor suitable for parallel task execution.
     *
     * <p>On Android platforms where {@code android.os.AsyncTask} and its executor fields are available,
     * this returns {@code AsyncTask.THREAD_POOL_EXECUTOR}. Otherwise (on non-Android platforms, or on
     * Android when {@code AsyncTask} is unavailable), this returns a fixed-size fallback thread pool
     * with one daemon worker thread per available CPU core ({@code IOUtil.CPU_CORES}), and at least one thread.</p>
     *
     * <p>This executor is suitable for CPU-bound parallel tasks that can benefit
     * from multi-core execution.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Executor threadPool = AndroidUtil.getThreadPoolExecutor();
     * threadPool.execute(() -> {
     *     // Task executed in parallel thread pool
     * });
     * }</pre>
     *
     * @return a thread pool executor instance
     */
    @Internal
    public static Executor getThreadPoolExecutor() {
        return TP_EXECUTOR;
    }

}
