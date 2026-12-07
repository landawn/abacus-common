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

import java.util.function.Supplier;

import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * Abstract base implementation of the {@link Logger} interface providing template-based logging methods.
 *
 * <p>This class implements all the template-based logging methods defined in the {@code Logger} interface,
 * delegating to the abstract methods that must be implemented by concrete logger implementations.
 * It provides efficient string formatting using placeholders ({@code {}} or {@code %s}) and lazy evaluation
 * through {@link Supplier}-based methods.</p>
 *
 * <p>The formatting supports two placeholder styles:</p>
 * <ul>
 *   <li>{@code {}} - SLF4J style placeholders</li>
 *   <li>{@code %s} - printf style placeholders</li>
 * </ul>
 *
 * <p>Logging backends subclass this type and implement every abstract method inherited from
 * {@link Logger}; application code normally obtains a ready-to-use logger from the configured
 * logging provider rather than subclassing this type directly.</p>
 *
 * @see Logger
 */
public abstract class AbstractLogger implements Logger {

    /**
     * The name of the logger.
     */
    protected final String name;

    /**
     * Constructs an {@code AbstractLogger} with the specified name.
     *
     * @param name the name of the logger; must not be {@code null}
     * @throws IllegalArgumentException if {@code name} is {@code null}
     */
    protected AbstractLogger(final String name) {
        // Avoid N.checkArgNotNull here so constructing jdkLogger during LoggerFactory.<clinit> never triggers CommonUtil.<clinit>.
        if (name == null) {
            throw new IllegalArgumentException("'name' cannot be null");
        }
        this.name = name;
    }

    /**
     * Returns the name of this logger.
     *
     * @return the name of this logger
     */
    @Override
    public String getName() {
        return name;
    }

    enum LogLevel {
        TRACE, DEBUG, INFO, WARN, ERROR
    }

    // Adapter hooks identify this class as the outer logging frame for inherited overloads.
    // The defaults retain the existing message-only/Throwable dispatch for other subclasses.
    /**
     * @throws NullPointerException if {@code level} is {@code null}.
     */
    @SuppressWarnings("incomplete-switch")
    void log(final LogLevel level, final String message) throws NullPointerException {
        switch (level) {
            case TRACE -> trace(message);
            case DEBUG -> debug(message);
            case INFO -> info(message);
            case WARN -> warn(message);
            case ERROR -> error(message);
        }
    }

    /**
     * @throws NullPointerException if {@code level} is {@code null}.
     */
    @SuppressWarnings("incomplete-switch")
    void log(final LogLevel level, final String message, final Throwable throwable) throws NullPointerException {
        switch (level) {
            case TRACE -> trace(message, throwable);
            case DEBUG -> debug(message, throwable);
            case INFO -> info(message, throwable);
            case WARN -> warn(message, throwable);
            case ERROR -> error(message, throwable);
        }
    }

