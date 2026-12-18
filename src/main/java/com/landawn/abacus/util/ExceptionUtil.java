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
import java.util.concurrent.atomic.AtomicLongArray;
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

    static final int MAX_DEPTH_FOR_LOOP_CAUSE = 100;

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

        // Non-null causes have already been unwrapped before mapper selection.
        toRuntimeExceptionFuncMap.put(ExecutionException.class, UncheckedException::new);
        toRuntimeExceptionFuncMap.put(InvocationTargetException.class, UncheckedException::new);
        toRuntimeExceptionFuncMap.put(UndeclaredThrowableException.class, e -> (UndeclaredThrowableException) e);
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
    public static RuntimeException toRuntimeException(final Throwable e, final boolean callInterrupt, final boolean throwIfItIsError)
            throws IllegalArgumentException, Error {
        return convert(e, callInterrupt, throwIfItIsError, WrapperSuppression.IGNORE);
    }

    // Carry a worker or deferred callback's original failure across an internal API that
    // cannot declare its checked type. Callers must retain their public exception contract.
    @SuppressWarnings("unchecked")
    static <X extends Throwable> RuntimeException sneakyThrow(final Throwable failure) throws X {
        throw (X) failure;
    }

    // Try may receive a shared exception from a Future. Streams preserve cleanup from
    // discarded wrappers. IOUtil also promises later close failures directly on the
    // propagated exception, even when a custom mapper keeps the first failure as a cause.
    enum WrapperSuppression {
        IGNORE, ON_NEW_EXCEPTION, ALWAYS, DIRECT_ON_CLOSE;

        boolean preservesReplacedSource() {
            // ON_NEW_EXCEPTION must also preserve cleanup failures attached to a source exception
            // replaced or discarded by a custom mapper, while still refusing to mutate a shared cause.
            return this != IGNORE;
        }
    }

    static RuntimeException convertCloseFailure(final Throwable failure) {
        return convert(failure, true, true, WrapperSuppression.DIRECT_ON_CLOSE);
    }

    static RuntimeException convert(final Throwable e, final boolean callInterrupt, final boolean throwIfItIsError, final WrapperSuppression policy) {
        return convert(e, callInterrupt, throwIfItIsError, policy, null);
    }

    static RuntimeException convert(final Throwable e, final boolean callInterrupt, final boolean throwIfItIsError, final WrapperSuppression policy,
            final IdentityHashMap<Throwable, Throwable> observedCauses) {
        return convert(e, callInterrupt, throwIfItIsError, policy, observedCauses, null);
    }

    // Try runs its final action after conversion. Remember discarded wrappers only when
    // the returned exception might be shared. Looking them up again could call a user's
    // getCause() twice, potentially selecting a different cause.
    static final class FinalCleanup {
        private RuntimeException shared;
        private List<Throwable> wrappers;

        void suppress(final Throwable primary, final Throwable cleanup) {
            if (primary == cleanup) {
                return;
            }
            if (primary == shared) {
                final UncheckedException local = new UncheckedException(primary);
                transferConversionFailures(local, primary, wrappers, WrapperSuppression.ON_NEW_EXCEPTION, false, null);
                suppressOnce(local, cleanup);
                throw local;
            }
            suppressOnce(primary, cleanup);
        }
    }

    static RuntimeException convert(Throwable e, final boolean callInterrupt, final boolean throwIfItIsError, final WrapperSuppression policy,
            IdentityHashMap<Throwable, Throwable> observedCauses, final FinalCleanup finalCleanup) {
        N.checkArgNotNull(e, cs.e);

        final Throwable original = e;
        int unwrapDepth = 0;
        boolean unwrappedFromAnotherThread = false;
        List<Throwable> wrappers = null;

        while (e instanceof ExecutionException || e instanceof InvocationTargetException || e instanceof UndeclaredThrowableException) {
            // A wrapper can override getCause(). Keep the actual path observed during unwrapping,
            // reusing Try's earlier observation when available. A mapper can retain part of this path.
            final Throwable cause;
            try {
                cause = policy == WrapperSuppression.ON_NEW_EXCEPTION ? diagnosticCause(e, observedCauses) : causeOf(e, observedCauses);
            } catch (final Throwable failure) {
                // A failed cause lookup during close must not discard cleanup failures
                // attached before conversion, including those from the later resources.
                if (policy.preservesReplacedSource()) {
                    transferConversionFailures(failure, e, unwrapDepth == 1 ? List.of(original) : wrappers, policy, true, null);
                }
                throw failure;
            }

            // A nested chain can loop back into the same wrapper. Observe each edge once, even
            // if its accessor changes on a second call. A single ordinary cause needs no map.
            if (observedCauses == null
                    && (cause instanceof ExecutionException || cause instanceof InvocationTargetException || cause instanceof UndeclaredThrowableException)) {
                observedCauses = new IdentityHashMap<>(2);
            }
            if (observedCauses != null) {
                observedCauses.put(e, cause);
            }
            if (cause == null) {
                break;
            }

            if (unwrapDepth++ >= MAX_DEPTH_FOR_LOOP_CAUSE) {
                final RuntimeException converted = new UncheckedException(e);
                transferConversionFailures(converted, e, wrappers, policy, false, null);
                return converted;
            }

            // The usual case is a single wrapper. Allocate a mutable path only on the second step.
            if (unwrapDepth > 1 && policy != WrapperSuppression.IGNORE) {
                if (wrappers == null) {
                    wrappers = new ArrayList<>(2);
                    wrappers.add(original);
                }
                wrappers.add(e);
            }

            // A task's interruption must not interrupt the thread converting its ExecutionException.
            unwrappedFromAnotherThread |= e instanceof ExecutionException;
            e = cause;
        }

        if (callInterrupt && e instanceof InterruptedException && !unwrappedFromAnotherThread) {
            Thread.currentThread().interrupt();
        }

        if (throwIfItIsError && e instanceof Error error) {
            if (policy != WrapperSuppression.IGNORE) {
                transferConversionFailures(error, e, unwrapDepth == 1 ? List.of(original) : wrappers, policy, false, null);
            }
            throw error;
        }

        final Function<Throwable, RuntimeException> mapper = runtimeMapper(e);
        final RuntimeException converted;
        try {
            converted = N.requireNonNull(mapper.apply(e), "runtimeExceptionMapper returned null");
        } catch (final Throwable failure) {
            if (policy.preservesReplacedSource()) {
                final List<Throwable> discardedWrappers = unwrapDepth == 1 ? List.of(original) : wrappers;
                final List<Throwable> deferred = transferConversionFailures(failure, e, discardedWrappers, policy, true, observedCauses);
                // Protect a pre-existing/shared RuntimeException thrown by a custom mapper from being mutated
                // by FinalCleanup even when no resource close failure was attached to the discarded wrappers/source.
                if (finalCleanup != null && failure instanceof RuntimeException runtimeFailure && failure != original
                        && (runtimeFailure == e || deferred != null || containsIdentity(discardedWrappers, runtimeFailure)
                                || diagnosticMatch(e, t -> t == runtimeFailure, observedCauses, runtimeFailure) != null)) {
                    finalCleanup.shared = runtimeFailure;
                    finalCleanup.wrappers = deferred;
                }
            }
            throw failure;
        }

        if (policy == WrapperSuppression.IGNORE) {
            return converted;
        }

        final boolean custom = !BUILTIN_MAPPERS.containsKey(mapper);
        // No transfer or deferred cleanup is needed for Try when the unwrapped cause is returned
        // untouched without a final action, or when a built-in mapper wraps a direct failure.
        // A custom mapper on a direct failure may discard source (and its close failures), so it must not short-circuit.
        if (policy == WrapperSuppression.ON_NEW_EXCEPTION && finalCleanup == null && (converted == e || (unwrapDepth == 0 && !custom))) {
            return converted;
        }

        final List<Throwable> deferred = transferConversionFailures(converted, e, unwrapDepth == 1 ? List.of(original) : wrappers, policy, custom,
                observedCauses);
        if (finalCleanup != null && converted != original && (converted == e || custom)) {
            // A custom mapper can return an existing cause, too.
            finalCleanup.shared = converted;
            finalCleanup.wrappers = deferred;
        }
        return converted;
    }

    private static Function<Throwable, RuntimeException> runtimeMapper(final Throwable failure) {
        final Function<Throwable, RuntimeException> direct = toRuntimeExceptionFuncMap.get(failure.getClass());
        return direct != null ? direct : resolvedToRuntimeExceptionFuncCache.get(failure.getClass());
    }

    // A close batch can reuse its suppression index across a built-in identity conversion. A custom
    // mapper may edit the primary even when it returns that same object. Check the current registration.
    static boolean canPropagateUnchanged(final Throwable failure) {
        return failure instanceof Error || (failure instanceof RuntimeException && !(failure instanceof UndeclaredThrowableException)
                && BUILTIN_MAPPERS.containsKey(runtimeMapper(failure)));
    }

    // Return only discarded wrappers whose failures could not be attached to a
    // shared cause. Try may need them later if its final action also fails.
    @MayReturnNull
    private static List<Throwable> transferConversionFailures(final Throwable target, final Throwable source, final List<Throwable> wrappers,
            final WrapperSuppression policy, final boolean custom, final IdentityHashMap<Throwable, Throwable> observedCauses) {
        if (policy == WrapperSuppression.ON_NEW_EXCEPTION && target == source) {
            return wrappers;
        }

        // Built-in mappers retain the unwrapped source. A custom mapper can replace it
        // entirely, in which case its cleanup failures need to travel with the wrapper failures.
        final int size = wrappers == null ? 0 : wrappers.size();
        final int required = policy == WrapperSuppression.DIRECT_ON_CLOSE ? 1 : 0;
        int limit = custom && policy.preservesReplacedSource() && target != source ? size + 1 : size;
        List<Throwable> pending = null;

        for (int i = 0; i < limit; i++) {
            final Throwable[] failures = (i == size ? source : wrappers.get(i)).getSuppressed();
            if (failures.length == 0) {
                continue;
            }

            if (custom && pending == null && limit > required) {
                // Inspect user-defined causes only when there is something to transfer. Stop at the
                // first retained wrapper so neither it nor any nested wrapper has to be read twice.
                final IdentityHashMap<Throwable, Integer> path = new IdentityHashMap<>(size + 1);
                for (int j = 0; j < size; j++) {
                    path.put(wrappers.get(j), j);
                }
                path.put(source, size);

                if (policy == WrapperSuppression.ON_NEW_EXCEPTION) {
                    final Integer retained = path.get(target);
                    if (retained != null) {
                        return retained == 0 ? null : wrappers.subList(0, retained);
                    }
                    if (diagnosticMatch(source, t -> t == target, observedCauses, target) != null) {
                        // Target is a pre-existing cause of source; defer source alongside any wrappers so
                        // FinalCleanup preserves suppressed close failures attached to source without mutating target.
                        return appendSource(wrappers, source);
                    }
                }

                final Throwable retained = diagnosticMatch(target, path::containsKey, null, null);
                if (retained != null) {
                    limit = Math.max(required, path.get(retained));
                    if (i >= limit) {
                        break;
                    }
                }
            }

            pending = appendSuppressed(pending, failures);
        }

        transferSuppressed(target, pending);
        return null;
    }

    private static List<Throwable> appendSource(final List<Throwable> wrappers, final Throwable source) {
        if (wrappers == null || wrappers.isEmpty()) {
            return List.of(source);
        }
        final List<Throwable> discarded = new ArrayList<>(wrappers.size() + 1);
        discarded.addAll(wrappers);
        discarded.add(source);
        return discarded;
    }

    private static boolean containsIdentity(final List<Throwable> list, final Throwable target) {
        if (list != null) {
            for (int i = 0, size = list.size(); i < size; i++) {
                if (list.get(i) == target) {
                    return true;
                }
            }
        }
        return false;
    }

    // A diagnostic lookup is optional. It must not replace an operation failure or
    // consume an interrupt meant for the user. A broken cause ends only this branch.
    @MayReturnNull
    static Throwable diagnosticCause(final Throwable failure, final IdentityHashMap<Throwable, Throwable> observedCauses) {
        if (observedCauses != null && observedCauses.containsKey(failure)) {
            return observedCauses.get(failure);
        }
        return diagnosticMatch(failure, null, null, null);
    }

    @MayReturnNull
    private static Throwable diagnosticMatch(final Throwable failure, final Predicate<Throwable> test,
            final IdentityHashMap<Throwable, Throwable> observedCauses, final Throwable onFailure) {
        final boolean interrupted = Thread.currentThread().isInterrupted();
        try {
            return test == null ? failure.getCause() : firstMatch(failure, null, test, observedCauses);
        } catch (final Throwable lookupFailure) {
            // Be conservative when testing whether Try's mapped exception is shared.
            // For a retained-wrapper lookup keep all known cleanup failures.
            if (lookupFailure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return onFailure;
        } finally {
            if (interrupted && !Thread.currentThread().isInterrupted()) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static List<Throwable> appendSuppressed(List<Throwable> pending, final Throwable[] failures) {
        // The first array is already a private snapshot. Copy only if another wrapper contributes.
        if (pending == null) {
            return java.util.Arrays.asList(failures);
        }

        if (!(pending instanceof ArrayList<?>)) {
            pending = new ArrayList<>(pending);
        }

        java.util.Collections.addAll(pending, failures);
        return pending;
    }

    // A callback can close another sequence or stream that fails with this same primary,
    // even on another thread. Each batch keeps its snapshot only while it owns the latest
    // stamp. Stamps hold no exceptions. Collisions merely cause another snapshot.
    static final class SuppressionIndex {
        private static final AtomicLongArray STAMPS = new AtomicLongArray(64);

        private final int slot;
        private IdentityHashMap<Throwable, Boolean> seen;
        private long stamp;

        SuppressionIndex(final Throwable primary) {
            // Compute this before locking. Hashing a locked object can inflate its monitor on JDK 21.
            slot = slotOf(primary);
        }

        private static int slotOf(final Throwable primary) {
            return System.identityHashCode(primary) & (STAMPS.length() - 1);
        }

        private static void invalidate(final Throwable primary) {
            STAMPS.incrementAndGet(slotOf(primary));
        }

        void suppress(final Throwable primary, final Throwable failure) {
            synchronized (primary) {
                if (seen == null || stamp != STAMPS.get(slot)) {
                    final Throwable[] prior = primary.getSuppressed();
                    if (seen == null) {
                        seen = new IdentityHashMap<>(prior.length);
                    }
                    for (final Throwable e : prior) {
                        seen.put(e, Boolean.TRUE);
                    }
                    stamp = STAMPS.incrementAndGet(slot);
                }

                if (seen.put(failure, Boolean.TRUE) == null) {
                    primary.addSuppressed(failure);
                }
            }
        }
    }

    // Returns false only when suppression is disabled. A repeated instance can
    // already be found by any later inspection of the primary failure.
    static boolean suppressOnce(final Throwable primary, final Throwable failure) {
        if (primary == failure) {
            return true;
        }

        synchronized (primary) {
            final Throwable[] existing = primary.getSuppressed();
            for (final Throwable previous : existing) {
                if (failure == previous) {
                    return true;
                }
            }
            if (existing.length > 1) {
                SuppressionIndex.invalidate(primary);
            }
            primary.addSuppressed(failure);
            return existing.length != 0 || primary.getSuppressed().length != 0;
        }
    }

    static void transferSuppressed(final Throwable target, final List<Throwable> failures) {
        if (failures == null || failures.isEmpty()) {
            return;
        }

        // getSuppressed() copies the array. Snapshot it once and compare identities so
        // concurrent conversions neither duplicate failures nor call user equals().
        synchronized (target) {
            final Throwable[] existing = target.getSuppressed();
            if (existing.length > 1) {
                SuppressionIndex.invalidate(target);
            }

            if (failures.size() <= 4) {
                for (int i = 0; i < failures.size(); i++) {
                    final Throwable failure = failures.get(i);
                    if (failure != target && !alreadySuppressed(failure, existing, failures, i)) {
                        target.addSuppressed(failure);
                    }
                }
                return;
            }

            final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>(Math.max(existing.length, failures.size())));
            java.util.Collections.addAll(seen, existing);

            for (final Throwable failure : failures) {
                if (failure != target && seen.add(failure)) {
                    target.addSuppressed(failure);
                }
            }
        }
    }

    private static boolean alreadySuppressed(final Throwable failure, final Throwable[] existing, final List<Throwable> incoming, final int index) {
        for (final Throwable previous : existing) {
            if (failure == previous) {
                return true;
            }
        }

        for (int i = 0; i < index; i++) {
            if (failure == incoming.get(i)) {
                return true;
            }
        }

        return false;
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

        return originalCheckedException(e, null, null);
    }

    // The Seq/Stream bridge has to undo its own wrapping even when the source exception was
    // itself a recognized wrapper. A stream stage may wrap the failure or replace it entirely.
    // Remember the first cause observed at each step so neither search re-queries a user override.
    static Exception restoreFromStream(final Exception failure, final Throwable[] origin, final int maxOriginDepth) {
        final List<Throwable> wrappers = new ArrayList<>(2);
        final IdentityHashMap<Throwable, Throwable> observed = origin == null ? null : new IdentityHashMap<>(4);

        if (origin != null) {
            final Exception source = (Exception) origin[0];
            Throwable current = failure;
            for (int depth = 0; current != null && depth < maxOriginDepth && !observed.containsKey(current); depth++) {
                if (current == source || current == origin[1]) {
                    if (current != source) {
                        wrappers.add(current);
                    }
                    transferConversionFailures(source, source, wrappers, WrapperSuppression.ALWAYS, false, null);
                    return source;
                }

                wrappers.add(current);
                final Throwable cause = current.getCause();
                observed.put(current, cause);
                current = cause;
            }
            wrappers.clear();
        }

        final Exception restored = originalCheckedException(failure, observed, wrappers);
        // A terminal step can close the stream and suppress cleanup failures on a wrapper
        // before returning here. Keep those failures when replacing the wrapper by its cause.
        transferConversionFailures(restored, restored, wrappers, WrapperSuppression.ALWAYS, false, null);
        return restored;
    }

    private static Exception originalCheckedException(Exception current, final IdentityHashMap<Throwable, Throwable> observed, final List<Throwable> wrappers) {
        for (int i = 0; i < MAX_DEPTH_FOR_LOOP_CAUSE; i++) {
            final Throwable cause = causeOf(current, observed);
            if (observed != null) {
                observed.put(current, cause);
            }

            if (!(cause instanceof Exception nested)) {
                break;
            }

            if (current instanceof RuntimeException && !(nested instanceof RuntimeException) && wrapsCheckedException(current, nested)) {
                if (wrappers != null) {
                    wrappers.add(current);
                }
                return nested;
            }

            if (!(current instanceof InvocationTargetException || current instanceof ExecutionException)) {
                break;
            }
            if (wrappers != null) {
                wrappers.add(current);
            }
            current = nested;
        }
        return current;
    }

    private static boolean wrapsCheckedException(final Exception wrapper, final Exception cause) {
        if (wrapper instanceof UncheckedException || uncheckedExceptionNameTester.test(ClassUtil.getSimpleClassName(wrapper.getClass()))) {
            return true;
        }

        // Custom mappers can choose different wrappers for each cause and can change their own
        // state. Built-in mappers are already covered above or unwrap their input.
        final Function<Throwable, RuntimeException> mapper = runtimeMapper(cause);
        return !BUILTIN_MAPPERS.containsKey(mapper) && mapper.apply(cause).getClass().equals(wrapper.getClass());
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

        return firstMatch(e, targetExceptionType, null) != null;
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

        return firstMatch(e, null, targetExceptionTester) != null;
    }

    // Both hasCause and findCause use this traversal. Avoid an Optional or capturing lambda for a type
    // check and defer allocation of an identity set until the chain is longer than two exceptions.
    @MayReturnNull
    private static Throwable firstMatch(final Throwable e, final Class<? extends Throwable> type, final Predicate<? super Throwable> test) {
        return firstMatch(e, type, test, null);
    }

    private static Throwable causeOf(final Throwable failure, final IdentityHashMap<Throwable, Throwable> observedCauses) {
        return observedCauses != null && observedCauses.containsKey(failure) ? observedCauses.get(failure) : failure.getCause();
    }

    @MayReturnNull
    private static Throwable firstMatch(final Throwable e, final Class<? extends Throwable> type, final Predicate<? super Throwable> test,
            final IdentityHashMap<Throwable, Throwable> observedCauses) {
        if (e == null || (type != null ? type.isInstance(e) : test.test(e))) {
            return e;
        }

        final Throwable second = causeOf(e, observedCauses);
        if (second == null || second == e) {
            return null;
        }
        if (type != null ? type.isInstance(second) : test.test(second)) {
            return second;
        }

        Throwable cause = causeOf(second, observedCauses);
        if (cause == null || cause == e || cause == second) {
            return null;
        }

        final Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>(4));
        seen.add(e);
        seen.add(second);
        while (cause != null && seen.add(cause)) {
            if (type != null ? type.isInstance(cause) : test.test(cause)) {
                return cause;
            }

            cause = causeOf(cause, observedCauses);
        }

        return null;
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
        return firstMatch(e, null, ExceptionUtil::isSQLRelated) != null;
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
        return firstMatch(e, null, ExceptionUtil::isIORelated) != null;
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

        return Optional.ofNullable(targetExceptionType.cast(firstMatch(e, targetExceptionType, null)));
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

        return Optional.ofNullable(firstMatch(e, null, targetExceptionTester));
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
            // getName() for exactly those classes - the same resolution registerRuntimeExceptionMapper uses.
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
