/*
 * Copyright (c) 2019, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.landawn.abacus.util;

import java.util.function.Function;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.u.Optional;

/**
 * A structurally immutable container for an operation value and an optional failure. A result is a
 * success exactly when its exception is {@code null}; consequently {@code null} is a valid success
 * value. Callback and unwrapping methods can still throw, as documented by those methods.
 *
 * <p>Use {@link #success(Object)} for a completed operation and {@link #failure(Throwable)} to
 * retain an exception for the caller. {@link #of(Object, Throwable)} also accepts a partial value
 * alongside an exception. In that case {@link #isFailure()} returns {@code true}, and
 * {@link #toPair()} and {@link #toTuple()} preserve both references.</p>
 *
 * <pre>{@code
 * static Result<String, IOException> read(Path path) {
 *     try {
 *         return Result.success(Files.readString(path));
 *     } catch (IOException e) {
 *         return Result.failure(e);
 *     }
 * }
 *
 * static String readOrDefault(Path path) {
 *     Result<String, IOException> result = read(path);
 *     result.ifFailure(e -> System.err.println(e.getMessage()));
 *     return result.orElseIfFailure("unavailable");
 * }
 * }</pre>
 *
 * <p>{@link #orElseThrow()} rethrows the stored exception. The overloads taking a function
 * or supplier allow callers to choose another exception. Use {@link RR#of(Object, RuntimeException)}
 * when the result type must be {@link RR}.</p>
 *
 * <p>The result stores both references in final fields. Callers sharing mutable values or
 * exceptions between threads must arrange any synchronization those objects need.</p>
 *
 * @param <T> the type of the successful result value
 * @param <E> the type of the exception, must extend {@code Throwable}
 * @see Immutable
 * @see Optional
 * @see Pair
 * @see Tuple
 * @see Throwables
 * @see RuntimeException
 * @see Throwable
 * @see Function
 * @see Supplier
 */
@com.landawn.abacus.annotation.Immutable
public class Result<T, E extends Throwable> implements Immutable {

    private final T value;

    private final E exception;

    /**
     * Constructs a new Result instance with the specified value and exception.
     * This constructor is package-private and should be accessed via the {@link #of(Object, Throwable)} factory method.
     * Either value or exception can be present, but typically only one should be {@code non-null}.
     * If both are {@code null}, it represents a successful operation with a {@code null} result.
     * If both are {@code non-null}, the Result is considered to be in failure state (exception takes precedence).
     *
     * @param value the successful result value, may be {@code null}.
     * @param exception the exception that occurred during the operation, may be {@code null} if operation was successful.
     */
    Result(final T value, final E exception) {
        this.value = value;
        this.exception = exception;
    }

    /**
     * Returns a successful result, equivalent to {@code of(value, null)}.
     * A successful {@code null} value is returned unchanged by {@link #orElseIfFailure(Object)}.
     *
     * <pre>{@code
     * Result<String, IOException> result = Result.success(null);
     * assert result.isSuccess();
     * assert result.orElseIfFailure("fallback") == null;
     * }</pre>
     *
     * @param <T> the value type
     * @param <E> the failure type inferred from the calling context
     * @param value the result value, possibly {@code null}
     * @return a new successful result
     * @see #failure(Throwable)
     * @see #of(Object, Throwable)
     * @see #isSuccess()
     * @see #orElseThrow()
     */
    public static <T, E extends Throwable> Result<T, E> success(final T value) {
        return of(value, null);
    }

    /**
     * Returns a failed result holding the original exception and a {@code null} value.
     * {@link #orElseThrow()} throws the same exception instance, preserving its cause and stack trace.
     *
     * <pre>{@code
     * IOException error = new IOException("File unavailable");
     * Result<String, IOException> result = Result.failure(error);
     * assert result.getException() == error;
     * assert result.orElseIfFailure("fallback").equals("fallback");
     * }</pre>
     *
     * @param <T> the value type inferred from the calling context
     * @param <E> the failure type
     * @param exception the exception that caused the failure
     * @return a new failed result
     * @throws IllegalArgumentException if {@code exception} is {@code null}.
     * @see #success(Object)
     * @see #of(Object, Throwable)
     * @see #isFailure()
     * @see #getException()
     * @see #orElseThrow()
     * @see #orElseIfFailure(Object)
     * @see #orElseGetIfFailure(Supplier)
     */
    public static <T, E extends Throwable> Result<T, E> failure(final E exception) throws IllegalArgumentException {
        N.checkArgNotNull(exception, cs.exception);

        return of(null, exception);
    }

