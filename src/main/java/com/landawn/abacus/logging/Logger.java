/*
 * Copyright (c) 2004-2011 QOS.ch
 * All rights reserved.
 *
 * Permission is hereby granted, free  of charge, to any person obtaining
 * a  copy  of this  software  and  associated  documentation files  (the
 * "Software"), to  deal in  the Software without  restriction, including
 * without limitation  the rights to  use, copy, modify,  merge, publish,
 * distribute,  sublicense, and/or sell  copies of  the Software,  and to
 * permit persons to whom the Software  is furnished to do so, subject to
 * the following conditions:
 *
 * The  above  copyright  notice  and  this permission  notice  shall  be
 * included in all copies or substantial portions of the Software.
 *
 * THE  SOFTWARE IS  PROVIDED  "AS  IS", WITHOUT  WARRANTY  OF ANY  KIND,
 * EXPRESS OR  IMPLIED, INCLUDING  BUT NOT LIMITED  TO THE  WARRANTIES OF
 * MERCHANTABILITY,    FITNESS    FOR    A   PARTICULAR    PURPOSE    AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE
 * LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION
 * OF CONTRACT, TORT OR OTHERWISE,  ARISING FROM, OUT OF OR IN CONNECTION
 * WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package com.landawn.abacus.logging;

import java.util.function.Supplier;

/**
 * The main Logger interface providing a unified API for logging across different implementations.
 *
 * <p>This interface is inspired by SLF4J but provides additional features such as:</p>
 * <ul>
 *   <li>Support for multiple parameter substitution (fixed-arity overloads up to 7 parameters, or up to 3 with a leading {@code Throwable})</li>
 *   <li>{@link Supplier}-based lazy evaluation for expensive message construction</li>
 *   <li>Consistent method signatures across all log levels</li>
 *   <li>Both ({@code Throwable}, {@code String}) and ({@code String}, {@code Throwable}) parameter orders</li>
 * </ul>
 *
 * <p>The interface supports five log levels in increasing order of severity:</p>
 * <ol>
 *   <li>{@code TRACE} - Most detailed information</li>
 *   <li>{@code DEBUG} - Detailed information for debugging</li>
 *   <li>{@code INFO} - General informational messages</li>
 *   <li>{@code WARN} - Warning messages for potentially harmful situations</li>
 *   <li>{@code ERROR} - Error messages for error events</li>
 * </ol>
 *
 * <p><b>Message formatting contract:</b> Methods that accept a {@code template} and arguments
 * substitute each {@code {}} (SLF4J style) or {@code %s} (printf style) placeholder in the template
 * with the corresponding argument, in order. The two styles cannot be mixed within the same template
 * (if {@code {}} appears anywhere in the template, {@code {}} is used and {@code %s} is treated as literal text).
 * If there are more arguments than placeholders, the extra arguments are appended to the formatted
 * message in square brackets; if there are fewer, the unmatched placeholders are left in the output
 * verbatim. Placeholders are matched literally: {@code %s} is the only recognised printf conversion
 * ({@code %d}, {@code %n}, {@code %5s}, ... are plain text, and a {@code %s} inside prose such as
 * {@code "90%sure"} is consumed), and there is no escape sequence ({@code \{}} and {@code %%} are not
 * special). To emit a literal {@code {}} or {@code %s}, pass it as an argument: substituted arguments are
 * never re-scanned for placeholders. Arguments are rendered with {@code N.toString(Object)}. References
 * back to an active array or collection are displayed as {@code "[...]"} or {@code "(this Collection)"}
 * respectively. Rendering failures, including {@link AssertionError} and {@link StackOverflowError}, produce a
 * {@code [FAILED toString() of <class>@<hash>: <error>]} marker. The exceptions to this rule are
 * {@link ThreadDeath} and {@link VirtualMachineError}s other than {@code StackOverflowError}, which
 * propagate unchanged. Concrete formatting is performed by {@link AbstractLogger}.</p>
 *
 * <p><b>Overload capture of {@code xxx(String, Throwable)} and {@code Object[]} arrays:</b> a call such as
 * {@code logger.error("Failed {}", ex)} whose single argument is a {@code Throwable} binds to the more
 * specific {@code xxx(String, Throwable)} overload, so the stack trace <i>is</i> logged but the template
 * is emitted untouched, with its {@code {}} left literal. Likewise, passing a single {@code Object[]}
 * (such as {@code String[]}) as {@code logger.info("Items: {}", stringArray)} binds to the varargs
 * {@code xxx(String, Object...)} overload and unpacks its elements; cast to {@code (Object) stringArray}
 * to format the array as a single argument.</p>
 *
 * <p><b>Trailing {@code Throwable} caveat (differs from SLF4J):</b> unlike SLF4J, a {@code Throwable}
 * passed as the last argument to the plain {@code xxx(String, Object...)} family is <b>not</b>
 * special-cased &mdash; it is rendered into the message text like any other argument and its stack trace
 * is lost. To log an exception with its stack trace, use the exception-first
 * overloads with up to three template arguments or the two-argument {@code xxx(String, Throwable)}
 * overloads (e.g. {@code logger.error("Failed for id {}", id, ex)} loses the trace &mdash; use
 * {@code logger.error(ex, "Failed for id {}", id)} instead).</p>
 *
 * <p><b>Throwable-first template arity cap:</b> The plain template family
 * ({@code xxx(String, Object ...)}) offers fixed-arity overloads up to seven arguments
 * (plus a deprecated varargs overload). The exception-first template family
 * (such as {@link #error(Throwable, String, Object, Object, Object)}) is capped at
 * <b>three</b> template arguments and has no varargs counterpart. When you need to log an
 * exception together with more than three formatted arguments, do one of the following:</p>
 * <ul>
 *   <li>Use the {@link Supplier}-based exception overload {@code xxx(Throwable, Supplier<String>)}
 *       and build the message inside the supplier (lazily, only when the level is enabled); or</li>
 *   <li>Pre-format the message and call {@code xxx(String, Throwable)}.</li>
 * </ul>
 *
 * <p><b>Typical usage pattern:</b></p>
 * <pre>{@code
 * public class Wombat {
 *   private static final Logger logger = LoggerFactory.getLogger(Wombat.class);
 *   Integer t;
 *   Integer oldT;
 *
 *   public void setTemperature(Integer temperature) {
 *     oldT = t;
 *     t = temperature;
 *     logger.debug("Temperature set to {}. Old temperature was {}.", t, oldT);
 *     if (temperature > 50) {
 *       logger.info("Temperature has risen above 50 degrees.");
 *     }
 *   }
 * }
 * }</pre>
 *
 * @see AbstractLogger
 * @author Ceki G&uuml;lc&uuml; (original SLF4J design)
 */
