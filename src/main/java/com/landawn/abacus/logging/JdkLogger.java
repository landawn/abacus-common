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

import java.util.Iterator;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.LogRecord;

/**
 * Logger implementation that delegates to Java's built-in logging framework ({@code java.util.logging}).
 *
 * <p>This implementation maps the {@link Logger} interface methods to JDK logging levels as follows:</p>
 * <ul>
 *   <li>{@code TRACE} &rarr; {@code FINEST}</li>
 *   <li>{@code DEBUG} &rarr; {@code FINE}</li>
 *   <li>{@code INFO} &rarr; {@code INFO}</li>
 *   <li>{@code WARN} &rarr; {@code WARNING}</li>
 *   <li>{@code ERROR} &rarr; {@code SEVERE}</li>
 * </ul>
 *
 * <p>The logger properly handles caller location information by inspecting the stack trace
 * to determine the actual calling class and method, excluding the logging framework classes.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // JdkLogger is automatically used by LoggerFactory when appropriate
 * Logger logger = LoggerFactory.getLogger(MyClass.class);
 * logger.info("Application started");
 *
 * Exception exception = new Exception("Connection error");
 * logger.error("Failed to connect", exception);
 * }</pre>
 *
 */
class JdkLogger extends AbstractLogger {

    /**
     * Fully qualified name of this class; stack frames with this class name are treated as logging
     * framework frames and skipped when inferring the caller location.
     */
    static final String SELF = JdkLogger.class.getName();

    /**
     * Fully qualified name of {@link AbstractLogger}; stack frames with this class name are treated as
     * logging framework frames and skipped when inferring the caller location.
     */
    static final String SUPER = AbstractLogger.class.getName();

    /**
     * Stack walker used to infer the caller location. Reflection frames are shown so that the visible frames are
     * the same as those of a {@link Throwable} stack trace, and class references are retained so logging framework
     * frames can be skipped by {@code Class} identity without materializing frame class-name strings.
     */
    private static final StackWalker STACK_WALKER = StackWalker
            .getInstance(Set.of(StackWalker.Option.SHOW_REFLECT_FRAMES, StackWalker.Option.RETAIN_CLASS_REFERENCE));

    private final java.util.logging.Logger loggerImpl;

    /**
     * @throws NullPointerException if {@code level} is {@code null}.
     */
    @Override
    void log(final LogLevel level, final String message) throws NullPointerException {
        log(SELF, toBackendLevel(level), message, null);
    }

    /**
     * @throws NullPointerException if {@code level} is {@code null}.
     */
    @Override
    void log(final LogLevel level, final String message, final Throwable throwable) throws NullPointerException {
        log(SELF, toBackendLevel(level), message, throwable);
    }

    private static Level toBackendLevel(final LogLevel level) {
        return switch (level) {
            case TRACE -> Level.FINEST;
            case DEBUG -> Level.FINE;
            case INFO -> Level.INFO;
            case WARN -> Level.WARNING;
            case ERROR -> Level.SEVERE;
        };
    }

    /**
     * Constructs a {@code JdkLogger} with the specified name.
     *
     * <p>The name is passed to the underlying {@code java.util.logging.Logger}, except that
     * {@link Logger#ROOT_LOGGER_NAME} selects JUL's native root logger. Records emitted through that
     * root facade carry JUL's root logger name ({@code ""}) as their {@code LogRecord} logger name, while
     * {@link #getName()} still returns {@code "ROOT"}.</p>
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
     * logger.info("Logger initialized");
     * }</pre>
     *
     * @param name the name of the logger; must not be {@code null}
     * @throws IllegalArgumentException if {@code name} is {@code null}
     */
    public JdkLogger(final String name) {
        super(name);
        loggerImpl = Logger.ROOT_LOGGER_NAME.equals(name) ? java.util.logging.Logger.getLogger("") : java.util.logging.Logger.getLogger(name);
    }

    /**
     * Checks if {@code TRACE} level logging is enabled.
     *
     * <p>In JDK logging, {@code TRACE} is mapped to {@code FINEST} level.</p>
     *
     * @return {@code true} if this {@code Logger} is enabled for the {@code TRACE} level, {@code false} otherwise
     */
    @Override
    public boolean isTraceEnabled() {
        return loggerImpl.isLoggable(Level.FINEST);
    }

    /**
     * Logs a message at {@code TRACE} level.
     *
     * <p>The message is logged at {@code FINEST} level in JDK logging.</p>
     *
     * @param msg the message to log
     */
    @Override
    public void trace(final String msg) {
        log(Level.FINEST, msg);
    }

