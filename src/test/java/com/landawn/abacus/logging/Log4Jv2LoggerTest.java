package com.landawn.abacus.logging;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.simple.SimpleLoggerContextFactory;
import org.apache.logging.log4j.spi.LoggerContext;
import org.apache.logging.log4j.spi.LoggerContextFactory;
import org.apache.logging.log4j.spi.Provider;
import org.apache.logging.log4j.util.ProviderUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import com.landawn.abacus.TestBase;

public class Log4Jv2LoggerTest extends TestBase {

    private static boolean isLog4j2Available() {
        try {
            Class.forName("org.apache.logging.log4j.LogManager");
            Class.forName("org.apache.logging.log4j.spi.ExtendedLogger");
            return true;
        } catch (final ClassNotFoundException e) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static Collection<Provider> getProviderCollection() throws Exception {
        // Trigger lazyInit() first so ProviderUtil.PROVIDER is populated and won't re-scan providers later.
        ProviderUtil.hasProviders();
        final Field providersField = ProviderUtil.class.getDeclaredField("PROVIDERS");
        providersField.setAccessible(true);
        return (Collection<Provider>) providersField.get(null);
    }

    private static Field loggerFactoryField(final String name) throws Exception {
        final Field field = LoggerFactory.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @Test
    @EnabledIf("isLog4j2Available")
    public void testConstructorRejectsApiOnlySimpleLoggerContextFactory() throws Exception {
        synchronized (LoggerFactory.class) {
            final LoggerContextFactory originalFactory = LogManager.getFactory();
            final Collection<Provider> providers = getProviderCollection();
            final List<Provider> savedProviders = new ArrayList<>(providers);
            try {
                providers.clear();
                LogManager.setFactory(SimpleLoggerContextFactory.INSTANCE);

                assertFalse(ProviderUtil.hasProviders());
                assertInstanceOf(SimpleLoggerContextFactory.class, LogManager.getFactory());

                final RuntimeException ex = assertThrows(RuntimeException.class, () -> new Log4Jv2Logger("test.log4j2.apiOnly"));
                assertTrue(ex.getMessage().contains("no logging provider found"));
            } finally {
                LogManager.setFactory(originalFactory);
                providers.clear();
                providers.addAll(savedProviders);
            }
        }
    }

    @Test
    @EnabledIf("isLog4j2Available")
    public void testConstructorAllowsCustomFactoryWithoutProviders() throws Exception {
        synchronized (LoggerFactory.class) {
            final LoggerContextFactory originalFactory = LogManager.getFactory();
            final Collection<Provider> providers = getProviderCollection();
            final List<Provider> savedProviders = new ArrayList<>(providers);
            final LoggerContextFactory customFactory = new LoggerContextFactory() {
                @Override
                public LoggerContext getContext(final String fqcn, final ClassLoader loader, final Object externalContext, final boolean currentContext) {
                    return originalFactory.getContext(fqcn, loader, externalContext, currentContext);
                }

                @Override
                public LoggerContext getContext(final String fqcn, final ClassLoader loader, final Object externalContext, final boolean currentContext,
                        final URI configLocation, final String name) {
                    return originalFactory.getContext(fqcn, loader, externalContext, currentContext, configLocation, name);
                }

                @Override
                public void removeContext(final LoggerContext context) {
                    originalFactory.removeContext(context);
                }

                @Override
                public boolean isClassLoaderDependent() {
                    return originalFactory.isClassLoaderDependent();
                }
            };
            try {
                providers.clear();
                LogManager.setFactory(customFactory);

                assertFalse(ProviderUtil.hasProviders());
                assertFalse(LogManager.getFactory() instanceof SimpleLoggerContextFactory);

                final Log4Jv2Logger logger = assertDoesNotThrow(() -> new Log4Jv2Logger("test.log4j2.customFactory"));
                assertEquals("test.log4j2.customFactory", logger.getName());
                assertDoesNotThrow(() -> logger.info("Custom factory message"));
            } finally {
                LogManager.setFactory(originalFactory);
                providers.clear();
                providers.addAll(savedProviders);
            }
        }
    }

    @Test
    @EnabledIf("isLog4j2Available")
    public void testConstructorAllowsSimpleFactoryWhenProvidersPresent() throws Exception {
        synchronized (LoggerFactory.class) {
            final LoggerContextFactory originalFactory = LogManager.getFactory();
            final Collection<Provider> providers = getProviderCollection();
            if (providers.isEmpty()) {
                return;
            }
            try {
                LogManager.setFactory(SimpleLoggerContextFactory.INSTANCE);

                assertTrue(ProviderUtil.hasProviders());
                assertInstanceOf(SimpleLoggerContextFactory.class, LogManager.getFactory());

                final Log4Jv2Logger logger = assertDoesNotThrow(() -> new Log4Jv2Logger("test.log4j2.simpleWithProvider"));
                assertEquals("test.log4j2.simpleWithProvider", logger.getName());
            } finally {
                LogManager.setFactory(originalFactory);
            }
        }
    }

    @Test
    @EnabledIf("isLog4j2Available")
    public void testLoggerFactoryFallsBackToJdkLoggerWhenLog4j2HasNoProviders() throws Exception {
        synchronized (LoggerFactory.class) {
            final Field typeField = loggerFactoryField("logType");
            final Field initializedField = loggerFactoryField("initialized");
            final int oldType = typeField.getInt(null);
            final boolean oldInitialized = initializedField.getBoolean(null);
            final LoggerContextFactory originalFactory = LogManager.getFactory();
            final Collection<Provider> providers = getProviderCollection();
            final List<Provider> savedProviders = new ArrayList<>(providers);
            final String name = "test.log4j2.fallback.jdk." + System.nanoTime();
            try {
                providers.clear();
                LogManager.setFactory(SimpleLoggerContextFactory.INSTANCE);
                typeField.setInt(null, 2);
                initializedField.setBoolean(null, false);

                final Logger logger = LoggerFactory.getLogger(name);
                assertInstanceOf(JdkLogger.class, logger);
                assertEquals(name, logger.getName());
                assertTrue(initializedField.getBoolean(null));
                assertEquals(3, typeField.getInt(null));
                assertSame(logger, LoggerFactory.getLogger(name));
            } finally {
                LogManager.setFactory(originalFactory);
                providers.clear();
                providers.addAll(savedProviders);
                typeField.setInt(null, oldType);
                initializedField.setBoolean(null, oldInitialized);
                ((Map<?, ?>) loggerFactoryField("namedLoggers").get(null)).remove(name);
            }
        }
    }
}