public interface Logger {

    /**
     * The name of the root logger.
     *
     * <p>This conventional root logger name can be passed to
     * {@link LoggerFactory#getLogger(String)}. The exact backend logger selected is
     * implementation-dependent.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Logger rootLogger = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
     * rootLogger.info("Root logger message");
     * }</pre>
     *
     */
    String ROOT_LOGGER_NAME = "ROOT";

    /**
     * Gets the name of this logger instance.
     *
     * <p>Logger names typically follow Java package naming conventions,
     * usually corresponding to the fully qualified class name.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Logger logger = LoggerFactory.getLogger(MyClass.class);
     * String loggerName = logger.getName(); // returns "com.example.MyClass"
     * }</pre>
     *
     * @return the name of this logger
     */
    String getName();

    /**
     * Checks if the logger instance is enabled for the {@code TRACE} level.
     *
     * <p>This method should be used to guard expensive trace message construction.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (logger.isTraceEnabled()) {
     *     logger.trace("Entry count: " + expensiveCalculation());
     * }
     * }</pre>
     *
     * @return {@code true} if this Logger is enabled for the {@code TRACE} level, {@code false} otherwise
     */
    boolean isTraceEnabled();

    /**
     * Logs a message at the {@code TRACE} level.
     *
     * <p>{@code TRACE} level is typically used for very detailed information, finer than {@code DEBUG}.</p>
     *
     * @param msg the message string to be logged
     */
    void trace(String msg);