    /**
     * Creates a new Result instance with the specified value and exception.
     * A {@code null} exception signals success, even if the value is also {@code null}.
     * A non-null exception signals failure. In that case {@link #toPair()} and {@link #toTuple()}
     * retain any partial value, while {@link #orElseIfFailure(Object)} returns its fallback.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.of("success", null);
     * Result<String, IOException> failure = Result.of(null, new IOException("error"));
     * }</pre>
     *
     * @param <T> the type of the result value.
     * @param <E> the type of the exception; must extend {@code Throwable}.
     * @param value the result or partial value, possibly {@code null}.
     * @param exception the exception that occurred during the operation, may be {@code null} if the operation was successful.
     * @return a new result containing both supplied references.
     */
    public static <T, E extends Throwable> Result<T, E> of(final T value, final E exception) {
        return new Result<>(value, exception);
    }

    /**
     * Checks if this Result represents a failed operation.
     * A Result is considered a failure if it contains a {@code non-null} exception.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.of("partial", new IOException("Read failed"));
     * assert result.isFailure();
     * assert result.orElseIfFailure("unavailable").equals("unavailable");
     * }</pre>
     *
     * @return {@code true} if the Result contains an exception (operation failed), {@code false} otherwise.
     */
    public boolean isFailure() {
        return exception != null;
    }

    /**
     * Returns whether the operation completed without an exception.
     * A successful result may have a {@code null} value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.success(null);
     * assert result.isSuccess();
     * assert result.orElseIfFailure("unavailable") == null;
     * }</pre>
     *
     * @return {@code true} if the Result does not contain an exception (operation succeeded), {@code false} otherwise.
     */
    public boolean isSuccess() {
        return exception == null;
    }

    /**
     * Executes the provided action if this Result represents a failure.
     * The action receives the exception contained in this Result as its parameter.
     * If this Result is successful (no exception), the action is not executed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.failure(new IOException("File unavailable"));
     * result.ifFailure(ex -> System.err.println(ex.getMessage()));
     * }</pre>
     *
     * @param <E2> the type of exception that the action might throw.
     * @param actionOnFailure the action to execute if this Result contains an exception, must not be {@code null}.
     * @throws IllegalArgumentException if {@code actionOnFailure} is {@code null}.
     * @throws E2 if {@code actionOnFailure} is executed and throws an exception of type {@code E2}.
     */
    public <E2 extends Throwable> void ifFailure(final Throwables.Consumer<? super E, E2> actionOnFailure) throws IllegalArgumentException, E2 {
        N.checkArgNotNull(actionOnFailure, cs.actionOnFailure);

        if (exception != null) {
            actionOnFailure.accept(exception);
        }
    }

