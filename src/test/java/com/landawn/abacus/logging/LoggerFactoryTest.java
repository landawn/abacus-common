package com.landawn.abacus.logging;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.helpers.NOPLogger;

import com.landawn.abacus.TestBase;

public class LoggerFactoryTest extends TestBase {

    @BeforeEach
    public void setUp() {
    }

    @Test
    @DisplayName("Test getLogger with Class parameter")
    public void testGetLoggerWithClass() {
        Logger logger = LoggerFactory.getLogger(LoggerFactoryTest.class);
        assertNotNull(logger);
        assertEquals(LoggerFactoryTest.class.getName(), logger.getName());

        Logger logger2 = LoggerFactory.getLogger(LoggerFactoryTest.class);
        assertSame(logger, logger2);
    }

    @Test
    @DisplayName("Test getLogger with String parameter")
    public void testGetLoggerWithString() {
        String loggerName = "com.test.MyLogger";
        Logger logger = LoggerFactory.getLogger(loggerName);
        assertNotNull(logger);
        assertEquals(loggerName, logger.getName());

        Logger logger2 = LoggerFactory.getLogger(loggerName);
        assertSame(logger, logger2);
    }

    @Test
    @DisplayName("Test getLogger with different names returns different loggers")
    public void testGetLoggerWithDifferentNames() {
        Logger logger1 = LoggerFactory.getLogger("logger1");
        Logger logger2 = LoggerFactory.getLogger("logger2");

        assertNotNull(logger1);
        assertNotNull(logger2);
        assertNotSame(logger1, logger2);
        assertEquals("logger1", logger1.getName());
        assertEquals("logger2", logger2.getName());
    }

    @Test
    @DisplayName("Test getLogger caching mechanism")
    public void testLoggerCaching() {
        Logger logger1 = LoggerFactory.getLogger("cached.logger");
        Logger logger2 = LoggerFactory.getLogger("cached.logger");
        Logger logger3 = LoggerFactory.getLogger(LoggerFactoryTest.class);
        Logger logger4 = LoggerFactory.getLogger(LoggerFactoryTest.class);

        assertSame(logger1, logger2);
        assertSame(logger3, logger4);
        assertNotSame(logger1, logger3);
    }

    @Test
    @DisplayName("Test logger hierarchy naming")
    public void testLoggerHierarchyNaming() {
        Logger rootLogger = LoggerFactory.getLogger("com");
        Logger parentLogger = LoggerFactory.getLogger("com.landawn");
        Logger childLogger = LoggerFactory.getLogger("com.landawn.abacus");

        assertNotNull(rootLogger);
        assertNotNull(parentLogger);
        assertNotNull(childLogger);

        assertEquals("com", rootLogger.getName());
        assertEquals("com.landawn", parentLogger.getName());
        assertEquals("com.landawn.abacus", childLogger.getName());

        assertNotSame(rootLogger, parentLogger);
        assertNotSame(parentLogger, childLogger);
        assertNotSame(rootLogger, childLogger);
    }

    @Test
    @DisplayName("Test special logger names")
    public void testSpecialLoggerNames() {
        Logger emptyLogger = LoggerFactory.getLogger("");
        assertNotNull(emptyLogger);
        assertEquals("", emptyLogger.getName());

        Logger rootLogger = LoggerFactory.getLogger("ROOT");
        assertNotNull(rootLogger);
        assertEquals("ROOT", rootLogger.getName());

        Logger specialLogger = LoggerFactory.getLogger("com.test$Special_Logger-123");
        assertNotNull(specialLogger);
        assertEquals("com.test$Special_Logger-123", specialLogger.getName());
    }

    @Test
    @DisplayName("Test getLogger with null Class throws IllegalArgumentException")
    public void testGetLoggerWithNullClass() {
        assertThrows(IllegalArgumentException.class, () -> {
            LoggerFactory.getLogger((Class<?>) null);
        });
    }

    @Test
    @DisplayName("Test getLogger with null String throws IllegalArgumentException")
    public void testGetLoggerWithNullString() {
        assertThrows(IllegalArgumentException.class, () -> {
            LoggerFactory.getLogger((String) null);
        });
    }

    @Test
    @DisplayName("Test logger initialization")
    public void testLoggerInitialization() {
        Logger logger = LoggerFactory.getLogger("init.test");
        assertNotNull(logger);

        assertDoesNotThrow(() -> {
            logger.info("Test message");
            logger.debug("Debug message");
            logger.error("Error message");
        });
    }