    /**
     * Logs a message at {@code TRACE} level with an exception.
     *
     * <p>The message and exception are logged at {@code FINEST} level in JDK logging.</p>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void trace(final String msg, final Throwable t) {
        log(Level.FINEST, msg, t);
    }

    /**
     * Checks if {@code DEBUG} level logging is enabled.
     *
     * <p>In JDK logging, {@code DEBUG} is mapped to {@code FINE} level.</p>
     *
     * @return {@code true} if this {@code Logger} is enabled for the {@code DEBUG} level, {@code false} otherwise
     */
    @Override
    public boolean isDebugEnabled() {
        return loggerImpl.isLoggable(Level.FINE);
    }

    /**
     * Logs a message at {@code DEBUG} level.
     *
     * <p>The message is logged at {@code FINE} level in JDK logging.</p>
     *
     * @param msg the message to log
     */
    @Override
    public void debug(final String msg) {
        log(Level.FINE, msg);
    }

    /**
     * Logs a message at {@code DEBUG} level with an exception.
     *
     * <p>The message and exception are logged at {@code FINE} level in JDK logging.</p>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void debug(final String msg, final Throwable t) {
        log(Level.FINE, msg, t);
    }

    /**
     * Checks if {@code INFO} level logging is enabled.
     *
     * <p>In JDK logging, {@code INFO} level corresponds directly to {@code Level.INFO}.</p>
     *
     * @return {@code true} if this {@code Logger} is enabled for the {@code INFO} level, {@code false} otherwise
     */
    @Override
    public boolean isInfoEnabled() {
        return loggerImpl.isLoggable(Level.INFO);
    }

    /**
     * Logs a message at {@code INFO} level.
     *
     * <p>The message is logged at {@code INFO} level in JDK logging.</p>
     *
     * @param msg the message to log
     */
    @Override
    public void info(final String msg) {
        log(Level.INFO, msg);
    }

    /**
     * Logs a message at {@code INFO} level with an exception.
     *
     * <p>The message and exception are logged at {@code INFO} level in JDK logging.</p>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void info(final String msg, final Throwable t) {
        log(Level.INFO, msg, t);
    }

    /**
     * Checks if {@code WARN} level logging is enabled.
     *
     * <p>In JDK logging, {@code WARN} is mapped to {@code WARNING} level.</p>
     *
     * @return {@code true} if this {@code Logger} is enabled for the {@code WARN} level, {@code false} otherwise
     */
    @Override
    public boolean isWarnEnabled() {
        return loggerImpl.isLoggable(Level.WARNING);
    }

    /**
     * Logs a message at {@code WARN} level.
     *
     * <p>The message is logged at {@code WARNING} level in JDK logging.</p>
     *
     * @param msg the message to log
     */
    @Override
    public void warn(final String msg) {
        log(Level.WARNING, msg);
    }

    /**
     * Logs a message at {@code WARN} level with an exception.
     *
     * <p>The message and exception are logged at {@code WARNING} level in JDK logging.</p>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void warn(final String msg, final Throwable t) {
        log(Level.WARNING, msg, t);
    }

    /**
     * Checks if {@code ERROR} level logging is enabled.
     *
     * <p>In JDK logging, {@code ERROR} is mapped to {@code SEVERE} level.</p>
     *
     * @return {@code true} if this {@code Logger} is enabled for the {@code ERROR} level, {@code false} otherwise
     */
    @Override
    public boolean isErrorEnabled() {
        return loggerImpl.isLoggable(Level.SEVERE);
    }

    /**
     * Logs a message at {@code ERROR} level.
     *
     * <p>The message is logged at {@code SEVERE} level in JDK logging.</p>
     *
     * @param msg the message to log
     */
    @Override
    public void error(final String msg) {
        log(Level.SEVERE, msg);
    }

    /**
     * Logs a message at {@code ERROR} level with an exception.
     *
     * <p>The message and exception are logged at {@code SEVERE} level in JDK logging.</p>
     *
     * @param msg the message to log
     * @param t the exception or error to log
     */
    @Override
    public void error(final String msg, final Throwable t) {
        log(Level.SEVERE, msg, t);
    }