    /**
     * Logs a message at the {@code TRACE} level with one parameter.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Entry number: {}", i);
     * }</pre>
     *
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    void trace(String template, Object arg);

    /**
     * Logs a message at the {@code TRACE} level with two parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Processing {} items in batch {}", itemCount, batchId);
     * }</pre>
     *
     * @param template the message template containing two placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    void trace(String template, Object arg1, Object arg2);

    /**
     * Logs a message at the {@code TRACE} level with three parameters.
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
    void trace(String template, Object arg1, Object arg2, Object arg3);

    /**
     * Logs a message at the {@code TRACE} level with four parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Request {} from {} processed in {}ms with status {}",
     *              requestId, clientIp, duration, statusCode);
     * }</pre>
     *
     * @param template the message template containing four placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     */
    void trace(String template, Object arg1, Object arg2, Object arg3, Object arg4);

    /**
     * Logs a message at the {@code TRACE} level with five parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("User {} accessed {} at {} from {} with session {}",
     *              userId, resource, timestamp, ipAddress, sessionId);
     * }</pre>
     *
     * @param template the message template containing five placeholders
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     * @param arg4 the fourth argument
     * @param arg5 the fifth argument
     */
    void trace(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5);

    /**
     * Logs a message at the {@code TRACE} level with six parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Transaction {} for user {} amount {} currency {} status {} timestamp {}",
     *              txnId, userId, amount, currency, status, timestamp);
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
    void trace(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5, Object arg6);

    /**
     * Logs a message at the {@code TRACE} level with seven parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace("Request {} method {} path {} headers {} body {} status {} duration {}",
     *              requestId, method, path, headers, body, status, duration);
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
    void trace(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5, Object arg6, Object arg7);

    /**
     * Logs a message at the {@code TRACE} level with variable number of arguments.
     *
     * <p>This form avoids message formatting when the logger is disabled for the {@code TRACE}
     * level, but the varargs array is still allocated at the call site. Prefer fixed-arity overloads
     * or {@link Supplier}-based methods for allocation-sensitive paths.</p>
     *
     * @param template the template string
     * @param arguments an array of arguments
     * @deprecated Prefer fixed-arity overloads or {@link #trace(Supplier)} for allocation-sensitive lazy evaluation
     */
    @Deprecated
    void trace(String template, Object... arguments);

    /**
     * Logs an exception at the {@code TRACE} level with an accompanying message.
     *
     * @param msg the message accompanying the exception
     * @param t the exception or error to log
     */
    void trace(String msg, Throwable t);

    /**
     * Logs an exception at the {@code TRACE} level with an accompanying message.
     *
     * <p>This method provides an alternative parameter order where the exception comes first
     * for consistency with other exception-handling patterns in the framework.</p>
     *
     * @param t the exception or error to log
     * @param msg the message accompanying the exception
     */
    void trace(Throwable t, String msg);

    /**
     * Logs an exception at the {@code TRACE} level with a formatted message and one parameter.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(exception, "Failed to process item {}", itemId);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    void trace(Throwable t, String template, Object arg);

    /**
     * Logs an exception at the {@code TRACE} level with a formatted message and two parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(exception, "Error in {} operation for user {}", operation, userId);
     * }</pre>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     */
    void trace(Throwable t, String template, Object arg1, Object arg2);