    /**
     * Logs a message at {@code TRACE} level with one parameter.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("User {} logged in", username);
     * }</pre>
     *
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    @Override
    public void trace(final String template, final Object arg) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arg));
        }
    }

    /**
     * Logs a message at {@code TRACE} level with two parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Processing {} items for user {}", itemCount, userId);
     * }</pre>
     *
     * @param template the message template containing two placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    @Override
    public void trace(final String template, final Object arg1, final Object arg2) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arg1, arg2));
        }
    }

    /**
     * Logs a message at {@code TRACE} level with three parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Method {} called with args: {}, {}", methodName, arg1, arg2);
     * }</pre>
     *
     * @param template the message template containing three placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    @Override
    public void trace(final String template, final Object arg1, final Object arg2, final Object arg3) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arg1, arg2, arg3));
        }
    }

    /**
     * Logs a message at {@code TRACE} level with four parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Processing {} items from {} with priority {} at {}", count, source, priority, timestamp);
     * }</pre>
     *
     * @param template the message template containing four placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     */
    @Override
    public void trace(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arg1, arg2, arg3, arg4));
        }
    }

    /**
     * Logs a message at {@code TRACE} level with five parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Request {} method {} path {} params {} headers {}", id, method, path, params, headers);
     * }</pre>
     *
     * @param template the message template containing five placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     */
    @Override
    public void trace(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arg1, arg2, arg3, arg4, arg5));
        }
    }

    /**
     * Logs a message at {@code TRACE} level with six parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Event {} type {} user {} timestamp {} source {} data {}", id, type, user, ts, src, data);
     * }</pre>
     *
     * @param template the message template containing six placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     * @param arg6 the sixth argument
     */
    @Override
    public void trace(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arg1, arg2, arg3, arg4, arg5, arg6));
        }
    }

    /**
     * Logs a message at {@code TRACE} level with seven parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Detailed trace: {} {} {} {} {} {} {}", p1, p2, p3, p4, p5, p6, p7);
     * }</pre>
     *
     * @param template the message template containing seven placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     * @param arg6 the sixth argument
     * @param arg7 the seventh argument
     */
    @Override
    public void trace(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6,
            final Object arg7) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arg1, arg2, arg3, arg4, arg5, arg6, arg7));
        }
    }

    /**
     * Logs a message at {@code TRACE} level with variable number of parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Batch: a={}, b={}, c={}, d={}, e={}, f={}, g={}, h={}",
     *              a, b, c, d, e, f, g, h);
     * }</pre>
     *
     * @param template the message template
     * @param arguments the arguments to be substituted in the template
     * @deprecated Prefer the fixed-arity {@code trace} overloads (up to 7 arguments) or {@link #trace(Supplier)} to avoid varargs array allocation
     */
    @Deprecated
    @SafeVarargs
    @Override
    public final void trace(final String template, final Object... arguments) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arguments));
        }
    }

    /**
     * Logs an exception at the {@code TRACE} level with an accompanying message.
     *
     * <p>This method provides an alternative parameter order for consistency with other exception-handling patterns.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(exception, "Failed to load resource");
     * }</pre>
     *
     * @param t the exception or error to log
     * @param msg the message accompanying the exception
     */
    @Override
    public void trace(final Throwable t, final String msg) {
        log(LogLevel.TRACE, msg, t);
    }

    /**
     * Logs a formatted message at {@code TRACE} level with an exception and one parameter.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(exception, "Failed to load resource: {}", resourceName);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    @Override
    public void trace(final Throwable t, final String template, final Object arg) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arg), t);
        }
    }

    /**
     * Logs a formatted message at {@code TRACE} level with an exception and two parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(exception, "Operation {} failed for item {}", operation, itemId);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    @Override
    public void trace(final Throwable t, final String template, final Object arg1, final Object arg2) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arg1, arg2), t);
        }
    }

    /**
     * Logs a formatted message at {@code TRACE} level with an exception and three parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(exception, "Error in {} at position {} for value {}", method, position, value);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    @Override
    public void trace(final Throwable t, final String template, final Object arg1, final Object arg2, final Object arg3) {
        if (isTraceEnabled()) {
            log(LogLevel.TRACE, format(template, arg1, arg2, arg3), t);
        }
    }

    /**
     * Logs a message at {@code TRACE} level using a {@link Supplier} for lazy evaluation.
     *
     * <p>The supplier is only called if {@code TRACE} level is enabled.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(() -> "Expensive calculation result: " + calculateExpensiveValue());
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    @Override
    public void trace(final Supplier<String> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isTraceEnabled()) {
            log(LogLevel.TRACE, supplier.get());
        }
    }

    /**
     * Logs a message at {@code TRACE} level with an exception using a {@link Supplier}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(() -> "Failed to process data", exception);
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @param t the exception or error to log
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     * @deprecated Use {@link #trace(Throwable, Supplier)} instead
     */
    @Deprecated
    @Override
    public void trace(final Supplier<String> supplier, final Throwable t) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isTraceEnabled()) {
            log(LogLevel.TRACE, supplier.get(), t);
        }
    }

    /**
     * Logs a message at {@code TRACE} level with an exception using a {@link Supplier} for lazy evaluation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(exception, () -> "Failed to process data");
     * }</pre>
     *
     * @param t the exception or error to log
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    @Override
    public void trace(final Throwable t, final Supplier<String> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isTraceEnabled()) {
            log(LogLevel.TRACE, supplier.get(), t);
        }
    }

    /**
     * Logs a message at {@code DEBUG} level with one parameter.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("Loading configuration from: {}", configPath);
     * }</pre>
     *
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    @Override
    public void debug(final String template, final Object arg) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arg));
        }
    }

    /**
     * Logs a message at {@code DEBUG} level with two parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("User {} accessed resource {}", username, resourceId);
     * }</pre>
     *
     * @param template the message template containing two placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    @Override
    public void debug(final String template, final Object arg1, final Object arg2) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arg1, arg2));
        }
    }

    /**
     * Logs a message at {@code DEBUG} level with three parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("Query {} returned {} results in {}ms", queryId, resultCount, executionTime);
     * }</pre>
     *
     * @param template the message template containing three placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    @Override
    public void debug(final String template, final Object arg1, final Object arg2, final Object arg3) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arg1, arg2, arg3));
        }
    }

    /**
     * Logs a message at {@code DEBUG} level with four parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("Connection {} to {} established with timeout {}ms and pool size {}",
     *              connId, host, timeout, poolSize);
     * }</pre>
     *
     * @param template the message template containing four placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     */
    @Override
    public void debug(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arg1, arg2, arg3, arg4));
        }
    }

    /**
     * Logs a message at {@code DEBUG} level with five parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("Query {} executed on {} with params {} in {}ms returning {} rows",
     *              queryId, database, params, duration, rowCount);
     * }</pre>
     *
     * @param template the message template containing five placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     */
    @Override
    public void debug(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arg1, arg2, arg3, arg4, arg5));
        }
    }

    /**
     * Logs a message at {@code DEBUG} level with six parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("HTTP {} {} from {} returned {} in {}ms with size {} bytes",
     *              method, path, clientIp, statusCode, duration, responseSize);
     * }</pre>
     *
     * @param template the message template containing six placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     * @param arg6 the sixth argument
     */
    @Override
    public void debug(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arg1, arg2, arg3, arg4, arg5, arg6));
        }
    }

    /**
     * Logs a message at {@code DEBUG} level with seven parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("API call {} to {} with params {} auth {} returned {} in {}ms status {}",
     *              callId, endpoint, params, authType, response, duration, status);
     * }</pre>
     *
     * @param template the message template containing seven placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     * @param arg6 the sixth argument
     * @param arg7 the seventh argument
     */
    @Override
    public void debug(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6,
            final Object arg7) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arg1, arg2, arg3, arg4, arg5, arg6, arg7));
        }
    }

    /**
     * Logs a message at {@code DEBUG} level with variable number of parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("Batch: a={}, b={}, c={}, d={}, e={}, f={}, g={}, h={}",
     *              a, b, c, d, e, f, g, h);
     * }</pre>
     *
     * @param template the message template
     * @param arguments the arguments to be substituted in the template
     * @deprecated Prefer the fixed-arity {@code debug} overloads (up to 7 arguments) or {@link #debug(Supplier)} to avoid varargs array allocation
     */
    @Deprecated
    @SafeVarargs
    @Override
    public final void debug(final String template, final Object... arguments) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arguments));
        }
    }

    /**
     * Logs an exception at the {@code DEBUG} level with an accompanying message.
     *
     * <p>This method provides an alternative parameter order for consistency with other exception-handling patterns.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug(exception, "Failed to connect to database");
     * }</pre>
     *
     * @param t the exception or error to log
     * @param msg the message accompanying the exception
     */
    @Override
    public void debug(final Throwable t, final String msg) {
        log(LogLevel.DEBUG, msg, t);
    }

    /**
     * Logs a formatted message at {@code DEBUG} level with an exception and one parameter.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug(exception, "Failed to parse config file: {}", filename);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    @Override
    public void debug(final Throwable t, final String template, final Object arg) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arg), t);
        }
    }

    /**
     * Logs a formatted message at {@code DEBUG} level with an exception and two parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug(exception, "Connection to {} failed on port {}", host, port);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    @Override
    public void debug(final Throwable t, final String template, final Object arg1, final Object arg2) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arg1, arg2), t);
        }
    }

    /**
     * Logs a formatted message at {@code DEBUG} level with an exception and three parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug(exception, "Failed to execute {} on {} with params {}", operation, target, params);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    @Override
    public void debug(final Throwable t, final String template, final Object arg1, final Object arg2, final Object arg3) {
        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, format(template, arg1, arg2, arg3), t);
        }
    }

    /**
     * Logs a message at {@code DEBUG} level using a {@link Supplier} for lazy evaluation.
     *
     * <p>The supplier is only called if {@code DEBUG} level is enabled.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug(() -> "Complex object state: " + complexObject.debugString());
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    @Override
    public void debug(final Supplier<String> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, supplier.get());
        }
    }

    /**
     * Logs a message at {@code DEBUG} level with an exception using a {@link Supplier}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug(() -> "Failed to process data", exception);
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @param t the exception or error to log
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     * @deprecated Use {@link #debug(Throwable, Supplier)} instead
     */
    @Deprecated
    @Override
    public void debug(final Supplier<String> supplier, final Throwable t) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, supplier.get(), t);
        }
    }

    /**
     * Logs a message at {@code DEBUG} level with an exception using a {@link Supplier} for lazy evaluation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug(exception, () -> "Failed to process data");
     * }</pre>
     *
     * @param t the exception or error to log
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    @Override
    public void debug(final Throwable t, final Supplier<String> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isDebugEnabled()) {
            log(LogLevel.DEBUG, supplier.get(), t);
        }
    }

    /**
     * Logs a message at {@code INFO} level with one parameter.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Application started on port {}", port);
     * }</pre>
     *
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    @Override
    public void info(final String template, final Object arg) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arg));
        }
    }

    /**
     * Logs a message at {@code INFO} level with two parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Processed {} records in {}ms", recordCount, duration);
     * }</pre>
     *
     * @param template the message template containing two placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    @Override
    public void info(final String template, final Object arg1, final Object arg2) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arg1, arg2));
        }
    }

    /**
     * Logs a message at {@code INFO} level with three parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Server {} started on port {} with protocol {}", serverName, port, protocol);
     * }</pre>
     *
     * @param template the message template containing three placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    @Override
    public void info(final String template, final Object arg1, final Object arg2, final Object arg3) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arg1, arg2, arg3));
        }
    }

    /**
     * Logs a message at {@code INFO} level with four parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Service {} started on {} with {} threads and {} MB memory",
     *             serviceName, host, threadCount, memoryMB);
     * }</pre>
     *
     * @param template the message template containing four placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     */
    @Override
    public void info(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arg1, arg2, arg3, arg4));
        }
    }

    /**
     * Logs a message at {@code INFO} level with five parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Batch {} completed: {} items processed, {} succeeded, {} failed in {}ms",
     *             batchId, totalItems, successCount, failCount, duration);
     * }</pre>
     *
     * @param template the message template containing five placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     */
    @Override
    public void info(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arg1, arg2, arg3, arg4, arg5));
        }
    }

    /**
     * Logs a message at {@code INFO} level with six parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Deploy {} to {} environment: {} instances, {} version, status {} at {}",
     *             appName, envName, instanceCount, version, status, timestamp);
     * }</pre>
     *
     * @param template the message template containing six placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     * @param arg6 the sixth argument
     */
    @Override
    public void info(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arg1, arg2, arg3, arg4, arg5, arg6));
        }
    }

    /**
     * Logs a message at {@code INFO} level with seven parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Migration {} from {} to {}: {} tables, {} rows, {} errors, completed in {}s",
     *             migrationId, sourceDb, targetDb, tableCount, rowCount, errorCount, duration);
     * }</pre>
     *
     * @param template the message template containing seven placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     * @param arg6 the sixth argument
     * @param arg7 the seventh argument
     */
    @Override
    public void info(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6,
            final Object arg7) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arg1, arg2, arg3, arg4, arg5, arg6, arg7));
        }
    }

    /**
     * Logs a message at {@code INFO} level with variable number of parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Batch: a={}, b={}, c={}, d={}, e={}, f={}, g={}, h={}",
     *             a, b, c, d, e, f, g, h);
     * }</pre>
     *
     * @param template the message template
     * @param arguments the arguments to be substituted in the template
     * @deprecated Prefer the fixed-arity {@code info} overloads (up to 7 arguments) or {@link #info(Supplier)} to avoid varargs array allocation
     */
    @Deprecated
    @SafeVarargs
    @Override
    public final void info(final String template, final Object... arguments) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arguments));
        }
    }

    /**
     * Logs an exception at the {@code INFO} level with an accompanying message.
     *
     * <p>This method provides an alternative parameter order for consistency with other exception-handling patterns.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info(exception, "Using default configuration after load failure");
     * }</pre>
     *
     * @param t the exception or error to log
     * @param msg the message accompanying the exception
     */
    @Override
    public void info(final Throwable t, final String msg) {
        log(LogLevel.INFO, msg, t);
    }

    /**
     * Logs a formatted message at {@code INFO} level with an exception and one parameter.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info(exception, "Using fallback configuration for {}", componentName);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    @Override
    public void info(final Throwable t, final String template, final Object arg) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arg), t);
        }
    }

    /**
     * Logs a formatted message at {@code INFO} level with an exception and two parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info(exception, "Retrying operation {} after {} seconds", operationName, retryDelay);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    @Override
    public void info(final Throwable t, final String template, final Object arg1, final Object arg2) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arg1, arg2), t);
        }
    }

    /**
     * Logs a formatted message at {@code INFO} level with an exception and three parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info(exception, "Switched to backup {} from {} with latency {}ms", backup, primary, latency);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    @Override
    public void info(final Throwable t, final String template, final Object arg1, final Object arg2, final Object arg3) {
        if (isInfoEnabled()) {
            log(LogLevel.INFO, format(template, arg1, arg2, arg3), t);
        }
    }

    /**
     * Logs a message at {@code INFO} level using a {@link Supplier} for lazy evaluation.
     *
     * <p>The supplier is only called if {@code INFO} level is enabled.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info(() -> "Processed " + getProcessedCount() + " records");
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    @Override
    public void info(final Supplier<String> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isInfoEnabled()) {
            log(LogLevel.INFO, supplier.get());
        }
    }

    /**
     * Logs a message at {@code INFO} level with an exception using a {@link Supplier}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info(() -> "Application status", exception);
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @param t the exception or error to log
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     * @deprecated Use {@link #info(Throwable, Supplier)} instead
     */
    @Deprecated
    @Override
    public void info(final Supplier<String> supplier, final Throwable t) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isInfoEnabled()) {
            log(LogLevel.INFO, supplier.get(), t);
        }
    }

    /**
     * Logs a message at {@code INFO} level with an exception using a {@link Supplier} for lazy evaluation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info(exception, () -> "Application status");
     * }</pre>
     *
     * @param t the exception or error to log
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    @Override
    public void info(final Throwable t, final Supplier<String> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isInfoEnabled()) {
            log(LogLevel.INFO, supplier.get(), t);
        }
    }

    /**
     * Logs a message at {@code WARN} level with one parameter.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Connection pool exhausted, size: {}", poolSize);
     * }</pre>
     *
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    @Override
    public void warn(final String template, final Object arg) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arg));
        }
    }

    /**
     * Logs a message at {@code WARN} level with two parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Cache size {} exceeds limit of {}", cacheSize, maxSize);
     * }</pre>
     *
     * @param template the message template containing two placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    @Override
    public void warn(final String template, final Object arg1, final Object arg2) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arg1, arg2));
        }
    }

    /**
     * Logs a message at {@code WARN} level with three parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Retry {} of {} failed for operation {}", attemptNum, maxAttempts, operationId);
     * }</pre>
     *
     * @param template the message template containing three placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    @Override
    public void warn(final String template, final Object arg1, final Object arg2, final Object arg3) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arg1, arg2, arg3));
        }
    }

    /**
     * Logs a message at {@code WARN} level with four parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Resource {} usage at {}% exceeds threshold of {}% for {}",
     *             resourceName, currentUsage, threshold, duration);
     * }</pre>
     *
     * @param template the message template containing four placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     */
    @Override
    public void warn(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arg1, arg2, arg3, arg4));
        }
    }

    /**
     * Logs a message at {@code WARN} level with five parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Queue {} size {} exceeds limit {}, {} messages dropped in {}s",
     *             queueName, currentSize, maxSize, droppedCount, duration);
     * }</pre>
     *
     * @param template the message template containing five placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     */
    @Override
    public void warn(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arg1, arg2, arg3, arg4, arg5));
        }
    }

    /**
     * Logs a message at {@code WARN} level with six parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Session {} for user {} on {} idle for {}min, will timeout in {}min, limit {}",
     *             sessionId, userId, host, idleTime, timeoutRemaining, maxIdleTime);
     * }</pre>
     *
     * @param template the message template containing six placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     * @param arg6 the sixth argument
     */
    @Override
    public void warn(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arg1, arg2, arg3, arg4, arg5, arg6));
        }
    }

    /**
     * Logs a message at {@code WARN} level with seven parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Cache {} on {} hit ratio {}% below {}%, size {}, evictions {}, age {}min",
     *             cacheName, node, hitRatio, threshold, size, evictions, age);
     * }</pre>
     *
     * @param template the message template containing seven placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     * @param arg6 the sixth argument
     * @param arg7 the seventh argument
     */
    @Override
    public void warn(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6,
            final Object arg7) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arg1, arg2, arg3, arg4, arg5, arg6, arg7));
        }
    }

    /**
     * Logs a message at {@code WARN} level with variable number of parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Batch: a={}, b={}, c={}, d={}, e={}, f={}, g={}, h={}",
     *             a, b, c, d, e, f, g, h);
     * }</pre>
     *
     * @param template the message template
     * @param arguments the arguments to be substituted in the template
     * @deprecated Prefer the fixed-arity {@code warn} overloads (up to 7 arguments) or {@link #warn(Supplier)} to avoid varargs array allocation
     */
    @Deprecated
    @SafeVarargs
    @Override
    public final void warn(final String template, final Object... arguments) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arguments));
        }
    }

    /**
     * Logs an exception at the {@code WARN} level with an accompanying message.
     *
     * <p>This method provides an alternative parameter order for consistency with other exception-handling patterns.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn(exception, "Database connection warning");
     * }</pre>
     *
     * @param t the exception or error to log
     * @param msg the message accompanying the exception
     */
    @Override
    public void warn(final Throwable t, final String msg) {
        log(LogLevel.WARN, msg, t);
    }

    /**
     * Logs a formatted message at {@code WARN} level with an exception and one parameter.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn(exception, "Deprecated API used: {}", apiName);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    @Override
    public void warn(final Throwable t, final String template, final Object arg) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arg), t);
        }
    }

    /**
     * Logs a formatted message at {@code WARN} level with an exception and two parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn(exception, "Retry attempt {} failed for {}", attemptNumber, operationName);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    @Override
    public void warn(final Throwable t, final String template, final Object arg1, final Object arg2) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arg1, arg2), t);
        }
    }

    /**
     * Logs a formatted message at {@code WARN} level with an exception and three parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn(exception, "Timeout accessing {} on {} after {}ms", resource, server, timeout);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    @Override
    public void warn(final Throwable t, final String template, final Object arg1, final Object arg2, final Object arg3) {
        if (isWarnEnabled()) {
            log(LogLevel.WARN, format(template, arg1, arg2, arg3), t);
        }
    }

    /**
     * Logs a message at {@code WARN} level using a {@link Supplier} for lazy evaluation.
     *
     * <p>The supplier is only called if {@code WARN} level is enabled.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn(() -> "Memory usage " + getMemoryUsage() + " exceeds threshold");
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    @Override
    public void warn(final Supplier<String> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isWarnEnabled()) {
            log(LogLevel.WARN, supplier.get());
        }
    }

    /**
     * Logs a message at {@code WARN} level with an exception using a {@link Supplier}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn(() -> "Resource usage warning", exception);
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @param t the exception or error to log
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     * @deprecated Use {@link #warn(Throwable, Supplier)} instead
     */
    @Deprecated
    @Override
    public void warn(final Supplier<String> supplier, final Throwable t) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isWarnEnabled()) {
            log(LogLevel.WARN, supplier.get(), t);
        }
    }

    /**
     * Logs a message at {@code WARN} level with an exception using a {@link Supplier} for lazy evaluation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn(exception, () -> "Resource usage warning");
     * }</pre>
     *
     * @param t the exception or error to log
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    @Override
    public void warn(final Throwable t, final Supplier<String> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isWarnEnabled()) {
            log(LogLevel.WARN, supplier.get(), t);
        }
    }

    /**
     * Logs a message at {@code ERROR} level with one parameter.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("Failed to connect to database: {}", dbUrl);
     * }</pre>
     *
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    @Override
    public void error(final String template, final Object arg) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arg));
        }
    }

    /**
     * Logs a message at {@code ERROR} level with two parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("Failed to connect to {} on port {}", hostname, port);
     * }</pre>
     *
     * @param template the message template containing two placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    @Override
    public void error(final String template, final Object arg1, final Object arg2) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arg1, arg2));
        }
    }

    /**
     * Logs a message at {@code ERROR} level with three parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("Transaction {} failed for user {} with error code {}", txnId, userId, errorCode);
     * }</pre>
     *
     * @param template the message template containing three placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    @Override
    public void error(final String template, final Object arg1, final Object arg2, final Object arg3) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arg1, arg2, arg3));
        }
    }

    /**
     * Logs a message at {@code ERROR} level with four parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("Critical failure in {} module: {} errors in {} records after {}s",
     *              moduleName, errorCount, recordCount, duration);
     * }</pre>
     *
     * @param template the message template containing four placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     */
    @Override
    public void error(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arg1, arg2, arg3, arg4));
        }
    }

    /**
     * Logs a message at {@code ERROR} level with five parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("Database {} on {} unavailable: {} connections failed, {} transactions lost in {}s",
     *              dbName, hostname, failedConns, lostTransactions, duration);
     * }</pre>
     *
     * @param template the message template containing five placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     */
    @Override
    public void error(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arg1, arg2, arg3, arg4, arg5));
        }
    }

    /**
     * Logs a message at {@code ERROR} level with six parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("Payment {} for user {} failed: amount {}, currency {}, gateway {}, code {}",
     *              paymentId, userId, amount, currency, gateway, errorCode);
     * }</pre>
     *
     * @param template the message template containing six placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     * @param arg6 the sixth argument
     */
    @Override
    public void error(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arg1, arg2, arg3, arg4, arg5, arg6));
        }
    }

    /**
     * Logs a message at {@code ERROR} level with seven parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("System failure: component {}, host {}, error {}, affected {}, started {}, duration {}s, impact {}",
     *              component, host, errorType, affectedUsers, startTime, duration, impactLevel);
     * }</pre>
     *
     * @param template the message template containing seven placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     * @param arg6 the sixth argument
     * @param arg7 the seventh argument
     */
    @Override
    public void error(final String template, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6,
            final Object arg7) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arg1, arg2, arg3, arg4, arg5, arg6, arg7));
        }
    }

    /**
     * Logs a message at {@code ERROR} level with variable number of parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("Batch: a={}, b={}, c={}, d={}, e={}, f={}, g={}, h={}",
     *              a, b, c, d, e, f, g, h);
     * }</pre>
     *
     * @param template the message template
     * @param arguments the arguments to be substituted in the template
     * @deprecated Prefer the fixed-arity {@code error} overloads (up to 7 arguments) or {@link #error(Supplier)} to avoid varargs array allocation
     */
    @Deprecated
    @SafeVarargs
    @Override
    public final void error(final String template, final Object... arguments) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arguments));
        }
    }

    /**
     * Logs an exception at the {@code ERROR} level with an accompanying message.
     *
     * <p>This method provides an alternative parameter order for consistency with other exception-handling patterns.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     // some operation
     * } catch (Exception e) {
     *     logger.error(e, "Operation failed");
     * }
     * }</pre>
     *
     * @param t the exception or error to log
     * @param msg the message accompanying the exception
     */
    @Override
    public void error(final Throwable t, final String msg) {
        log(LogLevel.ERROR, msg, t);
    }

    /**
     * Logs a formatted message at {@code ERROR} level with an exception and one parameter.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholder.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error(exception, "Fatal error processing transaction {}", transactionId);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    @Override
    public void error(final Throwable t, final String template, final Object arg) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arg), t);
        }
    }

    /**
     * Logs a formatted message at {@code ERROR} level with an exception and two parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error(exception, "Service {} crashed after {} requests", serviceName, requestCount);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    @Override
    public void error(final Throwable t, final String template, final Object arg1, final Object arg2) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arg1, arg2), t);
        }
    }

    /**
     * Logs a formatted message at {@code ERROR} level with an exception and three parameters.
     *
     * <p>The message template can use {@code {}} or {@code %s} as placeholders.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error(exception, "Data corruption in {} table: {} records affected at {}", tableName, count, timestamp);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    @Override
    public void error(final Throwable t, final String template, final Object arg1, final Object arg2, final Object arg3) {
        if (isErrorEnabled()) {
            log(LogLevel.ERROR, format(template, arg1, arg2, arg3), t);
        }
    }

    /**
     * Logs a message at {@code ERROR} level using a {@link Supplier} for lazy evaluation.
     *
     * <p>The supplier is only called if {@code ERROR} level is enabled.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error(() -> "Critical error in module: " + module.getDetailedStatus());
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    @Override
    public void error(final Supplier<String> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isErrorEnabled()) {
            log(LogLevel.ERROR, supplier.get());
        }
    }

    /**
     * Logs a message at {@code ERROR} level with an exception using a {@link Supplier}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error(() -> "Critical system error", exception);
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @param t the exception or error to log
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     * @deprecated Use {@link #error(Throwable, Supplier)} instead
     */
    @Deprecated
    @Override
    public void error(final Supplier<String> supplier, final Throwable t) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isErrorEnabled()) {
            log(LogLevel.ERROR, supplier.get(), t);
        }
    }

    /**
     * Logs a message at {@code ERROR} level with an exception using a {@link Supplier} for lazy evaluation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error(exception, () -> "Critical system error");
     * }</pre>
     *
     * @param t the exception or error to log
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    @Override
    public void error(final Throwable t, final Supplier<String> supplier) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(supplier, cs.supplier);

        if (isErrorEnabled()) {
            log(LogLevel.ERROR, supplier.get(), t);
        }
    }

    /**
     * Renders a template argument with {@code N.toString(Object)}. Rendering failures, including
     * {@link AssertionError} and the {@link StackOverflowError} raised for a self-referential collection
     * or array, are replaced by a marker naming the argument's class, its identity hash and the failure type.
     * The exceptions to this rule are {@link ThreadDeath} and {@link VirtualMachineError}s other than
     * {@code StackOverflowError}, which propagate unchanged.
     *
     * @param arg the argument to render, may be {@code null}
     * @return the rendered argument (never {@code null}; a {@code null} {@code toString()} result is normalized
     *     to {@code "null"}), or a {@code [FAILED toString() of <class>@<hash>: <error>]} marker
     */
    @SuppressWarnings("removal")
    private static String toStringSafe(final Object arg) {
        try {
            // Normalize a null result from a custom toString() to "null" so callers never dereference
            // or return null (while preserving the zero-copy fast path for non-null String arguments).
            final String rendered = N.toString(arg);
            return rendered != null ? rendered : "null";
        } catch (final Throwable e) {
            // A StackOverflowError is the documented symptom of N.toString on a self-referential collection and
            // the stack has already unwound by the time it is caught here; OutOfMemoryError & co. are not recoverable.
            if (e instanceof VirtualMachineError && !(e instanceof StackOverflowError)) {
                throw (VirtualMachineError) e;
            }

            // Thread termination must survive best-effort argument formatting just as it does logger initialization.
            if (e instanceof ThreadDeath threadDeath) {
                throw threadDeath;
            }

            // Never call arg.toString() again: the class name and identity hash cannot fail.
            return "[FAILED toString() of " + arg.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(arg)) + ": " + e.getClass().getName()
                    + "]";
        }
    }

    private static int saturatingCapacity(final long capacity) {
        return (int) Math.min(Math.max(capacity, 0L), Integer.MAX_VALUE - 8);
    }

    /**
     * Formats a message template with one argument.
     *
     * <p>Supports {@code {}} (SLF4J-style) or {@code %s} (printf-style) placeholders.
     * If the template contains {@code {}}, that style is used; otherwise {@code %s} is tried.
     * The two styles cannot be mixed in a single template. {@code %s} is matched literally: other printf
     * conversions ({@code %d}, {@code %n}, {@code %5s}, ...) are not placeholders, and there is no escape
     * sequence ({@code \{}} and {@code %%} are not special); to emit a literal placeholder pass it as an
     * argument, because substituted arguments are never re-scanned. Unmatched placeholders (fewer arguments
     * than placeholders) are left in the output verbatim. Argument rendering failures, including
     * {@link AssertionError} and {@link StackOverflowError}, produce a {@code [FAILED toString() of ...]}
     * marker. The exceptions to this rule are {@link ThreadDeath} and {@link VirtualMachineError}s other
     * than {@code StackOverflowError}, which propagate unchanged.
     * If no placeholder is found, the argument is appended in square brackets.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String msg = format("User {} logged in", "john");
     * // Output: "User john logged in"
     * String msg2 = format("Count: %s", 42);
     * // Output: "Count: 42"
     * }</pre>
     *
     * @param template the message template, may be {@code null} (converted to {@code "null"})
     * @param arg the argument to substitute, may be {@code null}; rendered with {@code N.toString(Object)}.
     *     Rendering failures produce a {@code [FAILED toString() of ...]} marker except {@link ThreadDeath}
     *     and {@link VirtualMachineError}s other than {@link StackOverflowError}, which propagate unchanged
     * @return the formatted message
     */
    static String format(String template, final Object arg) {
        template = String.valueOf(template); // null -> "null"

        String placeholder = "{}";
        int placeholderStart = template.indexOf(placeholder);

        if (placeholderStart < 0) {
            placeholder = "%s";
            placeholderStart = template.indexOf(placeholder);
        }

        final String argStr = toStringSafe(arg);

        if (placeholderStart >= 0) {
            if (placeholderStart == 0 && template.length() == 2) {
                return argStr;
            }

            // Allocate a local StringBuilder sized to the exact output length rather than borrowing from
            // Objectory: avoids global ArrayBlockingQueue lock contention, 16KB+ pooled buffer retention,
            // and circular static-initializer hazards between LoggerFactory and Objectory.
            final StringBuilder sb = new StringBuilder(saturatingCapacity(template.length() - 2L + argStr.length()));
            sb.append(template, 0, placeholderStart);
            sb.append(argStr);
            sb.append(template, placeholderStart + 2, template.length());
            return sb.toString();
        } else {
            final StringBuilder sb = new StringBuilder(saturatingCapacity(template.length() + 3L + argStr.length()));
            sb.append(template);
            sb.append(" [");
            sb.append(argStr);
            sb.append(']');
            return sb.toString();
        }
    }

    /**
     * Formats a message template with two arguments.
     *
     * <p>Supports {@code {}} (SLF4J-style) or {@code %s} (printf-style) placeholders.
     * If the template contains {@code {}}, that style is used; otherwise {@code %s} is tried.
     * The two styles cannot be mixed in a single template. {@code %s} is matched literally: other printf
     * conversions ({@code %d}, {@code %n}, {@code %5s}, ...) are not placeholders, and there is no escape
     * sequence ({@code \{}} and {@code %%} are not special); to emit a literal placeholder pass it as an
     * argument, because substituted arguments are never re-scanned. Unmatched placeholders (fewer arguments
     * than placeholders) are left in the output verbatim. Argument rendering failures, including
     * {@link AssertionError} and {@link StackOverflowError}, produce a {@code [FAILED toString() of ...]}
     * marker. The exceptions to this rule are {@link ThreadDeath} and {@link VirtualMachineError}s other
     * than {@code StackOverflowError}, which propagate unchanged.
     * Extra arguments are appended in square brackets if there are fewer placeholders than arguments.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String msg = format("User {} logged in from {}", "john", "192.168.1.1");
     * // Output: "User john logged in from 192.168.1.1"
     * String msg2 = format("Only one placeholder: {}", "arg1", "arg2");
     * // Output: "Only one placeholder: arg1 [arg2]"
     * }</pre>
     *
     * @param template the message template, may be {@code null} (converted to {@code "null"})
     * @param arg1 the first argument, may be {@code null}; rendered with {@code N.toString(Object)}.
     *     Rendering failures produce a {@code [FAILED toString() of ...]} marker except {@link ThreadDeath}
     *     and {@link VirtualMachineError}s other than {@link StackOverflowError}, which propagate unchanged
     * @param arg2 the second argument, may be {@code null}; rendered with {@code N.toString(Object)}.
     *     Rendering failures produce a {@code [FAILED toString() of ...]} marker except {@link ThreadDeath}
     *     and {@link VirtualMachineError}s other than {@link StackOverflowError}, which propagate unchanged
     * @return the formatted message
     */
    static String format(String template, final Object arg1, final Object arg2) {
        template = String.valueOf(template); // null -> "null"

        final String s1 = toStringSafe(arg1);
        final String s2 = toStringSafe(arg2);

        String placeholder = "{}";
        int p1 = template.indexOf(placeholder);

        if (p1 < 0) {
            placeholder = "%s";
            p1 = template.indexOf(placeholder);
        }

        if (p1 < 0) {
            final StringBuilder sb = new StringBuilder(saturatingCapacity((long) template.length() + s1.length() + s2.length() + 5L));
            sb.append(template).append(" [").append(s1).append(", ").append(s2).append(']');
            return sb.toString();
        }

        final int phLen = placeholder.length();
        final int p2 = template.indexOf(placeholder, p1 + phLen);

        if (p2 < 0) {
            final StringBuilder sb = new StringBuilder(saturatingCapacity((long) template.length() - phLen + s1.length() + s2.length() + 3L));
            sb.append(template, 0, p1).append(s1).append(template, p1 + phLen, template.length()).append(" [").append(s2).append(']');
            return sb.toString();
        }

        final StringBuilder sb = new StringBuilder(saturatingCapacity(template.length() - 2L * phLen + s1.length() + s2.length()));
        sb.append(template, 0, p1).append(s1).append(template, p1 + phLen, p2).append(s2).append(template, p2 + phLen, template.length());
        return sb.toString();
    }

    /**
     * Formats a message template with three arguments.
     *
     * <p>Supports {@code {}} (SLF4J-style) or {@code %s} (printf-style) placeholders.
     * If the template contains {@code {}}, that style is used; otherwise {@code %s} is tried.
     * The two styles cannot be mixed in a single template. {@code %s} is matched literally: other printf
     * conversions ({@code %d}, {@code %n}, {@code %5s}, ...) are not placeholders, and there is no escape
     * sequence ({@code \{}} and {@code %%} are not special); to emit a literal placeholder pass it as an
     * argument, because substituted arguments are never re-scanned. Unmatched placeholders (fewer arguments
     * than placeholders) are left in the output verbatim. Argument rendering failures, including
     * {@link AssertionError} and {@link StackOverflowError}, produce a {@code [FAILED toString() of ...]}
     * marker. The exceptions to this rule are {@link ThreadDeath} and {@link VirtualMachineError}s other
     * than {@code StackOverflowError}, which propagate unchanged.
     * Extra arguments are appended in square brackets if there are fewer placeholders than arguments.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String msg = format("User {} performed {} operations in {}ms",
     *                     "alice", 10, 250);
     * // Output: "User alice performed 10 operations in 250ms"
     * String msg2 = format("Result: {}", "success", "extra", "args");
     * // Output: "Result: success [extra, args]"
     * }</pre>
     *
     * @param template the message template, may be {@code null} (converted to {@code "null"})
     * @param arg1 the first argument, may be {@code null}; rendered with {@code N.toString(Object)}.
     *     Rendering failures produce a {@code [FAILED toString() of ...]} marker except {@link ThreadDeath}
     *     and {@link VirtualMachineError}s other than {@link StackOverflowError}, which propagate unchanged
     * @param arg2 the second argument, may be {@code null}; rendered with {@code N.toString(Object)}.
     *     Rendering failures produce a {@code [FAILED toString() of ...]} marker except {@link ThreadDeath}
     *     and {@link VirtualMachineError}s other than {@link StackOverflowError}, which propagate unchanged
     * @param arg3 the third argument, may be {@code null}; rendered with {@code N.toString(Object)}.
     *     Rendering failures produce a {@code [FAILED toString() of ...]} marker except {@link ThreadDeath}
     *     and {@link VirtualMachineError}s other than {@link StackOverflowError}, which propagate unchanged
     * @return the formatted message
     */
    static String format(String template, final Object arg1, final Object arg2, final Object arg3) {
        template = String.valueOf(template); // null -> "null"

        final String s1 = toStringSafe(arg1);
        final String s2 = toStringSafe(arg2);
        final String s3 = toStringSafe(arg3);

        String placeholder = "{}";
        int p1 = template.indexOf(placeholder);

        if (p1 < 0) {
            placeholder = "%s";
            p1 = template.indexOf(placeholder);
        }

        if (p1 < 0) {
            final StringBuilder sb = new StringBuilder(saturatingCapacity((long) template.length() + s1.length() + s2.length() + s3.length() + 7L));
            sb.append(template).append(" [").append(s1).append(", ").append(s2).append(", ").append(s3).append(']');
            return sb.toString();
        }

        final int phLen = placeholder.length();
        final int p2 = template.indexOf(placeholder, p1 + phLen);

        if (p2 < 0) {
            final StringBuilder sb = new StringBuilder(saturatingCapacity((long) template.length() - phLen + s1.length() + s2.length() + s3.length() + 5L));
            sb.append(template, 0, p1).append(s1).append(template, p1 + phLen, template.length()).append(" [").append(s2).append(", ").append(s3).append(']');
            return sb.toString();
        }

        final int p3 = template.indexOf(placeholder, p2 + phLen);

        if (p3 < 0) {
            final StringBuilder sb = new StringBuilder(saturatingCapacity(template.length() - 2L * phLen + s1.length() + s2.length() + s3.length() + 3L));
            sb.append(template, 0, p1)
                    .append(s1)
                    .append(template, p1 + phLen, p2)
                    .append(s2)
                    .append(template, p2 + phLen, template.length())
                    .append(" [")
                    .append(s3)
                    .append(']');
            return sb.toString();
        }

        final StringBuilder sb = new StringBuilder(saturatingCapacity(template.length() - 3L * phLen + s1.length() + s2.length() + s3.length()));
        sb.append(template, 0, p1)
                .append(s1)
                .append(template, p1 + phLen, p2)
                .append(s2)
                .append(template, p2 + phLen, p3)
                .append(s3)
                .append(template, p3 + phLen, template.length());
        return sb.toString();
    }

    /**
     * Formats a message template with variable number of arguments.
     *
     * <p>Substitutes each {@code {}} or {@code %s} in the template with an argument. These are matched by
     * position: the first placeholder gets {@code arguments[0]}, etc. If the template contains {@code {}},
     * that style is used; otherwise {@code %s} is tried. The two styles cannot be mixed in a single
     * template. If there are more arguments than placeholders, the unmatched arguments will be
     * appended to the end of the formatted message in square brackets; if there are fewer, the unmatched
     * placeholders stay in the output verbatim. {@code %s} is matched literally (other printf conversions
     * are plain text), there is no escape sequence, and substituted arguments are never re-scanned for
     * placeholders. An empty or {@code null} {@code arguments} array leaves a non-null template unchanged
     * (a {@code null} template becomes {@code "null"}).</p>
     *
     * <p>Argument rendering failures, including {@link AssertionError} and {@link StackOverflowError},
     * produce a {@code [FAILED toString() of ...]} marker. The exceptions to this rule are {@link ThreadDeath}
     * and {@link VirtualMachineError}s other than {@code StackOverflowError}, which propagate unchanged.</p>
     *
     * <p><b>Note:</b> calls with one, two or three individual arguments bind to the fixed-arity
     * {@code format} overloads. This overload accepts zero or four or more individual arguments,
     * or an explicit {@code Object[]} of any length.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String msg = format("User {} performed {} operations on {} in {}ms",
     *                     username, opCount, target, duration);
     * String msg2 = format("Only one placeholder: {}", "a", "b", "c", "d");
     * // Output: "Only one placeholder: a [b, c, d]"
     * }</pre>
     *
     * @param template the message template containing 0 or more {@code {}} or {@code %s} placeholders, may be {@code null} (converted to "null")
     * @param arguments the arguments to substitute, which may be {@code null}; rendered with {@code N.toString(Object)}.
     *     Rendering failures produce a {@code [FAILED toString() of ...]} marker except {@link ThreadDeath}
     *     and {@link VirtualMachineError}s other than {@link StackOverflowError}, which propagate unchanged
     * @return the formatted message
     */
    static String format(String template, final Object... arguments) {
        template = String.valueOf(template); // null -> "null"

        if (N.isEmpty(arguments)) {
            return template;
        }

        // start substituting the arguments into the '{}' or '%s' placeholders
        final StringBuilder sb = new StringBuilder(saturatingCapacity(template.length() + 16L * arguments.length));

        int templateStart = 0;
        int i = 0;

        String placeholder = "{}";
        int placeholderStart = template.indexOf(placeholder);

        if (placeholderStart < 0) {
            placeholder = "%s";
            placeholderStart = template.indexOf(placeholder);
        }

        while (placeholderStart >= 0 && i < arguments.length) {
            sb.append(template, templateStart, placeholderStart);
            sb.append(toStringSafe(arguments[i++]));
            templateStart = placeholderStart + placeholder.length();
            if (i == arguments.length) {
                break;
            }
            placeholderStart = template.indexOf(placeholder, templateStart);
        }

        sb.append(template, templateStart, template.length());

        // if we run out of placeholders, append the extra args in square braces
        if (i < arguments.length) {
            sb.append(" [");
            sb.append(toStringSafe(arguments[i++]));
            while (i < arguments.length) {
                sb.append(", ");
                sb.append(toStringSafe(arguments[i++]));
            }
            sb.append(']');
        }

        return sb.toString();
    }

}
