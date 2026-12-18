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

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.simple.SimpleLoggerContextFactory;
import org.apache.logging.log4j.spi.ExtendedLogger;
import org.apache.logging.log4j.util.ProviderUtil;

/**
 * Logger implementation that delegates to Apache Log4j 2.
 *
 * <p>This implementation provides a bridge to Log4j 2, leveraging its {@link ExtendedLogger}
 * interface for optimal performance and accurate caller location information. The logger
 * uses the {@code logIfEnabled} methods which provide efficient level checking. Caller locations
 * identify application code for direct calls and inherited template/supplier overloads alike.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Direct integration with Log4j 2's {@code ExtendedLogger}</li>
 *   <li>Accurate caller location information using FQCN</li>
 *   <li>Efficient level checking with {@code logIfEnabled}</li>
 *   <li>Full support for all logging levels</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Log4Jv2Logger is automatically used by LoggerFactory when Log4j 2 is on classpath
 * Logger logger = LoggerFactory.getLogger(MyClass.class);
 *
 * int recordCount = 100;
 * logger.debug("Processing {} records", recordCount);
 *
 * Exception sqlException = new Exception("Connection timeout");
 * logger.error("Database connection failed", sqlException);
 * }</pre>
 *
 */
class Log4Jv2Logger extends AbstractLogger {

    /**
     * Fully qualified class name used for accurate caller location detection.
     */
    static final String FQCN = Log4Jv2Logger.class.getName();

    private final ExtendedLogger loggerImpl;

    /**
     * @throws NullPointerException if {@code level} is {@code null}.
     */
    @Override
    void log(final LogLevel level, final String message) throws NullPointerException {
        // The message-only form, exactly like trace(String) etc. below: logIfEnabled(fqcn, level, marker, message, null)
        // is not equivalent, because Log4j consults Filter.filter(.., Object, Throwable) for it instead of
        // Filter.filter(.., String, Object...), so a filter implementing only the latter was bypassed by the inherited
        // template and supplier overloads while still applying to the direct message-only calls.
        loggerImpl.logIfEnabled(AbstractLogger.class.getName(), toBackendLevel(level), null, message);
    }

    /**
     * @throws NullPointerException if {@code level} is {@code null}.
     */
    @Override
    void log(final LogLevel level, final String message, final Throwable throwable) throws NullPointerException {
        loggerImpl.logIfEnabled(AbstractLogger.class.getName(), toBackendLevel(level), null, message, throwable);
    }

    private static Level toBackendLevel(final LogLevel level) {
        return switch (level) {
            case TRACE -> Level.TRACE;
            case DEBUG -> Level.DEBUG;
            case INFO -> Level.INFO;
            case WARN -> Level.WARN;
            case ERROR -> Level.ERROR;
        };
    }

    /**
     * Constructs a {@code Log4Jv2Logger} with the specified name.
     *
     * <p>This constructor obtains a Log4j 2 logger instance from the {@code LogManager}
     * and casts it to {@link ExtendedLogger} for access to advanced features.
     * {@link Logger#ROOT_LOGGER_NAME} selects Log4j's native root logger (whose Log4j logger
     * name on emitted events is {@code ""}, while {@link #getName()} returns {@code "ROOT"}).
     * If {@code log4j-api} is on the classpath without any Log4j 2 logging provider (falling back
     * to {@link SimpleLoggerContextFactory}), a {@link RuntimeException} is thrown so
     * {@link LoggerFactory} can fall back to {@link JdkLogger}.</p>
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
     * logger.info("Log4j 2 logger initialized");
     * }</pre>
     *
     * @param name the name of the logger; must not be {@code null}
     * @throws IllegalArgumentException if {@code name} is {@code null}
     * @throws RuntimeException if no Log4j 2 logging provider is bound and {@code LogManager} falls back
     *         to {@link SimpleLoggerContextFactory}, or a provider returns no logger for the requested name
     */
    public Log4Jv2Logger(final String name) {
        super(name);

        // Reject API-only log4j-api (no log4j-core or bridge provider) unless a custom factory was installed,
        // matching SLF4JLogger's NOPLoggerFactory check so LoggerFactory falls back to JdkLogger instead of
        // silently dropping INFO/WARN logs under Log4j's default ERROR-only SimpleLogger.
        if (!ProviderUtil.hasProviders() && org.apache.logging.log4j.LogManager.getFactory() instanceof SimpleLoggerContextFactory) {
            throw new RuntimeException("Failed to initialize Log4j 2 Logger Factory: no logging provider found");
        }

        loggerImpl = (ExtendedLogger) (Logger.ROOT_LOGGER_NAME.equals(name) ? org.apache.logging.log4j.LogManager.getRootLogger()
                : org.apache.logging.log4j.LogManager.getLogger(name));

        if (loggerImpl == null) {
            throw new IllegalStateException("Log4j 2 returned no logger for " + name);
        }
    }

    /**
     * Checks if {@code TRACE} level logging is enabled.
     *
     * <p>Delegates to Log4j 2's level checking mechanism.</p>
     *
     * @return {@code true} if this {@code Logger} is enabled for the {@code TRACE} level, {@code false} otherwise
     */
    @Override
    public boolean isTraceEnabled() {
        return loggerImpl.isEnabled(Level.TRACE);
    }

