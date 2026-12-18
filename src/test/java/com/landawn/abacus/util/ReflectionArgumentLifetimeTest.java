package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.invoke.MethodHandles;
import java.lang.ref.WeakReference;
import java.lang.reflect.Array;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;

@org.junit.jupiter.api.Tag("unit")
public class ReflectionArgumentLifetimeTest extends TestBase {
    @TempDir
    Path directory;

    @Test
    void exactCompatibleNullAndPrimitiveLookupsKeepTheirBehavior() {
        for (int repeat = 0; repeat < 2; repeat++) {
            final var target = Reflection.on(Target.class).newInstance("\uD83D\uDE00");
            assertEquals(1, target.<Integer> invoke("accept", "text"));
            assertEquals(1, target.<Integer> invoke("accept", new Object()));
            assertEquals(1, target.<Integer> invoke("accept", (Object) null));
            assertEquals(7L, target.<Long> invoke("widen", 7).longValue());
            assertNotNull(Reflection.on(Target.class).newInstance((Object) null).instance());
            assertNotNull(Reflection.on(Target.class).newInstance(new Object()).instance());
            assertThrows(RuntimeException.class, () -> target.invoke("missing", ""));
        }
    }

    @Test
    void boxedArgumentsForPrimitiveParametersAreCachedAfterTheFirstResolution() {
        final var methodPool = Reflection.clsMethodPool.get(CountTarget.class);
        final var constructorPool = Reflection.clsConstructorPool.get(CountTarget.class);
        assertTrue(methodPool.isEmpty(), "the pool of a class only this test uses must start empty");
        assertTrue(constructorPool.isEmpty());

        // Integer -> int can never equal the declared signature, but it retains no loader the target class
        // does not already keep alive, so the resolution must be cached instead of repeated on every call.
        assertEquals(3, Reflection.on(new CountTarget(0)).<Integer> invoke("setCount", 3).intValue());
        assertEquals(1, methodPool.get("setCount").size());

        assertEquals(7, Reflection.on(CountTarget.class).newInstance(7).instance().count);
        assertEquals(1, constructorPool.size());
    }

    private static final class TripleTarget {
        final Object first;
        final Object second;
        final Object third;

        TripleTarget(final Object first, final Object second, final Object third) {
            this.first = first;
            this.second = second;
            this.third = third;
        }

        private boolean matches(final Object a, final Object b, final Object c) {
            return first == a && second == b && third == c;
        }
    }

    @Test
    @Timeout(30)
    void runtimeArgumentCombinationsDoNotGrowSignatureCachesWithoutBound() throws Exception {
        final Object[] values = { null, 1, 2L, 3d, 4f, 'c', true, "s", (byte) 1, (short) 1, new int[0], new Object() };
        final var jobs = new ArrayList<Future<?>>();

        try (var executor = Executors.newFixedThreadPool(4)) {
            for (final Object first : values) {
                jobs.add(executor.submit(() -> {
                    for (final Object second : values) {
                        for (final Object third : values) {
                            final var target = Reflection.on(TripleTarget.class).newInstance(first, second, third);
                            assertTrue(target.<Boolean> invoke("matches", first, second, third));
                        }
                    }
                }));
            }

            for (final Future<?> job : jobs) {
                job.get();
            }
        }

        final var constructors = Reflection.clsConstructorPool.get(TripleTarget.class);
        final var methods = Reflection.clsMethodPool.get(TripleTarget.class).get("matches");
        assertTrue(constructors.size() <= 256);
        assertTrue(methods.size() <= 256);

        // A new hot signature must still be cacheable after the burst.
        final Object[] args = { String.class, String.class, null };
        final var target = Reflection.on(TripleTarget.class).newInstance(args);
        assertTrue(target.<Boolean> invoke("matches", args));
        final var key = Wrapper.of(new Class<?>[] { Class.class, Class.class, null });
        assertTrue(constructors.containsKey(key));
        assertTrue(methods.containsKey(key));
    }

    public static class HiddenArgument {
    }

    public static class HiddenArgumentTarget {
        public HiddenArgumentTarget(final Object ignored) {
        }

        private int accept(final Object ignored) {
            return 1;
        }
    }