    /**
     * Logs an exception at the {@code TRACE} level with a formatted message and three parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(exception, "Failed to load {} from {} at {}", resource, location, timestamp);
     * }</pre>
     *
     * <p><b>Arity cap:</b> Three is the maximum number of template arguments supported by the
     * exception-first template family (there is no four-or-more-arg overload, and no
     * {@code trace(Throwable, String, Object...)} varargs form). For an exception plus more than
     * three formatted arguments, use {@link #trace(Throwable, Supplier)} and build the message
     * inside the supplier, or pre-format and call {@link #trace(String, Throwable)}.</p>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    void trace(Throwable t, String template, Object arg1, Object arg2, Object arg3);

    /**
     * Logs a message at the {@code TRACE} level using a {@link Supplier} for lazy evaluation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.trace(() -> "Result: " + computeExpensiveResult());
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    void trace(Supplier<String> supplier) throws IllegalArgumentException, RuntimeException;

    /**
     * Logs a message at the {@code TRACE} level with an exception using a {@link Supplier}.
     *
     * @param supplier the supplier that provides the message
     * @param t the exception or error to log
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     * @deprecated Use {@link #trace(Throwable, Supplier)} for consistent exception-first parameter order
     */
    @Deprecated
    void trace(Supplier<String> supplier, Throwable t) throws IllegalArgumentException, RuntimeException;

    /**
     * Logs a message at the {@code TRACE} level with an exception using a {@link Supplier} for lazy evaluation.
     *
     * @param t the exception or error to log
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    void trace(Throwable t, Supplier<String> supplier) throws IllegalArgumentException, RuntimeException;

    /**
     * Checks if the logger instance is enabled for the {@code DEBUG} level.
     *
     * <p>This method should be used to guard expensive debug message construction.</p>
     *
     * @return {@code true} if this Logger is enabled for the {@code DEBUG} level, {@code false} otherwise
     */
    boolean isDebugEnabled();

    /**
     * Logs a message at the {@code DEBUG} level.
     *
     * <p>{@code DEBUG} level is typically used for information useful during development.</p>
     *
     * @param msg the message string to be logged
     */
    void debug(String msg);

    /**
     * Logs a message at the {@code DEBUG} level with one parameter.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug("Cache hit for key: {}", cacheKey);
     * }</pre>
     *
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    void debug(String template, Object arg);

    /**
     * Logs a message at the {@code DEBUG} level with two parameters.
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
    void debug(String template, Object arg1, Object arg2);

    /**
     * Logs a message at the {@code DEBUG} level with three parameters.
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
    void debug(String template, Object arg1, Object arg2, Object arg3);

    /**
     * Logs a message at the {@code DEBUG} level with four parameters.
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
    void debug(String template, Object arg1, Object arg2, Object arg3, Object arg4);

    /**
     * Logs a message at the {@code DEBUG} level with five parameters.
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
    void debug(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5);

    /**
     * Logs a message at the {@code DEBUG} level with six parameters.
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
    void debug(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5, Object arg6);

    /**
     * Logs a message at the {@code DEBUG} level with seven parameters.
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
    void debug(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5, Object arg6, Object arg7);

    /**
     * Logs a message at the {@code DEBUG} level with variable number of arguments.
     *
     * <p>This form avoids message formatting when the logger is disabled for the {@code DEBUG}
     * level, but the varargs array is still allocated at the call site. Prefer fixed-arity overloads
     * or {@link Supplier}-based methods for allocation-sensitive paths.</p>
     *
     * @param template the template string
     * @param arguments an array of arguments
     * @deprecated Prefer fixed-arity overloads or {@link #debug(Supplier)} for allocation-sensitive lazy evaluation
     */
    @Deprecated
    void debug(String template, Object... arguments);

    /**
     * Logs an exception at the {@code DEBUG} level with an accompanying message.
     *
     * @param msg the message accompanying the exception
     * @param t the exception or error to log
     */
    void debug(String msg, Throwable t);

    /**
     * Logs an exception at the {@code DEBUG} level with an accompanying message.
     *
     * <p>This method provides an alternative parameter order where the exception comes first
     * for consistency with other exception-handling patterns in the framework.</p>
     *
     * @param t the exception or error to log
     * @param msg the message accompanying the exception
     */
    void debug(Throwable t, String msg);

