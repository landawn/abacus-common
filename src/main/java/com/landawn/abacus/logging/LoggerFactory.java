/*
 * Copyright (C) 2015 HaiYang Li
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

package com.landawn.abacus.logging;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.landawn.abacus.annotation.SuppressFBWarnings;

/**
 * A factory for creating Logger objects with automatic detection of the logging framework.
 *
 * <p>This factory automatically detects and initializes the appropriate logging implementation
 * in the following order of preference:</p>
 * <ol>
 *   <li>Android Logger (on Android platform, loaded reflectively from a separate module)</li>
 *   <li>SLF4J Logger</li>
 *   <li>Log4j v2 Logger</li>
 *   <li>JDK Logger (fallback)</li>
 * </ol>
 *
 * <p>The factory maintains a cache of logger instances to avoid creating multiple instances
 * for the same logger name. Failure to initialize an optional backend causes the factory to try
 * the next backend, but JVM-fatal errors ({@link VirtualMachineError} and {@link ThreadDeath}) are
 * propagated instead of being silently converted into a logging fallback, including when wrapped
 * by reflective constructor invocation. A backend is cached only after initialization succeeds. The JDK
 * fallback is the exception: it is always cached, and a failure of its first-use banner (for example a
 * {@code java.util.logging.Handler} that throws) is swallowed rather than propagated to the caller, since
 * there is no further backend to fall back to.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Get logger by class
 * Logger logger = LoggerFactory.getLogger(MyClass.class);
 * logger.info("Application started");
 *
 * // Get logger by name
 * Logger customLogger = LoggerFactory.getLogger("com.myapp.CustomLogger");
 * customLogger.debug("Debug message");
 *
 * // Get root logger
 * Logger rootLogger = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
 * }</pre>
 *
 */
public final class LoggerFactory {

    private static final String JAVA_VENDOR = System.getProperty("java.vendor");

    private static final String JAVA_VM_VENDOR = System.getProperty("java.vm.vendor");

    private static final boolean IS_ANDROID_PLATFORM = (JAVA_VENDOR != null && JAVA_VENDOR.toUpperCase(Locale.ROOT).contains("ANDROID"))
            || (JAVA_VM_VENDOR != null && JAVA_VM_VENDOR.toUpperCase(Locale.ROOT).contains("ANDROID"));

    // Declared before jdkLogger so any re-entrant class-init call to getLogger(...) sees non-null maps.
    private static final Map<String, Logger> namedLoggers = new ConcurrentHashMap<>();

    private static volatile int logType = 0;

    private static volatile boolean initialized = false;

    // Guards against re-entrant getLogger(...) calls triggered from inside a logging handler/appender
    // while the first-use initialization banner is being emitted on the current thread. Loggers created
    // during banner emission are staged in pendingLoggers and committed to namedLoggers only if the
    // backend's banner succeeds (or discarded if the candidate fails and falls back).
    // initializingLogType tracks the active candidate backend index so re-entrant lookups during a
    // fallback banner use that active candidate rather than the stale pre-fallback logType.
    private static boolean initializing = false;

    private static int initializingLogType = 0;

    private static final Map<String, Logger> pendingLoggers = new HashMap<>();

    // Lazily initialized under LoggerFactory.class inside initialization so <clinit> never triggers
    // JUL LogManager initialization or hits a null jdkLogger during re-entrant getLogger(...) calls.
    private static Logger jdkLogger;

    private static Constructor<?> androidLoggerConstructor;

    private LoggerFactory() {
        // Utility class - prevent instantiation
    }