    @Test
    void sameLoaderHiddenClassesAndTheirArraysDoNotBecomeCacheKeys() throws Exception {
        try (var stream = HiddenArgument.class.getResourceAsStream("ReflectionArgumentLifetimeTest$HiddenArgument.class")) {
            final Class<?> hidden = MethodHandles.lookup().defineHiddenClass(stream.readAllBytes(), true).lookupClass();

            for (final Object value : new Object[] { hidden.getConstructor().newInstance(), Array.newInstance(hidden, 0, 0) }) {
                final var target = Reflection.on(HiddenArgumentTarget.class).newInstance(value);
                assertEquals(1, target.<Integer> invoke("accept", value).intValue());
                assertTrue(Reflection.clsConstructorPool.get(HiddenArgumentTarget.class).isEmpty());
                assertTrue(Reflection.clsMethodPool.get(HiddenArgumentTarget.class).isEmpty());
            }
        }
    }

    @Test
    void argumentTypesFromAnUnrelatedLoaderAreStillNotCached() throws Exception {
        try (final URLClassLoader loader = new URLClassLoader(new URL[0], ClassLoader.getPlatformClassLoader())) {
            final Object argument = Proxy.newProxyInstance(loader, new Class<?>[] { Runnable.class }, (proxy, method, arguments) -> null);

            assertEquals("described", Reflection.on(new DescribeTarget()).invoke("describe", argument));
            final var describePool = Reflection.clsMethodPool.get(DescribeTarget.class).get("describe");
            assertTrue(describePool == null || describePool.isEmpty(),
                    "an argument type from a loader unrelated to the target class must not be pinned by its cache");
        }
    }

    @Test
    @Timeout(60)
    void compatibleArgumentTypesDoNotPinTheirLoaderUnderTheLongLivedTarget() throws Exception {
        final String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        final Path output = directory.resolve("argument-loader.log");
        final Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx96m", "-XX:ActiveProcessorCount=2",
                "-XX:+ClassUnloading", "-cp", classpath, LoaderProbe.class.getName()).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(45, TimeUnit.SECONDS), "argument loader probe timed out");
            assertEquals(0, process.exitValue(), Files.readString(output));
        } finally {
            process.destroyForcibly();
        }
    }

    /**
     * Used by the primitive-parameter caching test only, so its metadata pools start out empty. The method is
     * private so the lookup cannot be answered by ReflectASM, which never reaches the metadata caches.
     */
    public static class CountTarget {
        public int count;

        public CountTarget(int count) {
            this.count = count;
        }

        private int setCount(int count) {
            this.count = count;
            return count;
        }
    }

    /** Used by the foreign-loader caching test only, so its metadata pools start out empty. */
    public static class DescribeTarget {
        private String describe(Object ignored) {
            return "described";
        }
    }

    public static class Target {
        public Target(Object ignored) {
        }

        private int accept(Object ignored) {
            return 1;
        }

        private long widen(long value) {
            return value;
        }
    }

    public static class LoaderProbe {
        public static void main(String[] args) throws Exception {
            final WeakReference<?>[] references = exercise();
            for (int round = 0; round < 80; round++) {
                System.gc();
                if (references[0].get() == null && references[1].get() == null) {
                    return;
                }
                final byte[][] pressure = new byte[8][];
                for (int i = 0; i < pressure.length; i++) {
                    pressure[i] = new byte[512 * 1024];
                }
                Thread.sleep(10);
            }
            throw new AssertionError("Reflection retained an argument class or loader");
        }

        private static WeakReference<?>[] exercise() throws Exception {
            try (final URLClassLoader loader = new URLClassLoader(new URL[0], ClassLoader.getPlatformClassLoader())) {
                final Object argument = Proxy.newProxyInstance(loader, new Class<?>[] { Runnable.class }, (proxy, method, arguments) -> null);
                final var reflected = Reflection.on(Target.class).newInstance(argument);
                if (reflected.<Integer> invoke("accept", argument) != 1) {
                    throw new AssertionError("compatible invocation failed");
                }
                return new WeakReference<?>[] { new WeakReference<>(argument.getClass()), new WeakReference<>(loader) };
            }
        }
    }
}