    /**
     * Executes one of two actions based on whether this Result represents a failure or success.
     * If the Result contains an exception, actionOnFailure is executed with the exception.
     * If the Result is successful, actionOnSuccess is executed with the value.
     * Exactly one action will be executed.
     *
     * <p>The failure handler comes first. A swapped pair of lambdas may still compile if both accept
     * either argument. Prefer {@link #ifSuccessOrElse(Throwables.Consumer, Throwables.Consumer)}
     * for a consistent argument order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.failure(new IOException("File unavailable"));
     * result.ifFailureOrElse(ex -> System.err.println(ex.getMessage()), System.out::println);
     * }</pre>
     *
     * @param <E2> the type of exception that {@code actionOnFailure} might throw.
     * @param <E3> the type of exception that {@code actionOnSuccess} might throw.
     * @param actionOnFailure the action to execute if this Result contains an exception, must not be {@code null}.
     * @param actionOnSuccess the action to execute if this Result is successful, must not be {@code null}.
     * @throws IllegalArgumentException if any of {@code actionOnFailure}, {@code actionOnSuccess} is {@code null}.
     * @throws E2 if {@code actionOnFailure} is executed and throws an exception of type {@code E2}.
     * @throws E3 if {@code actionOnSuccess} is executed and throws an exception of type {@code E3}.
     * @deprecated Use {@link #ifSuccessOrElse(Throwables.Consumer, Throwables.Consumer)} and swap the arguments.
     *             Replace {@code r.ifFailureOrElse(f, s)} with {@code r.ifSuccessOrElse(s, f)}.
     */
    @Deprecated
    public <E2 extends Throwable, E3 extends Throwable> void ifFailureOrElse(final Throwables.Consumer<? super E, E2> actionOnFailure,
            final Throwables.Consumer<? super T, E3> actionOnSuccess) throws IllegalArgumentException, E2, E3 {
        N.checkArgNotNull(actionOnFailure, cs.actionOnFailure);
        N.checkArgNotNull(actionOnSuccess, cs.actionOnSuccess);

        if (exception != null) {
            actionOnFailure.accept(exception);
        } else {
            actionOnSuccess.accept(value);
        }
    }

    /**
     * Executes the provided action if this Result represents a success.
     * The action receives the value contained in this Result as its parameter.
     * If this Result is a failure (contains an exception), the action is not executed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.success("ready");
     * result.ifSuccess(val -> System.out.println("Success: " + val));
     * }</pre>
     *
     * @param <E2> the type of exception that the action might throw.
     * @param actionOnSuccess the action to execute if this Result is successful, must not be {@code null}.
     * @throws IllegalArgumentException if {@code actionOnSuccess} is {@code null}.
     * @throws E2 if {@code actionOnSuccess} is executed and throws an exception of type {@code E2}.
     */
    public <E2 extends Throwable> void ifSuccess(final Throwables.Consumer<? super T, E2> actionOnSuccess) throws IllegalArgumentException, E2 {
        N.checkArgNotNull(actionOnSuccess, cs.actionOnSuccess);

        if (exception == null) {
            actionOnSuccess.accept(value);
        }
    }

    /**
     * Executes one of two actions based on whether this Result represents a success or failure.
     * If the Result is successful, actionOnSuccess is executed with the value.
     * If the Result contains an exception, actionOnFailure is executed with the exception.
     * Exactly one action will be executed.
     *
     * <p>The success handler comes first. When migrating from
     * {@link #ifFailureOrElse(Throwables.Consumer, Throwables.Consumer)}, reverse the arguments.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.success("ready");
     * result.ifSuccessOrElse(System.out::println, ex -> System.err.println(ex.getMessage()));
     * }</pre>
     *
     * @param <E2> the type of exception that {@code actionOnSuccess} might throw.
     * @param <E3> the type of exception that {@code actionOnFailure} might throw.
     * @param actionOnSuccess the action to execute if this Result is successful, must not be {@code null}.
     * @param actionOnFailure the action to execute if this Result contains an exception, must not be {@code null}.
     * @throws IllegalArgumentException if any of {@code actionOnSuccess}, {@code actionOnFailure} is {@code null}.
     * @throws E2 if {@code actionOnSuccess} is executed and throws an exception of type {@code E2}.
     * @throws E3 if {@code actionOnFailure} is executed and throws an exception of type {@code E3}.
     */
    public <E2 extends Throwable, E3 extends Throwable> void ifSuccessOrElse(final Throwables.Consumer<? super T, E2> actionOnSuccess,
            final Throwables.Consumer<? super E, E3> actionOnFailure) throws IllegalArgumentException, E2, E3 {
        N.checkArgNotNull(actionOnSuccess, cs.actionOnSuccess);
        N.checkArgNotNull(actionOnFailure, cs.actionOnFailure);

        if (exception == null) {
            actionOnSuccess.accept(value);
        } else {
            actionOnFailure.accept(exception);
        }
    }