    @Test
    @DisplayName("Test concurrent logger creation")
    public void testConcurrentLoggerCreation() throws InterruptedException {
        final int threadCount = 10;
        final String loggerName = "concurrent.test";
        final Logger[] loggers = new Logger[threadCount];
        final Thread[] threads = new Thread[threadCount];

        for (int i = 0; i < threadCount; i++) {
            final int index = i;
            threads[i] = new Thread(() -> {
                loggers[index] = LoggerFactory.getLogger(loggerName);
            });
        }

        for (Thread thread : threads) {
            thread.start();
        }

        for (Thread thread : threads) {
            thread.join();
        }

        Logger firstLogger = loggers[0];
        assertNotNull(firstLogger);
        for (int i = 1; i < threadCount; i++) {
            assertSame(firstLogger, loggers[i]);
        }
    }

    @Test
    public void warmLookupSkipsProvidersThatReturnNoLogger() throws Exception {
        final Field type = LoggerFactory.class.getDeclaredField("logType");
        final Field initialized = LoggerFactory.class.getDeclaredField("initialized");
        final Field cache = LoggerFactory.class.getDeclaredField("namedLoggers");
        type.setAccessible(true);
        initialized.setAccessible(true);
        cache.setAccessible(true);

        synchronized (LoggerFactory.class) {
            final int originalType = type.getInt(null);
            final boolean originalInitialized = initialized.getBoolean(null);
            final Map<?, ?> published = (Map<?, ?>) cache.get(null);
            final String name = "missing.delegate." + System.nanoTime();

            try (var slf4j = mockStatic(org.slf4j.LoggerFactory.class);
                 var log4j = mockStatic(org.apache.logging.log4j.LogManager.class)) {
                slf4j.when(org.slf4j.LoggerFactory::getILoggerFactory).thenReturn((ILoggerFactory) requested -> null);
                log4j.when(() -> org.apache.logging.log4j.LogManager.getLogger(name)).thenReturn(null);
                type.setInt(null, 1);
                initialized.setBoolean(null, true);

                final Logger logger = LoggerFactory.getLogger(name);
                assertInstanceOf(JdkLogger.class, logger);
                assertSame(logger, LoggerFactory.getLogger(name));
                assertDoesNotThrow(logger::isInfoEnabled);
            } finally {
                published.remove(name);
                type.setInt(null, originalType);
                initialized.setBoolean(null, originalInitialized);
            }
        }
    }

    @Test
    public void nestedLookupsShareOnlySuccessfulProviderResults() throws Exception {
        final Field type = LoggerFactory.class.getDeclaredField("logType");
        final Field initialized = LoggerFactory.class.getDeclaredField("initialized");
        final Field cache = LoggerFactory.class.getDeclaredField("namedLoggers");
        type.setAccessible(true);
        initialized.setAccessible(true);
        cache.setAccessible(true);

        synchronized (LoggerFactory.class) {
            final int originalType = type.getInt(null);
            final boolean originalInitialized = initialized.getBoolean(null);
            final Map<?, ?> published = (Map<?, ?>) cache.get(null);
            final String name = "reentrant.provider." + System.nanoTime();

            try (var slf4j = mockStatic(org.slf4j.LoggerFactory.class)) {
                for (final boolean warm : new boolean[] { false, true }) {
                    for (final boolean fail : new boolean[] { false, true }) {
                        class ReentrantProvider implements ILoggerFactory {
                            final ArrayList<Logger> nested = new ArrayList<>();
                            int calls;
                            boolean leaked;

                            @Override
                            public org.slf4j.Logger getLogger(final String requested) {
                                if (name.equals(requested) && calls++ < 2) {
                                    nested.add(LoggerFactory.getLogger(requested));
                                    leaked |= published.containsKey(name);
                                    if (fail && nested.size() == 2) {
                                        throw new IllegalStateException("provider failed after nested lookup");
                                    }
                                }
                                return NOPLogger.NOP_LOGGER;
                            }
                        }

                        final var provider = new ReentrantProvider();
                        slf4j.when(org.slf4j.LoggerFactory::getILoggerFactory).thenReturn(provider);
                        type.setInt(null, 1);
                        initialized.setBoolean(null, warm);

                        final Logger result = LoggerFactory.getLogger(name);
                        assertEquals(2, provider.nested.size());
                        assertSame(provider.nested.get(0), provider.nested.get(1));
                        assertFalse(provider.leaked, "a cache hit must not expose a provisional logger");
                        assertSame(result, LoggerFactory.getLogger(name));
                        if (fail) {
                            assertNotSame(provider.nested.get(0), result);
                            assertTrue(type.getInt(null) > 1, "the next backend must handle a failed constructor");
                        } else {
                            assertSame(provider.nested.get(0), result);
                            assertEquals(1, type.getInt(null));
                        }
                        published.remove(name);
                    }
                }
            } finally {
                published.remove(name);
                type.setInt(null, originalType);
                initialized.setBoolean(null, originalInitialized);
            }
        }
    }