    /**
     * Logs a message at {@code TRACE} level.
     *
     * <p>Uses {@code logIfEnabled} for efficient logging with proper caller location.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Entering method processData");
     * }</pre>
     *
     * @param msg the message to log
     */
    @Override
    public void trace(final String msg) {
        loggerImpl.logIfEnabled(FQCN, Level.TRACE, null, msg);
    }

    /**
     * Logs a message at {@code TRACE} level with an exception.
     *
     * <p>Uses {@code logIfEnabled} for efficient logging with proper caller location.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Exception e = new Exception("Trace error");
     * logger.trace("Detailed trace information", e);
     * }</pre>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void trace(final String msg, final Throwable t) {
        loggerImpl.logIfEnabled(FQCN, Level.TRACE, null, msg, t);
    }

    /**
     * Checks if {@code DEBUG} level logging is enabled.
     *
     * <p>Delegates to Log4j 2's level checking mechanism.</p>
     *
     * @return {@code true} if this {@code Logger} is enabled for the {@code DEBUG} level, {@code false} otherwise
     */
    @Override
    public boolean isDebugEnabled() {
        return loggerImpl.isEnabled(Level.DEBUG);
    }

    /**
     * Logs a message at {@code DEBUG} level.
     *
     * <p>Uses {@code logIfEnabled} for efficient logging with proper caller location.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("Cache miss for key: userProfile");
     * }</pre>
     *
     * @param msg the message to log
     */
    @Override
    public void debug(final String msg) {
        loggerImpl.logIfEnabled(FQCN, Level.DEBUG, null, msg);
    }

    /**
     * Logs a message at {@code DEBUG} level with an exception.
     *
     * <p>Uses {@code logIfEnabled} for efficient logging with proper caller location.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Exception e = new SQLException("Connection failed");
     * logger.debug("Database query attempt failed", e);
     * }</pre>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void debug(final String msg, final Throwable t) {
        loggerImpl.logIfEnabled(FQCN, Level.DEBUG, null, msg, t);
    }

    /**
     * Checks if {@code INFO} level logging is enabled.
     *
     * <p>Delegates to Log4j 2's level checking mechanism.</p>
     *
     * @return {@code true} if this {@code Logger} is enabled for the {@code INFO} level, {@code false} otherwise
     */
    @Override
    public boolean isInfoEnabled() {
        return loggerImpl.isEnabled(Level.INFO);
    }

    /**
     * Logs a message at {@code INFO} level.
     *
     * <p>Uses {@code logIfEnabled} for efficient logging with proper caller location.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Application started successfully");
     * }</pre>
     *
     * @param msg the message to log
     */
    @Override
    public void info(final String msg) {
        loggerImpl.logIfEnabled(FQCN, Level.INFO, null, msg);
    }

    /**
     * Logs a message at {@code INFO} level with an exception.
     *
     * <p>Uses {@code logIfEnabled} for efficient logging with proper caller location.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Exception e = new ConfigurationException("Config file missing");
     * logger.info("Using default configuration", e);
     * }</pre>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void info(final String msg, final Throwable t) {
        loggerImpl.logIfEnabled(FQCN, Level.INFO, null, msg, t);
    }

    /**
     * Checks if {@code WARN} level logging is enabled.
     *
     * <p>Delegates to Log4j 2's level checking mechanism.</p>
     *
     * @return {@code true} if this {@code Logger} is enabled for the {@code WARN} level, {@code false} otherwise
     */
    @Override
    public boolean isWarnEnabled() {
        return loggerImpl.isEnabled(Level.WARN);
    }

    /**
     * Logs a message at {@code WARN} level.
     *
     * <p>Uses {@code logIfEnabled} for efficient logging with proper caller location.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Connection pool running low on connections");
     * }</pre>
     *
     * @param msg the message to log
     */
    @Override
    public void warn(final String msg) {
        loggerImpl.logIfEnabled(FQCN, Level.WARN, null, msg);
    }

    /**
     * Logs a message at {@code WARN} level with an exception.
     *
     * <p>Uses {@code logIfEnabled} for efficient logging with proper caller location.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Exception e = new TimeoutException("Request timeout");
     * logger.warn("Request took longer than expected", e);
     * }</pre>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void warn(final String msg, final Throwable t) {
        loggerImpl.logIfEnabled(FQCN, Level.WARN, null, msg, t);
    }

    /**
     * Checks if {@code ERROR} level logging is enabled.
     *
     * <p>Delegates to Log4j 2's level checking mechanism.</p>
     *
     * @return {@code true} if this {@code Logger} is enabled for the {@code ERROR} level, {@code false} otherwise
     */
    @Override
    public boolean isErrorEnabled() {
        return loggerImpl.isEnabled(Level.ERROR);
    }

    /**
     * Logs a message at {@code ERROR} level.
     *
     * <p>Uses {@code logIfEnabled} for efficient logging with proper caller location.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("Failed to process transaction");
     * }</pre>
     *
     * @param msg the message to log
     */
    @Override
    public void error(final String msg) {
        loggerImpl.logIfEnabled(FQCN, Level.ERROR, null, msg);
    }

    /**
     * Logs a message at {@code ERROR} level with an exception.
     *
     * <p>Uses {@code logIfEnabled} for efficient logging with proper caller location.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     processData();
     * } catch (Exception e) {
     *     logger.error("Critical error during data processing", e);
     * }
     * }</pre>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void error(final String msg, final Throwable t) {
        loggerImpl.logIfEnabled(FQCN, Level.ERROR, null, msg, t);
    }
}
