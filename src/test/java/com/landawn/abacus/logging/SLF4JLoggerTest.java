package com.landawn.abacus.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.slf4j.spi.LocationAwareLogger.INFO_INT;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.slf4j.helpers.SubstituteLogger;
import org.slf4j.helpers.SubstituteServiceProvider;
import org.slf4j.spi.LocationAwareLogger;

import com.landawn.abacus.TestBase;

public class SLF4JLoggerTest extends TestBase {

    private static final int SLF4J_ONGOING_INITIALIZATION = 1;
    private static final int SLF4J_NOP_FALLBACK_INITIALIZATION = 4;

    private static Field slf4jField(final String name) throws Exception {
        final Field field = org.slf4j.LoggerFactory.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Field abacusField(final String name) throws Exception {
        final Field field = LoggerFactory.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @Test
    public void testNoDeadlockDuringConcurrentSlf4jInitialization() throws Exception {
        // Ensure both factories have completed their static/initial initialization before toggling state.
        org.slf4j.LoggerFactory.getILoggerFactory();
        final String warmupName = "test.slf4j.deadlock.warmup." + System.nanoTime();
        LoggerFactory.getLogger(warmupName);
        ((Map<?, ?>) abacusField("namedLoggers").get(null)).remove(warmupName);

        final Field slf4jStateField = slf4jField("INITIALIZATION_STATE");
        final SubstituteServiceProvider substProvider = (SubstituteServiceProvider) slf4jField("SUBST_PROVIDER").get(null);
        final Field logTypeField = abacusField("logType");
        final Field initializedField = abacusField("initialized");

        final int oldSlf4jState = slf4jStateField.getInt(null);
        final int oldLogType = logTypeField.getInt(null);
        final boolean oldInitialized = initializedField.getBoolean(null);

        final String nameA = "test.slf4j.deadlock.threadA." + System.nanoTime();
        final String nameB = "test.slf4j.deadlock.threadB." + System.nanoTime();

        final CountDownLatch slf4jLockAcquired = new CountDownLatch(1);
        final CountDownLatch abacusLockAcquired = new CountDownLatch(1);
        final AtomicReference<Logger> loggerFromA = new AtomicReference<>();
        final AtomicReference<Logger> loggerFromB = new AtomicReference<>();
        final AtomicReference<Throwable> failure = new AtomicReference<>();

        try {
            slf4jStateField.setInt(null, SLF4J_ONGOING_INITIALIZATION);
            logTypeField.setInt(null, 1);
            initializedField.setBoolean(null, true);

            // Thread A simulates org.slf4j.LoggerFactory.performInitialization() holding
            // org.slf4j.LoggerFactory.class while an SLF4J provider/appender calls LoggerFactory.getLogger(...).
            final Thread threadA = new Thread(() -> {
                try {
                    synchronized (org.slf4j.LoggerFactory.class) {
                        slf4jLockAcquired.countDown();
                        if (!abacusLockAcquired.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("Timed out waiting for Thread B to acquire LoggerFactory.class");
                        }
                        loggerFromA.set(LoggerFactory.getLogger(nameA));
                    }
                } catch (final Throwable t) {
                    failure.compareAndSet(null, t);
                }
            }, "slf4j-init-thread");

            // Thread B simulates a concurrent caller inside LoggerFactory.getLogger(...) holding
            // com.landawn.abacus.logging.LoggerFactory.class while constructing SLF4JLogger.
            final Thread threadB = new Thread(() -> {
                try {
                    if (!slf4jLockAcquired.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Timed out waiting for Thread A to acquire org.slf4j.LoggerFactory.class");
                    }
                    synchronized (LoggerFactory.class) {
                        abacusLockAcquired.countDown();
                        loggerFromB.set(LoggerFactory.getLogger(nameB));
                    }
                } catch (final Throwable t) {
                    failure.compareAndSet(null, t);
                }
            }, "abacus-logger-thread");

            threadA.start();
            threadB.start();

            threadA.join(5000);
            threadB.join(5000);

            assertFalse(threadA.isAlive(), "Thread A deadlocked waiting for com.landawn.abacus.logging.LoggerFactory.class");
            assertFalse(threadB.isAlive(), "Thread B deadlocked waiting for org.slf4j.LoggerFactory.class");
            assertNull(failure.get());
            assertInstanceOf(SLF4JLogger.class, loggerFromA.get());
            assertInstanceOf(SLF4JLogger.class, loggerFromB.get());
            assertEquals(nameA, loggerFromA.get().getName());
            assertEquals(nameB, loggerFromB.get().getName());
        } finally {
            slf4jStateField.setInt(null, oldSlf4jState);
            logTypeField.setInt(null, oldLogType);
            initializedField.setBoolean(null, oldInitialized);
            final Map<?, ?> namedLoggers = (Map<?, ?>) abacusField("namedLoggers").get(null);
            namedLoggers.remove(nameA);
            namedLoggers.remove(nameB);
            substProvider.getSubstituteLoggerFactory().clear();
        }
    }

    @Test
    public void testSubstituteLoggerFactoryDuringOngoingInitUpgradesToLocationAware() throws Exception {
        org.slf4j.LoggerFactory.getILoggerFactory();
        final Field slf4jStateField = slf4jField("INITIALIZATION_STATE");
        final SubstituteServiceProvider substProvider = (SubstituteServiceProvider) slf4jField("SUBST_PROVIDER").get(null);
        final int oldSlf4jState = slf4jStateField.getInt(null);
        final String name = "test.slf4j.substitute.upgrade." + System.nanoTime();

        try {
            slf4jStateField.setInt(null, SLF4J_ONGOING_INITIALIZATION);

            final SLF4JLogger logger = new SLF4JLogger(name);
            assertEquals(name, logger.getName());

            final Field implField = SLF4JLogger.class.getDeclaredField("loggerImpl");
            implField.setAccessible(true);
            final Object impl = implField.get(logger);
            assertInstanceOf(SubstituteLogger.class, impl);

            final AtomicReference<String> recordedFqcn = new AtomicReference<>();
            final AtomicReference<String> recordedMessage = new AtomicReference<>();
            final AtomicReference<Integer> recordedLevel = new AtomicReference<>();
            final LocationAwareLogger delegate = (LocationAwareLogger) Proxy.newProxyInstance(LocationAwareLogger.class.getClassLoader(),
                    new Class<?>[] { LocationAwareLogger.class }, (proxy, method, args) -> {
                        if ("log".equals(method.getName())) {
                            recordedFqcn.set((String) args[1]);
                            recordedLevel.set((Integer) args[2]);
                            recordedMessage.set((String) args[3]);
                            return null;
                        }
                        if (method.getReturnType() == boolean.class) {
                            return true;
                        }
                        if ("getName".equals(method.getName())) {
                            return name;
                        }
                        return null;
                    });

            ((SubstituteLogger) impl).setDelegate(delegate);
            logger.info("upgraded-message");

            assertEquals(SLF4JLogger.class.getName(), recordedFqcn.get());
            assertEquals(INFO_INT, recordedLevel.get());
            assertEquals("upgraded-message", recordedMessage.get());
        } finally {
            slf4jStateField.setInt(null, oldSlf4jState);
            substProvider.getSubstituteLoggerFactory().clear();
        }
    }

    @Test
    public void testConstructorRejectsNOPLoggerFactory() throws Exception {
        org.slf4j.LoggerFactory.getILoggerFactory();
        final Field slf4jStateField = slf4jField("INITIALIZATION_STATE");
        final int oldSlf4jState = slf4jStateField.getInt(null);

        try {
            slf4jStateField.setInt(null, SLF4J_NOP_FALLBACK_INITIALIZATION);
            final RuntimeException ex = assertThrows(RuntimeException.class, () -> new SLF4JLogger("test.slf4j.nop"));
            assertNotNull(ex.getMessage());
            assertTrue(ex.getMessage().contains("Failed to initialize SLF4J Logger Factory"));
        } finally {
            slf4jStateField.setInt(null, oldSlf4jState);
        }
    }
}