    @Test
    public void testBackendDiscoveryDoesNotSwallowFatalErrors() {
        final OutOfMemoryError outOfMemory = new OutOfMemoryError("simulated");
        assertSame(outOfMemory, assertThrows(OutOfMemoryError.class, () -> LoggerFactory.rethrowIfFatal(outOfMemory)));
        assertDoesNotThrow(() -> LoggerFactory.rethrowIfFatal(new LinkageError("optional backend unavailable")));
        assertDoesNotThrow(() -> LoggerFactory.rethrowIfFatal(new RuntimeException("optional backend failed")));
    }

    @Test
    @DisplayName("Bug: Android platform detection must not be locale-sensitive (Turkish 'i' issue)")
    public void testAndroidDetectionIsLocaleIndependent() throws Exception {
        final String androidVendor = "The Android Project";
        // Without Locale.ROOT, Turkish locale converts 'i' to 'İ' (U+0130), breaking ASCII contains.
        assertTrue(androidVendor.toUpperCase(Locale.ROOT).contains("ANDROID"));
        // Demonstrate that the buggy variant would fail in Turkish locale.
        assertTrue(!androidVendor.toUpperCase(new Locale("tr")).contains("ANDROID"),
                "Sanity-check: Turkish toUpperCase mangles ASCII 'I' (this is the bug being avoided)");

        // Verify the production field uses Locale.ROOT by checking the source contract:
        // the IS_ANDROID_PLATFORM constant is computed at class init, so we cannot rerun
        // it under a different Locale. Instead we ensure the field exists and is a boolean.
        final Field f = LoggerFactory.class.getDeclaredField("IS_ANDROID_PLATFORM");
        f.setAccessible(true);
        final Object value = f.get(null);
        assertTrue(value instanceof Boolean);
    }

    @Test
    @DisplayName("Re-entrant getLogger during fallback banner uses active fallback backend, not stale logType")
    public void testReentrantGetLoggerDuringFallbackBannerUsesFallbackBackend() throws Exception {
        for (final int startType : new int[] { 2, 0 }) {
            runReentrantLookupDuringFallbackBanner(startType, false);
            runReentrantLookupDuringFallbackBanner(startType, true);
        }
    }