    /**
     * Logs an exception at the {@code DEBUG} level with a formatted message and one parameter.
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
    void debug(Throwable t, String template, Object arg);

    /**
     * Logs an exception at the {@code DEBUG} level with a formatted message and two parameters.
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
    void debug(Throwable t, String template, Object arg1, Object arg2);

    /**
     * Logs an exception at the {@code DEBUG} level with a formatted message and three parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug(exception, "Failed to execute {} on {} with params {}", operation, target, params);
     * }</pre>
     *
     * <p><b>Arity cap:</b> Three is the maximum number of template arguments supported by the
     * exception-first template family (there is no four-or-more-arg overload, and no
     * {@code debug(Throwable, String, Object...)} varargs form). For an exception plus more than
     * three formatted arguments, use {@link #debug(Throwable, Supplier)} and build the message
     * inside the supplier, or pre-format and call {@link #debug(String, Throwable)}.</p>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    void debug(Throwable t, String template, Object arg1, Object arg2, Object arg3);

    /**
     * Logs a message at the {@code DEBUG} level using a {@link Supplier} for lazy evaluation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.debug(() -> "Complex object state: " + complexObject.debugString());
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    void debug(Supplier<String> supplier) throws IllegalArgumentException, RuntimeException;

    /**
     * Logs a message at the {@code DEBUG} level with an exception using a {@link Supplier}.
     *
     * @param supplier the supplier that provides the message
     * @param t the exception or error to log
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     * @deprecated Use {@link #debug(Throwable, Supplier)} for consistent exception-first parameter order
     */
    @Deprecated
    void debug(Supplier<String> supplier, Throwable t) throws IllegalArgumentException, RuntimeException;

    /**
     * Logs a message at the {@code DEBUG} level with an exception using a {@link Supplier} for lazy evaluation.
     *
     * @param t the exception or error to log
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    void debug(Throwable t, Supplier<String> supplier) throws IllegalArgumentException, RuntimeException;

    /**
     * Checks if the logger instance is enabled for the {@code INFO} level.
     *
     * <p>This method should be used to guard expensive info message construction.</p>
     *
     * @return {@code true} if this Logger is enabled for the {@code INFO} level, {@code false} otherwise
     */
    boolean isInfoEnabled();

    /**
     * Logs a message at the {@code INFO} level.
     *
     * <p>{@code INFO} level is typically used for informational messages that highlight
     * the progress of the application.</p>
     *
     * @param msg the message string to be logged
     */
    void info(String msg);

    /**
     * Logs a message at the {@code INFO} level with one parameter.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info("Server started on port {}", port);
     * }</pre>
     *
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    void info(String template, Object arg);

    /**
     * Logs a message at the {@code INFO} level with two parameters.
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
    void info(String template, Object arg1, Object arg2);

    /**
     * Logs a message at the {@code INFO} level with three parameters.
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
    void info(String template, Object arg1, Object arg2, Object arg3);

    /**
     * Logs a message at the {@code INFO} level with four parameters.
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
    void info(String template, Object arg1, Object arg2, Object arg3, Object arg4);

    /**
     * Logs a message at the {@code INFO} level with five parameters.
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
    void info(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5);

    /**
     * Logs a message at the {@code INFO} level with six parameters.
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
    void info(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5, Object arg6);

    /**
     * Logs a message at the {@code INFO} level with seven parameters.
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
    void info(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5, Object arg6, Object arg7);

    /**
     * Logs a message at the {@code INFO} level with variable number of arguments.
     *
     * <p>This form avoids message formatting when the logger is disabled for the {@code INFO}
     * level, but the varargs array is still allocated at the call site. Prefer fixed-arity overloads
     * or {@link Supplier}-based methods for allocation-sensitive paths.</p>
     *
     * @param template the template string
     * @param arguments an array of arguments
     * @deprecated Prefer fixed-arity overloads or {@link #info(Supplier)} for allocation-sensitive lazy evaluation
     */
    @Deprecated
    void info(String template, Object... arguments);

    /**
     * Logs an exception at the {@code INFO} level with an accompanying message.
     *
     * @param msg the message accompanying the exception
     * @param t the exception or error to log
     */
    void info(String msg, Throwable t);

