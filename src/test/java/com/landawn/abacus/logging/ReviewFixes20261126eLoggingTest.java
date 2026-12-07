package com.landawn.abacus.logging;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Regression test for the 2026-11-26 external-review fix B17a: a backend that asks {@link LoggerFactory} for the same
 * name while it is being built during first-use initialization must end up with the same Logger instance as the
 * outer caller.
 */
public class ReviewFixes20261126eLoggingTest extends TestBase {

    static final String NAME = ReviewFixes20261126eLoggingTest.class.getName() + ".reentrant." + System.nanoTime();

    static volatile Logger innerLogger;

    /** Stands in for a backend whose construction re-enters the factory for its own name. */
    public static class ReentrantLogger extends JdkLogger {
        public ReentrantLogger(final String name) {
            super(name);

            if (NAME.equals(name) && innerLogger == null) {
                innerLogger = LoggerFactory.getLogger(name);
            }
        }
    }

    private static Field field(final String name) throws Exception {
        final Field f = LoggerFactory.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @Test
    public void testB17a_reentrantGetLoggerDuringInitializationSharesInstance() throws Exception {
        synchronized (LoggerFactory.class) {
            final Field initialized = field("initialized");
            final Field logType = field("logType");
            final Field androidCtor = field("androidLoggerConstructor");

            final Object savedInitialized = initialized.get(null);
            final Object savedLogType = logType.get(null);
            final Object savedCtor = androidCtor.get(null);

            final Constructor<?> ctor = ReentrantLogger.class.getDeclaredConstructor(String.class);
            final Method createOrInitializeBackend = LoggerFactory.class.getDeclaredMethod("createOrInitializeBackend", int.class, String.class, String.class,
                    boolean.class);
            createOrInitializeBackend.setAccessible(true);

            final Logger outer;

            try {
                // Re-run the first-use initialization path with backend 0 built by ReentrantLogger.
                initialized.set(null, false);
                androidCtor.set(null, ctor);
                innerLogger = null;

                outer = (Logger) createOrInitializeBackend.invoke(null, 0, NAME, "ReviewFixes20261126eLoggingTest banner", false);
            } finally {
                initialized.set(null, savedInitialized);
                logType.set(null, savedLogType);
                androidCtor.set(null, savedCtor);
            }

            assertNotNull(innerLogger);
            assertSame(innerLogger, outer);
            assertSame(outer, LoggerFactory.getLogger(NAME));
        }
    }
}