    /**
     * Returns the value if this Result is successful, otherwise returns the specified default value.
     * This method provides a way to handle failure cases with a fallback value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.of("partial", new IOException("Read failed"));
     * assert result.orElseIfFailure("default").equals("default");
     * }</pre>
     *
     * @param defaultValueIfErrorOccurred the value to return if this Result contains an exception.
     * @return the value contained in this Result if successful, otherwise the defaultValueIfErrorOccurred.
     */
    public T orElseIfFailure(final T defaultValueIfErrorOccurred) {
        return exception == null ? value : defaultValueIfErrorOccurred;
    }

    /**
     * Returns the value if this Result is successful, otherwise returns a value supplied by the given supplier.
     * This method provides a way to handle failure cases with a lazily computed fallback value.
     * The supplier is only invoked if this Result contains an exception.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.success("ready");
     * String value = result.orElseGetIfFailure(() -> { throw new AssertionError("Unexpected fallback"); });
     * assert value.equals("ready");
     * }</pre>
     *
     * @param otherIfErrorOccurred the supplier that provides the value to return if this Result contains an exception, must not be {@code null}.
     * @return the value contained in this Result if successful, otherwise the value provided by the supplier.
     * @throws IllegalArgumentException if {@code otherIfErrorOccurred} is {@code null}.
     */
    public T orElseGetIfFailure(final Supplier<? extends T> otherIfErrorOccurred) throws IllegalArgumentException {
        N.checkArgNotNull(otherIfErrorOccurred, cs.otherIfErrorOccurred);

        return exception == null ? value : otherIfErrorOccurred.get();
    }

    /**
     * Returns the value if this Result is successful, otherwise throws the contained exception.
     * This method provides a way to unwrap the Result, propagating any exception that occurred.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.success("ready");
     * String value = result.orElseThrow();
     * assert value.equals("ready");
     * }</pre>
     *
     * @return the value contained in this Result if successful.
     * @throws E the exception contained in this Result if it represents a failure.
     */
    public T orElseThrow() throws E {
        if (exception != null) {
            throw exception;
        }

        return value;
    }

    /**
     * Returns the value if this Result is successful, otherwise throws an exception created by applying
     * the contained exception to the provided exception mapper function.
     * This method allows transforming the original exception into a different exception type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.failure(new IOException("File unavailable"));
     * try {
     *     result.orElseThrow(ex -> new IllegalStateException("Read failed", ex));
     * } catch (IllegalStateException e) {
     *     assert e.getCause() == result.getException();
     * }
     * }</pre>
     *
     * <p>Use a one-argument lambda to select this overload. A constructor reference such as
     * {@code RuntimeException::new} can also match {@link #orElseThrow(Supplier)} because
     * {@code RuntimeException} has constructors with and without a cause.</p>
     *
     * @param <E2> the type of exception to be thrown.
     * @param exceptionMapper the function that maps the contained exception to a new exception to be thrown, must not be {@code null}.
     * @return the value contained in this Result if successful.
     * @throws IllegalArgumentException if {@code exceptionMapper} is {@code null}.
     * @throws NullPointerException if this Result is a failure and {@code exceptionMapper} returns
     *         {@code null}; the {@code null} is thrown, which the JVM turns into a
     *         {@code NullPointerException} at the {@code throw} site.
     * @throws E2 if this Result is a failure; the exception is produced by applying {@code exceptionMapper} to the contained exception.
     * @see #orElseThrow(Supplier)
     * @see #orElseThrow()
     */
    public <E2 extends Throwable> T orElseThrow(final Function<? super E, ? extends E2> exceptionMapper)
            throws IllegalArgumentException, NullPointerException, E2 {
        N.checkArgNotNull(exceptionMapper, cs.exceptionMapper);

        if (exception != null) {
            throw exceptionMapper.apply(exception);
        }

        return value;
    }

