/*
 * Copyright (C) 2018 HaiYang Li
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
package com.landawn.abacus.util;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.sql.SQLException;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.UncheckedException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.exception.UncheckedParseException;
import com.landawn.abacus.exception.UncheckedReflectiveOperationException;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.util.u.Optional;

/**
 * Utility class for exception handling and conversion.
 * Provides methods to convert checked exceptions to runtime exceptions, extract stack traces,
 * find causes, and handle exception messages.
 *
 * <p>This class contains methods copied from Apache Commons and Google Guava under Apache License v2.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Convert checked exception to runtime exception
 * try {
 *     java.nio.file.Files.readString(java.nio.file.Path.of("config.txt"));
 * } catch (IOException e) {
 *     throw ExceptionUtil.toRuntimeException(e);
 * }
 *
 * // Get stack trace as string
 * Exception failure = new IllegalStateException("processing failed");
 * String stackTrace = ExceptionUtil.getStackTrace(failure);
 * System.err.println(stackTrace);
 *
 * // Find specific cause in exception chain
 * Exception wrapped = new RuntimeException(new SQLException("query failed"));
 * Optional<SQLException> sqlEx = ExceptionUtil.findCause(wrapped, SQLException.class);
 * sqlEx.ifPresent(e -> System.err.println(e.getMessage()));
 * }</pre>
 *
 */
public final class ExceptionUtil {

    private static final int MAX_DEPTH_FOR_LOOP_CAUSE = 100;

    private ExceptionUtil() {
        // Utility class - prevent instantiation
    }

    private static final Map<Class<? extends Throwable>, Function<Throwable, RuntimeException>> toRuntimeExceptionFuncMap = new ConcurrentHashMap<>();

    static {
        toRuntimeExceptionFuncMap.put(RuntimeException.class, e -> (RuntimeException) e);

        toRuntimeExceptionFuncMap.put(Error.class, RuntimeException::new); // deliberate: matches the documented default (throwIfItIsError == false wraps Errors instead of rethrowing)

        toRuntimeExceptionFuncMap.put(IOException.class, e -> new UncheckedIOException((IOException) e));

        toRuntimeExceptionFuncMap.put(SQLException.class, e -> new UncheckedSQLException((SQLException) e));

        toRuntimeExceptionFuncMap.put(ReflectiveOperationException.class, e -> new UncheckedReflectiveOperationException((ReflectiveOperationException) e));

        toRuntimeExceptionFuncMap.put(ParseException.class, e -> new UncheckedParseException((ParseException) e));

        toRuntimeExceptionFuncMap.put(InterruptedException.class, e -> new UncheckedInterruptedException((InterruptedException) e));

        toRuntimeExceptionFuncMap.put(ExecutionException.class, e -> e.getCause() == null ? new UncheckedException(e) : toRuntimeException(e.getCause()));

        toRuntimeExceptionFuncMap.put(InvocationTargetException.class,
                e -> e.getCause() == null ? new UncheckedException(e) : toRuntimeException(e.getCause()));

        toRuntimeExceptionFuncMap.put(UndeclaredThrowableException.class,
                e -> e.getCause() == null ? (UndeclaredThrowableException) e : toRuntimeException(e.getCause()));
    }

    private static final Function<Throwable, RuntimeException> RUNTIME_FUNC = e -> (RuntimeException) e;

    private static final Function<Throwable, RuntimeException> CHECKED_FUNC = UncheckedException::new;

    private static final Map<Function<Throwable, RuntimeException>, Boolean> BUILTIN_MAPPERS = new IdentityHashMap<>();

    static {
        for (final Function<Throwable, RuntimeException> mapper : toRuntimeExceptionFuncMap.values()) {
            BUILTIN_MAPPERS.put(mapper, Boolean.TRUE);
        }

        BUILTIN_MAPPERS.put(RUNTIME_FUNC, Boolean.TRUE);
        BUILTIN_MAPPERS.put(CHECKED_FUNC, Boolean.TRUE);
    }

    // Resolution cache for converters derived via the superclass scan. Kept SEPARATE from the
    // registration map: caching derived results there would block registerRuntimeExceptionMapper
    // ("already registered") and let stale derived entries out-rank later-registered mappers.
    // ClassValue does not root disposable exception classes; swapping generations invalidates derived mappings.
    private static volatile ClassValue<Function<Throwable, RuntimeException>> resolvedToRuntimeExceptionFuncCache = newResolutionCache();

