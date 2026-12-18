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

import static org.slf4j.spi.LocationAwareLogger.DEBUG_INT;
import static org.slf4j.spi.LocationAwareLogger.ERROR_INT;
import static org.slf4j.spi.LocationAwareLogger.INFO_INT;
import static org.slf4j.spi.LocationAwareLogger.TRACE_INT;
import static org.slf4j.spi.LocationAwareLogger.WARN_INT;

import org.slf4j.helpers.NOPLoggerFactory;
import org.slf4j.helpers.SubstituteLogger;
import org.slf4j.spi.LocationAwareLogger;

import com.landawn.abacus.util.N;

/**
 * Logger implementation that delegates to SLF4J (Simple Logging Facade for Java).
 *
 * <p>This implementation provides a bridge to SLF4J, allowing the use of any SLF4J-compatible
 * logging backend (Logback, Log4j, etc.). It supports location-aware logging when the underlying
 * SLF4J implementation provides it, including calls through inherited template and supplier overloads.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Direct delegation to SLF4J logger methods</li>
 *   <li>Support for {@link LocationAwareLogger} for accurate caller information</li>
 *   <li>Throws {@link RuntimeException} if SLF4J is not properly initialized</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // SLF4JLogger is automatically used by LoggerFactory when SLF4J is on classpath
 * Logger logger = LoggerFactory.getLogger(MyClass.class);
 *
 * String backendName = "Logback";
 * logger.info("Using SLF4J with {}", backendName);
 *
 * Exception exception = new Exception("Processing error");
 * logger.error("Operation failed", exception);
 * }</pre>
 *
 */
class SLF4JLogger extends AbstractLogger {

    private static final String FQCN = SLF4JLogger.class.getName();

    private final org.slf4j.Logger loggerImpl;

    private final LocationAwareLogger locationAwareLogger;

    private final SubstituteLogger substituteLogger;

    // Resolves LocationAwareLogger dynamically if this wrapper was created re-entrantly during SLF4J's
    // ONGOING_INITIALIZATION phase (when getLogger returns a SubstituteLogger whose delegate is bound later).
    private LocationAwareLogger resolveLocationAwareLogger() {
        if (locationAwareLogger != null) {
            return locationAwareLogger;
        }

        if (substituteLogger != null && !substituteLogger.isDelegateNull()) {
            final org.slf4j.Logger delegate = substituteLogger.delegate();

            if (delegate instanceof LocationAwareLogger lal) {
                return lal;
            }
        }

        return null;
    }