    /**
     * Logs an exception at the {@code INFO} level with an accompanying message.
     *
     * <p>This method provides an alternative parameter order where the exception comes first
     * for consistency with other exception-handling patterns in the framework.</p>
     *
     * @param t the exception or error to log
     * @param msg the message accompanying the exception
     */
    void info(Throwable t, String msg);

    /**
     * Logs an exception at the {@code INFO} level with a formatted message and one parameter.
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
    void info(Throwable t, String template, Object arg);

    /**
     * Logs an exception at the {@code INFO} level with a formatted message and two parameters.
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
    void info(Throwable t, String template, Object arg1, Object arg2);

    /**
     * Logs an exception at the {@code INFO} level with a formatted message and three parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info(exception, "Switched to backup {} from {} with latency {}ms", backup, primary, latency);
     * }</pre>
     *
     * <p><b>Arity cap:</b> Three is the maximum number of template arguments supported by the
     * exception-first template family (there is no four-or-more-arg overload, and no
     * {@code info(Throwable, String, Object...)} varargs form). For an exception plus more than
     * three formatted arguments, use {@link #info(Throwable, Supplier)} and build the message
     * inside the supplier, or pre-format and call {@link #info(String, Throwable)}.</p>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    void info(Throwable t, String template, Object arg1, Object arg2, Object arg3);

    /**
     * Logs a message at the {@code INFO} level using a {@link Supplier} for lazy evaluation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.info(() -> "Processed " + getProcessedCount() + " records");
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    void info(Supplier<String> supplier) throws IllegalArgumentException, RuntimeException;

    /**
     * Logs a message at the {@code INFO} level with an exception using a {@link Supplier}.
     *
     * @param supplier the supplier that provides the message
     * @param t the exception or error to log
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     * @deprecated Use {@link #info(Throwable, Supplier)} for consistent exception-first parameter order
     */
    @Deprecated
    void info(Supplier<String> supplier, Throwable t) throws IllegalArgumentException, RuntimeException;

    /**
     * Logs a message at the {@code INFO} level with an exception using a {@link Supplier} for lazy evaluation.
     *
     * @param t the exception or error to log
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    void info(Throwable t, Supplier<String> supplier) throws IllegalArgumentException, RuntimeException;

    /**
     * Checks if the logger instance is enabled for the {@code WARN} level.
     *
     * <p>This method should be used to guard expensive warn message construction.</p>
     *
     * @return {@code true} if this Logger is enabled for the {@code WARN} level, {@code false} otherwise
     */
    boolean isWarnEnabled();

    /**
     * Logs a message at the {@code WARN} level.
     *
     * <p>{@code WARN} level is typically used for potentially harmful situations that
     * the application can recover from.</p>
     *
     * @param msg the message string to be logged
     */
    void warn(String msg);

    /**
     * Logs a message at the {@code WARN} level with one parameter.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn("Cache size {} exceeds recommended maximum", cacheSize);
     * }</pre>
     *
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    void warn(String template, Object arg);

    /**
     * Logs a message at the {@code WARN} level with two parameters.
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
    void warn(String template, Object arg1, Object arg2);

    /**
     * Logs a message at the {@code WARN} level with three parameters.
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
    void warn(String template, Object arg1, Object arg2, Object arg3);

    /**
     * Logs a message at the {@code WARN} level with four parameters.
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
    void warn(String template, Object arg1, Object arg2, Object arg3, Object arg4);

    /**
     * Logs a message at the {@code WARN} level with five parameters.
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
    void warn(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5);

    /**
     * Logs a message at the {@code WARN} level with six parameters.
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
    void warn(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5, Object arg6);

    /**
     * Logs a message at the {@code WARN} level with seven parameters.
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
    void warn(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5, Object arg6, Object arg7);

    /**
     * Logs a message at the {@code WARN} level with variable number of arguments.
     *
     * <p>This form avoids message formatting when the logger is disabled for the {@code WARN}
     * level, but the varargs array is still allocated at the call site. Prefer fixed-arity overloads
     * or {@link Supplier}-based methods for allocation-sensitive paths.</p>
     *
     * @param template the template string
     * @param arguments an array of arguments
     * @deprecated Prefer fixed-arity overloads or {@link #warn(Supplier)} for allocation-sensitive lazy evaluation
     */
    @Deprecated
    void warn(String template, Object... arguments);