    private static ClassValue<Function<Throwable, RuntimeException>> newResolutionCache() {
        return new ClassValue<>() {
            @Override
            protected Function<Throwable, RuntimeException> computeValue(final Class<?> type) {
                synchronized (runtimeExceptionMapperLock) {
                    for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                        final Function<Throwable, RuntimeException> mapper = toRuntimeExceptionFuncMap.get(current);
                        if (mapper != null)
                            return mapper;
                    }
                    return RuntimeException.class.isAssignableFrom(type) ? RUNTIME_FUNC : CHECKED_FUNC;
                }
            }
        };
    }

    // Serializes the rare registration/cache-miss paths so a resolver cannot repopulate a
    // stale derived mapping after a concurrent registration has invalidated the cache.
    private static final Object runtimeExceptionMapperLock = new Object();

    private static final String UncheckedSQLExceptionClassName = UncheckedSQLException.class.getSimpleName();

    private static final String UncheckedIOExceptionClassName = UncheckedIOException.class.getSimpleName();

    /**
     * Registers a custom mapper for converting specific exception types to RuntimeException.
     * This allows customization of how checked exceptions are converted to unchecked exceptions.
     * The mapper also participates in custom-wrapper recognition as described by
     * {@link #registerRuntimeExceptionMapper(Class, Function, boolean)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Register custom mapper for MyCheckedException
     * ExceptionUtil.registerRuntimeExceptionMapper(
     *     MyCheckedException.class,
     *     e -> new MyRuntimeException(e.getMessage(), e)
     * );
     * }</pre>
     *
     * <p><b>BREAKING (1.1.2):</b> classes of the JDK's own {@code java.*}/{@code jdk.*} modules are now rejected as
     * built-in even when their package does not start with {@code "java."} or {@code "javax."} (for example
     * {@code sun.security.validator.ValidatorException} or {@code com.sun.jdi.VMDisconnectedException}); earlier
     * releases accepted such registrations.</p>
     *
     * @param <E> the type of exception to map
     * @param exceptionClass the class of the exception to map; must not be {@code null} and must not be a built-in class
     * @param runtimeExceptionMapper the function that converts the exception to RuntimeException; must not be {@code null}
     * @throws IllegalArgumentException if {@code exceptionClass} or {@code runtimeExceptionMapper} is {@code null},
     *         if {@code exceptionClass} is not assignable to {@link Throwable},
     *         if {@code exceptionClass} is a built-in class (package starting with {@code "java."}, {@code "javax."}
     *         or {@code "com.landawn.abacus."}, or a class of a JDK module such as {@code java.base} or {@code jdk.unsupported}),
     *         or if a mapper is already registered for {@code exceptionClass}.
     * @see #registerRuntimeExceptionMapper(Class, Function, boolean)
     */
    public static <E extends Throwable> void registerRuntimeExceptionMapper(final Class<E> exceptionClass,
            final Function<E, RuntimeException> runtimeExceptionMapper) throws IllegalArgumentException {
        registerRuntimeExceptionMapper(exceptionClass, runtimeExceptionMapper, false);
    }

    /**
     * Registers a custom mapper for converting specific exception types to RuntimeException,
     * with an option to force overwrite existing mappings.
     *
     * <p>The mapper is also invoked by {@link #tryToGetOriginalCheckedException(Exception)} to recognize
     * custom wrappers. It may choose a wrapper class based on the particular cause. Replacing it affects
     * subsequent recognition calls; a call already in progress may complete with the previous mapper.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Force registration even if mapper already exists
     * ExceptionUtil.registerRuntimeExceptionMapper(
     *     CustomException.class,
     *     e -> new CustomRuntimeException(e),
     *     true
     * );
     * }</pre>
     *
     * <p><b>BREAKING (1.1.2):</b> classes of the JDK's own {@code java.*}/{@code jdk.*} modules are now rejected as
     * built-in even when their package does not start with {@code "java."} or {@code "javax."} (for example
     * {@code sun.security.validator.ValidatorException} or {@code com.sun.jdi.VMDisconnectedException}); earlier
     * releases accepted such registrations.</p>
     *
     * @param <E> the type of exception to map
     * @param exceptionClass the class of the exception to map; must not be {@code null} and must not be a built-in class
     * @param runtimeExceptionMapper the function that converts the exception to RuntimeException; must not be {@code null}
     * @param force if {@code true}, overwrites an existing mapper; if {@code false}, throws if a mapper already exists.
     *              The check-and-register operation is atomic for concurrent registrations of the same class.
     * @throws IllegalArgumentException if {@code exceptionClass} or {@code runtimeExceptionMapper} is {@code null},
     *         if {@code exceptionClass} is not assignable to {@link Throwable},
     *         if {@code exceptionClass} is a built-in class (package starting with {@code "java."}, {@code "javax."}
     *         or {@code "com.landawn.abacus."}, or a class of a JDK module such as {@code java.base} or {@code jdk.unsupported}),
     *         or if {@code force} is {@code false} and a mapper is already
     *         registered for {@code exceptionClass}.
     */
    @SuppressWarnings("rawtypes")
    public static <E extends Throwable> void registerRuntimeExceptionMapper(final Class<E> exceptionClass,
            final Function<E, RuntimeException> runtimeExceptionMapper, final boolean force) throws IllegalArgumentException {
        N.checkArgNotNull(exceptionClass, cs.exceptionClass);
        N.checkArgNotNull(runtimeExceptionMapper, cs.runtimeExceptionMapper);

        if (N.isBuiltinClass(exceptionClass)) {
            throw new IllegalArgumentException(
                    "Can't register built-in Exception class (a JDK module class, or a package starting with \"java.\", \"javax.\", \"com.landawn.abacus\"): "
                            + ClassUtil.getCanonicalClassName(exceptionClass));
        }

        if (!Throwable.class.isAssignableFrom(exceptionClass)) {
            throw new IllegalArgumentException("Exception class must be assignable to Throwable: " + ClassUtil.getCanonicalClassName(exceptionClass));
        }

        final Function<Throwable, RuntimeException> mapper = (Function) runtimeExceptionMapper;

        synchronized (runtimeExceptionMapperLock) {
            if (force) {
                toRuntimeExceptionFuncMap.put(exceptionClass, mapper);
            } else if (toRuntimeExceptionFuncMap.putIfAbsent(exceptionClass, mapper) != null) {
                throw new IllegalArgumentException("Exception class: " + ClassUtil.getCanonicalClassName(exceptionClass) + " has already been registered");
            }

            // Invalidate derived resolutions the new mapper may now apply to while holding the
            // same lock used by cache-miss resolution, preventing stale cache repopulation.
            resolvedToRuntimeExceptionFuncCache = newResolutionCache();
        }
    }

    /**
     * Converts the specified Exception to a RuntimeException, returning it as-is if it is already an unmapped
     * RuntimeException (other than an {@link UndeclaredThrowableException} with a cause).
     * Recognized wrapper exceptions are unwrapped before conversion; see {@link #toRuntimeException(Throwable, boolean, boolean)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     Files.readAllLines(path);
     * } catch (IOException e) {
     *     throw ExceptionUtil.toRuntimeException(e);
     *     // Throws UncheckedIOException
     * }
     * }</pre>
     *
     * @param e the exception to convert; must not be {@code null}
     * @return the converted runtime exception after wrapper unwrapping and mapper selection
     * @throws IllegalArgumentException if {@code e} is {@code null}
     * @throws NullPointerException if a registered exception mapper invoked for {@code e} returns {@code null}
     * @see #toRuntimeException(Throwable, boolean, boolean)
     */
    public static RuntimeException toRuntimeException(final Exception e) throws IllegalArgumentException {
        return toRuntimeException(e, false, false);
    }

    /**
     * Converts the specified Exception to a RuntimeException with option to call Thread.interrupt().
     * Useful when handling InterruptedException to preserve interrupted status.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     Thread.sleep(1000);
     * } catch (InterruptedException e) {
     *     throw ExceptionUtil.toRuntimeException(e, true);
     *     // Converts to UncheckedInterruptedException and calls Thread.interrupt()
     * }
     * }</pre>
     *
     * @param e the exception to convert; must not be {@code null}
     * @param callInterrupt whether to call {@code Thread.currentThread().interrupt()} if the exception is an InterruptedException.
     *        An {@code InterruptedException} reached by unwrapping an {@link ExecutionException} was raised on another
     *        thread and never interrupts this one, whatever this flag says
     * @return the converted runtime exception after wrapper unwrapping and mapper selection
     * @throws IllegalArgumentException if {@code e} is {@code null}
     * @throws NullPointerException if a registered exception mapper invoked for {@code e} returns {@code null}
     * @see #toRuntimeException(Throwable, boolean, boolean)
     */
    public static RuntimeException toRuntimeException(final Exception e, final boolean callInterrupt) throws IllegalArgumentException {
        return toRuntimeException(e, callInterrupt, false);
    }

    /**
     * Converts the specified Throwable to a RuntimeException, returning it as-is if it is already an unmapped
     * RuntimeException (other than an {@link UndeclaredThrowableException} with a cause) and wrapping an {@link Error}
     * in a {@link RuntimeException}.
     * Recognized wrapper exceptions are unwrapped before conversion; see {@link #toRuntimeException(Throwable, boolean, boolean)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable failure = new ReflectiveOperationException("constructor is inaccessible");
     * RuntimeException converted = ExceptionUtil.toRuntimeException(failure);
     * }</pre>
     *
     * @param e the throwable to convert; must not be {@code null}
     * @return the converted runtime exception after wrapper unwrapping and mapper selection
     * @throws IllegalArgumentException if {@code e} is {@code null}
     * @throws NullPointerException if a registered exception mapper invoked for {@code e} returns {@code null}
     * @see #toRuntimeException(Throwable, boolean, boolean)
     */
    public static RuntimeException toRuntimeException(final Throwable e) throws IllegalArgumentException {
        return toRuntimeException(e, false, false);
    }

    /**
     * Converts the specified Throwable to a RuntimeException with option to call Thread.interrupt().
     * If it's an {@code Error}, it is wrapped in a RuntimeException rather than re-thrown.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable interruption = new InterruptedException("cancelled");
     * RuntimeException converted = ExceptionUtil.toRuntimeException(interruption, true);
     * // converted is UncheckedInterruptedException and the current thread is interrupted
     * }</pre>
     *
     * @param e the throwable to convert; must not be {@code null}
     * @param callInterrupt whether to call {@code Thread.currentThread().interrupt()} if the exception is an InterruptedException.
     *        An {@code InterruptedException} reached by unwrapping an {@link ExecutionException} was raised on another
     *        thread and never interrupts this one, whatever this flag says
     * @return the converted runtime exception after wrapper unwrapping and mapper selection
     * @throws IllegalArgumentException if {@code e} is {@code null}
     * @throws NullPointerException if a registered exception mapper invoked for {@code e} returns {@code null}
     * @see #toRuntimeException(Throwable, boolean, boolean)
     */
    public static RuntimeException toRuntimeException(final Throwable e, final boolean callInterrupt) throws IllegalArgumentException {
        return toRuntimeException(e, callInterrupt, false);
    }

    /**
     * Converts the specified Throwable to a RuntimeException with full control over behavior.
     * Provides options to handle InterruptedException and Error cases.
     *
     * <p>{@link ExecutionException}, {@link InvocationTargetException} and {@link UndeclaredThrowableException}
     * wrappers with a non-{@code null} cause are unwrapped first (repeatedly), and both flags and the conversion
     * apply to the innermost cause. Consequently an {@code UndeclaredThrowableException} that has a cause is not
     * returned as is, although it is a {@code RuntimeException}: {@code new UndeclaredThrowableException(new IOException())}
     * converts to an {@link UncheckedIOException}. Unwrapping stops after {@value #MAX_DEPTH_FOR_LOOP_CAUSE} wrappers;
     * a remaining wrapper with a non-{@code null} cause is wrapped directly in {@link UncheckedException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable failure = new IOException("read failed");
     * RuntimeException converted = ExceptionUtil.toRuntimeException(failure, true, true);
     * }</pre>
     *
     * @param e the throwable to convert; must not be {@code null}
     * @param callInterrupt whether to call {@code Thread.currentThread().interrupt()} if the exception is an InterruptedException.
     *        An {@code InterruptedException} reached by unwrapping an {@link ExecutionException} was raised on another
     *        thread and never interrupts this one, whatever this flag says
     * @param throwIfItIsError whether to throw the throwable if it is an {@code Error}
     * @return the selected mapper's result for the unwrapped throwable, or a direct wrapper when the unwrapping depth limit is reached
     * @throws IllegalArgumentException if {@code e} is {@code null}
     * @throws NullPointerException if a registered exception mapper invoked for {@code e} returns {@code null}
     * @throws Error if {@code throwIfItIsError} is true and the exception remaining after unwrapping execution, invocation, or undeclared-throwable wrappers is an {@code Error}
     */
    public static RuntimeException toRuntimeException(Throwable e, final boolean callInterrupt, final boolean throwIfItIsError)
            throws IllegalArgumentException, Error {
        N.checkArgNotNull(e, cs.e);

        // Unwrap wrapper exceptions first (depth-bounded for cyclic cause chains) so that the
        // callInterrupt/throwIfItIsError flags are applied to the unwrapped cause as well.
        int unwrapDepth = 0;
        boolean unwrappedFromAnotherThread = false;

        while ((e instanceof ExecutionException || e instanceof InvocationTargetException || e instanceof UndeclaredThrowableException) && e.getCause() != null
                && unwrapDepth++ < MAX_DEPTH_FOR_LOOP_CAUSE) {
            // An ExecutionException reports what a task threw on *another* thread, so an InterruptedException
            // found underneath it says nothing about the thread running this conversion. InvocationTargetException
            // and UndeclaredThrowableException are raised on the calling thread and keep their meaning.
            unwrappedFromAnotherThread = unwrappedFromAnotherThread || e instanceof ExecutionException;
            e = e.getCause();
        }

        if ((e instanceof ExecutionException || e instanceof InvocationTargetException || e instanceof UndeclaredThrowableException) && e.getCause() != null) {
            // Cyclic cause chain exhausted the depth budget: wrap directly instead of dispatching
            // to the recursive wrapper converters (avoids StackOverflowError).
            return new UncheckedException(e);
        }

        if (throwIfItIsError && e instanceof Error) {
            throw (Error) e;
        }

        if (callInterrupt && e instanceof InterruptedException && !unwrappedFromAnotherThread) {
            Thread.currentThread().interrupt();
        }

        final Class<Throwable> cls = (Class<Throwable>) e.getClass();
        Function<Throwable, RuntimeException> func = toRuntimeExceptionFuncMap.get(cls);

        if (func == null) {
            func = resolvedToRuntimeExceptionFuncCache.get(cls);
        }

        return N.requireNonNull(func.apply(e), "runtimeExceptionMapper returned null");
    }

    /**
     * Tests whether a simple class name follows the {@code Unchecked...Exception} naming convention
     * used to recognize wrapper exceptions in {@link #tryToGetOriginalCheckedException(Exception)}.
     */
    // This is a whole simple-class-name convention, not a substring convention. Using an
    // unanchored predicate could misclassify names such as NotUncheckedIOExceptionWrapper.
    static final Predicate<String> uncheckedExceptionNameTester = Pattern.compile("^Unchecked[a-zA-Z0-9]*Exception$").asPredicate();

    /**
     * Attempts to extract the original checked exception from a wrapper exception.
     * This is useful when dealing with wrapped exceptions from reflection or concurrent operations.
     * A custom runtime wrapper is also recognized when its class matches the result of the checked cause's
     * registered mapper, including a mapper inherited from the nearest registered superclass.
     *
     * <p>Custom-wrapper recognition invokes the mapper for the actual cause on each call: its result may
     * depend on exception data or mapper state. A call overlapping mapper replacement may use the previous
     * mapping; later calls use the replacement. Built-in wrapper types and the {@code Unchecked...Exception}
     * naming convention are recognized without invoking a mapper.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     future.get();
     * } catch (ExecutionException e) {
     *     Exception original = ExceptionUtil.tryToGetOriginalCheckedException(e);
     *     // May return the actual cause instead of ExecutionException
     * }
     * }</pre>
     *
     * @param e the exception to unwrap; must not be {@code null}
     * @return the checked cause if {@code e} is a recognized runtime wrapper (e.g.
     *         {@link com.landawn.abacus.exception.UncheckedException}) whose cause is a checked (non-runtime) exception.
     *         An {@link java.util.concurrent.ExecutionException} or {@link java.lang.reflect.InvocationTargetException}
     *         whose cause is an {@code Exception} is unwrapped, and that cause is examined in turn, subject to a limit of
     *         {@value #MAX_DEPTH_FOR_LOOP_CAUSE} inspection steps. The result may be a {@code RuntimeException} cause (for example
     *         {@code new ExecutionException(new IllegalStateException())} yields the {@code IllegalStateException}),
     *         or a remaining wrapper when the depth limit is reached. In every other case {@code e} itself is returned.
     * @throws IllegalArgumentException if {@code e} is {@code null}
     * @throws NullPointerException if a registered exception mapper invoked to identify the wrapper returns {@code null}
     */
    public static Exception tryToGetOriginalCheckedException(final Exception e) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(e, cs.e);

        return tryToGetOriginalCheckedException(e, MAX_DEPTH_FOR_LOOP_CAUSE);
    }

    /**
     * @throws NullPointerException if {@code e} is {@code null} and {@code loopCount} is positive, or a registered exception mapper invoked to identify the wrapper returns {@code null}
     */
    private static Exception tryToGetOriginalCheckedException(final Exception e, int loopCount) throws NullPointerException {
        if (loopCount <= 0) {
            return e;
        }

        final Throwable cause = e.getCause();

        if (e instanceof RuntimeException && cause instanceof Exception && !(cause instanceof RuntimeException)) {
            if (e instanceof UncheckedException //
                    || (uncheckedExceptionNameTester.test(ClassUtil.getSimpleClassName(e.getClass())))) {
                return (Exception) cause;
            }

            Function<Throwable, RuntimeException> mapper = toRuntimeExceptionFuncMap.get(cause.getClass());

            if (mapper == null) {
                // Match forward conversion's nearest-superclass lookup and registration invalidation.
                mapper = resolvedToRuntimeExceptionFuncCache.get(cause.getClass());
            }

            // A mapper may choose different wrapper classes for different causes or change its own state.
            // Built-in mappers either return UncheckedException subclasses (already handled above) or unwrap
            // ExecutionException/InvocationTargetException causes rather than wrapping them; skipping them
            // prevents false unwrapping and avoids throwaway Unchecked*Exception stack-trace allocations.
            if (!BUILTIN_MAPPERS.containsKey(mapper) && mapper.apply(cause).getClass().equals(e.getClass())) {
                return (Exception) cause;
            }
        } else if (cause instanceof Exception && (e instanceof InvocationTargetException || e instanceof ExecutionException)) {
            return tryToGetOriginalCheckedException((Exception) cause, --loopCount);
        }

        return e;
    }

    /**
     * Checks if the exception or any of its causes is of the specified type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable failure = new RuntimeException(new SQLException("query failed"));
     * boolean containsSqlException = ExceptionUtil.hasCause(failure, SQLException.class);   // returns true
     * }</pre>
     *
     * @param e the exception to check, which may be {@code null}
     * @param targetExceptionType the exception type to look for
     * @return {@code true} if the exception or any cause is assignable to the specified type; {@code false} if {@code e} is {@code null}
     * @throws IllegalArgumentException if {@code targetExceptionType} is {@code null}.
     * @see #findCause(Throwable, Class)
     */
    public static boolean hasCause(final Throwable e, final Class<? extends Throwable> targetExceptionType) throws IllegalArgumentException {
        N.checkArgNotNull(targetExceptionType, cs.targetExceptionType);

        if (e == null) {
            return false;
        }

        if (targetExceptionType.isAssignableFrom(e.getClass())) {
            return true;
        }

        Throwable cause = e.getCause();

        if (cause == null || cause == e) {
            return false;
        }

        if (targetExceptionType.isAssignableFrom(cause.getClass())) {
            return true;
        }

        final Throwable next = cause.getCause();

        if (next == null || next == e || next == cause) {
            return false;
        }

        // Use identity-based cycle detection (not a fixed depth cap) so arbitrarily deep but acyclic
        // cause chains are fully traversed while cyclic chains still terminate.
        final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(e);
        seen.add(cause);
        cause = next;

        while (cause != null && seen.add(cause)) {
            if (targetExceptionType.isAssignableFrom(cause.getClass())) {
                return true;
            }

            cause = cause.getCause();
        }

        return false;
    }

    /**
     * Checks if the exception or any of its causes matches the specified predicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable failure = new RuntimeException(new IOException("read timeout"));
     * boolean timedOut = ExceptionUtil.hasCause(failure,
     *     ex -> ex.getMessage() != null && ex.getMessage().contains("timeout"));   // returns true
     * }</pre>
     *
     * @param e the exception to check, which may be {@code null}
     * @param targetExceptionTester the predicate to test each exception in the cause chain
     * @return {@code true} if any exception in the cause chain matches the predicate; {@code false} if {@code e} is {@code null}
     * @throws IllegalArgumentException if {@code targetExceptionTester} is {@code null}.
     * @see #findCause(Throwable, Predicate)
     */
    public static boolean hasCause(final Throwable e, final Predicate<? super Throwable> targetExceptionTester) throws IllegalArgumentException {
        N.checkArgNotNull(targetExceptionTester, cs.targetExceptionTester);

        if (e == null) {
            return false;
        }

        if (targetExceptionTester.test(e)) {
            return true;
        }

        Throwable cause = e.getCause();

        if (cause == null || cause == e) {
            return false;
        }

        if (targetExceptionTester.test(cause)) {
            return true;
        }

        final Throwable next = cause.getCause();

        if (next == null || next == e || next == cause) {
            return false;
        }

        // Use identity-based cycle detection (not a fixed depth cap) so arbitrarily deep but acyclic
        // cause chains are fully traversed while cyclic chains still terminate.
        final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(e);
        seen.add(cause);
        cause = next;

        while (cause != null && seen.add(cause)) {
            if (targetExceptionTester.test(cause)) {
                return true;
            }

            cause = cause.getCause();
        }

        return false;
    }

    /**
     * Checks if the exception or any of its causes is a SQLException or UncheckedSQLException.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable failure = new RuntimeException(new SQLException("query failed"));
     * boolean sqlRelated = ExceptionUtil.hasSQLCause(failure);   // returns true
     * }</pre>
     *
     * @param e the exception to check, which may be {@code null}
     * @return {@code true} if the exception chain contains a SQL-related exception; {@code false} if {@code e} is {@code null}
     */
    public static boolean hasSQLCause(final Throwable e) {
        if (e == null) {
            return false;
        }

        if (isSQLRelated(e)) {
            return true;
        }

        Throwable cause = e.getCause();

        if (cause == null || cause == e) {
            return false;
        }

        if (isSQLRelated(cause)) {
            return true;
        }

        final Throwable next = cause.getCause();

        if (next == null || next == e || next == cause) {
            return false;
        }

        // Use identity-based cycle detection (not a fixed depth cap) so arbitrarily deep but acyclic
        // cause chains are fully traversed while cyclic chains still terminate.
        final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(e);
        seen.add(cause);
        cause = next;

        while (cause != null && seen.add(cause)) {
            if (isSQLRelated(cause)) {
                return true;
            }

            cause = cause.getCause();
        }

        return false;
    }

    private static boolean isSQLRelated(final Throwable cause) {
        // The instanceof check on UncheckedSQLException is needed next to the simple-name comparison: the name test
        // alone (the previous shape) only matches a class literally named "UncheckedSQLException", so a subclass with
        // another name was missed whenever its getCause() does not expose the wrapped SQLException (overridden
        // getCause(), or a cause cycle). The name test stays for same-named wrappers of other libraries.
        return cause instanceof SQLException || cause instanceof UncheckedSQLException
                || UncheckedSQLExceptionClassName.equals(cause.getClass().getSimpleName());
    }

    /**
     * Checks if the exception or any of its causes is an IOException or UncheckedIOException.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable failure = new RuntimeException(new IOException("file missing"));
     * boolean ioRelated = ExceptionUtil.hasIOCause(failure);   // returns true
     * }</pre>
     *
     * @param e the exception to check, which may be {@code null}
     * @return {@code true} if the exception chain contains an IO-related exception; {@code false} if {@code e} is {@code null}
     */
    public static boolean hasIOCause(final Throwable e) {
        if (e == null) {
            return false;
        }

        if (isIORelated(e)) {
            return true;
        }

        Throwable cause = e.getCause();

        if (cause == null || cause == e) {
            return false;
        }

        if (isIORelated(cause)) {
            return true;
        }

        final Throwable next = cause.getCause();

        if (next == null || next == e || next == cause) {
            return false;
        }

        // Use identity-based cycle detection (not a fixed depth cap) so arbitrarily deep but acyclic
        // cause chains are fully traversed while cyclic chains still terminate.
        final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(e);
        seen.add(cause);
        cause = next;

        while (cause != null && seen.add(cause)) {
            if (isIORelated(cause)) {
                return true;
            }

            cause = cause.getCause();
        }

        return false;
    }

    private static boolean isIORelated(final Throwable cause) {
        // The instanceof checks on both UncheckedIOException types are needed next to the simple-name comparison: the
        // name test alone (the previous shape) only matches a class literally named "UncheckedIOException", so a
        // subclass with another name was missed whenever its getCause() does not expose the wrapped IOException
        // (overridden getCause(), or a cause cycle). The name test stays for same-named wrappers of other libraries.
        return cause instanceof IOException || cause instanceof UncheckedIOException || cause instanceof java.io.UncheckedIOException
                || UncheckedIOExceptionClassName.equals(cause.getClass().getSimpleName());
    }

    /**
     * Checks if the throwable is either NullPointerException or IllegalArgumentException.
     * Useful for identifying common programming errors.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try {
     *     validateInput(input);
     * } catch (Exception e) {
     *     if (ExceptionUtil.isNullPointerOrIllegalArgumentException(e)) {
     *         return BAD_REQUEST;
     *     }
     * }
     * }</pre>
     *
     * @param e the throwable to check; {@code null} will return {@code false}
     * @return {@code true} if the throwable is NullPointerException or IllegalArgumentException
     */
    @Beta
    public static boolean isNullPointerOrIllegalArgumentException(final Throwable e) {
        return e instanceof NullPointerException || e instanceof IllegalArgumentException;
    }

    /**
     * Returns a list containing all exceptions in the cause chain.
     * The list starts with the given exception and includes all causes.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable failure = new RuntimeException(new IOException("read failed"));
     * List<Throwable> causes = ExceptionUtil.listCauses(failure);
     * for (Throwable cause : causes) {
     *     System.err.println("Cause: " + cause.getClass().getName());
     * }
     * }</pre>
     *
     * @param e the starting exception, which may be {@code null}
     * @return a list of all exceptions in the cause chain; an empty list if {@code e} is {@code null}.
     *         Cycles in the chain are detected via reference identity to prevent infinite loops.
     */
    public static List<Throwable> listCauses(final Throwable e) {
        if (e == null) {
            return new ArrayList<>(0);
        }

        Throwable cause = e.getCause();

        if (cause == null || cause == e) {
            final List<Throwable> list = new ArrayList<>(1);
            list.add(e);
            return list;
        }

        final Throwable next = cause.getCause();

        if (next == null || next == e || next == cause) {
            final List<Throwable> list = new ArrayList<>(2);
            list.add(e);
            list.add(cause);
            return list;
        }

        final List<Throwable> list = new ArrayList<>();
        final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(e);
        seen.add(cause);
        list.add(e);
        list.add(cause);
        cause = next;

        while (cause != null && seen.add(cause)) {
            list.add(cause);
            cause = cause.getCause();
        }

        return list;
    }

    /**
     * Returns the deepest (root) cause in the exception chain.
     * If there is no cause, returns the input throwable itself.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable failure = new RuntimeException(new IOException("read failed"));
     * Throwable root = ExceptionUtil.getRootCause(failure);
     * System.err.println("Root cause: " + root.getMessage());
     * }</pre>
     *
     * @param e the exception to traverse, which may be {@code null}
     * @return the root cause or the input if no cause found; {@code null} if {@code e} is {@code null}
     * @see #findCause(Throwable, Class)
     */
    @MayReturnNull
    public static Throwable getRootCause(final Throwable e) {
        if (e == null) {
            return null;
        }

        Throwable cause = e.getCause();

        if (cause == null || cause == e) {
            return e;
        }

        final Throwable next = cause.getCause();

        if (next == null || next == e || next == cause) {
            return cause;
        }

        final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(e);
        seen.add(cause);
        seen.add(next);
        Throwable result = next;
        cause = next;

        while ((cause = cause.getCause()) != null && seen.add(cause)) {
            result = cause;
        }

        return result;
    }

    /**
     * Finds the first occurrence of the specified exception type in the cause chain.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable failure = new RuntimeException(new IOException("service unavailable"));
     * Optional<IOException> ioError = ExceptionUtil.findCause(failure, IOException.class);
     * ioError.ifPresent(e -> System.err.println(e.getMessage()));
     * }</pre>
     *
     * @param <E> the type of exception to find
     * @param e the exception to search through, which may be {@code null}
     * @param targetExceptionType the class of the exception to find
     * @return an {@code Optional} containing the first exception in the cause chain assignable to the specified type,
     *         or an empty {@code Optional} if none is found or {@code e} is {@code null}
     * @throws IllegalArgumentException if {@code targetExceptionType} is {@code null}.
     * @see #hasCause(Throwable, Class)
     */
    public static <E extends Throwable> Optional<E> findCause(final Throwable e, final Class<? extends E> targetExceptionType) throws IllegalArgumentException {
        N.checkArgNotNull(targetExceptionType, cs.targetExceptionType);

        if (e == null) {
            return Optional.empty();
        }

        if (targetExceptionType.isAssignableFrom(e.getClass())) {
            return Optional.of((E) e);
        }

        Throwable cause = e.getCause();

        if (cause == null || cause == e) {
            return Optional.empty();
        }

        if (targetExceptionType.isAssignableFrom(cause.getClass())) {
            return Optional.of((E) cause);
        }

        final Throwable next = cause.getCause();

        if (next == null || next == e || next == cause) {
            return Optional.empty();
        }

        // Use identity-based cycle detection (not a fixed depth cap) so arbitrarily deep but acyclic
        // cause chains are fully traversed while cyclic chains still terminate.
        final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(e);
        seen.add(cause);
        cause = next;

        while (cause != null && seen.add(cause)) {
            if (targetExceptionType.isAssignableFrom(cause.getClass())) {
                return Optional.of((E) cause);
            }

            cause = cause.getCause();
        }

        return Optional.empty();
    }

    /**
     * Finds the first exception in the cause chain that matches the specified predicate.
     *
     * <p>A predicate does not determine a static exception subtype, so the result is an
     * {@code Optional<Throwable>}. For a typed result, match the type in the predicate and then
     * use {@code map(IOException.class::cast)}, or use {@link #findCause(Throwable, Class)}
     * when no additional predicate is needed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Throwable failure = new RuntimeException(new IOException("read timeout"));
     * Optional<Throwable> timeoutError = ExceptionUtil.findCause(failure,
     *     ex -> ex.getMessage() != null && ex.getMessage().contains("timeout")
     * );
     * }</pre>
     *
     * @param e the exception to search through, which may be {@code null}
     * @param targetExceptionTester the predicate to match exceptions
     * @return an {@code Optional} containing the first exception in the cause chain that matches the predicate,
     *         or an empty {@code Optional} if none matches or {@code e} is {@code null}
     * @throws IllegalArgumentException if {@code targetExceptionTester} is {@code null}.
     * @see #hasCause(Throwable, Predicate)
     */
    public static Optional<Throwable> findCause(final Throwable e, final Predicate<? super Throwable> targetExceptionTester) throws IllegalArgumentException {
        N.checkArgNotNull(targetExceptionTester, cs.targetExceptionTester);

        if (e == null) {
            return Optional.empty();
        }

        if (targetExceptionTester.test(e)) {
            return Optional.of(e);
        }

        Throwable cause = e.getCause();

        if (cause == null || cause == e) {
            return Optional.empty();
        }

        if (targetExceptionTester.test(cause)) {
            return Optional.of(cause);
        }

        final Throwable next = cause.getCause();

        if (next == null || next == e || next == cause) {
            return Optional.empty();
        }

        // Use identity-based cycle detection (not a fixed depth cap) so arbitrarily deep but acyclic
        // cause chains are fully traversed while cyclic chains still terminate.
        final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(e);
        seen.add(cause);
        cause = next;

        while (cause != null && seen.add(cause)) {
            if (targetExceptionTester.test(cause)) {
                return Optional.of(cause);
            }

            cause = cause.getCause();
        }

        return Optional.empty();
    }

    //-----------------------------------------------------------------------

    /**
     * Gets the stack trace from a Throwable as a String.
     *
     * <p>This method uses {@link Throwable#printStackTrace(java.io.PrintWriter)}
     * to generate the stack trace output, including the full cause chain.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Exception failure = new IllegalStateException("processing failed");
     * String stackTrace = ExceptionUtil.getStackTrace(failure);
     * System.err.println("Full stack trace:\n" + stackTrace);
     * }</pre>
     *
     * @param throwable the {@link Throwable} to be examined, which may be null
     * @return the stack trace as generated by the exception's
     *         {@code printStackTrace(PrintWriter)} method, or an empty String if {@code null} input
     */
    public static String getStackTrace(final Throwable throwable) {
        if (throwable == null) {
            return Strings.EMPTY;
        }
        final StringWriter sw = new StringWriter(256);
        final PrintWriter pw = new PrintWriter(sw);
        throwable.printStackTrace(pw);
        pw.flush();
        return sw.toString();
    }

    /**
     * Gets the error message from an exception.
     * If the exception has no message, attempts to get the message from its cause.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Exception failure = new IllegalArgumentException("invalid user name");
     * String msg = ExceptionUtil.getErrorMessage(failure);   // returns "invalid user name"
     * }</pre>
     *
     * @param e the exception, which may be {@code null}
     * @return the error message; if no message is available anywhere in the cause chain, the canonical class name of {@code e}
     *         (or its binary name if anonymous or local); an empty string if {@code e} is {@code null}.
     *         For a {@code SQLException}, the SQL error code is prefixed (e.g. {@code "1054|message"})
     * @see #getErrorMessage(Throwable, boolean)
     */
    public static String getErrorMessage(final Throwable e) {
        return getErrorMessage(e, false);
    }

    /**
     * Gets the error message from an exception with optional exception class name prefix.
     * For SQLException, includes the error code.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SQLException failure = new SQLException("Unknown column 'xyz'", "42S22", 1054);
     * String msg = ExceptionUtil.getErrorMessage(failure, true);
     * // returns "SQLException|1054|Unknown column 'xyz'"
     * }</pre>
     *
     * @param e the exception, which may be {@code null}
     * @param withExceptionClassName if {@code true}, prefixes the message with the exception's simple class name
     * @return the formatted error message (falling back to the canonical or binary class name of {@code e} if no message
     *         is available in the cause chain, and including the SQL error code for a {@code SQLException});
     *         an empty string if {@code e} is {@code null}
     * @see #getErrorMessage(Throwable)
     */
    public static String getErrorMessage(final Throwable e, final boolean withExceptionClassName) {
        if (e == null) {
            return Strings.EMPTY;
        }

        String msg = e.getMessage();

        if (Strings.isEmpty(msg)) {
            Throwable cause = e.getCause();

            if (cause != null && cause != e) {
                msg = cause.getMessage();

                if (Strings.isEmpty(msg)) {
                    final Throwable next = cause.getCause();

                    if (next != null && next != e && next != cause) {
                        // Use identity-based cycle detection (not a fixed depth cap) so arbitrarily deep but acyclic
                        // cause chains are fully traversed while cyclic chains still terminate.
                        final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
                        seen.add(e);
                        seen.add(cause);
                        cause = next;

                        while (cause != null && seen.add(cause)) {
                            msg = cause.getMessage();

                            if (Strings.isNotEmpty(msg)) {
                                break;
                            }

                            cause = cause.getCause();
                        }
                    }
                }
            }
        }

        if (Strings.isEmpty(msg)) {
            // Not e.getClass().getCanonicalName(): an anonymous or local exception class has no canonical
            // name and would hand back null, which then flows out of this non-@MayReturnNull method (and
            // renders as the literal "null" in the withExceptionClassName form). ClassUtil falls back to
            // getName() for exactly those classes - the same resolution this file already uses at line 209.
            msg = ClassUtil.getCanonicalClassName(e.getClass());
        }

        if (withExceptionClassName) {
            if (e instanceof SQLException) {
                return e.getClass().getSimpleName() + "|" + ((SQLException) e).getErrorCode() + "|" + msg;
            } else {
                return e.getClass().getSimpleName() + "|" + msg;
            }
        } else {
            if (e instanceof SQLException) {
                return ((SQLException) e).getErrorCode() + "|" + msg;
            } else {
                return msg;
            }
        }
    }

    // --------------------------------------------------------------------------------------------->
}
