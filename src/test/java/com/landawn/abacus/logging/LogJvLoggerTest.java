package com.landawn.abacus.logging;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import com.landawn.abacus.TestBase;

public class LogJvLoggerTest extends TestBase {

    private static boolean isLog4j2Available() {
        try {
            Class.forName("org.apache.logging.log4j.LogManager");
            Class.forName("org.apache.logging.log4j.spi.ExtendedLogger");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Test
    @DisplayName("Test Log4Jv2Logger when Log4j2 is not available")
    public void testWhenLog4j2NotAvailable() {
        if (!isLog4j2Available()) {
            assertThrows(NoClassDefFoundError.class, () -> {
                new Log4Jv2Logger("test.logger");
            }, "Should throw NoClassDefFoundError when Log4j2 is not available");
        }
    }

    @Test
    @DisplayName("Test constructor and getName")
    @EnabledIf("isLog4j2Available")
    public void testConstructorAndGetName() {
        Log4Jv2Logger logger = new Log4Jv2Logger("test.log4j2.logger");
        assertEquals("test.log4j2.logger", logger.getName());
    }

    @Test
    @EnabledIf("isLog4j2Available")
    public void testRootNameUsesNativeRootLogger() throws Exception {
        Log4Jv2Logger logger = new Log4Jv2Logger(Logger.ROOT_LOGGER_NAME);
        Field loggerImplField = Log4Jv2Logger.class.getDeclaredField("loggerImpl");
        loggerImplField.setAccessible(true);

        assertSame(org.apache.logging.log4j.LogManager.getRootLogger(), loggerImplField.get(logger));
        assertEquals(Logger.ROOT_LOGGER_NAME, logger.getName());
    }

    @Test
    @DisplayName("Test isEnabled methods")
    @EnabledIf("isLog4j2Available")
    public void testIsEnabledMethods() {
        Log4Jv2Logger logger = new Log4Jv2Logger("test.log4j2.enabled");

        assertDoesNotThrow(() -> {
            boolean traceEnabled = logger.isTraceEnabled();
            boolean debugEnabled = logger.isDebugEnabled();
            boolean infoEnabled = logger.isInfoEnabled();
            boolean warnEnabled = logger.isWarnEnabled();
            boolean errorEnabled = logger.isErrorEnabled();

            assertTrue(errorEnabled || warnEnabled || infoEnabled || debugEnabled || traceEnabled, "At least one log level should be enabled");
        });
    }

    @Test
    @EnabledIf("isLog4j2Available")
    public void testMessageAndThrowableOverloads() {
        Log4Jv2Logger logger = new Log4Jv2Logger("test.log4j2.levels");
        assertDoesNotThrow(() -> {
            logger.trace("Trace message");
            logger.trace("Trace with exception", new Exception("Test"));
            logger.debug("Debug message");
            logger.debug("Debug with exception", new RuntimeException("Test"));
            logger.info("Info message");
            logger.info("Info with exception", new IllegalArgumentException("Test"));
            logger.warn("Warning message");
            logger.warn("Warning with exception", new IllegalStateException("Test"));
            logger.error("Error message");
            logger.error("Error with exception", new Error("Test"));
        });
    }

    @Test
    @DisplayName("Test logging with null values")
    @EnabledIf("isLog4j2Available")
    public void testLoggingWithNullValues() {
        Log4Jv2Logger logger = new Log4Jv2Logger("test.log4j2.null");

        assertDoesNotThrow(() -> {
            logger.trace((String) null);
            logger.trace((String) null, (Throwable) null);
            logger.debug((String) null);
            logger.debug((String) null, (Throwable) null);
            logger.info((String) null);
            logger.info((String) null, (Throwable) null);
            logger.warn((String) null);
            logger.warn((String) null, (Throwable) null);
            logger.error((String) null);
            logger.error((String) null, (Throwable) null);
        });
    }

    @Test
    @DisplayName("Test multiple logger instances")
    @EnabledIf("isLog4j2Available")
    public void testMultipleLoggerInstances() {
        Log4Jv2Logger logger1 = new Log4Jv2Logger("test.log4j2.one");
        Log4Jv2Logger logger2 = new Log4Jv2Logger("test.log4j2.two");
        Log4Jv2Logger logger3 = new Log4Jv2Logger("test.log4j2.one");

        assertEquals("test.log4j2.one", logger1.getName());
        assertEquals("test.log4j2.two", logger2.getName());
        assertEquals("test.log4j2.one", logger3.getName());

        assertNotSame(logger1, logger2);
        assertNotSame(logger1, logger3);
    }

    @Test
    @DisplayName("Test concurrent logging")
    @EnabledIf("isLog4j2Available")
    public void testConcurrentLogging() throws InterruptedException {
        Log4Jv2Logger logger = new Log4Jv2Logger("test.log4j2.concurrent");

        final int threadCount = 5;
        final int messagesPerThread = 10;
        Thread[] threads = new Thread[threadCount];
        AtomicReference<Throwable> failure = new AtomicReference<>();

        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            threads[i] = new Thread(() -> {
                try {
                    for (int j = 0; j < messagesPerThread; j++) {
                        logger.info("Thread " + threadId + " message " + j);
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

    @Test
    @DisplayName("Test special logger names")
    @EnabledIf("isLog4j2Available")
    public void testSpecialLoggerNames() {
        assertDoesNotThrow(() -> {
            Log4Jv2Logger rootLogger = new Log4Jv2Logger("ROOT");
            assertEquals("ROOT", rootLogger.getName());
            rootLogger.info("Root logger message");
        });

        assertDoesNotThrow(() -> {
            Log4Jv2Logger emptyLogger = new Log4Jv2Logger("");
            assertEquals("", emptyLogger.getName());
            emptyLogger.info("Empty name logger message");
        });

        assertDoesNotThrow(() -> {
            Log4Jv2Logger specialLogger = new Log4Jv2Logger("com.test$Special_Logger-123");
            assertEquals("com.test$Special_Logger-123", specialLogger.getName());
            specialLogger.info("Special name logger message");
        });
    }

    @Test
    @DisplayName("Test FQCN constant")
    @EnabledIf("isLog4j2Available")
    public void testFQCNConstant() {
        assertEquals("com.landawn.abacus.logging.Log4Jv2Logger", Log4Jv2Logger.FQCN);
    }

    @Test
    @DisplayName("Test logging at disabled levels")
    @EnabledIf("isLog4j2Available")
    public void testLoggingAtDisabledLevels() {
        Log4Jv2Logger logger = new Log4Jv2Logger("test.log4j2.disabled");

        assertDoesNotThrow(() -> {
            logger.trace("Trace - may be disabled");
            logger.debug("Debug - may be disabled");
            logger.info("Info - may be disabled");
            logger.warn("Warn - may be disabled");
            logger.error("Error - typically enabled");
        });
    }

    @Test
    @DisplayName("Test logger hierarchy")
    @EnabledIf("isLog4j2Available")
    public void testLoggerHierarchy() {
        Log4Jv2Logger rootLogger = new Log4Jv2Logger("com");
        Log4Jv2Logger parentLogger = new Log4Jv2Logger("com.landawn");
        Log4Jv2Logger childLogger = new Log4Jv2Logger("com.landawn.abacus");

        assertEquals("com", rootLogger.getName());
        assertEquals("com.landawn", parentLogger.getName());
        assertEquals("com.landawn.abacus", childLogger.getName());

        assertDoesNotThrow(() -> {
            rootLogger.info("Root logger");
            parentLogger.info("Parent logger");
            childLogger.info("Child logger");
        });
    }

    @Test
    public void testTemplateAndSupplierOverloadsUseMessageOnlyFilterShape() {
        final String name = "test.log4j2.filterShape." + System.nanoTime();
        final LoggerContext context = (LoggerContext) org.apache.logging.log4j.LogManager.getContext(false);
        final List<String> appended = new ArrayList<>();
        // A context-wide filter that implements only the message-only (String, Object...) shape.
        final AbstractFilter filter = new AbstractFilter() {
            @Override
            public Result filter(final org.apache.logging.log4j.core.Logger logger, final Level level, final Marker marker, final String msg,
                    final Object... params) {
                return msg != null && msg.contains("secret") ? Result.DENY : Result.NEUTRAL;
            }
        };
        final AbstractAppender appender = new AbstractAppender(name, null, null, false, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                appended.add(event.getMessage().getFormattedMessage());
            }
        };
        final LoggerConfig config = new LoggerConfig(name, Level.ALL, false);
        appender.start();
        filter.start();
        config.addAppender(appender, Level.ALL, null);
        context.getConfiguration().addLogger(name, config);
        context.getConfiguration().addFilter(filter);
        context.updateLoggers();

        try {
            final Log4Jv2Logger logger = new Log4Jv2Logger(name);

            logger.info("secret plain");
            logger.info("secret {}", 1);
            logger.warn("secret {} {}", 1, 2);
            logger.error(() -> "secret supplier");
            logger.debug("public {}", 1);

            // Every message-only form reaches the filter through the same shape as info(String).
            assertEquals(List.of("public 1"), appended);
        } finally {
            context.getConfiguration().removeFilter(filter);
            context.getConfiguration().removeLogger(name);
            context.updateLoggers();
            filter.stop();
            appender.stop();
        }
    }

    @Test
    public void testConstructorRejectsNullName() {
        assertThrows(IllegalArgumentException.class, () -> new Log4Jv2Logger(null));
    }
}