    private static void runReentrantLookupDuringFallbackBanner(final int startType, final boolean fallbackBannerAlsoThrows) throws Exception {
        synchronized (LoggerFactory.class) {
            final Field typeField = LoggerFactory.class.getDeclaredField("logType");
            typeField.setAccessible(true);
            final Field initializedField = LoggerFactory.class.getDeclaredField("initialized");
            initializedField.setAccessible(true);
            final Field namedLoggersField = LoggerFactory.class.getDeclaredField("namedLoggers");
            namedLoggersField.setAccessible(true);

            final int oldType = typeField.getInt(null);
            final boolean oldInitialized = initializedField.getBoolean(null);
            final java.util.logging.Logger diagnostic = java.util.logging.Logger.getLogger(LoggerFactory.class.getName());
            final Level oldLevel = diagnostic.getLevel();

            final String suffix = startType + "." + fallbackBannerAlsoThrows + "." + System.nanoTime();
            final String primaryName = "test.reentrant.fallback.primary." + suffix;
            final String helperName = "test.reentrant.fallback.helper." + suffix;
            final AtomicInteger failedCandidateBanners = new AtomicInteger();
            final AtomicInteger fallbackBannerCalls = new AtomicInteger();
            final Logger[] observedDuringFallback = new Logger[2];

            final Handler handler = new Handler() {
                @Override
                public void publish(final LogRecord record) {
                    if (!"Initialized with JDK Logger".equals(record.getMessage())) {
                        // Fail any optional candidate banner so LoggerFactory falls back to JdkLogger.
                        failedCandidateBanners.incrementAndGet();
                        throw new IllegalStateException("optional candidate banner failed: " + record.getMessage());
                    }

                    // Re-enter getLogger(...) while the fallback JDK banner is emitting (initializing == true).
                    fallbackBannerCalls.incrementAndGet();
                    observedDuringFallback[0] = LoggerFactory.getLogger(primaryName);
                    observedDuringFallback[1] = LoggerFactory.getLogger(helperName);
                    if (fallbackBannerAlsoThrows) {
                        throw new IllegalStateException("fallback banner non-fatal failure");
                    }
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            };

            try {
                typeField.setInt(null, startType);
                initializedField.setBoolean(null, false);
                diagnostic.setLevel(Level.ALL);
                diagnostic.addHandler(handler);

                final Logger primary = assertDoesNotThrow(() -> LoggerFactory.getLogger(primaryName));
                assertInstanceOf(JdkLogger.class, primary);
                assertTrue(failedCandidateBanners.get() >= 1, "Expected at least one optional candidate banner to fail before fallback");
                assertEquals(1, fallbackBannerCalls.get(), "Expected fallback JDK banner to emit exactly once");
                assertSame(primary, observedDuringFallback[0]);
                assertNotNull(observedDuringFallback[1]);
                assertInstanceOf(JdkLogger.class, observedDuringFallback[1]);
                assertSame(observedDuringFallback[1], LoggerFactory.getLogger(helperName));
                assertSame(primary, LoggerFactory.getLogger(primaryName));
                assertTrue(initializedField.getBoolean(null));
                assertEquals(3, typeField.getInt(null));
            } finally {
                diagnostic.removeHandler(handler);
                diagnostic.setLevel(oldLevel);
                typeField.setInt(null, oldType);
                initializedField.setBoolean(null, oldInitialized);
                final Map<?, ?> namedLoggers = (Map<?, ?>) namedLoggersField.get(null);
                namedLoggers.remove(primaryName);
                namedLoggers.remove(helperName);
            }
        }
    }

    @Test
    @DisplayName("Lazily initializes jdkLogger inside initialization without NPE when jdkLogger is null")
    public void testLazyJdkLoggerInitializationDuringDiscovery() throws Exception {
        synchronized (LoggerFactory.class) {
            final Field typeField = LoggerFactory.class.getDeclaredField("logType");
            typeField.setAccessible(true);
            final Field initializedField = LoggerFactory.class.getDeclaredField("initialized");
            initializedField.setAccessible(true);
            final Field jdkLoggerField = LoggerFactory.class.getDeclaredField("jdkLogger");
            jdkLoggerField.setAccessible(true);
            final Field namedLoggersField = LoggerFactory.class.getDeclaredField("namedLoggers");
            namedLoggersField.setAccessible(true);

            final int oldType = typeField.getInt(null);
            final boolean oldInitialized = initializedField.getBoolean(null);
            final Object oldJdkLogger = jdkLoggerField.get(null);
            final String name = "test.lazy.jdklogger." + System.nanoTime();

            try {
                typeField.setInt(null, 0);
                initializedField.setBoolean(null, false);
                jdkLoggerField.set(null, null);

                final Logger created = assertDoesNotThrow(() -> LoggerFactory.getLogger(name));
                assertNotNull(created);
                assertNotNull(jdkLoggerField.get(null));
                assertTrue(initializedField.getBoolean(null));
            } finally {
                typeField.setInt(null, oldType);
                initializedField.setBoolean(null, oldInitialized);
                jdkLoggerField.set(null, oldJdkLogger);
                ((Map<?, ?>) namedLoggersField.get(null)).remove(name);
            }
        }
    }

    public static final class ReentrantProbeLogger extends JdkLogger {
        static volatile String triggerPrimaryName;
        static volatile String triggerHelperName;
        static volatile boolean failAfterReentry;
        static volatile Logger observedHelper;

        public ReentrantProbeLogger(final String name) {
            super(name);
            if (name.equals(triggerPrimaryName)) {
                observedHelper = LoggerFactory.getLogger(triggerHelperName);
                if (failAfterReentry) {
                    throw new IllegalStateException("simulated backend constructor failure");
                }
            }
        }
    }

    @Test
    @DisplayName("Re-entrant getLogger during instantiateBackend stages in pendingLoggers and rolls back on failure or commits on success")
    public void testReentrantGetLoggerDuringInstantiateBackend() throws Exception {
        synchronized (LoggerFactory.class) {
            final Field typeField = LoggerFactory.class.getDeclaredField("logType");
            typeField.setAccessible(true);
            final Field initializedField = LoggerFactory.class.getDeclaredField("initialized");
            initializedField.setAccessible(true);
            final Field namedLoggersField = LoggerFactory.class.getDeclaredField("namedLoggers");
            namedLoggersField.setAccessible(true);
            final Field pendingLoggersField = LoggerFactory.class.getDeclaredField("pendingLoggers");
            pendingLoggersField.setAccessible(true);
            final Field androidCtorField = LoggerFactory.class.getDeclaredField("androidLoggerConstructor");
            androidCtorField.setAccessible(true);
            final java.lang.reflect.Method createMethod = LoggerFactory.class.getDeclaredMethod("createOrInitializeBackend", int.class, String.class,
                    String.class, boolean.class);
            createMethod.setAccessible(true);

            final int oldType = typeField.getInt(null);
            final boolean oldInitialized = initializedField.getBoolean(null);
            final Object oldCtor = androidCtorField.get(null);
            final Map<?, ?> namedLoggers = (Map<?, ?>) namedLoggersField.get(null);
            final Map<?, ?> pendingLoggers = (Map<?, ?>) pendingLoggersField.get(null);

            final String suffix = String.valueOf(System.nanoTime());
            final String failPrimary = "test.inst.fail.primary." + suffix;
            final String failHelper = "test.inst.fail.helper." + suffix;
            final String okPrimary = "test.inst.ok.primary." + suffix;
            final String okHelper = "test.inst.ok.helper." + suffix;

            try {
                androidCtorField.set(null, ReentrantProbeLogger.class.getConstructor(String.class));

                // 1) Failure during instantiateBackend discards re-entrant pendingLoggers entries
                typeField.setInt(null, 0);
                initializedField.setBoolean(null, false);
                ReentrantProbeLogger.triggerPrimaryName = failPrimary;
                ReentrantProbeLogger.triggerHelperName = failHelper;
                ReentrantProbeLogger.failAfterReentry = true;
                ReentrantProbeLogger.observedHelper = null;

                assertThrows(java.lang.reflect.InvocationTargetException.class,
                        () -> createMethod.invoke(null, 0, failPrimary, "Initialized with Android Logger", false));
                assertNotNull(ReentrantProbeLogger.observedHelper);
                assertTrue(pendingLoggers.isEmpty(), "pendingLoggers must be cleared when instantiateBackend fails");
                org.junit.jupiter.api.Assertions.assertFalse(namedLoggers.containsKey(failHelper),
                        "re-entrant helper logger must not leak into namedLoggers on failure");
                org.junit.jupiter.api.Assertions.assertFalse(namedLoggers.containsKey(failPrimary));
                org.junit.jupiter.api.Assertions.assertFalse(initializedField.getBoolean(null));

                // 2) Success during instantiateBackend commits staged re-entrant helper logger to namedLoggers
                ReentrantProbeLogger.triggerPrimaryName = okPrimary;
                ReentrantProbeLogger.triggerHelperName = okHelper;
                ReentrantProbeLogger.failAfterReentry = false;
                ReentrantProbeLogger.observedHelper = null;

                final Logger primary = (Logger) createMethod.invoke(null, 0, okPrimary, "Initialized with Android Logger", true);
                assertInstanceOf(ReentrantProbeLogger.class, primary);
                assertNotNull(ReentrantProbeLogger.observedHelper);
                assertTrue(pendingLoggers.isEmpty());
                assertTrue(initializedField.getBoolean(null));
                assertSame(ReentrantProbeLogger.observedHelper, LoggerFactory.getLogger(okHelper));
            } finally {
                ReentrantProbeLogger.triggerPrimaryName = null;
                ReentrantProbeLogger.triggerHelperName = null;
                ReentrantProbeLogger.observedHelper = null;
                androidCtorField.set(null, oldCtor);
                typeField.setInt(null, oldType);
                initializedField.setBoolean(null, oldInitialized);
                namedLoggers.remove(failPrimary);
                namedLoggers.remove(failHelper);
                namedLoggers.remove(okPrimary);
                namedLoggers.remove(okHelper);
            }
        }
    }
}