    /**
     * Returns the value if this Result is successful, otherwise throws an exception supplied by the given supplier.
     * This method provides a way to throw a custom exception when the Result represents a failure.
     * The supplier is only invoked if this Result contains an exception.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.success("ready");
     * String value = result.orElseThrow(() -> new IllegalStateException("Failed"));
     * }</pre>
     *
     * <p>Use a zero-argument lambda to select this overload. A constructor reference such as
     * {@code RuntimeException::new} can also match {@link #orElseThrow(Function)}.
     * Use that overload to retain the original exception as the cause.</p>
     *
     * @param <E2> the type of exception to be thrown.
     * @param exceptionSupplier the supplier that provides the exception to throw if this Result contains an exception, must not be {@code null}.
     * @return the value contained in this Result if successful.
     * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
     * @throws NullPointerException if this Result is a failure and {@code exceptionSupplier} returns
     *         {@code null}; the {@code null} is thrown, which the JVM turns into a
     *         {@code NullPointerException} at the {@code throw} site.
     * @throws E2 if this Result is a failure; the exception is obtained from {@code exceptionSupplier}.
     * @see #orElseThrow(Function)
     * @see #orElseThrow()
     */
    public <E2 extends Throwable> T orElseThrow(final Supplier<? extends E2> exceptionSupplier) throws IllegalArgumentException, NullPointerException, E2 {
        N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        if (exception != null) {
            throw exceptionSupplier.get();
        }

        return value;
    }

    /**
     * Returns the exception contained in this Result, or {@code null} if the Result is successful.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IOException cause = new IOException("Read failed");
     * Result<String, IOException> result = Result.failure(cause);
     * assert result.getException() == cause;
     * }</pre>
     *
     * @return the exception if this Result represents a failure, {@code null} if the Result is successful.
     */
    @Beta
    @MayReturnNull
    public E getException() {
        return exception;
    }

    /**
     * Converts this Result to a Pair containing both the value and the exception.
     * The first element of the Pair is the value (which may be null), and the second element is the exception (which may be null).
     * Typically, only one of these will be {@code non-null}, but both could be {@code null} or {@code non-null} depending on how the Result was created.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.of("partial", new IOException("Read failed"));
     * Pair<String, IOException> pair = result.toPair();
     * String value = pair.left();
     * IOException ex = pair.right();
     * }</pre>
     *
     * @return a {@link Pair} where the first element is the value and the second element is the exception.
     */
    public Pair<T, E> toPair() {
        return Pair.of(value, exception);
    }

    /**
     * Converts this Result to a Tuple2 containing both the value and the exception.
     * The first element of the Tuple2 is the value (which may be null), and the second element is the exception (which may be null).
     * Typically, only one of these will be {@code non-null}, but both could be {@code null} or {@code non-null} depending on how the Result was created.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> result = Result.of("partial", new IOException("Read failed"));
     * Tuple2<String, IOException> tuple = result.toTuple();
     * String value = tuple._1;
     * IOException ex = tuple._2;
     * }</pre>
     *
     * @return a {@link Tuple2} where the first element is the value and the second element is the exception.
     */
    public Tuple2<T, E> toTuple() {
        return Tuple.of(value, exception);
    }

    /**
     * Returns a hash code value for this Result.
     * The hash code is the exception's hash code when an exception is present, and the value's hash code
     * otherwise. It is therefore consistent with {@link #equals(Object)}: equal Results always hash equally.
     *
     * <p>Failures that share an exception can have identical hash codes even when their partial
     * values differ. Exceptions that inherit {@link Object#hashCode()} use identity hashing.</p>
     *
     * @return the hash code of the exception if present, otherwise the hash code of the value.
     */
    @Override
    public int hashCode() {
        return (exception == null) ? N.hashCode(value) : exception.hashCode();
    }