    /**
     * Logs a message at the specified level.
     *
     * <p>Delegates to {@link #log(String, Level, String, Throwable)} using {@link #SELF} as the
     * caller fully qualified class name and no {@code Throwable}.</p>
     *
     * @param level the logging level
     * @param msg the message to log
     */
    private void log(final Level level, final String msg) {
        log(SELF, level, msg, null);
    }

    /**
     * Logs a message at the specified level with an exception.
     *
     * <p>Delegates to {@link #log(String, Level, String, Throwable)} using {@link #SELF} as the
     * caller fully qualified class name.</p>
     *
     * @param level the logging level
     * @param msg the message to log
     * @param t the exception or error to log
     */
    private void log(final Level level, final String msg, final Throwable t) {
        log(SELF, level, msg, t);
    }

    /**
     * Logs a message at the specified level with the specified throwable if any.
     *
     * <p>This method creates a {@link LogRecord} and fills in caller data before calling
     * this instance's JDK logger. The caller information is determined by walking
     * the stack trace to find the first frame outside of the logging framework.</p>
     *
     * <p>The level is checked upfront so that the (relatively expensive) stack trace walk in
     * {@link #fillCallerData(String, LogRecord)} is skipped entirely when the level is disabled.</p>
     *
     * <p>See SLF4J bug report #13 for more details about why this approach is necessary.</p>
     *
     * @param callerFQCN the fully qualified class name of the caller
     * @param level the logging level
     * @param msg the message to log
     * @param t the exception or error to log
     */
    private void log(final String callerFQCN, final Level level, final String msg, final Throwable t) {
        if (!loggerImpl.isLoggable(level)) {
            return;
        }

        // millis and thread are filled by the constructor
        final LogRecord logRecord = new LogRecord(level, msg);
        // JUL's own name for the target logger: "" for the root facade, otherwise identical to getName().
        logRecord.setLoggerName(loggerImpl.getName());
        logRecord.setThrown(t);
        // Note: parameters in LogRecord are not set because formatting is handled by AbstractLogger
        fillCallerData(callerFQCN, logRecord);
        loggerImpl.log(logRecord);
    }

    /**
     * Fills in caller data if possible by examining the stack trace.
     *
     * <p>This method walks the stack trace to find the first frame that is not part
     * of the logging framework (i.e., not {@code JdkLogger} or {@code AbstractLogger}), and uses that
     * frame's class and method information as the caller data.</p>
     *
     * <p>The algorithm:</p>
     * <ol>
     *   <li>Find the first stack frame whose class name equals {@code callerFQCN} or {@link #SUPER}</li>
     *   <li>From that point, skip all consecutive {@code callerFQCN} and {@code SUPER} frames</li>
     *   <li>Use the first remaining (non-framework) frame as the caller</li>
     * </ol>
     *
     * <p>If no framework frame or no subsequent caller frame is found, the {@code LogRecord} is left
     * unmodified.</p>
     *
     * @param callerFQCN the fully qualified class name to search for in the stack; frames matching this
     *                   name or {@link #SUPER} are treated as logging framework frames and skipped
     * @param logRecord the {@code LogRecord} to update with caller information
     */
    private static void fillCallerData(final String callerFQCN, final LogRecord logRecord) {
        /*
         * The frames are walked lazily and the walk stops at the caller frame, a few frames from the top, instead of
         * capturing and materializing the whole stack with new Throwable().getStackTrace(). SHOW_REFLECT_FRAMES keeps the
         * same frames visible as a Throwable stack trace does (reflection frames shown, hidden frames not).
         */
        final boolean matchSelfByClass = SELF.equals(callerFQCN);
        final StackWalker.StackFrame caller = STACK_WALKER.walk(frames -> {
            boolean frameworkFrameSeen = false;

            for (final Iterator<StackWalker.StackFrame> iter = frames.iterator(); iter.hasNext();) {
                final StackWalker.StackFrame frame = iter.next();
                final Class<?> declaringClass = frame.getDeclaringClass();
                final boolean isFrameworkFrame = declaringClass == AbstractLogger.class
                        || (matchSelfByClass ? declaringClass == JdkLogger.class : frame.getClassName().equals(callerFQCN));

                if (isFrameworkFrame) {
                    frameworkFrameSeen = true;
                } else if (frameworkFrameSeen) {
                    return frame;
                }
            }

            return null;
        });

        if (caller != null) {
            // setting the class name has the side effect of setting
            // the needToInferCaller variable to false.
            logRecord.setSourceClassName(caller.getClassName());
            logRecord.setSourceMethodName(caller.getMethodName());
        }
    }
}