    /**
     * Logs an exception at the {@code WARN} level with an accompanying message.
     *
     * @param msg the message accompanying the exception
     * @param t the exception or error to log
     */
    void warn(String msg, Throwable t);

    /**
     * Logs an exception at the {@code WARN} level with an accompanying message.
     *
     * <p>This method provides an alternative parameter order where the exception comes first
     * for consistency with other exception-handling patterns in the framework.</p>
     *
     * @param t the exception or error to log
     * @param msg the message accompanying the exception
     */
    void warn(Throwable t, String msg);

    /**
     * Logs an exception at the {@code WARN} level with a formatted message and one parameter.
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
    void warn(Throwable t, String template, Object arg);

    /**
     * Logs an exception at the {@code WARN} level with a formatted message and two parameters.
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
    void warn(Throwable t, String template, Object arg1, Object arg2);

    /**
     * Logs an exception at the {@code WARN} level with a formatted message and three parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn(exception, "Timeout accessing {} on {} after {}ms", resource, server, timeout);
     * }</pre>
     *
     * <p><b>Arity cap:</b> Three is the maximum number of template arguments supported by the
     * exception-first template family (there is no four-or-more-arg overload, and no
     * {@code warn(Throwable, String, Object...)} varargs form). For an exception plus more than
     * three formatted arguments, use {@link #warn(Throwable, Supplier)} and build the message
     * inside the supplier, or pre-format and call {@link #warn(String, Throwable)}.</p>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    void warn(Throwable t, String template, Object arg1, Object arg2, Object arg3);

    /**
     * Logs a message at the {@code WARN} level using a {@link Supplier} for lazy evaluation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.warn(() -> "Memory usage " + getMemoryUsage() + " exceeds threshold");
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    void warn(Supplier<String> supplier) throws IllegalArgumentException, RuntimeException;

    /**
     * Logs a message at the {@code WARN} level with an exception using a {@link Supplier}.
     *
     * @param supplier the supplier that provides the message
     * @param t the exception or error to log
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     * @deprecated Use {@link #warn(Throwable, Supplier)} for consistent exception-first parameter order
     */
    @Deprecated
    void warn(Supplier<String> supplier, Throwable t) throws IllegalArgumentException, RuntimeException;

    /**
     * Logs a message at the {@code WARN} level with an exception using a {@link Supplier} for lazy evaluation.
     *
     * @param t the exception or error to log
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    void warn(Throwable t, Supplier<String> supplier) throws IllegalArgumentException, RuntimeException;

    /**
     * Checks if the logger instance is enabled for the {@code ERROR} level.
     *
     * <p>This method should be used to guard expensive error message construction.</p>
     *
     * @return {@code true} if this Logger is enabled for the {@code ERROR} level, {@code false} otherwise
     */
    boolean isErrorEnabled();

    /**
     * Logs a message at the {@code ERROR} level.
     *
     * <p>{@code ERROR} level is typically used for error events that might still allow
     * the application to continue running.</p>
     *
     * @param msg the message string to be logged
     */
    void error(String msg);

    /**
     * Logs a message at the {@code ERROR} level with one parameter.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error("Failed to process file: {}", filename);
     * }</pre>
     *
     * @param template the message template
     * @param arg the argument to be substituted in the template
     */
    void error(String template, Object arg);

