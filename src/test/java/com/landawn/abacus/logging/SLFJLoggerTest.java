package com.landawn.abacus.logging;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.slf4j.spi.LocationAwareLogger.DEBUG_INT;
import static org.slf4j.spi.LocationAwareLogger.ERROR_INT;
import static org.slf4j.spi.LocationAwareLogger.INFO_INT;
import static org.slf4j.spi.LocationAwareLogger.TRACE_INT;
import static org.slf4j.spi.LocationAwareLogger.WARN_INT;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.slf4j.Marker;
import org.slf4j.spi.LocationAwareLogger;

import com.landawn.abacus.TestBase;

public class SLFJLoggerTest extends TestBase {

    private static boolean isSLF4JAvailable() {
        try {
            Class.forName("org.slf4j.LoggerFactory");
            return !(org.slf4j.LoggerFactory.getILoggerFactory() instanceof org.slf4j.helpers.NOPLoggerFactory);
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Test
    @DisplayName("Test SLF4JLogger constructor when SLF4J is not available")
    public void testConstructorWhenSLF4JNotAvailable() {
        if (!isSLF4JAvailable()) {
            assertThrows(RuntimeException.class, () -> {
                new SLF4JLogger("test.logger");
            }, "Should throw RuntimeException when SLF4J is not properly initialized");
        } else {
            SLF4JLogger logger = new SLF4JLogger("test.logger");
            assertNotNull(logger);
            assertEquals("test.logger", logger.getName());
        }
    }

    @Test
    @DisplayName("Test basic logger operations when SLF4J is available")
    @EnabledIf("isSLF4JAvailable")
    public void testBasicOperations() {
        SLF4JLogger logger = new SLF4JLogger("test.slf4j.logger");

        assertEquals("test.slf4j.logger", logger.getName());

        assertDoesNotThrow(() -> {
            logger.trace("Trace message");
            logger.debug("Debug message");
            logger.info("Info message");
            logger.warn("Warn message");
            logger.error("Error message");
        });
    }

    @Test
    @DisplayName("Test isEnabled methods")
    @EnabledIf("isSLF4JAvailable")
    public void testIsEnabledMethods() {
        SLF4JLogger logger = new SLF4JLogger("test.slf4j.enabled");

        assertDoesNotThrow(() -> {
            boolean traceEnabled = logger.isTraceEnabled();
            boolean debugEnabled = logger.isDebugEnabled();
            boolean infoEnabled = logger.isInfoEnabled();
            boolean warnEnabled = logger.isWarnEnabled();
            boolean errorEnabled = logger.isErrorEnabled();

            assertTrue(errorEnabled || warnEnabled || infoEnabled || debugEnabled || traceEnabled, "At least one log level should be enabled");
        });
    }

    @DisplayName("Test logging with exceptions")
    @EnabledIf("isSLF4JAvailable")
    @Test
    public void testLoggingWithExceptions() {
        SLF4JLogger logger = new SLF4JLogger("test.slf4j.exception");
        Exception testException = new Exception("Test exception");

        assertDoesNotThrow(() -> {
            logger.trace("Trace with exception", testException);
            logger.debug("Debug with exception", testException);
            logger.info("Info with exception", testException);
            logger.warn("Warn with exception", testException);
            logger.error("Error with exception", testException);
        });
    }

    @DisplayName("Test logging with null values")
    @EnabledIf("isSLF4JAvailable")
    @Test
    public void testLoggingWithNullValues() {
        SLF4JLogger logger = new SLF4JLogger("test.slf4j.null");

        assertDoesNotThrow(() -> {
            logger.info((String) null);
            logger.info((String) null, (Throwable) null);
            logger.error((String) null);
            logger.error((String) null, (Throwable) null);
        });
    }

    @DisplayName("Test multiple logger instances")
    @EnabledIf("isSLF4JAvailable")
    @Test
    public void testMultipleLoggerInstances() {
        SLF4JLogger logger1 = new SLF4JLogger("test.logger.one");
        SLF4JLogger logger2 = new SLF4JLogger("test.logger.two");
        SLF4JLogger logger3 = new SLF4JLogger("test.logger.one");

        assertEquals("test.logger.one", logger1.getName());
        assertEquals("test.logger.two", logger2.getName());
        assertEquals("test.logger.one", logger3.getName());

        assertNotSame(logger1, logger2);
        assertNotSame(logger1, logger3);
    }

    @Test
    @DisplayName("Test concurrent logging")
    @EnabledIf("isSLF4JAvailable")
    public void testConcurrentLogging() throws InterruptedException {
        SLF4JLogger logger = new SLF4JLogger("test.slf4j.concurrent");

        final int threadCount = 5;
        Thread[] threads = new Thread[threadCount];
        AtomicReference<Throwable> failure = new AtomicReference<>();

        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            threads[i] = new Thread(() -> {
                try {
                    for (int j = 0; j < 10; j++) {
                        logger.info("Thread {} message {}", threadId, j);
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                }
            });
        }

        for (Thread thread : threads) {
            thread.start();
        }

        for (Thread thread : threads) {
            thread.join();
        }

        assertNull(failure.get());
    }

    @DisplayName("Test LocationAwareLogger usage")
    @EnabledIf("isSLF4JAvailable")
    @Test
    public void testLocationAwareLoggerUsage() {
        SLF4JLogger logger = new SLF4JLogger("test.slf4j.location");

        assertDoesNotThrow(() -> {
            logger.warn("Warning message");
            logger.warn("Warning with exception", new Exception("Test"));
            logger.error("Error message");
            logger.error("Error with exception", new Exception("Test"));
        });
    }

    @Test
    @DisplayName("Test LocationAwareLogger is used for all direct levels")
    public void testInjectedLocationAwareLoggerForAllLevels() {
        final RecordingLocationAwareLogger handler = new RecordingLocationAwareLogger("test.location.aware");
        final SLF4JLogger logger = new SLF4JLogger("test.location.aware", handler.proxy());

        logger.trace("Trace message");
        assertRecordedLog(handler, TRACE_INT, "Trace message", null, SLF4JLogger.class.getName());

        logger.debug("Debug message");
        assertRecordedLog(handler, DEBUG_INT, "Debug message", null, SLF4JLogger.class.getName());

        logger.info("Info {}", 123);
        assertRecordedLog(handler, INFO_INT, "Info 123", null, AbstractLogger.class.getName());

        final Exception warnException = new Exception("warn");
        logger.warn("Warn message", warnException);
        assertRecordedLog(handler, WARN_INT, "Warn message", warnException, SLF4JLogger.class.getName());

        final Exception errorException = new Exception("error");
        logger.error(errorException, "Error {}", 456);
        assertRecordedLog(handler, ERROR_INT, "Error 456", errorException, AbstractLogger.class.getName());
    }

    @DisplayName("Test special logger names")
    @EnabledIf("isSLF4JAvailable")
    @Test
    public void testSpecialLoggerNames() {
        assertDoesNotThrow(() -> {
            SLF4JLogger rootLogger = new SLF4JLogger("ROOT");
            assertEquals("ROOT", rootLogger.getName());
            rootLogger.info("Root logger message");
        });

        assertDoesNotThrow(() -> {
            SLF4JLogger emptyLogger = new SLF4JLogger("");
            assertEquals("", emptyLogger.getName());
            emptyLogger.info("Empty name logger message");
        });

        assertDoesNotThrow(() -> {
            SLF4JLogger specialLogger = new SLF4JLogger("com.test$Special_Logger-123");
            assertEquals("com.test$Special_Logger-123", specialLogger.getName());
            specialLogger.info("Special name logger message");
        });
    }

    @Test
    @DisplayName("Test RuntimeException when SLF4J uses NOPLoggerFactory")
    public void testNOPLoggerFactoryException() {

        if (!isSLF4JAvailable()) {
            RuntimeException exception = assertThrows(RuntimeException.class, () -> {
                new SLF4JLogger("test");
            });
            assertEquals("Failed to initialize SLF4J Logger Factory", exception.getMessage());
        }
    }

    private static void assertRecordedLog(final RecordingLocationAwareLogger handler, final int level, final String message, final Throwable throwable,
            final String callerBoundary) {
        assertEquals(callerBoundary, handler.lastFqcn);
        assertEquals(level, handler.lastLevel);
        assertEquals(message, handler.lastMessage);
        assertEquals(throwable, handler.lastThrowable);
        assertNull(handler.lastMarker);
        assertNull(handler.lastArgArray);
    }

    private static final class RecordingLocationAwareLogger implements InvocationHandler {

        private final String name;

        private int lastLevel;

        private String lastFqcn;

        private String lastMessage;

        private Object[] lastArgArray;

        private Throwable lastThrowable;

        private Marker lastMarker;

        private RecordingLocationAwareLogger(final String name) {
            this.name = name;
        }

        private LocationAwareLogger proxy() {
            return (LocationAwareLogger) Proxy.newProxyInstance(LocationAwareLogger.class.getClassLoader(), new Class<?>[] { LocationAwareLogger.class }, this);
        }

        @Override
        public Object invoke(final Object proxy, final Method method, final Object[] args) {
            return switch (method.getName()) {
                case "getName" -> name;
                case "log" -> {
                    lastMarker = (Marker) args[0];
                    lastFqcn = (String) args[1];
                    lastLevel = (Integer) args[2];
                    lastMessage = (String) args[3];
                    lastArgArray = (Object[]) args[4];
                    lastThrowable = (Throwable) args[5];
                    yield null;
                }
                case "isTraceEnabled", "isDebugEnabled", "isInfoEnabled", "isWarnEnabled", "isErrorEnabled" -> true;
                case "trace", "debug", "info", "warn", "error" -> null;
                case "toString" -> "RecordingLocationAwareLogger[" + name + "]";
                case "hashCode" -> System.identityHashCode(this);
                case "equals" -> proxy == args[0];
                default -> defaultValue(method.getReturnType());
            };
        }

        private static Object defaultValue(final Class<?> returnType) {
            if (returnType == boolean.class) {
                return false;
            }

            if (returnType == byte.class) {
                return (byte) 0;
            }

            if (returnType == short.class) {
                return (short) 0;
            }

            if (returnType == int.class) {
                return 0;
            }

            if (returnType == long.class) {
                return 0L;
            }

            if (returnType == float.class) {
                return 0F;
            }

            if (returnType == double.class) {
                return 0D;
            }

            if (returnType == char.class) {
                return '\0';
            }

            return null;
        }
    }

    /** Records every call made on a plain (not location-aware) SLF4J logger as "method:arg0[:arg1]". */
    private static org.slf4j.Logger recordingLogger(final List<String> calls, final List<Throwable> throwables) {
        return (org.slf4j.Logger) Proxy.newProxyInstance(SLFJLoggerTest.class.getClassLoader(), new Class<?>[] { org.slf4j.Logger.class },
                (proxy, method, args) -> {
                    final String name = method.getName();
                    if (name.startsWith("is") && method.getReturnType() == boolean.class) {
                        return true;
                    }
                    if (name.equals("getName")) {
                        return "plain";
                    }
                    if (method.getReturnType() == void.class && args != null) {
                        calls.add(name + ":" + args[0]);
                        if (args.length > 1 && args[1] instanceof Throwable t) {
                            throwables.add(t);
                        }
                    }
                    if (name.equals("hashCode")) {
                        return System.identityHashCode(proxy);
                    }
                    if (name.equals("equals")) {
                        return proxy == args[0];
                    }
                    if (name.equals("toString")) {
                        return "plain";
                    }
                    return null;
                });
    }

    @Test
    public void testPlainLoggerDelegatesEveryLevel() {
        final List<String> calls = new ArrayList<>();
        final List<Throwable> throwables = new ArrayList<>();
        final SLF4JLogger logger = new SLF4JLogger("plain", recordingLogger(calls, throwables));
        final RuntimeException ex = new RuntimeException("x");

        logger.trace("t1");
        logger.trace("t2", ex);
        logger.debug("d1");
        logger.debug("d2", ex);
        logger.info("i1");
        logger.info("i2", ex);
        logger.warn("w1");
        logger.warn("w2", ex);
        logger.error("e1");
        logger.error("e2", ex);

        assertEquals(List.of("trace:t1", "trace:t2", "debug:d1", "debug:d2", "info:i1", "info:i2", "warn:w1", "warn:w2", "error:e1", "error:e2"), calls);
        assertEquals(5, throwables.size());
        for (final Throwable t : throwables) {
            assertSame(ex, t);
        }
    }

    @Test
    public void testPlainLoggerPackageLogFallsBackToLevelMethods() {
        final List<String> calls = new ArrayList<>();
        final List<Throwable> throwables = new ArrayList<>();
        final SLF4JLogger logger = new SLF4JLogger("plain", recordingLogger(calls, throwables));
        final RuntimeException ex = new RuntimeException("y");

        logger.log(AbstractLogger.LogLevel.WARN, "m1");
        logger.log(AbstractLogger.LogLevel.ERROR, "m2", ex);

        assertEquals(List.of("warn:m1", "error:m2"), calls);
        assertSame(ex, throwables.get(0));
    }

    @Test
    public void testThreeArgsWithTwoPlaceholdersAppendsLast() {
        final List<String> calls = new ArrayList<>();
        final SLF4JLogger logger = new SLF4JLogger("plain", recordingLogger(calls, new ArrayList<>()));

        logger.info("a {} b {}", 1, "b", 3L);

        assertEquals(List.of("info:a 1 b b [3]"), calls);
    }

    @Test
    public void testSubstituteLoggerResolvesLocationAwareDelegateAfterBinding() {
        final java.util.Queue<org.slf4j.event.SubstituteLoggingEvent> queue = new java.util.concurrent.LinkedBlockingQueue<>();
        final org.slf4j.helpers.SubstituteLogger substitute = new org.slf4j.helpers.SubstituteLogger("test.substitute", queue, false);
        final SLF4JLogger logger = new SLF4JLogger("test.substitute", substitute);

        // Before SLF4J completes initialization, calls buffer into the substitute queue without failing.
        logger.info("before-bind {}", 1);
        assertEquals(1, queue.size());

        // Once SLF4J binds the real LocationAwareLogger delegate, SLF4JLogger switches to location-aware dispatch.
        final RecordingLocationAwareLogger handler = new RecordingLocationAwareLogger("test.substitute");
        substitute.setDelegate(handler.proxy());

        logger.info("direct-after-bind");
        assertRecordedLog(handler, INFO_INT, "direct-after-bind", null, SLF4JLogger.class.getName());

        final RuntimeException ex = new RuntimeException("boom");
        logger.error(ex, "formatted-after-bind {}", 42);
        assertRecordedLog(handler, ERROR_INT, "formatted-after-bind 42", ex, AbstractLogger.class.getName());
    }

    @Test
    public void testConstructorRejectsNullArguments() {
        assertThrows(IllegalArgumentException.class, () -> new SLF4JLogger(null));
        assertThrows(IllegalArgumentException.class, () -> new SLF4JLogger(null, recordingLogger(new ArrayList<>(), new ArrayList<>())));
        assertThrows(IllegalArgumentException.class, () -> new SLF4JLogger("valid", null));
    }
}