    /**
     * Compares this Result with another object for equality.
     * Two Results are considered equal when both their stored values and their stored exceptions
     * are equal. This applies equally to success, failure, and the permitted both-present state.
     *
     * <p><b>Equality Contract:</b></p>
     * <ul>
     *   <li>Returns {@code true} if and only if both Results have equal values AND equal exceptions</li>
     *   <li>Null values are compared using null-safe equality (two nulls are considered equal)</li>
     *   <li>Exception equality is based on the exception's own equals implementation</li>
     *   <li>Type parameters T and E do not need to match exactly, only the actual instances</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, Exception> r1 = Result.of("value", null);
     * Result<String, Exception> r2 = Result.of("value", null);
     * boolean isEqual = r1.equals(r2);   // returns true
     *
     * Result<String, IOException> r3 = Result.of(null, new IOException("error"));
     * Result<String, IOException> r4 = Result.of(null, new IOException("error"));
     * boolean isEqual2 = r3.equals(r4);  // false because IOException inherits identity equality
     * }</pre>
     *
     * @param obj the object to compare with this Result.
     * @return {@code true} if the specified object is a Result with equal value and exception, {@code false} otherwise.
     */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof Result<?, ?> other) {
            return N.equals(value, other.value) && N.equals(exception, other.exception);
        }

        return false;
    }

    /**
     * Returns a string representation of this Result.
     * The string representation includes both the value and the exception in the format:
     * {@code {value=<value>, exception=<exception>}}.
     * This is useful for debugging and logging purposes.
     *
     * <p><b>Format:</b> The returned string always shows both fields regardless of whether
     * the Result represents success or failure, providing complete visibility into the
     * Result's internal state for troubleshooting.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Result<String, IOException> success = Result.success("success");
     * success.toString();   // returns "{value=success, exception=null}"
     *
     * Result<String, IOException> failure = Result.failure(new IOException("Error"));
     * failure.toString();   // returns "{value=null, exception=java.io.IOException: Error}"
     * }</pre>
     *
     * @return a string representation of this Result showing both value and exception.
     */
    @Override
    public String toString() {
        return "{value=" + N.toString(value) + ", exception=" + N.toString(exception) + "}";
    }

    /**
     * A specialized Result class that specifically handles RuntimeException as the exception type.
     * This class provides a more convenient way to work with Results that may contain RuntimeExceptions,
     * which don't need to be declared in method signatures.
     *
     * <p>Use {@link #of(Object, RuntimeException)} to create an {@code RR}. The inherited static
     * factories {@link Result#success(Object)} and {@link Result#failure(Throwable)} return a plain
     * {@code Result}. Assigning {@code Result.RR.success("value")} to an {@code RR<String>} is a
     * compile-time error.</p>
     *
     * <pre>{@code
     * Result.RR<String> ok = Result.RR.of("value", null);
     * Result<String, RuntimeException> plain = Result.RR.success("value");
     * }</pre>
     *
     * @param <T> the type of the result value
     * @see #of(Object, RuntimeException)
     */
    @Beta
    public static class RR<T> extends Result<T, RuntimeException> {
        /**
         * Constructs a new RR instance with the specified value and RuntimeException.
         * This constructor is package-private and should be accessed via the {@link #of(Object, RuntimeException)} factory method.
         *
         * @param value the successful result value, may be {@code null}.
         * @param exception the RuntimeException that occurred during the operation, may be {@code null} if operation was successful.
         */
        RR(final T value, final RuntimeException exception) {
            super(value, exception);
        }

        /**
         * Creates a new RR (Result with RuntimeException) instance with the specified value and exception.
         * Either value or exception can be present, but typically only one should be {@code non-null}.
         * This factory method provides a convenient way to create Results for operations that may throw RuntimeExceptions,
         * which don't need to be declared in method signatures.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Result.RR<String> result = Result.RR.of("success", null);
         * Result.RR<String> failure = Result.RR.of(null, new RuntimeException("error"));
         * }</pre>
         *
         * @param <T> the type of the result value.
         * @param value the successful result value, may be {@code null}.
         * @param exception the RuntimeException that occurred during the operation, may be {@code null} if operation was successful.
         * @return a new RR instance containing both supplied references.
         */
        public static <T> Result.RR<T> of(final T value, final RuntimeException exception) {
            return new RR<>(value, exception);
        }
    }
}
