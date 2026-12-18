package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class AndroidUtilTest extends TestBase {

    @Test
    public void fallbackExecutorsCanBeInitializedDuringJvmShutdown() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(IOUtil.IS_PLATFORM_ANDROID);

        final String javaBin = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        final Path outputFile = Files.createTempFile("android-executor-shutdown-", ".log");
        Process process = null;

        try {
            process = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"), FallbackShutdownProbe.class.getName()).redirectErrorStream(true)
                    .redirectOutput(outputFile.toFile())
                    .start();

            try {
                Assertions.assertTrue(process.waitFor(30, TimeUnit.SECONDS), "shutdown probe did not exit");
                final String output = Files.readString(outputFile, StandardCharsets.UTF_8);
                Assertions.assertEquals(0, process.exitValue(), output);
                Assertions.assertTrue(output.contains("PROBE serial=true pool=true"), output);
            } finally {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        } finally {
            if (process == null || !process.isAlive()) {
                Files.deleteIfExists(outputFile);
            } else {
                outputFile.toFile().deleteOnExit();
            }
        }
    }

    public static final class FallbackShutdownProbe {
        public static void main(final String[] args) {
            // Initialize platform detection before shutdown to isolate AndroidUtil's first use.
            if (IOUtil.IS_PLATFORM_ANDROID) {
                throw new IllegalStateException("This probe requires the fallback executors");
            }

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    final boolean serial = CompletableFuture.supplyAsync(() -> Thread.currentThread().isDaemon(), AndroidUtil.getSerialExecutor())
                            .get(5, TimeUnit.SECONDS);
                    final boolean pool = CompletableFuture.supplyAsync(() -> Thread.currentThread().isDaemon(), AndroidUtil.getThreadPoolExecutor())
                            .get(5, TimeUnit.SECONDS);
                    System.out.println("PROBE serial=" + serial + " pool=" + pool);
                } catch (final Throwable failure) {
                    failure.printStackTrace();
                }
            }));
        }
    }

    @Test
    public void testGetSerialExecutor() {
        Executor executor = AndroidUtil.getSerialExecutor();
        assertNotNull(executor);
    }

    @Test
    public void testGetSerialExecutorReturnsTheSameInstance() {
        Assertions.assertSame(AndroidUtil.getSerialExecutor(), AndroidUtil.getSerialExecutor());
    }

    @Test
    public void testExecutorsAreDifferent() {
        Executor serial = AndroidUtil.getSerialExecutor();
        Executor threadPool = AndroidUtil.getThreadPoolExecutor();
        Assertions.assertNotSame(serial, threadPool);
    }

    @Test
    public void testSerialExecutorExecutes() throws Exception {
        final Executor executor = AndroidUtil.getSerialExecutor();
        Assertions.assertEquals("done", CompletableFuture.supplyAsync(() -> "done", executor).get(5, TimeUnit.SECONDS));
    }

    @Test
    public void testGetThreadPoolExecutor() {
        Executor executor = AndroidUtil.getThreadPoolExecutor();
        assertNotNull(executor);
    }

    @Test
    public void testGetThreadPoolExecutorReturnsTheSameInstance() {
        Assertions.assertSame(AndroidUtil.getThreadPoolExecutor(), AndroidUtil.getThreadPoolExecutor());
    }

    @Test
    public void serialExecutorPreservesSubmissionOrder() throws Exception {
        final Executor serial = AndroidUtil.getSerialExecutor();
        final java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger();
        final CompletableFuture<?>[] tasks = new CompletableFuture<?>[32];

        for (int i = 0; i < tasks.length; i++) {
            final int expected = i;
            tasks[i] = CompletableFuture.runAsync(() -> Assertions.assertEquals(expected, count.getAndIncrement()), serial);
        }

        CompletableFuture.allOf(tasks).get(5, TimeUnit.SECONDS);
    }

    @Test
    public void testThreadPoolExecutorExecutes() throws Exception {
        final Executor executor = AndroidUtil.getThreadPoolExecutor();
        Assertions.assertEquals("done", CompletableFuture.supplyAsync(() -> "done", executor).get(5, TimeUnit.SECONDS));
    }

    @Test
    public void testFallbackExecutorThreadsAreDaemon() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(IOUtil.IS_PLATFORM_ANDROID);

        CompletableFuture<Boolean> serialDaemon = new CompletableFuture<>();
        CompletableFuture<Boolean> poolDaemon = new CompletableFuture<>();
        AndroidUtil.getSerialExecutor().execute(() -> serialDaemon.complete(Thread.currentThread().isDaemon()));
        AndroidUtil.getThreadPoolExecutor().execute(() -> poolDaemon.complete(Thread.currentThread().isDaemon()));

        Assertions.assertTrue(serialDaemon.get(2, TimeUnit.SECONDS));
        Assertions.assertTrue(poolDaemon.get(2, TimeUnit.SECONDS));
    }

    @Test
    public void reviewFixes20260908_fallbackWorkersComeFromOneSharedThreadFactory() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(IOUtil.IS_PLATFORM_ANDROID);

        CompletableFuture<String> serialThread = new CompletableFuture<>();
        CompletableFuture<String> poolThread = new CompletableFuture<>();
        AndroidUtil.getSerialExecutor().execute(() -> serialThread.complete(Thread.currentThread().getName()));
        AndroidUtil.getThreadPoolExecutor().execute(() -> poolThread.complete(Thread.currentThread().getName()));

        String serialName = serialThread.get(5, TimeUnit.SECONDS);
        String poolName = poolThread.get(5, TimeUnit.SECONDS);

        // Creating a factory per worker previously gave each thread its own pool number and the same index.
        Pattern naming = Pattern.compile("pool-(\\d+)-thread-(\\d+)");
        Matcher serial = naming.matcher(serialName);
        Matcher pool = naming.matcher(poolName);
        Assertions.assertTrue(serial.matches(), serialName);
        Assertions.assertTrue(pool.matches(), poolName);
        Assertions.assertEquals(serial.group(1), pool.group(1), "one pool number expected, got " + serialName + " and " + poolName);
        Assertions.assertNotEquals(serial.group(2), pool.group(2), "distinct thread indexes expected, got " + serialName + " and " + poolName);
    }

    @Test
    public void androidPlatformWithoutAsyncTaskFallsBackToDaemonExecutors() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(IOUtil.IS_PLATFORM_ANDROID);

        assertAndroidFallback(System.getProperty("java.class.path"), false);
    }

    @Test
    public void unusableAndroidAsyncTaskFallsBackToDaemonExecutors(@org.junit.jupiter.api.io.TempDir final Path directory) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(IOUtil.IS_PLATFORM_ANDROID);

        // Keep the optional Android stub off the main test class path. Each probe starts fresh so that
        // the JVM's failed-initialization cache cannot turn the second case into a linkage failure.
        final Path source = directory.resolve("AsyncTask.java");
        Files.writeString(source, """
                package android.os;
                public class AsyncTask {
                    public static final Object SERIAL_EXECUTOR = new Object();
                    public static final Object THREAD_POOL_EXECUTOR = new Object();
                    static {
                        if (Boolean.getBoolean("probe.missingDependency")) {
                            throw new NoClassDefFoundError("android/os/Handler");
                        }
                    }
                }
                """);
        final var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
        Assertions.assertEquals(0, compiler.run(null, null, null, "-proc:none", "-d", directory.toString(), source.toString()));

        final String classPath = directory + File.pathSeparator + System.getProperty("java.class.path");
        assertAndroidFallback(classPath, true);
        assertAndroidFallback(classPath, false);
    }

    private static void assertAndroidFallback(final String classPath, final boolean missingDependency) throws Exception {
        final String javaBin = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        final Path outputFile = Files.createTempFile("android-fallback-", ".log");
        Process process = null;

        try {
            process = new ProcessBuilder(javaBin, "-Dprobe.missingDependency=" + missingDependency, "-cp", classPath,
                    AndroidFallbackWithoutAsyncTaskProbe.class.getName()).redirectErrorStream(true).redirectOutput(outputFile.toFile()).start();

            try {
                Assertions.assertTrue(process.waitFor(30, TimeUnit.SECONDS), "android fallback probe did not exit");
                final String output = Files.readString(outputFile, StandardCharsets.UTF_8);
                Assertions.assertEquals(0, process.exitValue(), output);
                Assertions.assertTrue(output.contains("PROBE android=true serial=true pool=true distinct=true copies=0"), output);
            } finally {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        } finally {
            if (process == null || !process.isAlive()) {
                Files.deleteIfExists(outputFile);
            } else {
                outputFile.toFile().deleteOnExit();
            }
        }
    }

    public static final class AndroidFallbackWithoutAsyncTaskProbe {
        public static void main(final String[] args) throws Exception {
            // JDK 12+ ignores -Djava.vendor on the command line; set it before IOUtil initializes.
            System.setProperty("java.vendor", "Android");

            if (!IOUtil.IS_PLATFORM_ANDROID) {
                throw new IllegalStateException("Expected Android platform detection after setting java.vendor");
            }

            // The first access creates the hook. Each submission starts a worker. Count copies even
            // into an unstarted thread, whose inherited values could otherwise remain until JVM exit.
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
                final Executor serialExecutor = AndroidUtil.getSerialExecutor();
                final Executor poolExecutor = AndroidUtil.getThreadPoolExecutor();

                if (serialExecutor == null || poolExecutor == null) {
                    throw new IllegalStateException("Fallback executors must not be null");
                }

                final boolean serialDaemon = CompletableFuture.supplyAsync(() -> Thread.currentThread().isDaemon(), serialExecutor).get(5, TimeUnit.SECONDS);
                final boolean poolDaemon = CompletableFuture.supplyAsync(() -> Thread.currentThread().isDaemon(), poolExecutor).get(5, TimeUnit.SECONDS);
                final boolean distinct = serialExecutor != poolExecutor;

                System.out.println("PROBE android=" + IOUtil.IS_PLATFORM_ANDROID + " serial=" + serialDaemon + " pool=" + poolDaemon + " distinct=" + distinct
                        + " copies=" + copies.get());
            } finally {
                request.remove();
            }
        }
    }

}