    /**
     * Logs a message at the {@code ERROR} level with two parameters.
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
    void error(String template, Object arg1, Object arg2);

    /**
     * Logs a message at the {@code ERROR} level with three parameters.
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
    void error(String template, Object arg1, Object arg2, Object arg3);

    /**
     * Logs a message at the {@code ERROR} level with four parameters.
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
    void error(String template, Object arg1, Object arg2, Object arg3, Object arg4);

    /**
     * Logs a message at the {@code ERROR} level with five parameters.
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
    void error(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5);

    /**
     * Logs a message at the {@code ERROR} level with six parameters.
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
    void error(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5, Object arg6);

    /**
     * Logs a message at the {@code ERROR} level with seven parameters.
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
    void error(String template, Object arg1, Object arg2, Object arg3, Object arg4, Object arg5, Object arg6, Object arg7);

    /**
     * Logs a message at the {@code ERROR} level with variable number of arguments.
     *
     * <p>This form avoids message formatting when the logger is disabled for the {@code ERROR}
     * level, but the varargs array is still allocated at the call site. Prefer fixed-arity overloads
     * or {@link Supplier}-based methods for allocation-sensitive paths.</p>
     *
     * @param template the template string
     * @param arguments an array of arguments
     * @deprecated Prefer fixed-arity overloads or {@link #error(Supplier)} for allocation-sensitive lazy evaluation
     */
    @Deprecated
    void error(String template, Object... arguments);

    /**
     * Logs an exception at the {@code ERROR} level with an accompanying message.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     // some operation
     * } catch (Exception e) {
     *     logger.error("Operation failed", e);
     * }
     * }</pre>
     *
     * @param msg the message accompanying the exception
     * @param t the exception or error to log
     */
    void error(String msg, Throwable t);

    /**
     * Logs an exception at the {@code ERROR} level with an accompanying message.
     *
     * <p>This method provides an alternative parameter order where the exception comes first
     * for consistency with other exception-handling patterns in the framework.</p>
     *
     * @param t the exception or error to log
     * @param msg the message accompanying the exception
     */
    void error(Throwable t, String msg);

    /**
     * Logs an exception at the {@code ERROR} level with a formatted message and one parameter.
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
    void error(Throwable t, String template, Object arg);

    /**
     * Logs an exception at the {@code ERROR} level with a formatted message and two parameters.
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
    void error(Throwable t, String template, Object arg1, Object arg2);

    /**
     * Logs an exception at the {@code ERROR} level with a formatted message and three parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error(exception, "Data corruption in {} table: {} records affected at {}", tableName, count, timestamp);
     * }</pre>
     *
     * <p><b>Arity cap:</b> Three is the maximum number of template arguments supported by the
     * exception-first template family (there is no four-or-more-arg overload, and no
     * {@code error(Throwable, String, Object...)} varargs form). For an exception plus more than
     * three formatted arguments, use {@link #error(Throwable, Supplier)} and build the message
     * inside the supplier, or pre-format and call {@link #error(String, Throwable)}.</p>
     *
     * @param t the exception or error to log
     * @param template the message template
     * @param arg1 the first argument
     * @param arg2 the second argument
     * @param arg3 the third argument
     */
    void error(Throwable t, String template, Object arg1, Object arg2, Object arg3);

    /**
     * Logs a message at the {@code ERROR} level using a {@link Supplier} for lazy evaluation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * logger.error(() -> "Critical error in module: " + module.getDetailedStatus());
     * }</pre>
     *
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    void error(Supplier<String> supplier) throws IllegalArgumentException, RuntimeException;

    /**
     * Logs a message at the {@code ERROR} level with an exception using a {@link Supplier}.
     *
     * @param supplier the supplier that provides the message
     * @param t the exception or error to log
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     * @deprecated Use {@link #error(Throwable, Supplier)} for consistent exception-first parameter order
     */
    @Deprecated
    void error(Supplier<String> supplier, Throwable t) throws IllegalArgumentException, RuntimeException;

    /**
     * Logs a message at the {@code ERROR} level with an exception using a {@link Supplier} for lazy evaluation.
     *
     * @param t the exception or error to log
     * @param supplier the supplier that provides the message
     * @throws IllegalArgumentException if {@code supplier} is {@code null}; the check runs before the level test, so it is
     *         thrown even when the level is disabled
     * @throws RuntimeException if this logging level is enabled and the message supplier throws a runtime exception.
     */
    void error(Throwable t, Supplier<String> supplier) throws IllegalArgumentException, RuntimeException;

}