    /**
     * @throws NullPointerException if {@code level} is {@code null}.
     */
    @Override
    void log(final LogLevel level, final String message) throws NullPointerException {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            super.log(level, message);
        } else {
            lal.log(null, AbstractLogger.class.getName(), toBackendLevel(level), message, null, null);
        }
    }

    /**
     * @throws NullPointerException if {@code level} is {@code null}.
     */
    @Override
    void log(final LogLevel level, final String message, final Throwable throwable) throws NullPointerException {
        final LocationAwareLogger lal = resolveLocationAwareLogger();

        if (lal == null) {
            super.log(level, message, throwable);
        } else {
            lal.log(null, AbstractLogger.class.getName(), toBackendLevel(level), message, null, throwable);
        }
    }

    private static int toBackendLevel(final LogLevel level) {
        return switch (level) {
            case TRACE -> TRACE_INT;
            case DEBUG -> DEBUG_INT;
            case INFO -> INFO_INT;
            case WARN -> WARN_INT;
            case ERROR -> ERROR_INT;
        };
    }

    /**
     * Constructs a SLF4JLogger with the specified name.
     *
     * <p>This constructor obtains a SLF4J logger instance from the SLF4J {@code LoggerFactory}.
     * If SLF4J resolves to {@link NOPLoggerFactory} (for example when no SLF4J provider is bound on
     * the classpath or {@code slf4j-nop} is active), a {@link RuntimeException} is thrown so
     * {@link LoggerFactory} can fall back to the next logging backend.</p>
     *
     * <p>If the obtained logger implements {@link LocationAwareLogger}, it will be used for
     * logging at all levels to provide accurate caller location information.</p>
     *
     * <p><b>Note:</b> The enclosing class is package-private, so this constructor cannot be invoked
     * from outside the {@code com.landawn.abacus.logging} package. Use
     * {@link LoggerFactory#getLogger(Class)} or {@link LoggerFactory#getLogger(String)} to obtain
     * logger instances from application code.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Correct way to obtain a logger
     * Logger logger = LoggerFactory.getLogger(MyClass.class);
     * logger.info("SLF4J logger initialized");
     * }</pre>
     *
     * @param name the name of the logger; must not be {@code null}
     * @throws IllegalArgumentException if {@code name} is {@code null}
     * @throws RuntimeException if {@code org.slf4j.LoggerFactory.getILoggerFactory()} resolves to
     *         {@link NOPLoggerFactory} or a provider returns no logger for the requested name
     */
    public SLF4JLogger(final String name) throws RuntimeException {
        super(name);

        final org.slf4j.ILoggerFactory factory = org.slf4j.LoggerFactory.getILoggerFactory();

        if (factory instanceof NOPLoggerFactory) {
            throw new RuntimeException("Failed to initialize SLF4J Logger Factory");
        }

        // Do not synchronize on org.slf4j.LoggerFactory.class when SLF4J returns SubstituteLoggerFactory:
        // SLF4J intentionally returns it lock-free during ONGOING_INITIALIZATION while holding
        // org.slf4j.LoggerFactory.class across performInitialization(). Acquiring that monitor while
        // com.landawn.abacus.logging.LoggerFactory.class is held would cause an AB-BA deadlock if an SLF4J
        // provider or appender calls LoggerFactory.getLogger(...) during initialization. Once SLF4J finishes
        // binding, resolveLocationAwareLogger() dynamically picks up any LocationAwareLogger delegate.
        loggerImpl = factory.getLogger(name);
        // A warm lookup skips the initialization banner, so it would cache a broken
        // adapter indefinitely unless construction itself rejects the missing delegate.
        if (loggerImpl == null) {
            throw new IllegalStateException("SLF4J returned no logger for " + name);
        }

        locationAwareLogger = loggerImpl instanceof LocationAwareLogger lal ? lal : null;
        substituteLogger = loggerImpl instanceof SubstituteLogger sub ? sub : null;
    }

    /**
     * Package-private constructor that wraps a pre-existing SLF4J logger instance.
     *
     * <p>Intended primarily for testing and advanced scenarios where a specific SLF4J logger
     * needs to be wrapped without going through {@link org.slf4j.LoggerFactory}.</p>
     *
     * @param name the name of the logger; must not be {@code null}
     * @param loggerImpl the SLF4J logger instance to delegate to; must not be {@code null}; if it implements
     *                   {@link LocationAwareLogger}, location-aware logging is used
     * @throws IllegalArgumentException if {@code name} or {@code loggerImpl} is {@code null}
     */
    SLF4JLogger(final String name, final org.slf4j.Logger loggerImpl) {
        super(name);
        N.checkArgNotNull(loggerImpl, "loggerImpl");
        this.loggerImpl = loggerImpl;
        locationAwareLogger = loggerImpl instanceof LocationAwareLogger lal ? lal : null;
        substituteLogger = loggerImpl instanceof SubstituteLogger sub ? sub : null;
    }

    /**
     * Checks if TRACE level logging is enabled.
     *
     * <p>Delegates directly to the SLF4J logger's trace level check.</p>
     *
     * @return {@code true} if this Logger is enabled for the TRACE level, {@code false} otherwise
     */
    @Override
    public boolean isTraceEnabled() {
        return loggerImpl.isTraceEnabled();
    }

    /**
     * Logs a message at TRACE level.
     *
     * <p>If the underlying logger supports location awareness ({@link LocationAwareLogger}),
     * it is used to provide accurate caller location information. Otherwise, delegates
     * directly to the standard SLF4J logger.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Entering method calculateTotal");
     * }</pre>
     *
     * @param msg the message to log
     */
    @Override
    public void trace(final String msg) {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            loggerImpl.trace(msg);
        } else {
            lal.log(null, FQCN, TRACE_INT, msg, null, null);
        }
    }

    /**
     * Logs a message at TRACE level with an exception.
     *
     * <p>If the underlying logger supports location awareness ({@link LocationAwareLogger}),
     * it is used to provide accurate caller location information. Otherwise, delegates
     * directly to the standard SLF4J logger.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Exception e = new Exception("Detailed trace");
     * logger.trace("Method execution trace", e);
     * }</pre>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void trace(final String msg, final Throwable t) {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            loggerImpl.trace(msg, t);
        } else {
            lal.log(null, FQCN, TRACE_INT, msg, null, t);
        }
    }

    /**
     * Checks if DEBUG level logging is enabled.
     *
     * <p>Delegates directly to the SLF4J logger's debug level check.</p>
     *
     * @return {@code true} if this Logger is enabled for the DEBUG level, {@code false} otherwise
     */
    @Override
    public boolean isDebugEnabled() {
        return loggerImpl.isDebugEnabled();
    }

    /**
     * Logs a message at DEBUG level.
     *
     * <p>If the underlying logger supports location awareness ({@link LocationAwareLogger}),
     * it is used to provide accurate caller location information. Otherwise, delegates
     * directly to the standard SLF4J logger.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("Database connection established");
     * }</pre>
     *
     * @param msg the message to log
     */
    @Override
    public void debug(final String msg) {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            loggerImpl.debug(msg);
        } else {
            lal.log(null, FQCN, DEBUG_INT, msg, null, null);
        }
    }

    /**
     * Logs a message at DEBUG level with an exception.
     *
     * <p>If the underlying logger supports location awareness ({@link LocationAwareLogger}),
     * it is used to provide accurate caller location information. Otherwise, delegates
     * directly to the standard SLF4J logger.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Exception e = new SQLException("Query failed");
     * logger.debug("Failed to execute query", e);
     * }</pre>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void debug(final String msg, final Throwable t) {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            loggerImpl.debug(msg, t);
        } else {
            lal.log(null, FQCN, DEBUG_INT, msg, null, t);
        }
    }

    /**
     * Checks if INFO level logging is enabled.
     *
     * <p>Delegates directly to the SLF4J logger's info level check.</p>
     *
     * @return {@code true} if this Logger is enabled for the INFO level, {@code false} otherwise
     */
    @Override
    public boolean isInfoEnabled() {
        return loggerImpl.isInfoEnabled();
    }

    /**
     * Logs a message at INFO level.
     *
     * <p>If the underlying logger supports location awareness ({@link LocationAwareLogger}),
     * it is used to provide accurate caller location information. Otherwise, delegates
     * directly to the standard SLF4J logger.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Service initialized successfully");
     * }</pre>
     *
     * @param msg the message to log
     */
    @Override
    public void info(final String msg) {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            loggerImpl.info(msg);
        } else {
            lal.log(null, FQCN, INFO_INT, msg, null, null);
        }
    }

    /**
     * Logs a message at INFO level with an exception.
     *
     * <p>If the underlying logger supports location awareness ({@link LocationAwareLogger}),
     * it is used to provide accurate caller location information. Otherwise, delegates
     * directly to the standard SLF4J logger.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Exception e = new IOException("Config file not found");
     * logger.info("Using default configuration", e);
     * }</pre>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void info(final String msg, final Throwable t) {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            loggerImpl.info(msg, t);
        } else {
            lal.log(null, FQCN, INFO_INT, msg, null, t);
        }
    }

    /**
     * Checks if WARN level logging is enabled.
     *
     * <p>Delegates directly to the SLF4J logger's warn level check.</p>
     *
     * @return {@code true} if this Logger is enabled for the WARN level, {@code false} otherwise
     */
    @Override
    public boolean isWarnEnabled() {
        return loggerImpl.isWarnEnabled();
    }

    /**
     * Logs a message at WARN level.
     *
     * <p>If the underlying logger supports location awareness ({@link LocationAwareLogger}),
     * it is used to provide accurate caller location information. Otherwise, delegates
     * directly to the standard SLF4J logger.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Resource usage approaching limit");
     * }</pre>
     *
     * @param msg the message to log
     */
    @Override
    public void warn(final String msg) {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            loggerImpl.warn(msg);
        } else {
            lal.log(null, FQCN, WARN_INT, msg, null, null);
        }
    }

    /**
     * Logs a message at WARN level with an exception.
     *
     * <p>If the underlying logger supports location awareness ({@link LocationAwareLogger}),
     * it is used to provide accurate caller location information. Otherwise, delegates
     * directly to the standard SLF4J logger.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Exception e = new TimeoutException("Request timeout");
     * logger.warn("Request processing delayed", e);
     * }</pre>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void warn(final String msg, final Throwable t) {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            loggerImpl.warn(msg, t);
        } else {
            lal.log(null, FQCN, WARN_INT, msg, null, t);
        }
    }

    /**
     * Checks if ERROR level logging is enabled.
     *
     * <p>Delegates directly to the SLF4J logger's error level check.</p>
     *
     * @return {@code true} if this Logger is enabled for the ERROR level, {@code false} otherwise
     */
    @Override
    public boolean isErrorEnabled() {
        return loggerImpl.isErrorEnabled();
    }

    /**
     * Logs a message at ERROR level.
     *
     * <p>If the underlying logger supports location awareness ({@link LocationAwareLogger}),
     * it is used to provide accurate caller location information. Otherwise, delegates
     * directly to the standard SLF4J logger.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("Critical system failure detected");
     * }</pre>
     *
     * @param msg the message to log
     */
    @Override
    public void error(final String msg) {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            loggerImpl.error(msg);
        } else {
            lal.log(null, FQCN, ERROR_INT, msg, null, null);
        }
    }

    /**
     * Logs a message at ERROR level with an exception.
     *
     * <p>If the underlying logger supports location awareness ({@link LocationAwareLogger}),
     * it is used to provide accurate caller location information. Otherwise, delegates
     * directly to the standard SLF4J logger.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     criticalOperation();
     * } catch (Exception e) {
     *     logger.error("Critical operation failed", e);
     *     throw e;
     * }
     * }</pre>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void error(final String msg, final Throwable t) {
        final LocationAwareLogger lal = resolveLocationAwareLogger();
        if (lal == null) {
            loggerImpl.error(msg, t);
        } else {
            lal.log(null, FQCN, ERROR_INT, msg, null, t);
        }
    }
}