    /**
     * Gets a logger instance for the specified class.
     *
     * <p>This method creates a logger with the fully qualified class name. If a logger
     * with the same name already exists, the cached instance is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * public class MyService {
     *     private static final Logger logger = LoggerFactory.getLogger(MyService.class);
     *
     *     public void doSomething() {
     *         logger.debug("Starting operation");
     *     }
     * }
     * }</pre>
     *
     * @param targetClass the class for which to get the logger; must not be {@code null}
     * @return a Logger instance for the specified class
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    public static Logger getLogger(final Class<?> targetClass) throws IllegalArgumentException {
        // Avoid N.checkArgNotNull here: CommonUtil.<clinit> -> ClassUtil.<clinit> calls LoggerFactory.getLogger,
        // which would cause a static-initialization cycle when LoggerFactory is loaded before CommonUtil.
        if (targetClass == null) {
            throw new IllegalArgumentException("'targetClass' cannot be null");
        }

        return getLogger(targetClass.getName());
    }

    /**
     * Gets a logger instance for the specified name.
     *
     * <p>This method returns a cached logger if one exists for the given name, otherwise
     * it creates a new logger starting with the last successfully selected logging framework.
     * If that backend fails to initialize the new logger, selection continues to the next fallback.</p>
     *
     * <p>Cache hits are lock-free. Creation of a missing logger uses double-checked locking
     * so concurrent callers do not serialize on the common (already-cached) path. Created loggers
     * are cached by name for the lifetime of the classloader; prefer static or bounded logger names
     * rather than unbounded per-request identifiers.</p>
     *
     * <p>The logging framework detection order is:</p>
     * <ol>
     *   <li>Android Logger (only on Android platform)</li>
     *   <li>SLF4J Logger</li>
     *   <li>Log4j v2 Logger</li>
     *   <li>JDK Logger (fallback)</li>
     * </ol>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Logger logger = LoggerFactory.getLogger("com.mycompany.MyComponent");
     * logger.warn("Configuration not found, using defaults");
     * }</pre>
     *
     * @param name the name of the logger; must not be {@code null}
     * @return a Logger instance for the specified name
     * @throws IllegalArgumentException if {@code name} is {@code null}.
     */
    @SuppressFBWarnings("SF_SWITCH_FALLTHROUGH")
    @SuppressWarnings("fallthrough")
    public static Logger getLogger(final String name) throws IllegalArgumentException {
        if (name == null) {
            throw new IllegalArgumentException("'name' cannot be null");
        }

        Logger logger = namedLoggers.get(name);

        if (logger != null) {
            return logger;
        }

        synchronized (LoggerFactory.class) {
            logger = namedLoggers.get(name);

            if (logger != null) {
                return logger;
            }

            if (initializing) {
                logger = pendingLoggers.get(name);

                if (logger != null) {
                    return logger;
                }
            }

            // Keep optional candidates separate until their construction and initialization banners succeed;
            // a failed candidate must leave logger null so discovery can try the next backend.
            // Guard BOTH backend construction and banner emission with 'initializing' and 'initializingLogType'
            // when !initialized && !initializing so a re-entrant getLogger(...) triggered by a provider/appender
            // during construction or banner logging stages into pendingLoggers instead of prematurely caching
            // a SubstituteLogger or suppressing fallback banners on failure.
            switch (initializing ? initializingLogType : logType) {
                case 0:
                    if (IS_ANDROID_PLATFORM) {
                        try {
                            logger = createOrInitializeBackend(0, name, "Initialized with Android Logger", false);
                            break;
                        } catch (final Throwable e) {
                            rethrowIfFatal(e);
                        }
                    }

                case 1:
                    if (logger == null) {
                        try {
                            logger = createOrInitializeBackend(1, name, "Initialized with SLF4J Logger", false);
                            break;
                        } catch (final Throwable e) {
                            rethrowIfFatal(e);
                        }
                    }

                case 2:
                    if (logger == null) {
                        try {
                            logger = createOrInitializeBackend(2, name, "Initialized with Log4j v2 Logger", false);
                            break;
                        } catch (final Throwable e) {
                            rethrowIfFatal(e);
                        }
                    }

                case 3:
                default:
                    if (logger == null) {
                        // The terminal fallback cannot fall back any further: a banner failure (a throwing JUL
                        // handler, say) must not become a caller-side exception from a static initializer.
                        try {
                            logger = createOrInitializeBackend(3, name, "Initialized with JDK Logger", true);
                        } catch (final Throwable e) {
                            rethrowIfFatal(e);
                            logger = new JdkLogger(name);
                        }
                        break;
                    }
            }

            if (initializing) {
                pendingLoggers.put(name, logger);
                return logger;
            }

            namedLoggers.put(name, logger);
            return logger;
        }
    }

    private static Logger createOrInitializeBackend(final int candidateLogType, final String name, final String banner, final boolean swallowNonFatal)
            throws Throwable {
        if (initialized || initializing) {
            final Logger candidate = instantiateBackend(candidateLogType, name);
            if (initialized) {
                logType = candidateLogType;
            }
            return candidate;
        }

        initializing = true;
        initializingLogType = candidateLogType;
        boolean succeeded = false;

        try {
            final Logger instantiated = instantiateBackend(candidateLogType, name);
            // review 2026-11-26: a backend that asks for the same name while it is being built has already staged
            // a Logger for it (and handed it to that re-entrant caller); keep that one so both callers - and the
            // committed cache - share one instance. put(..) replaced it, so the re-entrant caller kept an orphan.
            final Logger staged = pendingLoggers.putIfAbsent(name, instantiated);
            final Logger candidate = staged == null ? instantiated : staged;

            try {
                if (jdkLogger == null) {
                    jdkLogger = new JdkLogger(LoggerFactory.class.getName());
                }
                jdkLogger.info(banner);
                candidate.info(banner);
                succeeded = true;
            } catch (final Throwable e) {
                rethrowIfFatal(e);

                if (!swallowNonFatal) {
                    throw e;
                }

                succeeded = true;
            }

            initialized = true;
            logType = candidateLogType;
            return candidate;
        } finally {
            initializing = false;
            initializingLogType = 0;

            if (succeeded) {
                namedLoggers.putAll(pendingLoggers);
            }

            pendingLoggers.clear();
        }
    }

    private static Logger instantiateBackend(final int candidateLogType, final String name) throws Throwable {
        return switch (candidateLogType) {
            case 0 -> {
                if (androidLoggerConstructor == null) {
                    androidLoggerConstructor = Class.forName("com.landawn.abacus.logging.AndroidLogger").getDeclaredConstructor(String.class);
                }
                yield (Logger) androidLoggerConstructor.newInstance(name);
            }
            case 1 -> new SLF4JLogger(name);
            case 2 -> new Log4Jv2Logger(name);
            default -> new JdkLogger(name);
        };
    }

    /** Propagates fatal errors, unwrapping failures from reflective backend construction. */
    @SuppressWarnings("removal")
    static void rethrowIfFatal(Throwable e) {
        while (e instanceof InvocationTargetException && e.getCause() != null) {
            e = e.getCause();
        }

        if (e instanceof VirtualMachineError virtualMachineError) {
            throw virtualMachineError;
        }

        if (e instanceof ThreadDeath threadDeath) {
            throw threadDeath;
        }
    }
}
