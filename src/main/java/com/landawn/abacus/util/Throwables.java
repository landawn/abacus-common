/*
 * Copyright (C) 2019 HaiYang Li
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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.ExecutionException;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.util.u.Nullable;

/**
 * Functional interfaces whose methods can throw a declared exception. For example, a
 * {@code Throwables.Function<Path, String, IOException>} can refer directly to
 * {@code Files::readString}. Calling it directly preserves the checked exception type.
 *
 * <p>Use {@link EE} or {@link EEE} to declare two or three exception types, or
 * {@link Iterator} for a source whose traversal can fail. Selected interfaces provide
 * {@code unchecked()} adapters for callers such as Java streams.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Path file = Path.of("config.txt");
 * Throwables.Function<Path, String, IOException> reader = Files::readString;
 *
 * // Direct calls retain the declared IOException.
 * String content = reader.apply(file);
 *
 * // The adapter can be passed to a standard Java stream.
 * List<String> contents = List.of(file).stream()
 *     .map(reader.unchecked())
 *     .toList();
 *
 * // Supply a fallback or defer reading until the first call to get().
 * String fallback = Throwables.call(() -> reader.apply(file), "");
 * Throwables.Supplier<String, IOException> lazy = N.lazyInitChecked(() -> reader.apply(file));
 * }</pre>
 *
 * <p><b>Thread Safety:</b></p>
 * <ul>
 *   <li><b>Functional Interfaces:</b> Instances are only as thread-safe as their implementations and captured state</li>
 *   <li><b>Iterators:</b> Stateful and not generally thread-safe</li>
 *   <li><b>Lazy Initialization:</b> Suppliers returned by {@link N#lazyInitChecked(Throwables.Supplier)} are thread-safe</li>
 *   <li><b>Utility Methods:</b> The static methods keep no per-call state, but do not synchronize caller-provided callbacks</li>
 * </ul>
 *
 * <p><b>Composition and adapters</b></p>
 * <ul>
 *   <li><b>Limited composition:</b> The interfaces here are mostly bare functional contracts. The only composition
 *       helpers are {@link Predicate#negate()} and the {@code andThen} methods of {@link NFunction} and its primitive
 *       {@code *NFunction} variants; there is no {@code Function.andThen/compose}, {@code Predicate.and/or} or
 *       {@code Consumer.andThen}; {@link Fnn} adds only the {@code not(..)} negations for the predicate
 *       interfaces. Compose other operations with an explicit lambda.</li>
 *   <li><b>Interoperability:</b> Most {@code com.landawn.abacus.util.function} interfaces extend their throwable
 *       counterpart (with {@code RuntimeException}) and offer {@code toThrowable()}; in the other direction,
 *       {@code unchecked()} adapters exist only on {@link Runnable}, {@link Callable}, {@link Supplier},
 *       {@link Predicate}, {@link BiPredicate}, {@link Function}, {@link BiFunction}, {@link UnaryOperator},
 *       {@link BinaryOperator}, {@link Consumer} and {@link BiConsumer}.</li>
 * </ul>
 *
 * <p><b>{@code Error} gets no special treatment.</b> All eight static {@code run}/{@code call} helpers here are
 * bounded on {@link Throwable}, so an {@link Error} is caught and handled exactly like a checked exception -
 * the {@code Error} instance itself is never rethrown:</p>
 * <ul>
 *   <li>{@link #run(Throwables.Runnable)} and {@link #call(Throwables.Callable)} convert it to a runtime exception;</li>
 *   <li>the {@code actionOnError}, {@code supplier} and {@code defaultValue} overloads hand it to the handler or
 *       return the fallback, so it never reaches the caller at all - an {@code OutOfMemoryError} or
 *       {@code StackOverflowError} is silently absorbed;</li>
 *   <li>the {@code predicate} overloads absorb it the same way when the predicate accepts it, and convert it to a
 *       runtime exception when the predicate rejects it.</li>
 * </ul>
 * <p>Use {@link Try#run(Throwables.Runnable)} / {@link Try#call(java.util.concurrent.Callable)} instead when an
 * {@code Error} must reach the caller unchanged.</p>
 *
 * <p><b>Unchecked adapter behavior:</b> An {@code unchecked()} adapter catches any {@link Throwable} from
 * its source operation. A {@link RuntimeException} is normally rethrown as the same instance; a checked
 * exception or {@link Error} is converted to a runtime exception. An {@link InterruptedException} also
 * restores the current thread's interrupted status. Registered exception mappings in {@link ExceptionUtil}
 * can customize the concrete runtime exception.</p>
 *
 * <p><b>Wrapper exceptions are unwrapped before conversion.</b> Every conversion described above - the
 * {@code unchecked()} adapters and the static {@code run}/{@code call} helpers alike - first peels an
 * {@link java.util.concurrent.ExecutionException}, {@link java.lang.reflect.InvocationTargetException} or
 * {@link java.lang.reflect.UndeclaredThrowableException} down to its cause and converts <i>that</i>, so the
 * wrapper instance normally does not appear in the thrown exception. Unwrapping stops after
 * {@value ExceptionUtil#MAX_DEPTH_FOR_LOOP_CAUSE} wrappers, with the remaining wrapper handled as described by
 * {@link ExceptionUtil#toRuntimeException(Throwable, boolean, boolean)}. An {@code ExecutionException(IOException)}
 * therefore surfaces as {@code UncheckedIOException(IOException)}, and an
 * {@code ExecutionException(IllegalStateException)} surfaces as that {@code IllegalStateException} itself
 * rather than being wrapped. A wrapper whose cause is {@code null} has nothing to peel and is converted on its
 * own type ({@code ExecutionException} and {@code InvocationTargetException} are wrapped as checked exceptions,
 * while {@code UndeclaredThrowableException} is a {@code RuntimeException} and is rethrown as-is). This applies
 * only to the rethrown exception: an {@code actionOnError} or {@code predicate} argument is always handed the
 * original, un-peeled throwable.</p>
 *
 * <p>{@link N#lazyInitChecked(Throwables.Supplier)} retries failed computations and keeps a
 * strong reference to the first successful result, including a {@code null} result.</p>
 *
 * @see Seq
 * @see Fnn
 * @see java.util.function
 * @see java.util.stream.Stream
 * @see java.util.Optional
 * @see java.util.concurrent.CompletableFuture
 * @see Supplier
 * @see Consumer
 * @see Function
 * @see Predicate
 */
@SuppressWarnings("java:S6539")
public final class Throwables {

    /**
     * Prevents instantiation of this utility class.
     */
    private Throwables() {
        // Singleton for utility class.
    }

    /**
     * Executes the specified runnable command that may throw a checked exception.
     * If the command throws a checked exception, it will be wrapped in a RuntimeException and rethrown;
     * a runtime exception is rethrown as-is.
     *
     * <p>This method is useful for executing exception-throwing code in contexts where
     * checked exceptions are not allowed, such as within lambda expressions passed to
     * standard functional interfaces.</p>
     *
     * <p><b>Interruption:</b> If the command throws an {@link InterruptedException} - bare, or wrapped in an
     * {@code InvocationTargetException}/{@code UndeclaredThrowableException} (not an {@code ExecutionException},
     * which reports another thread) - the current thread's interrupted status is restored before the converted
     * exception is thrown.
     * Only those two wrapper types are looked through: an {@code InterruptedException} that is the cause of any
     * other exception (for example {@code new RuntimeException(ie)}) or is suppressed on one leaves the status
     * unchanged, whereas the {@link Try} {@code run}/{@code call} methods search the whole cause and suppressed chain,
     * except beneath an {@code ExecutionException} or {@code CompletionException} (both report another thread).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Path> paths = List.of(Path.of("first.txt"), Path.of("second.txt"));
     * paths.forEach(path -> Throwables.run(() -> {
     *     String content = Files.readString(path);
     *     System.out.println(content);
     * }));
     * }</pre>
     *
     * @param command the runnable command to execute that may throw a checked exception
     * @throws IllegalArgumentException if {@code command} is {@code null}.
     * @throws RuntimeException if the command throws an exception; a checked exception (or an {@link Error}) is wrapped in a RuntimeException, while a runtime exception is rethrown as-is.
     *         An {@link java.util.concurrent.ExecutionException}, {@link java.lang.reflect.InvocationTargetException}
     *         or {@link java.lang.reflect.UndeclaredThrowableException} with a non-{@code null} cause is peeled down to
     *         its cause first and that cause is converted instead, so the wrapper does not appear in what is thrown -
     *         see the class-level "Wrapper exceptions are unwrapped before conversion" note
     * @see Try#run(Throwables.Runnable)
     */
    @Beta
    public static void run(final Throwables.Runnable<? extends Throwable> command) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);

        try {
            command.run();
        } catch (final Throwable e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Executes the specified runnable command that may throw a checked exception.
     * If the command throws an exception, the specified error handler will be invoked with the exception.
     * An {@link Error} is handled the same way.
     *
     * <p>This method allows custom exception handling logic instead of propagating exceptions.
     * It's useful for logging, recovery, or graceful degradation scenarios.</p>
     *
     * <p><b>Interruption:</b> If the command throws an {@link InterruptedException} - bare, or wrapped in an
     * {@code InvocationTargetException}/{@code UndeclaredThrowableException} (not an {@code ExecutionException},
     * which reports another thread) - the current thread is re-interrupted before the error handler is invoked.
     * Only those two wrapper types are looked through: an {@code InterruptedException} that is the cause of any
     * other exception (for example {@code new RuntimeException(ie)}) or is suppressed on one leaves the status
     * unchanged, whereas the {@link Try} {@code run}/{@code call} methods search the whole cause and suppressed chain,
     * except beneath an {@code ExecutionException} or {@code CompletionException} (both report another thread).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Continue processing other files after an error.
     * List<Path> files = List.of(Path.of("first.txt"), Path.of("second.txt"));
     * List<Throwable> errors = new ArrayList<>();
     * files.forEach(file -> Throwables.run(
     *     () -> System.out.println(Files.readString(file)),
     *     errors::add
     * ));
     * }</pre>
     *
     * @param command the runnable command to execute that may throw a checked exception
     * @param actionOnError the consumer that will handle any exception thrown by the command
     * @throws IllegalArgumentException if any of {@code command}, {@code actionOnError} is {@code null}.
     * @see Try#run(Throwables.Runnable, java.util.function.Consumer)
     */
    @Beta
    public static void run(final Throwables.Runnable<? extends Throwable> command, final java.util.function.Consumer<? super Throwable> actionOnError)
            throws IllegalArgumentException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(actionOnError, cs.actionOnError);

        try {
            command.run();
        } catch (final Throwable e) {
            restoreInterruptedStatusIfNeeded(e);
            actionOnError.accept(e);
        }
    }

    /**
     * Executes the specified callable command that may throw a checked exception and returns its result.
     * If the command throws a checked exception, it will be wrapped in a RuntimeException and rethrown;
     * a runtime exception is rethrown as-is.
     *
     * <p>This method allows using exception-throwing code in functional contexts that require
     * a return value, such as map operations in streams or Optional transformations.</p>
     *
     * <p><b>Interruption:</b> If the command throws an {@link InterruptedException} - bare, or wrapped in an
     * {@code InvocationTargetException}/{@code UndeclaredThrowableException} (not an {@code ExecutionException},
     * which reports another thread) - the current thread's interrupted status is restored before the converted
     * exception is thrown.
     * Only those two wrapper types are looked through: an {@code InterruptedException} that is the cause of any
     * other exception (for example {@code new RuntimeException(ie)}) or is suppressed on one leaves the status
     * unchanged, whereas the {@link Try} {@code run}/{@code call} methods search the whole cause and suppressed chain,
     * except beneath an {@code ExecutionException} or {@code CompletionException} (both report another thread).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Path.of("first.txt");
     * String content = Throwables.call(() -> Files.readString(path));
     *
     * List<Path> paths = List.of(path, Path.of("second.txt"));
     * List<String> contents = paths.stream()
     *     .map(p -> Throwables.call(() -> Files.readString(p)))
     *     .toList();
     * }</pre>
     *
     * @param <R> the type of the result returned by the callable
     * @param command the callable command to execute that may throw a checked exception
     * @return the result returned by the callable command
     * @throws IllegalArgumentException if {@code command} is {@code null}.
     * @throws RuntimeException if the command throws an exception; a checked exception (or an {@link Error}) is wrapped in a RuntimeException, while a runtime exception is rethrown as-is.
     *         An {@link java.util.concurrent.ExecutionException}, {@link java.lang.reflect.InvocationTargetException}
     *         or {@link java.lang.reflect.UndeclaredThrowableException} with a non-{@code null} cause is peeled down to
     *         its cause first and that cause is converted instead, so the wrapper does not appear in what is thrown -
     *         see the class-level "Wrapper exceptions are unwrapped before conversion" note
     * @see Try#call(java.util.concurrent.Callable)
     */
    @Beta
    public static <R> R call(final Throwables.Callable<? extends R, ? extends Throwable> command) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);

        try {
            return command.call();
        } catch (final Throwable e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Executes the specified callable command that may throw a checked exception and returns its result.
     * If the command throws an exception, the specified error handler function will be invoked with the exception
     * and its result will be returned instead. An {@link Error} is handled the same way.
     *
     * <p>This method enables transforming exceptions into valid return values, useful for
     * error recovery and functional error handling patterns.</p>
     *
     * <p><b>Interruption:</b> If the command throws an {@link InterruptedException} - bare, or wrapped in an
     * {@code InvocationTargetException}/{@code UndeclaredThrowableException} (not an {@code ExecutionException},
     * which reports another thread) - the current thread is re-interrupted before the error handler is invoked.
     * Only those two wrapper types are looked through: an {@code InterruptedException} that is the cause of any
     * other exception (for example {@code new RuntimeException(ie)}) or is suppressed on one leaves the status
     * unchanged, whereas the {@link Try} {@code run}/{@code call} methods search the whole cause and suppressed chain,
     * except beneath an {@code ExecutionException} or {@code CompletionException} (both report another thread).</p>
     *
     * <p><b>Overload selection:</b> the {@code call} overload that a second argument binds to is chosen by ordinary
     * Java overload resolution on the argument's static type. A handler lambda or method reference selects this
     * overload. A handler <i>variable</i> selects it when its type is a {@code java.util.function.Function} (including
     * {@code com.landawn.abacus.util.function.Function}) whose input type accepts a {@code Throwable}, such as
     * {@code Function<Throwable, X>}, {@code Function<Object, X>} or {@code Function<? super Throwable, X>}.
     * {@code R} is then inferred from both {@code X} and the command's result type, so a
     * {@code Function<Throwable, Object>} handler compiles only with an {@code Object}-typed target. Any other
     * variable cannot bind here, for example a {@code Function<Exception, String>} (it cannot accept a
     * {@code Throwable}) or a {@code Throwables.Function} (not a {@code java.util.function.Function}). When the call's
     * target admits it, such as an {@code Object} target, that variable binds to
     * {@link #call(Throwables.Callable, Object)} and is returned as the default value itself, without being invoked.
     * Otherwise the call does not compile. See {@link #call(Throwables.Callable, Object)} for examples.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Path.of("config.txt");
     * List<String> lines = Throwables.call(
     *     () -> Files.readAllLines(path),
     *     ex -> Collections.emptyList()
     * );
     *
     * // Include details of the failure in the result.
     * String message = Throwables.call(
     *     () -> Files.readString(path),
     *     ex -> "Unable to read " + path + " (" + ex.getMessage() + ")"
     * );
     * }</pre>
     *
     * @param <R> the type of the result returned by the callable or the error handler
     * @param command the callable command to execute that may throw a checked exception
     * @param actionOnError the function that will handle any exception thrown by the command and provide an alternative result
     * @return the result returned by the callable command if successful, or the result of the error handler if an exception occurs
     * @throws IllegalArgumentException if any of {@code command}, {@code actionOnError} is {@code null}.
     * @see Try#call(java.util.concurrent.Callable, java.util.function.Function)
     */
    @Beta
    public static <R> R call(final Throwables.Callable<? extends R, ? extends Throwable> command,
            final java.util.function.Function<? super Throwable, ? extends R> actionOnError) throws IllegalArgumentException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(actionOnError, cs.actionOnError);

        try {
            return command.call();
        } catch (final Throwable e) {
            restoreInterruptedStatusIfNeeded(e);
            return actionOnError.apply(e);
        }
    }

    /**
     * Executes the specified callable command that may throw a checked exception and returns its result.
     * If the command throws an exception, the result from the specified supplier will be returned instead.
     * An {@link Error} is handled the same way.
     *
     * <p>This method provides a safe way to handle exceptions by providing a fallback value supplier.</p>
     *
     * <p><b>Interruption:</b> If the command throws an {@link InterruptedException} - bare, or wrapped in an
     * {@code InvocationTargetException}/{@code UndeclaredThrowableException} (not an {@code ExecutionException},
     * which reports another thread) - the current thread is re-interrupted before the fallback supplier is invoked.
     * Only those two wrapper types are looked through: an {@code InterruptedException} that is the cause of any
     * other exception (for example {@code new RuntimeException(ie)}) or is suppressed on one leaves the status
     * unchanged, whereas the {@link Try} {@code run}/{@code call} methods search the whole cause and suppressed chain,
     * except beneath an {@code ExecutionException} or {@code CompletionException} (both report another thread).</p>
     *
     * <p><b>Overload selection:</b> the {@code call} overload that a second argument binds to is chosen by ordinary
     * Java overload resolution on the argument's static type, so a {@code Supplier} <i>variable</i> is not always
     * invoked. A supplier lambda or method reference, such as {@code () -> "x"} or {@code v::get}, selects this
     * overload. A supplier variable selects it when its type is a {@code java.util.function.Supplier<X>} whose
     * element type {@code X} can take the command's result. That includes a
     * {@code com.landawn.abacus.util.function.Supplier<X>}, and a {@code Supplier<? super String>} for a command that
     * returns a {@code String}. {@code R} is then {@code X}. If the call's target cannot accept {@code X}, the call
     * does not compile; it does not fall back to the value overload. For example, passing a {@code Supplier<Object>}
     * while assigning the result to a {@code String} does not compile. Any other variable binds to
     * {@link #call(Throwables.Callable, Object)} when the call's target admits it, such as an {@code Object} target.
     * It is then returned as the default <i>value</i> itself and is never invoked. Such variables include:</p>
     * <ul>
     *   <li>a {@code Throwables.Supplier}, which is not a {@code java.util.function.Supplier};</li>
     *   <li>a {@code Supplier<Integer>} when the command returns a {@code String};</li>
     *   <li>a {@code Supplier<? extends String>} when the command returns a {@code String}, because a {@code String}
     *       need not fit the unknown subtype. The same variable <i>is</i> invoked when the command lambda returns no
     *       value of its own and only throws, such as {@code () -> { throw new IOException(); }};</li>
     *   <li>a {@code Supplier<String>} when the command itself returns a {@code Supplier<String>}; here the supplier
     *       is the intended default value.</li>
     * </ul>
     * <p>See {@link #call(Throwables.Callable, Object)} for examples. To make sure a supplier variable {@code v} is
     * invoked, pass {@code v::get}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String result = Throwables.call(
     *     () -> Files.readString(Path.of("config.txt")),
     *     () -> "default value"
     * );
     * }</pre>
     *
     * @param <R> the type of the result returned by the callable or the supplier
     * @param command the callable command to execute that may throw a checked exception
     * @param supplier the supplier that provides an alternative result if the command throws an exception
     * @return the result returned by the callable command if successful, or the result from the supplier if an exception occurs
     * @throws IllegalArgumentException if any of {@code command}, {@code supplier} is {@code null}.
     * @see Try#call(java.util.concurrent.Callable, java.util.function.Supplier)
     */
    @Beta
    public static <R> R call(final Throwables.Callable<? extends R, ? extends Throwable> command, final java.util.function.Supplier<R> supplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(supplier, cs.supplier);

        try {
            return command.call();
        } catch (final Throwable e) {
            restoreInterruptedStatusIfNeeded(e);
            return supplier.get();
        }
    }

    /**
     * Executes the specified callable command that may throw a checked exception and returns its result.
     * If the command throws an exception, the specified default value will be returned instead.
     * An {@link Error} is handled the same way.
     *
     * <p>This is the simplest form of error handling with a known fallback value.</p>
     *
     * <p><b>Interruption:</b> If the command throws an {@link InterruptedException} - bare, or wrapped in an
     * {@code InvocationTargetException}/{@code UndeclaredThrowableException} (not an {@code ExecutionException},
     * which reports another thread) - the current thread's interrupted status is restored.
     * Only those two wrapper types are looked through: an {@code InterruptedException} that is the cause of any
     * other exception (for example {@code new RuntimeException(ie)}) or is suppressed on one leaves the status
     * unchanged, whereas the {@link Try} {@code run}/{@code call} methods search the whole cause and suppressed chain,
     * except beneath an {@code ExecutionException} or {@code CompletionException} (both report another thread).</p>
     *
     * <p><b>Note:</b> The default value may be any object, including a non-{@link Comparable} one such as a
     * {@code List}. A lambda or method reference as the second argument selects the {@code Supplier} or
     * {@code Function} overload instead. For a <i>variable</i>, ordinary Java overload resolution on its static type
     * decides. A {@code java.util.function.Supplier} or {@code java.util.function.Function} variable, including the
     * {@code com.landawn.abacus.util.function} subtypes, is invoked when it fits the {@code Supplier} or
     * {@code Function} overload. {@link #call(Throwables.Callable, java.util.function.Supplier)} and
     * {@link #call(Throwables.Callable, java.util.function.Function)} give the exact conditions. Any other variable
     * binds here when the call's target admits it, and is returned as the default value itself without being
     * invoked. Whether a {@code Supplier<? extends String>} is invoked can therefore depend on the command, as the
     * examples below show.
     * A bare {@code null} default is ambiguous between the overloads and does not compile; write a typed null such as
     * {@code (String) null}.</p>
     *
     * <p><b>BREAKING (1.1.2):</b> {@code R} was bounded by {@code Comparable<? super R>} in earlier releases. Dropping
     * the bound changed this method's erasure from {@code Comparable} to {@code Object}: source-compatible, but code
     * compiled against an earlier release must be recompiled or it fails with {@code NoSuchMethodError}.</p>
     *
     * <p><b>Overload selection examples</b> (each command fails, as when {@code path} does not exist):</p>
     * <pre>{@code
     * Path path = Path.of("missing.txt");
     * java.util.function.Supplier<? extends String> s = () -> "fallback";
     * Object a = Throwables.call(() -> { throw new IOException(); }, s);  // "fallback": s is invoked
     * Object b = Throwables.call(() -> Files.readString(path), s);        // s itself: the default value
     *
     * com.landawn.abacus.util.function.Supplier<String> t = () -> "fallback";
     * String c = Throwables.call(() -> Files.readString(path), t);       // "fallback": t is invoked
     *
     * Throwables.Supplier<String, RuntimeException> u = () -> "fallback";
     * java.util.function.Function<Exception, String> f = e -> "handled";
     * Object d = Throwables.call(() -> Files.readString(path), u);  // u itself: not a java.util.function.Supplier
     * Object g = Throwables.call(() -> Files.readString(path), f);  // f itself: cannot accept a Throwable
     * }</pre>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Parse with default
     * String userInput = "unknown";
     * int value = Throwables.call(() -> Integer.parseInt(userInput), 0);
     *
     * // Load configuration with fallback
     * Path path = Path.of("config.properties");
     * String setting = Throwables.call(
     *     () -> Files.readString(path),
     *     "default-config"
     * );
     *
     * // Any fallback type works
     * List<String> lines = Throwables.call(() -> Files.readAllLines(path), Collections.emptyList());
     * }</pre>
     *
     * @param <R> the type of the result returned by the callable or the default value
     * @param command the callable command to execute that may throw a checked exception
     * @param defaultValue the default value to return if the command throws an exception
     * @return the result returned by the callable command if successful, or the default value if an exception occurs
     * @throws IllegalArgumentException if {@code command} is {@code null}.
     * @see #call(Throwables.Callable, java.util.function.Supplier)
     */
    @Beta
    public static <R> R call(final Throwables.Callable<? extends R, ? extends Throwable> command, final R defaultValue) throws IllegalArgumentException {
        N.checkArgNotNull(command, cs.command);

        try {
            return command.call();
        } catch (final Throwable e) {
            restoreInterruptedStatusIfNeeded(e);
            return defaultValue;
        }
    }

    /**
     * Executes the specified callable command that may throw a checked exception and returns its result.
     * If the command throws an exception and the predicate returns {@code true} for that exception,
     * the result from the supplier will be returned. If the predicate returns {@code false},
     * the exception will be rethrown, wrapped in a RuntimeException if it is a checked exception.
     * An {@link Error} is passed to the predicate like any other throwable.
     *
     * <p>This method enables selective exception handling based on exception type or properties.</p>
     *
     * <p><b>Interruption:</b> If the command throws an {@link InterruptedException} - bare, or wrapped in an
     * {@code InvocationTargetException}/{@code UndeclaredThrowableException} (not an {@code ExecutionException},
     * which reports another thread) - the current thread is re-interrupted before the predicate is evaluated.
     * Only those two wrapper types are looked through: an {@code InterruptedException} that is the cause of any
     * other exception (for example {@code new RuntimeException(ie)}) or is suppressed on one leaves the status
     * unchanged, whereas the {@link Try} {@code run}/{@code call} methods search the whole cause and suppressed chain,
     * except beneath an {@code ExecutionException} or {@code CompletionException} (both report another thread).</p>
     *
     * <p><b>Overload selection:</b> The third argument binds by the same overload-resolution rule that
     * {@link #call(Throwables.Callable, java.util.function.Supplier)} describes. A supplier lambda or method reference
     * selects this overload. So does a {@code java.util.function.Supplier<X>} variable, including a
     * {@code com.landawn.abacus.util.function.Supplier<X>}, whose element type {@code X} can take the command's result.
     * Any other variable binds, when the call's target admits it, to
     * {@link #call(Throwables.Callable, java.util.function.Predicate, Object)} and is returned as the default value
     * itself. Examples are a {@code Throwables.Supplier}, or a {@code Supplier<? extends String>} with a command that
     * returns a {@code String}. A bare {@code null} third argument also binds <i>here</i> and fails with
     * {@link IllegalArgumentException}; write a typed null such as {@code (String) null} for a {@code null} default.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Path path = Path.of("config.txt");
     * String content = Throwables.call(
     *     () -> Files.readString(path),
     *     ex -> ex instanceof IOException,
     *     () -> "default content"
     * );
     * }</pre>
     *
     * @param <R> the type of the result returned by the callable or the supplier
     * @param command the callable command to execute that may throw a checked exception
     * @param predicate the predicate that tests whether to handle the exception or rethrow it; it receives the
     *        exception exactly as thrown, including any {@code ExecutionException}/{@code InvocationTargetException}/
     *        {@code UndeclaredThrowableException} wrapper. Conversion on rejection reuses the causes
     *        observed while checking for interruption.
     * @param supplier the supplier that provides an alternative result if the predicate returns true
     * @return the result returned by the callable command if successful, or the result from the supplier if an exception occurs and the predicate returns true
     * @throws IllegalArgumentException if any of {@code command}, {@code predicate}, {@code supplier} is {@code null}.
     * @throws RuntimeException if the command throws an exception and the predicate returns false
     * @see Try#call(java.util.concurrent.Callable, java.util.function.Predicate, java.util.function.Supplier)
     */
    @Beta
    public static <R> R call(final Throwables.Callable<? extends R, ? extends Throwable> command,
            final java.util.function.Predicate<? super Throwable> predicate, final java.util.function.Supplier<R> supplier)
            throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(predicate, cs.predicate);
        N.checkArgNotNull(supplier, cs.supplier);

        try {
            return command.call();
        } catch (final Throwable e) {
            checkFallback(e, predicate);
            return supplier.get();
        }
    }

    /**
     * Executes the specified callable command that may throw a checked exception and returns its result.
     * If the command throws an exception and the predicate returns {@code true} for that exception,
     * the specified default value will be returned. If the predicate returns {@code false},
     * the exception will be rethrown, wrapped in a RuntimeException if it is a checked exception.
     * An {@link Error} is passed to the predicate like any other throwable.
     *
     * <p>Combines predicate-based exception filtering with a simple default value.</p>
     *
     * <p><b>Interruption:</b> If the command throws an {@link InterruptedException} - bare, or wrapped in an
     * {@code InvocationTargetException}/{@code UndeclaredThrowableException} (not an {@code ExecutionException},
     * which reports another thread) - the current thread is re-interrupted before the predicate is evaluated.
     * Only those two wrapper types are looked through: an {@code InterruptedException} that is the cause of any
     * other exception (for example {@code new RuntimeException(ie)}) or is suppressed on one leaves the status
     * unchanged, whereas the {@link Try} {@code run}/{@code call} methods search the whole cause and suppressed chain,
     * except beneath an {@code ExecutionException} or {@code CompletionException} (both report another thread).</p>
     *
     * <p><b>Note:</b> The default value may be any object, including a non-{@link Comparable} one such as a
     * {@code List}. A lambda or method reference as the third argument selects the {@code Supplier} overload instead.
     * For a {@code Supplier} <i>variable</i>, ordinary Java overload resolution on its static type decides, as described
     * on {@link #call(Throwables.Callable, java.util.function.Supplier)}. A {@code java.util.function.Supplier<X>}
     * (including a {@code com.landawn.abacus.util.function.Supplier<X>}) whose {@code X} can take the command's
     * result is invoked. Any other variable, for example a {@code Throwables.Supplier} or a
     * {@code Supplier<? extends String>} with a {@code String}-returning command, is accepted here as the default
     * value itself when the call's target admits it, and is never invoked. A bare {@code null}
     * default binds to the {@code Supplier} overload, which rejects it with {@link IllegalArgumentException}; write a
     * typed null such as {@code (String) null}, as in the example below.</p>
     *
     * <p><b>BREAKING (1.1.2):</b> {@code R} was bounded by {@code Comparable<? super R>} in earlier releases. Dropping
     * the bound changed this method's erasure from {@code Comparable} to {@code Object}: source-compatible, but code
     * compiled against an earlier release must be recompiled or it fails with {@code NoSuchMethodError}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Return -1 only for NumberFormatException
     * String input = "unknown";
     * int value = Throwables.call(
     *     () -> Integer.parseInt(input),
     *     ex -> ex instanceof NumberFormatException,
     *     -1
     * );
     *
     * // Return null only when the file does not exist
     * Path path = Path.of("config.txt");
     * String content = Throwables.call(
     *     () -> Files.readString(path),
     *     ex -> ex instanceof NoSuchFileException,
     *     (String) null
     * );
     * }</pre>
     *
     * @param <R> the type of the result returned by the callable or the default value
     * @param command the callable command to execute that may throw a checked exception
     * @param predicate the predicate that tests whether to handle the exception or rethrow it; it receives the
     *        exception exactly as thrown, including any {@code ExecutionException}/{@code InvocationTargetException}/
     *        {@code UndeclaredThrowableException} wrapper. Conversion on rejection reuses the causes
     *        observed while checking for interruption.
     * @param defaultValue the default value to return if the predicate returns true
     * @return the result returned by the callable command if successful, or the default value if an exception occurs and the predicate returns true
     * @throws IllegalArgumentException if any of {@code command}, {@code predicate} is {@code null}.
     * @throws RuntimeException if the command throws an exception and the predicate returns false
     * @see #call(Throwables.Callable, java.util.function.Predicate, java.util.function.Supplier)
     */
    @Beta
    public static <R> R call(final Throwables.Callable<? extends R, ? extends Throwable> command,
            final java.util.function.Predicate<? super Throwable> predicate, final R defaultValue) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(command, cs.command);
        N.checkArgNotNull(predicate, cs.predicate);

        try {
            return command.call();
        } catch (final Throwable e) {
            checkFallback(e, predicate);
            return defaultValue;
        }
    }

    /**
     * Restores the current thread's interrupted status when {@code e} is an interruption signal: an
     * {@link InterruptedException} itself, or one wrapped in an
     * {@link java.lang.reflect.InvocationTargetException} or {@link java.lang.reflect.UndeclaredThrowableException}
     * (looked through up to {@value ExceptionUtil#MAX_DEPTH_FOR_LOOP_CAUSE} nested wrappers, the same bound as
     * {@code ExceptionUtil.toRuntimeException}; a deeper chain leaves the status unchanged).
     * An {@code InterruptedException} found under an {@link java.util.concurrent.ExecutionException} was raised on
     * another thread and does not interrupt this one.
     *
     * @param e the failure caught from a user-supplied operation
     */
    private static void restoreInterruptedStatusIfNeeded(final Throwable e) {
        checkFallback(e, null);
    }

    private static void checkFallback(final Throwable failure, final java.util.function.Predicate<? super Throwable> predicate) {
        Throwable current = failure;
        IdentityHashMap<Throwable, Throwable> causes = null;

        for (int depth = 0; depth <= ExceptionUtil.MAX_DEPTH_FOR_LOOP_CAUSE; depth++) {
            if (current instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                break;
            }

            // Do not inspect an ExecutionException before the predicate. It reports another thread.
            if (!(current instanceof InvocationTargetException || current instanceof UndeclaredThrowableException)
                    || (causes != null && causes.containsKey(current))) {
                break;
            }

            final Throwable cause = current.getCause();
            // A wrapper can override getCause(). Keep the path so rejection cannot replace the
            // observed failure or interrupt the caller based on a second answer. The common single
            // wrapper around an ordinary cause can convert that cause directly without a map.
            if (causes == null && (cause == null || cause instanceof InvocationTargetException || cause instanceof UndeclaredThrowableException
                    || cause instanceof ExecutionException)) {
                causes = new IdentityHashMap<>(2);
            }
            if (causes != null) {
                causes.put(current, cause);
            }

            current = cause;
        }

        if (predicate != null && !predicate.test(failure)) {
            throw ExceptionUtil.convert(causes == null ? current : failure, true, false, ExceptionUtil.WrapperSuppression.IGNORE, causes);
        }
    }

    /**
     * Shared instance used by all empty iterators; it holds no user data and its inherited close flag releases nothing.
     */
    @SuppressWarnings("rawtypes")
    private static final Throwables.Iterator EMPTY = new Throwables.Iterator() {
        @Override
        long remainingForCount() {
            return 0L;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        boolean countFitsInLong() {
            return true;
        }

        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public Object next() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public void advance(final long n) {
            // Empty iterator: nothing to skip.
        }

        @Override
        public long count() {
            return 0L;
        }

        @Override
        public Object[] toArray() {
            return N.EMPTY_OBJECT_ARRAY;
        }
    };

    /**
     * An iterator that can throw checked exceptions during iteration.
     * This iterator provides hasNext(), next(), and other iteration methods that can throw exceptions of type E.
     * It declares its own {@link #closeResource()} method and deliberately does not implement
     * {@code AutoCloseable}, so it cannot be used in try-with-resources. See {@link #ofLines(Reader)}
     * for closing explicitly. When {@code E} extends {@link Exception}, {@link Seq#of(Throwables.Iterator)}
     * can take ownership and close it automatically. Each iterator is stateful, and advancing it changes
     * its cursor. Iterators generally require external synchronization for concurrent use.
     * Exhaustion and terminal operations do not close the iterator automatically. Callers must close
     * resource-backed iterators. Closing an iterator returned by
     * {@link #filter(Throwables.Predicate)} or {@link #map(Throwables.Function)} closes its source.
     * Chains of map, filter, defer and concat use bounded call depth for traversal and close,
     * including when these wrappers alternate.
     * What a closed iterator does next depends on the factory: iterators returned by {@link #defer(java.util.function.Supplier)},
     * {@link #concat(Throwables.Iterator...)}, {@link #concat(Collection)}, {@link #filter(Throwables.Predicate)},
     * {@link #map(Throwables.Function)} and
     * {@link #ofLines(Reader)} report themselves exhausted once closed, while the resource-free iterators returned by
     * {@link #empty()}, {@link #just(Object)}, {@link #of(Object...)}, {@link #of(Object[], int, int)},
     * {@link #of(Iterable)} and {@link #of(java.util.Iterator)} ignore {@link #closeResource()} and keep iterating.
     *
     * <p><b>Note on the factory methods' exception bound:</b> this class is declared with
     * {@code <E extends Throwable>}, but {@link #of(Object...)}, {@link #of(Object[], int, int)},
     * {@link #of(java.util.Iterator)}, {@link #defer(java.util.function.Supplier)} and the two {@code concat}
     * overloads bound {@code E} to {@link Exception} instead. That is deliberate: because a factory call used as
     * the <i>receiver</i> of a chained call is a standalone expression, {@code E} is inferred from the bound alone
     * there, so widening the bound would silently change {@code Throwables.Iterator.of(x).filter(p)} from
     * {@code Iterator<X, Exception>} to {@code Iterator<X, Throwable>} and break existing call sites. Use
     * {@link #empty()}, {@link #just(Object)} or {@link #of(Iterable)} when {@code E} must be {@code Throwable}.</p>
     *
     * @param <T> the type of elements in the iterator
     * @param <E> the type of exception that may be thrown
     * @see ObjIterator
     */
    @SuppressWarnings("java:S6548")
    public abstract static class Iterator<T, E extends Throwable> {
        /**
         * Whether a failed bulk advance leaves the logical output position unchanged.
         * Internal arithmetic-only iterators opt in so slicing can retain bulk advancement;
         * other iterators are advanced one successfully returned element at a time.
         *
         * @return whether {@link #advance(long)} is failure-atomic
         * @throws E if determining the capability requires initialization that fails
         */
        boolean supportsFailureAtomicAdvance() throws E {
            return false;
        }

        /**
         * Describes how a positive advance would be performed. A split can track
         * each successful read of an ordinary walk and resume it after failure.
         * Transparent adapters return their delegate so the caller can follow
         * deep chains iteratively, retaining any custom bulk implementation.
         *
         * @return this iterator for a walk, its delegate for a forwarded skip or {@code null} for a bulk operation
         * @throws E if resolving a lazy delegate fails
         */
        Iterator<?, ? extends E> advanceWalkSource() throws E {
            return advancesByNext(this) ? this : null;
        }

        /**
         * Number of elements that can be counted by advancing without skipping any observable work.
         * A negative result requires normal traversal. Large and unbounded sources may saturate at
         * {@link Long#MAX_VALUE}. Only bounded terminals can use this as an exact size.
         *
         * @return the remaining size up to {@code Long.MAX_VALUE}, or {@code -1} if unknown
         * @throws E if preparing a pending source fails
         */
        long remainingForCount() throws E {
            return -1;
        }

        // Discard at most limit already buffered results, without probing the source or running callbacks.
        @SuppressWarnings("unused")
        long skipBuffered(final long limit) {
            return 0;
        }

        /**
         * Counts a bounded prefix of a cycle for a terminal operation.
         *
         * @param skipped initial elements excluded from the count
         * @param limit maximum number of elements to count after the skip
         * @return the prefix count, or {@code -1} if unsupported, leaving the source untouched
         * @throws E if an implementation fails while traversing the cycle
         */
        @SuppressWarnings("unused")
        long tryCountCyclePrefix(final long skipped, final long limit) throws E {
            return -1;
        }

        // Marks this iterator as shared/retained by an alias so bounded prefix counting preserves
        // its cursor position instead of retiring it. Returns the next upstream iterator to walk
        // iteratively without opening lazy suppliers, or null if none.
        Throwables.Iterator<?, ?> markSharedAndNext() {
            return null;
        }

        static void markSharedChain(Throwables.Iterator<?, ?> cursor) {
            Throwables.Iterator<?, ?> checkpoint = cursor;
            long steps = 0;
            while (cursor != null) {
                final Throwables.Iterator<?, ?> next = cursor.markSharedAndNext();
                if (next == cursor || next == checkpoint) {
                    break;
                }
                steps++;
                if ((steps & (steps - 1)) == 0) {
                    checkpoint = next;
                }
                cursor = next;
            }
        }

        /**
         * Whether a terminal count is guaranteed to fit in a long, even when its exact size is unknown.
         * A false result leaves the bound unknown. This never authorizes skipping callbacks.
         *
         * @return whether at most {@code Long.MAX_VALUE} elements remain
         * @throws E if preparing a deferred source fails
         */
        boolean countFitsInLong() throws E {
            return false;
        }

        /**
         * Internal: whether {@link #advance(long)} of the given iterator is the {@code hasNext()}/{@code next()} loop of
         * this class, i.e. no class of the iterator overrides it. A caller that skips a gap and must not ask an iterator
         * again once it has reported its end inside the gap ({@code Seq.forEachPair}/{@code forEachTriple}) walks such an
         * iterator itself, by the same calls, counted; any other iterator is skipped by its own {@code advance(n)}.
         * Decided by the class of the iterator, once per class.
         *
         * @param iterator the iterator
         * @return {@code true} if its {@code advance(n)} is the inherited loop
         */
        // deep review 2026-11-30 (round 14, H5)
        static boolean advancesByNext(final Iterator<?, ?> iterator) {
            return AdvanceKinds.ADVANCES_BY_NEXT.get(iterator.getClass());
        }

        /**
         * Internal: skips up to {@code n} elements by the {@code hasNext()}/{@code next()} loop of the inherited
         * {@link #advance(long)}, i.e. exactly as {@code advance(n)} of an iterator for which
         * {@link #advancesByNext(Iterator)} is {@code true} does, and tells whether this iterator reported its end
         * inside the skip.
         *
         * @param n the number of elements to skip; nothing is skipped if it is zero or negative
         * @return {@code true} if this iterator reported its end inside the skip
         * @throws E if checking for or retrieving an element to skip throws
         */
        // deep review 2026-11-30 (round 14, H5): a method of the iterator, as the inherited loop is, rather than a loop
        // in each caller (Seq.forEachPair/forEachTriple), so that the skip keeps call sites of its own, apart from those
        // that read the windows.
        final boolean walkReportingEnd(final long n) throws E {
            long rest = n;

            while (rest > 0 && hasNext()) {
                next();
                rest--;
            }

            return rest > 0;
        }

        /**
         * Internal: skips up to {@code n} elements exactly as {@link #advance(long)} does, and tells whether this iterator
         * reported its end inside the skip, for a caller that must not ask it again then ({@code Seq.forEachPair}/
         * {@code forEachTriple}, for the gap between two windows). This default is {@code advance(n)}, which does not
         * tell: it returns {@code false}, and the caller asks {@code hasNext()} as before. The source of
         * {@code Seq.of(Iterator)} and the {@code Seq} stages that pass a skip on to their upstream ({@code mapFirst},
         * {@code onFirst}, {@code skip}, {@code limit}, {@code appendIfEmpty}, {@code ifEmpty}, the tail of
         * {@code splitAt(Predicate)}, {@code defer}) tell.
         *
         * @param n the number of elements to skip; nothing is skipped if it is zero or negative
         * @return {@code true} if this iterator reported its end inside the skip; {@code false} if the skip is complete
         *         or if that is not known
         * @throws E if checking for or retrieving an element to skip throws
         */
        // deep review 2026-11-30 (round 15)
        boolean advanceReportingEnd(final long n) throws E {
            advance(n);
            return false;
        }

        // deep review 2026-11-30 (round 14, H5): see advancesByNext(Iterator). In a holder class: Iterator itself keeps
        // isClosed as its only field (ThrowablesIteratorTest pins that), and the ClassValue is created on first use.
        private static final class AdvanceKinds {
            // A class that cannot be inspected keeps its own advance(n), as before.
            static final ClassValue<Boolean> ADVANCES_BY_NEXT = new ClassValue<>() {
                @Override
                protected Boolean computeValue(final Class<?> type) {
                    try {
                        return type.getMethod("advance", long.class).getDeclaringClass() == Iterator.class;
                    } catch (final NoSuchMethodException | LinkageError | SecurityException e) {
                        return false;
                    }
                }
            };

            private AdvanceKinds() {
                // holder
            }
        }

        /**
         * Constructor for subclasses.
         */
        protected Iterator() {
        }

        /**
         * Returns an empty iterator that has no elements and whose hasNext() always returns {@code false}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, IOException> empty = Throwables.Iterator.empty();
         * assert !empty.hasNext();  // always returns false
         *
         * Throwables.Iterator<Integer, RuntimeException> noItems = Throwables.Iterator.empty();
         * }</pre>
         *
         * @param <T> the type of elements that would be returned by this iterator
         * @param <E> the type of exception that may be thrown
         * @return an empty iterator
         */
        public static <T, E extends Throwable> Throwables.Iterator<T, E> empty() {
            return EMPTY;
        }

        /**
         * Returns an iterator containing only the specified single element.
         *
         * <p>The returned iterator holds no resource, so {@link #closeResource()} is a no-op on it: it does
         * <i>not</i> end the iteration, and the remaining elements can still be read after it is called.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, IOException> single = Throwables.Iterator.just("hello");
         * String value = single.next();  // returns "hello"
         * assert !single.hasNext();      // returns false (iterator exhausted)
         *
         * Throwables.Iterator<Integer, RuntimeException> one = Throwables.Iterator.just(42);
         * }</pre>
         *
         * @param <T> the type of the element
         * @param <E> the type of exception that may be thrown
         * @param value the single element to be contained in the iterator
         * @return an iterator containing only the specified element
         */
        public static <T, E extends Throwable> Throwables.Iterator<T, E> just(final T value) {
            return new RepeatedIterator<>(value, 1);
        }

        // Shared with Seq so adapting a copies list preserves its compact representation and live cursor.
        static final class RepeatedIterator<T, E extends Throwable> extends Throwables.Iterator<T, E> {
            private T val;
            private int remaining;

            private RepeatedIterator(final T val, final int remaining) {
                this.val = val;
                this.remaining = remaining;
            }

            T value() {
                return val;
            }

            @Override
            long skipBuffered(final long limit) {
                final long consumed = Math.max(0, Math.min(limit, remaining));
                advance(consumed);
                return consumed;
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws NoSuchElementException {
                if (remaining == 0) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = val;
                if (--remaining == 0) {
                    val = null;
                }

                return ret;
            }

            @Override
            public void advance(final long n) {
                if (n >= remaining) {
                    remaining = 0;
                    val = null;
                } else if (n > 0) {
                    remaining -= (int) n;
                }
            }

            @Override
            public long count() {
                final int result = remaining;
                val = null;
                remaining = 0;
                return result;
            }

            @Override
            public <A> A[] toArray(final A[] output) {
                N.checkArgNotNull(output, cs.a);
                final T value = val;
                // Match the ordinary iterator: a failed store consumes the input, a null destination does not.
                final int size = (int) count();
                final A[] result = output.length >= size ? output : N.newArray(output.getClass().getComponentType(), size);
                if (value != null || result == output) {
                    Arrays.fill(result, 0, size, value);
                }
                if (size < result.length) {
                    result[size] = null;
                }
                return result;
            }

            @Override
            public List<T> toList() {
                final T value = val;
                final int size = (int) count();
                final List<T> result = new ArrayList<>(size);
                for (int i = 0; i < size; i++) {
                    result.add(value);
                }
                return result;
            }
        }

        /**
         * Returns an iterator over the specified array of elements.
         *
         * <p>The returned iterator holds no resource, so {@link #closeResource()} is a no-op on it: it does
         * <i>not</i> end the iteration, and the remaining elements can still be read after it is called.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("a", "b", "c");
         * String first = iter.next(); // returns "a"
         *
         * String[] data = {"x", "y", "z"};
         * Throwables.Iterator<String, RuntimeException> iter2 = Throwables.Iterator.of(data);
         * }</pre>
         *
         * @param <T> the type of elements in the array
         * @param <E> the type of exception that may be thrown
         * @param a the array of elements to iterate over
         * @return an iterator over the elements in the array, or an empty iterator if the array is {@code null} or empty
         */
        @SafeVarargs
        public static <T, E extends Exception> Throwables.Iterator<T, E> of(final T... a) {
            return N.isEmpty(a) ? EMPTY : of(a, 0, a.length);
        }

        /**
         * Returns an iterator over a range of elements in the specified array.
         *
         * <p>The returned iterator holds no resource, so {@link #closeResource()} is a no-op on it: it does
         * <i>not</i> end the iteration, and the remaining elements can still be read after it is called.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * String[] data = {"a", "b", "c", "d", "e"};
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of(data, 1, 4);
         * iter.next();  // returns "b"
         * iter.next();  // returns "c"
         * iter.next();  // returns "d"
         * }</pre>
         *
         * @param <T> the type of elements in the array
         * @param <E> the type of exception that may be thrown
         * @param a the array of elements to iterate over
         * @param fromIndex the starting index (inclusive) of the range to iterate
         * @param toIndex the ending index (exclusive) of the range to iterate
         * @return an iterator over the specified range of elements in the array, or an empty iterator if
         *         {@code fromIndex} equals {@code toIndex} (including {@code (0, 0)} for a {@code null} or empty array)
         * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > (a == null ? 0 : a.length)},
         *         or {@code fromIndex > toIndex} (a {@code null} array is treated as length {@code 0})
         */
        public static <T, E extends Exception> Throwables.Iterator<T, E> of(final T[] a, final int fromIndex, final int toIndex)
                throws IndexOutOfBoundsException {
            N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

            if (N.isEmpty(a) || fromIndex == toIndex) {
                return EMPTY;
            }

            return new ArrayIterator<>(a, fromIndex, toIndex);
        }

        private static final class ArrayIterator<T, E extends Exception> extends Throwables.Iterator<T, E> {
            private T[] arr;
            private int cursor;
            private final int toIndex;

            private ArrayIterator(final T[] arr, final int fromIndex, final int toIndex) {
                this.arr = arr;
                this.cursor = fromIndex;
                this.toIndex = toIndex;
            }

            @Override
            long remainingForCount() {
                return toIndex - cursor;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = arr[cursor++];

                if (cursor == toIndex) {
                    arr = null;
                }

                return ret;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                final long remaining = toIndex - cursor;
                if (n >= remaining) {
                    cursor = toIndex;
                    arr = null;
                } else {
                    // Safe cast since n < remaining and remaining fits in int
                    cursor += (int) n;
                }
            }

            @Override
            public long count() {
                final int ret = toIndex - cursor; //NOSONAR
                cursor = toIndex; // Mark as finished.
                arr = null;
                return ret;
            }

            @Override
            public Object[] toArray() {
                final int start = cursor;
                if (start >= toIndex) {
                    return N.EMPTY_OBJECT_ARRAY;
                }

                final T[] src = arr;
                cursor = toIndex;
                arr = null;
                return Arrays.copyOfRange(src, start, toIndex, Object[].class);
            }

            @Override
            @SuppressWarnings("unchecked")
            public <A> A[] toArray(final A[] output) throws IllegalArgumentException, ArrayStoreException {
                N.checkArgNotNull(output, cs.a);

                final int start = cursor;
                final int remaining = toIndex - start;
                if (remaining == 0) {
                    if (output.length > 0) {
                        output[0] = null;
                    }

                    return output;
                }

                final T[] src = arr;
                cursor = toIndex;
                arr = null;

                if (output.length < remaining) {
                    return (A[]) Arrays.copyOfRange(src, start, toIndex, output.getClass());
                }

                System.arraycopy(src, start, output, 0, remaining);

                if (output.length > remaining) {
                    output[remaining] = null;
                }

                return output;
            }

            @Override
            public List<T> toList() {
                final int start = cursor;
                if (start >= toIndex) {
                    return new ArrayList<>(0);
                }

                final T[] src = arr;
                cursor = toIndex;
                arr = null;
                return N.toList(src, start, toIndex);
            }
        }

        /**
         * Returns an iterator over the elements in the specified Iterable.
         * For a {@link java.util.Collections#nCopies(int, Object)} list, {@link #advance(long)}
         * and {@link #count()} take constant time.
         *
         * <p>The returned iterator holds no resource, so {@link #closeResource()} is a no-op on it: it does
         * <i>not</i> end the iteration, and the remaining elements can still be read after it is called.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<String> list = Arrays.asList("a", "b", "c");
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of(list);
         * iter.next(); // returns "a"
         * }</pre>
         *
         * @param <T> the type of elements in the iterable
         * @param <E> the type of exception that may be thrown
         * @param iterable the iterable whose elements are to be iterated over
         * @return an iterator over the elements in the iterable, or an empty iterator if the iterable is null
         */
        public static <T, E extends Throwable> Iterator<T, E> of(final Iterable<? extends T> iterable) {
            if (N.occurrenceSource(iterable) instanceof List<? extends T> list && N.isCopiesList(list)) {
                return list.isEmpty() ? empty() : new RepeatedIterator<>(list.getFirst(), list.size());
            }
            return iterable == null ? empty() : adapt(iterable.iterator());
        }

        /**
         * Returns a Throwables.Iterator that wraps the specified java.util.Iterator.
         *
         * <p>{@link #closeResource()} is a no-op on the returned iterator: it neither ends the iteration nor
         * releases the wrapped iterator, whose remaining elements can still be read after it is called.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * java.util.Iterator<String> utilIter = Arrays.asList("x", "y").iterator();
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of(utilIter);
         * iter.next(); // returns "x"
         * }</pre>
         *
         * @param <T> the type of elements returned by the iterator
         * @param <E> the type of exception that may be thrown
         * @param iterator the java.util.Iterator to wrap
         * @return a Throwables.Iterator wrapping the specified iterator, or an empty iterator if {@code iterator} is null
         */
        public static <T, E extends Exception> Throwables.Iterator<T, E> of(final java.util.Iterator<? extends T> iterator) {
            return iterator == null ? empty() : adapt(iterator);
        }

        private static <T, E extends Throwable> Iterator<T, E> adapt(final java.util.Iterator<? extends T> iterator) {
            return new Throwables.Iterator<>() {
                @Override
                public boolean hasNext() throws E {
                    return iterator.hasNext();
                }

                @Override
                public T next() throws E {
                    return iterator.next();
                }
            };
        }

        /**
         * Returns a Throwables.Iterator instance that is created lazily using the provided Supplier.
         * The Supplier is responsible for producing the Iterator instance when the Iterator's methods are first called.
         * This is useful for deferring expensive operations until the iterator is actually used.
         *
         * <p>The iterator is initialized on the first call to {@code hasNext()}, {@code next()}, a positive
         * {@code advance(long)}, or {@code count()}. A non-positive advance remains a no-op and does not initialize it.
         * The underlying iterator is only closed if it has been initialized when {@code closeResource()} is called.
         * After {@code hasNext()} returns {@code false}, subsequent reads do not probe the source again. The caller still
         * needs to call {@code closeResource()} to release an initialized source.
         * If creation fails with an unchecked exception, that exception is propagated and creation is retried on the next access
         * while the wrapper remains open.
         * Recursive initialization throws {@link IllegalStateException} and also leaves creation retryable.
         * If the supplier catches that failure and returns an independent iterator, that iterator is closed before the
         * failure is thrown. A failure while closing it is suppressed on the {@code IllegalStateException}, except that
         * {@link ThreadDeath} and {@link VirtualMachineError} propagate instead, with the {@code IllegalStateException}
         * suppressed on them.
         * If the supplier closes the wrapper during creation, its returned iterator is immediately closed
         * and the wrapper remains exhausted.
         * The returned iterator throws {@link IllegalStateException} on access if {@code iteratorSupplier}
         * returns {@code null} or the wrapper itself. This factory does not invoke the supplier.
         * Chains of deferred, mapped and filtered iterators use bounded call depth. A supplier that
         * would complete a cycle through these wrappers fails with {@link IllegalStateException}.
         * Only that supplier is retried. A concatenation can still yield its earlier elements
         * before traversal reaches a cyclic input.
         * Closing before initialization releases the supplier without invoking it, so a closed wrapper can never
         * acquire a resource. After {@code closeResource()} the wrapper reports itself exhausted, exactly as
         * {@link #concat(Throwables.Iterator...)}, {@link #concat(Collection)}, {@link #filter(Throwables.Predicate)}
         * and {@link #map(Throwables.Function)}
         * do: {@code hasNext()} returns {@code false}, {@code next()} throws {@link NoSuchElementException},
         * {@code advance(long)} is a no-op and {@code count()} returns {@code 0}. This includes a close made by the
         * underlying iterator's own {@code hasNext()}: that call then returns {@code false} whatever the underlying
         * iterator reported.</p>
         *
         * <p>Unlike {@code concat}, {@code filter} and {@code map}, which count and skip element by element, this
         * wrapper hands {@code count()} and a positive {@code advance(long)} to the underlying iterator's own
         * {@code count()} and {@code advance(long)}, so a bulk implementation of the underlying iterator is kept. Those
         * two methods therefore see only a close made before they are called. If the underlying iterator closes this
         * wrapper while such a delegated call is running, the call still runs to completion and its result stands:
         * {@code count()} can then include elements after the point of the close, where {@code map} and {@code filter}
         * would stop counting at the close.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, IOException> iter = Throwables.Iterator.defer(() ->
         *         Throwables.Iterator.ofLines(Throwables.call(() -> new FileReader("large-file.txt"))));
         * // The file opens on first access. Throwables.call converts opening errors to runtime exceptions.
         * // The terminal operation closes the iterator even if reading fails.
         * Seq.of(iter).forEach(System.out::println);
         * }</pre>
         *
         * @param <T> the type of the elements in the Iterator.
         * @param <E> the type of the exception that may be thrown.
         * @param iteratorSupplier a Supplier that provides the Throwables.Iterator when needed; it may supply an
         *        iterator of any subtype of {@code T} that throws any subtype of {@code E}, so for example
         *        {@code defer(() -> ofLines(reader))} can be typed as {@code Throwables.Iterator<String, Exception>}.
         * @return a Throwables.Iterator that is initialized on the first call to {@code hasNext()}, {@code next()},
         *         a positive {@code advance(long)}, or {@code count()}
         * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
         */
        public static <T, E extends Exception> Throwables.Iterator<T, E> defer(
                final java.util.function.Supplier<? extends Throwables.Iterator<? extends T, ? extends E>> iteratorSupplier) throws IllegalArgumentException {
            N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

            return new DeferredIterator<>(iteratorSupplier);
        }

        // Keep lifecycle wrappers static: anonymous classes can retain synthetic source/callback captures
        // even after their explicitly clearable fields have been nulled during close.
        private abstract static class SourceWrapper<T, E extends Throwable> extends Throwables.Iterator<T, E> {
            abstract Throwables.Iterator<?, ?> detach();

            @Override
            protected final void closeResourceInternal() {
                final Throwables.Iterator<?, ?> source = detachChain(detach());
                if (source != null) {
                    source.closeResource();
                }
            }

            // Detach before invoking any user cleanup, which can inspect or close an alias.
            // Leave the first non-wrapper to the caller so a concat can continue its own stack.
            static Throwables.Iterator<?, ?> detachChain(Throwables.Iterator<?, ?> source) {
                while (source instanceof SourceWrapper<?, ?> layer) {
                    if (!source.claimClose()) {
                        return null;
                    }
                    source = layer.detach();
                }
                return source;
            }
        }

        // Follow installed links only. A concat can still produce a valid prefix before a
        // cyclic suffix, so follow its current input only when a probe actually reenters it.
        private static boolean sourceCycle(final Throwables.Iterator<?, ?> target, Throwables.Iterator<?, ?> input) {
            if (input != target && input instanceof DeferredIterator<?, ?> deferred && deferred.iter == null) {
                return false;
            }
            Throwables.Iterator<?, ?> checkpoint = input;
            long interval = 1;
            long distance = 0;

            while (input != null) {
                if (input == target) {
                    return true;
                }
                if (input instanceof DeferredIterator<?, ?> deferred && !deferred.done) {
                    input = deferred.resolved == null ? deferred.iter : deferred.resolved;
                } else if (input instanceof TransformIterator<?, ?, ?> transform) {
                    input = transform.iter;
                } else if (target instanceof ConcatIterator<?, ?> && input instanceof ConcatIterator<?, ?> concat && !concat.ready) {
                    input = concat.cur;
                } else {
                    return false;
                }

                // A different active concat in the path can itself be cyclic. Brent's
                // doubling checkpoint detects it without allocating a visited set.
                if (input == checkpoint) {
                    return true;
                }
                if (++distance == interval) {
                    checkpoint = input;
                    interval *= 2;
                    distance = 0;
                }
            }
            return false;
        }

        private static final class DeferredIterator<T, E extends Exception> extends SourceWrapper<T, E> {
            private Throwables.Iterator<? extends T, ? extends E> iter = null;
            private java.util.function.Supplier<? extends Throwables.Iterator<? extends T, ? extends E>> supplier;
            private boolean done = false;
            private boolean isInitializing = false;
            private volatile boolean shared = false;
            private IllegalStateException recursiveFailure;
            private byte iterKind;
            private DeferredIterator<? extends T, ? extends E> resolved;

            private DeferredIterator(final java.util.function.Supplier<? extends Throwables.Iterator<? extends T, ? extends E>> supplier) {
                this.supplier = supplier;
            }

            // Retain direct ownership links so closing any middle alias still closes its input.
            // A successful lookup also caches the deepest owner, which sees every such close.
            private DeferredIterator<? extends T, ? extends E> inputOwner() {
                if (!(iter instanceof DeferredIterator<?, ?>)) {
                    return this;
                }
                if (resolved == null) {
                    return resolveChain();
                }
                return resolved.done ? null : resolved;
            }

            private DeferredIterator<? extends T, ? extends E> resolveChain() {
                DeferredIterator<? extends T, ? extends E> node = this;
                while (node.iter instanceof DeferredIterator<? extends T, ? extends E> inner) {
                    if (!inner.init()) {
                        // A supplier can close an already active parent while opening its source.
                        if (node.done) {
                            done = true;
                        }
                        return null;
                    }
                    if (inner.resolved != null) {
                        node = inner.resolved;
                        if (node.done) {
                            return null;
                        }
                        break;
                    }
                    node = inner;
                }

                // Cache only after every acquisition succeeded. Querying each intermediate
                // alias must not rescan the same tail. The end is a subtype of every owner
                // on this chain, by the bounds on the supplier of each link.
                for (DeferredIterator<?, ?> layer = this; layer != node && layer.resolved == null; layer = (DeferredIterator<?, ?>) layer.iter) {
                    layer.cacheOwner(node);
                }
                return node;
            }

            @SuppressWarnings("unchecked")
            private void cacheOwner(final DeferredIterator<?, ?> owner) {
                resolved = (DeferredIterator<? extends T, ? extends E>) owner;
            }

            private DeferredIterator<? extends T, ? extends E> resolve() {
                return init() ? inputOwner() : null;
            }

            private void exhaust(final DeferredIterator<?, ?> owner) {
                done = true;
                if (owner != null) {
                    owner.done = true;
                }
            }

            @Override
            Iterator<?, ? extends E> advanceWalkSource() {
                final DeferredIterator<? extends T, ? extends E> node = resolve();
                return node == null ? null : node.iter;
            }

            @Override
            boolean supportsFailureAtomicAdvance() throws E {
                final DeferredIterator<? extends T, ? extends E> node = resolve();
                return node != null && node.iter.supportsFailureAtomicAdvance();
            }

            @Override
            long remainingForCount() throws E {
                final DeferredIterator<? extends T, ? extends E> node = resolve();
                return node == null ? 0 : node.iter.remainingForCount();
            }

            @Override
            long tryCountCyclePrefix(final long skipped, final long limit) throws E {
                final DeferredIterator<? extends T, ? extends E> node = resolve();
                return node == null ? 0 : node.iter.tryCountCyclePrefix(skipped, limit);
            }

            @Override
            Throwables.Iterator<?, ?> markSharedAndNext() {
                shared = true;
                return iter;
            }

            @Override
            boolean countFitsInLong() throws E {
                final DeferredIterator<? extends T, ? extends E> node = resolve();
                return node == null || node.iter.countFitsInLong();
            }

            @Override
            public boolean hasNext() throws E {
                final DeferredIterator<? extends T, ? extends E> node = resolve();
                // Reentrant close also sets done. A failed probe leaves the iterator retryable.
                if (node == null || !node.iter.hasNext() || node.done) {
                    exhaust(node);
                    return false;
                }
                return true;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator is closed or has no remaining element
             * @throws E if creating or advancing the source iterator throws an exception
             */
            @Override
            public T next() throws NoSuchElementException, E {
                final DeferredIterator<? extends T, ? extends E> node = resolve();
                if (node == null) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return node.iter.next();
            }

            @Override
            public void advance(final long n) throws E {
                advanceReportingEnd(n);
            }

            @Override
            boolean advanceReportingEnd(final long n) throws E {
                if (n <= 0 || !init()) {
                    return false;
                }

                // Propagate the underlying iterator's end signal across gap skips (e.g., Seq.forEachPair).
                final DeferredIterator<? extends T, ? extends E> node = inputOwner();
                if (node == null) {
                    return done;
                }
                final Throwables.Iterator<? extends T, ? extends E> src = node.iter;
                if (node.iterKind == 0) {
                    node.iterKind = (byte) (advancesByNext(src) ? 1 : 2);
                }

                if ((node.iterKind == 1 ? src.walkReportingEnd(n) : src.advanceReportingEnd(n)) || node.done) {
                    exhaust(node);
                    return true;
                }
                return false;
            }

            @Override
            public long count() throws E {
                // Keep the source's bulk count. A close during that delegated call does not stop it.
                final DeferredIterator<? extends T, ? extends E> node = resolve();
                final long count = node == null ? 0 : node.iter.count();
                exhaust(node);
                return count;
            }

            @Override
            Throwables.Iterator<?, ?> detach() {
                done = true;
                supplier = null;
                resolved = null;
                final Throwables.Iterator<?, ?> source = iter;
                iter = null;
                return source;
            }

            private boolean init() {
                return !done && (iter != null || acquire());
            }

            @SuppressWarnings("removal")
            private boolean acquire() {
                if (isInitializing) {
                    if (recursiveFailure == null) {
                        recursiveFailure = new IllegalStateException("Recursive initialization of deferred iterator");
                    }
                    throw recursiveFailure;
                }

                isInitializing = true;
                try {
                    final Throwables.Iterator<? extends T, ? extends E> supplied = supplier.get();
                    if (supplied == null) {
                        throw recursiveFailure == null ? new IllegalStateException("Iterator supplier returned null") : recursiveFailure;
                    }
                    // A self-return does not reenter initialization, but would recurse forever during delegation.
                    if (supplied == this) {
                        throw recursiveFailure == null ? new IllegalStateException("Iterator supplier returned the deferred iterator itself")
                                : recursiveFailure;
                    }
                    if (!done && supplied instanceof SourceWrapper<?, ?> && sourceCycle(this, supplied)) {
                        // Closing a view of this owner would prevent retry, including when the
                        // supplier caught a recursive-access failure and then returned that view.
                        throw recursiveFailure == null ? new IllegalStateException("Cycle in deferred iterator sources") : recursiveFailure;
                    }
                    if (recursiveFailure != null) {
                        // Even if the supplier swallowed the recursive failure, its abandoned resource must be closed.
                        try {
                            supplied.closeResource();
                        } catch (final ThreadDeath | VirtualMachineError closeFailure) {
                            // Same rule as ObjIteratorEx.defer: a fatal close failure propagates and carries the recursive failure.
                            try {
                                ExceptionUtil.transferSuppressed(closeFailure, List.of(recursiveFailure));
                            } catch (final Throwable ignored) { //NOSONAR
                                // Recording context must not replace the fatal error, even if it runs out of memory.
                            }

                            throw closeFailure;
                        } catch (final Throwable failure) {
                            ExceptionUtil.transferSuppressed(recursiveFailure, List.of(failure));
                        }
                        throw recursiveFailure;
                    }
                    if (done) {
                        // The supplier can close the wrapper before returning a newly acquired resource.
                        supplied.closeResource();
                        return false;
                    }
                    iter = supplied;
                    supplier = null;
                    if (shared) {
                        markSharedChain(supplied);
                    }
                } finally {
                    isInitializing = false;
                    recursiveFailure = null;
                }
                return true;
            }
        }

        /**
         * Concatenates multiple iterators into a single iterator that iterates over all elements
         * from all the iterators in sequence.
         * Closing the returned iterator closes every supplied iterator, including iterators that have
         * not yet been reached. If multiple close operations fail, the first failure is rethrown after
         * all iterators have been closed and distinct later failures are attached as suppressed exceptions.
         * Source references are released after close, and the returned iterator is then exhausted. This also holds
         * when a source closes the returned iterator from inside its own {@code hasNext()}: the returned iterator
         * reports {@code false} instead of moving on to the next source.
         *
         * <p>When a source's {@code hasNext()} reads through this or a nested concatenation,
         * the outer check resumes at the position left by that read. A successful check is cached
         * until the matching read. Advancing a source directly bypasses this cache.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter1 = Throwables.Iterator.of("a", "b");
         * Throwables.Iterator<String, RuntimeException> iter2 = Throwables.Iterator.of("c", "d");
         * Throwables.Iterator<String, RuntimeException> combined = Throwables.Iterator.concat(iter1, iter2);
         * combined.next();  // returns "a"
         * combined.next();  // returns "b"
         * combined.next();  // returns "c"
         * combined.next();  // returns "d"
         * }</pre>
         *
         * @param <T> the type of elements returned by the iterators
         * @param <E> the type of exception that may be thrown
         * @param a the array of iterators to concatenate
         * @return a single iterator that iterates over all elements from all iterators in order,
         *         skipping {@code null} entries, or an empty iterator if {@code a} is {@code null} or empty
         */
        @SafeVarargs
        public static <T, E extends Exception> Throwables.Iterator<T, E> concat(final Throwables.Iterator<? extends T, ? extends E>... a) {
            if (N.isEmpty(a)) {
                return EMPTY;
            }

            return new ConcatIterator<>(Arrays.asList(a));
        }

        /**
         * Concatenates a collection of iterators into a single iterator that iterates over all elements
         * from all the iterators in sequence. The collection is snapshotted when this method is called.
         * A {@link java.util.Collections#nCopies(int, Object)} list or {@link Multiset} stores each run
         * of repeated references once. Each occurrence refers to the same cursor.
         * Closing the returned iterator closes every supplied iterator, including iterators that have
         * not yet been reached. If multiple close operations fail, the first failure is rethrown after
         * all iterators have been closed and distinct later failures are attached as suppressed exceptions.
         * Source references are released after close, and the returned iterator is then exhausted. This also holds
         * when a source closes the returned iterator from inside its own {@code hasNext()}: the returned iterator
         * reports {@code false} instead of moving on to the next source.
         *
         * <p>When a source's {@code hasNext()} reads through this or a nested concatenation,
         * the outer check resumes at the position left by that read. A successful check is cached
         * until the matching read. Advancing a source directly bypasses this cache.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<Throwables.Iterator<String, RuntimeException>> iterators = Arrays.asList(
         *     Throwables.Iterator.of("a", "b"),
         *     Throwables.Iterator.of("c", "d")
         * );
         * Throwables.Iterator<String, RuntimeException> combined = Throwables.Iterator.concat(iterators);
         * combined.next(); // returns "a"
         * }</pre>
         *
         * @param <T> the type of elements returned by the iterators
         * @param <E> the type of exception that may be thrown
         * @param c the collection of iterators to concatenate
         * @return a single iterator that iterates over all elements from all iterators in order,
         *         skipping {@code null} entries, or an empty iterator if the collection is {@code null} or empty
         */
        public static <T, E extends Exception> Throwables.Iterator<T, E> concat(final Collection<? extends Throwables.Iterator<? extends T, ? extends E>> c) {
            if (N.isEmpty(c)) {
                return Iterator.empty();
            }

            return new ConcatIterator<>(c);
        }

        private static final class ConcatIterator<T, E extends Throwable> extends Throwables.Iterator<T, E> {
            private InternalUtil.ConcatSources<Throwables.Iterator<? extends T, ? extends E>> sources;
            private final byte depth;
            private int closeIndex;
            private Throwables.Iterator<? extends T, ? extends E> cur;
            private boolean ready;
            private int probes;
            private boolean closed;
            // Only the outer traversal needs a path. Keeping it between calls avoids walking the entire
            // prefix again for every value of a long series of concat(previous, next) operations.
            private ArrayDeque<ConcatIterator<? extends T, ? extends E>> path;

            private ConcatIterator(final Collection<? extends Throwables.Iterator<? extends T, ? extends E>> inputs) {
                sources = new InternalUtil.ConcatSources<>(inputs);
                depth = branchDepth(sources);
            }

            // Adjacent concats share one iterative path. Only an intervening wrapper adds
            // another call. Consider every branch so switching sources cannot invalidate the bound.
            private static byte branchDepth(final List<? extends Throwables.Iterator<?, ?>> sources) {
                byte bound = 1;
                for (int i = 0; i < sources.size() && bound <= TransformIterator.MAX_DIRECT_DEPTH; i++) {
                    final Throwables.Iterator<?, ?> source = sources.get(i);
                    if (source instanceof DeferredIterator<?, ?>) {
                        return TransformIterator.MAX_DIRECT_DEPTH + 1;
                    }
                    if (source instanceof TransformIterator<?, ?, ?> layer) {
                        bound = (byte) Math.max(bound, TransformIterator.depthAfter(layer.depth));
                    } else if (source instanceof ConcatIterator<?, ?> nested) {
                        bound = (byte) Math.max(bound, nested.depth);
                    }
                }
                return bound;
            }

            private boolean selectSource() {
                while (cur == null && sources.hasInput()) {
                    cur = sources.get(sources.claimSlot());
                    // Only these built-ins remember exhaustion. A custom iterator can have observable
                    // hasNext() calls on later occurrences, so retain its full probe count.
                    if (sources.hasRepetitions() && (cur == EMPTY || cur instanceof SourceWrapper<?, ?> || cur instanceof ConcatIterator<?, ?>
                            || cur instanceof ArrayIterator<?, ?> || cur instanceof RepeatedIterator<?, ?>)) {
                        sources.skipRestOfRun();
                    }
                }
                return cur != null;
            }

            private ConcatIterator<? extends T, ? extends E> active() {
                return path == null || path.isEmpty() ? this : path.peek();
            }

            private boolean probeSource() throws E {
                beginProbe();
                try {
                    return endProbe(cur instanceof DeferredIterator<?, ?> ? TransformIterator.seek(cur) : cur.hasNext());
                } catch (final Throwable failure) {
                    cancelProbe();
                    throw failure;
                }
            }

            private void beginProbe() {
                // A nested read can advance the same leaf without changing its identity.
                // Completing a probe or closing this node invalidates any enclosing probe.
                if (probes != 0 && sourceCycle(this, cur)) {
                    throw new IllegalStateException("Cycle in deferred iterator sources");
                }
                probes++;
            }

            private void cancelProbe() {
                // A source can catch a failed nested check and still give a valid answer.
                if (probes != 0) {
                    probes--;
                }
            }

            private boolean endProbe(final boolean available) {
                if (probes == 0) {
                    return false;
                }
                probes = 0;

                if (available) {
                    ready = true;
                } else {
                    cur = null;
                }
                return available;
            }

            @Override
            public boolean hasNext() throws E {
                return nextNode() != null;
            }

            private ConcatIterator<? extends T, ? extends E> nextNode() throws E {
                ConcatIterator<? extends T, ? extends E> node;
                do {
                    // Even an unsuccessful nested read can have replaced the path.
                    node = nextSource();
                } while (node != null && !node.ready && !node.probeSource());
                return node;
            }

            private ConcatIterator<? extends T, ? extends E> nextSource() {
                ConcatIterator<? extends T, ? extends E> node = active();
                while (!closed) {
                    if (node.ready) {
                        return node;
                    }

                    if (node.closed || !node.selectSource()) {
                        if (node == this) {
                            path = null;
                            return null;
                        }

                        path.pop();
                        final ConcatIterator<? extends T, ? extends E> parent = active();
                        if (parent.cur == node) {
                            parent.cur = null;
                        }
                        node = parent;
                    } else if (node.cur instanceof ConcatIterator<? extends T, ? extends E> nested) {
                        if (path == null) {
                            path = new ArrayDeque<>();
                        }
                        // The cursor and any successful probe live on the nodes themselves.
                        nested.path = null;
                        path.push(nested);
                        node = nested;
                    } else {
                        return node;
                    }
                }
                return null;
            }

            /**
             * {@inheritDoc}
             * @throws E if advancing the source iterator or evaluating an intermediate operation throws an exception
             * @throws NoSuchElementException if this iterator is closed or has no remaining element
             */
            @Override
            public T next() throws E, NoSuchElementException {
                final Throwables.Iterator<? extends T, ? extends E> source = takeSource();
                return source instanceof DeferredIterator<?, ?> ? MappingIterator.read(source) : source.next();
            }

            private Throwables.Iterator<? extends T, ? extends E> takeSource() throws E {
                final ConcatIterator<? extends T, ? extends E> node = nextNode();
                if (node == null) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                node.ready = false;
                return node.cur;
            }

            private void beginClose() {
                closed = true;
                probes = 0;
                ready = false;
                cur = null;
                path = null;
            }

            @Override
            protected void closeResourceInternal() {
                beginClose();
                ArrayDeque<ConcatIterator<?, ?>> parents = null;
                ConcatIterator<?, ?> node = this;
                Throwable failure = null;
                List<Throwable> additionalFailures = null;

                while (true) {
                    if (node.closeIndex == node.sources.size()) {
                        node.sources = null;
                        if (parents == null || parents.isEmpty()) {
                            break;
                        }
                        node = parents.pop();
                        continue;
                    }

                    final Throwables.Iterator<?, ?> source = SourceWrapper.detachChain(node.sources.releaseAll(node.closeIndex++));
                    if (source instanceof ConcatIterator<?, ?> nested) {
                        // Claim a nested iterator before entering it, just as closeResource() would.
                        // This also makes duplicate references and reentrant closes harmless.
                        if (source.claimClose()) {
                            if (parents == null) {
                                parents = new ArrayDeque<>();
                            }
                            parents.push(node);
                            node = nested;
                            node.beginClose();
                        }
                    } else if (source != null) {
                        try {
                            source.closeResource();
                        } catch (final Throwable e) {
                            if (failure == null) {
                                failure = e;
                            } else if (failure != e) {
                                if (additionalFailures == null) {
                                    additionalFailures = new ArrayList<>(2);
                                }
                                additionalFailures.add(e);
                            }
                        }
                    }
                }

                // Separate resources can throw the same instance or one already attached to
                // the first failure. Merge once in encounter order, comparing by identity.
                if (additionalFailures != null) {
                    ExceptionUtil.transferSuppressed(failure, additionalFailures);
                }

                // Rethrow RuntimeException/Error directly so UndeclaredThrowableException and attached
                // suppressed close failures are not lost by ExceptionUtil.toRuntimeException unwrapping.
                if (failure instanceof RuntimeException runtimeEx) {
                    throw runtimeEx;
                } else if (failure instanceof Error error) {
                    throw error;
                } else if (failure != null) {
                    throw ExceptionUtil.convert(failure, true, true, ExceptionUtil.WrapperSuppression.ALWAYS);
                }
            }
        }

        /**
         * Returns an iterator that reads lines from the specified Reader.
         * The iterator wraps the reader in a {@link BufferedReader} if necessary.
         * Closing the iterator leaves it exhausted, including when a reader callback closes it while a line
         * is being read. A line returned by that callback after closing is discarded.
         * When the callback closes the iterator on the reading thread, the reader closes after
         * the current read returns or throws. If both operations fail, the close failure is
         * suppressed on the read failure.
         *
         * <p>If the reader calls {@code hasNext()} or {@code next()} on the same open iterator while
         * reading a line, the nested call throws {@link IllegalStateException}.</p>
         *
         * <p>This iterator owns its reader. Call {@link #closeResource()} explicitly even after reaching
         * the end of the input. An {@link IOException} during close is converted to a runtime exception.
         * A close failure thrown from a {@code finally} block can replace an earlier read failure.
         * The example below preserves both failures in the same order as try-with-resources.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, IOException> lines = Throwables.Iterator.ofLines(new FileReader("file.txt"));
         * try {
         *     while (lines.hasNext()) {
         *         System.out.println(lines.next());
         *     }
         * } catch (Throwable primary) {
         *     try {
         *         lines.closeResource();
         *     } catch (Throwable closeFailure) {
         *         if (closeFailure != primary) {
         *             primary.addSuppressed(closeFailure);
         *         }
         *     }
         *
         *     throw primary;
         * }
         *
         * lines.closeResource();   // normal completion: a close failure is the only exception, so it stands
         * }</pre>
         *
         * @param reader the Reader to read lines from
         * @return an iterator over the lines in the reader, or an empty iterator if the reader is null
         */
        public static Throwables.Iterator<String, IOException> ofLines(final Reader reader) {
            if (reader == null) {
                return empty();
            }

            return new InternalUtil.LineIterator(reader);
        }

        /**
         * Returns {@code true} if the iterator has more elements to iterate over.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<Integer, RuntimeException> iter = Throwables.Iterator.of(1, 2);
         * iter.hasNext(); // returns true
         * iter.next();
         * iter.next();
         * iter.hasNext();               // returns false
         *
         * Throwables.Iterator<String, RuntimeException> none = Throwables.Iterator.empty();
         * none.hasNext();   // returns false
         * }</pre>
         *
         * @return {@code true} if there are more elements, {@code false} otherwise
         * @throws E if the iterator implementation throws while determining whether another element is available
         */
        public abstract boolean hasNext() throws E;

        /**
         * Returns the next element in the iteration.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("a", "b");
         * iter.next();  // returns "a"
         * iter.next();  // returns "b"
         * iter.next();  // throws NoSuchElementException (no more elements)
         * }</pre>
         *
         * @return the next element in the iteration
         * @throws NoSuchElementException if there are no more elements
         * @throws E if the iterator implementation throws while retrieving the next element
         */
        public abstract T next() throws NoSuchElementException, E;

        /**
         * Advances the iterator by skipping the specified number of elements.
         * If {@code n} is greater than the number of remaining elements, the iterator will be
         * positioned at the end. If {@code n} is zero or negative, this method has no effect.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<Integer, RuntimeException> iter = Throwables.Iterator.of(1, 2, 3, 4, 5);
         * iter.advance(2);  // skips 1 and 2
         * iter.next();      // returns 3
         *
         * iter.advance(10);  // skips past the end (only 4, 5 remained)
         * iter.hasNext();    // returns false
         *
         * Throwables.Iterator<Integer, RuntimeException> unmoved = Throwables.Iterator.of(1, 2, 3);
         * unmoved.advance(0);  // no-op
         * unmoved.next();      // still returns 1
         * }</pre>
         *
         * @param n the number of elements to skip; no-op if zero or negative
         * @throws E if {@code n} is positive and checking for or retrieving an element to skip throws
         */
        public void advance(final long n) throws E {
            walkReportingEnd(n);
        }

        /**
         * Returns the count of remaining elements in the iterator.
         * This method will consume all remaining elements in the iterator.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<Integer, RuntimeException> iter = Throwables.Iterator.of(10, 20, 30);
         * iter.count(); // returns 3 (and consumes all elements)
         *
         * Throwables.Iterator<Integer, RuntimeException> iter2 = Throwables.Iterator.of(10, 20, 30);
         * iter2.next();   // consumes 10
         * iter2.count();  // returns 2 (counts only the remaining elements)
         * }</pre>
         *
         * @return the number of remaining elements
         * @throws E if checking for or retrieving a remaining element while counting throws
         */
        public long count() throws E {
            long result = 0;

            while (hasNext()) {
                next();
                result++;
            }

            return result;
        }

        /** Whether {@link #closeResource()} has already been invoked. */
        private boolean isClosed = false;

        /**
         * Closes this iterator and releases any resources associated with it.
         * If the iterator is already closed, this method has no effect.
         * This method calls closeResourceInternal() which can be overridden by subclasses
         * to perform specific cleanup operations.
         *
         * @throws RuntimeException if releasing an underlying resource fails (checked exceptions are converted to RuntimeException)
         */
        public final void closeResource() throws RuntimeException {
            if (claimClose()) {
                closeResourceInternal();
            }
        }

        private boolean claimClose() {
            if (isClosed) {
                return false;
            }

            isClosed = true;
            return true;
        }

        /**
         * Releases any resources held by this iterator. Called by {@link #closeResource()} exactly once.
         * Subclasses should override this method to perform specific cleanup, such as closing
         * underlying streams or readers. The default implementation does nothing.
         */
        @Internal
        protected void closeResourceInternal() {

        }

        /**
         * Returns a new iterator that contains only elements matching the specified predicate.
         * Elements that do not satisfy the predicate will be skipped. Once the source reports exhaustion,
         * the predicate is released and the source is no longer polled.
         * Closing the returned iterator closes this source iterator, releases its buffered element and
         * callback references, and leaves the returned iterator exhausted. This also holds when the predicate or
         * the source closes the returned iterator while it is searching for the next match: the search stops, the
         * element being tested is dropped (even if the predicate accepts it) and {@code hasNext()} returns
         * {@code false}.
         *
         * <p>Reading the returned iterator recursively while a source or predicate is selecting
         * its next match throws {@link IllegalStateException}. Earlier views can still be read
         * once their own selection has completed.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<Integer, RuntimeException> iter = Throwables.Iterator.of(1, 2, 3, 4, 5);
         * Throwables.Iterator<Integer, RuntimeException> even = iter.filter(x -> x % 2 == 0);
         * even.next();  // returns 2
         * even.next();  // returns 4
         * }</pre>
         *
         * @param predicate the predicate to test each element; it may throw any subtype of {@code E}
         * @return a new iterator containing only elements that satisfy the predicate; exceptions thrown
         *         by the predicate propagate from the returned iterator's {@code hasNext()}/{@code next()} calls
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         */
        public Throwables.Iterator<T, E> filter(final Throwables.Predicate<? super T, ? extends E> predicate) throws IllegalArgumentException {
            N.checkArgNotNull(predicate, cs.predicate);

            return new FilteringIterator<>(this, predicate);
        }

        // Each view retains its own buffer and callback. Bound call depth without fusing
        // adjacent views, which callers can still advance or close independently.
        private abstract static class TransformIterator<T, U, E extends Throwable> extends SourceWrapper<U, E> {
            static final byte MAX_DIRECT_DEPTH = ImmutableIterator.FilterStage.MAX_DIRECT_DEPTH;
            byte depth;
            Throwables.Iterator<T, E> iter;

            TransformIterator(final Throwables.Iterator<T, E> iter) {
                this.iter = iter;
                depth = iter instanceof TransformIterator<?, ?, ?> previous ? depthAfter(previous.depth) : initialDepth(iter);
            }

            // A deferred supplier can reveal more transforms. A concat already accounts for
            // all its branches, including those that haven't yet been traversed.
            static byte initialDepth(final Throwables.Iterator<?, ?> iter) {
                if (iter instanceof ConcatIterator<?, ?> concat) {
                    return depthAfter(concat.depth);
                }
                return iter instanceof DeferredIterator<?, ?> ? (byte) (MAX_DIRECT_DEPTH + 1) : 1;
            }

            static byte depthAfter(final byte previous) {
                return (byte) Math.min(MAX_DIRECT_DEPTH + 1, previous + 1);
            }

            abstract void release();

            @Override
            final Throwables.Iterator<?, ?> detach() {
                final Throwables.Iterator<?, ?> source = iter;
                iter = null;
                release();
                return source;
            }

            // Keep the high-water mark so Objectory can discard oversized buffers and
            // reuse small ones. Popping all elements would cause an empty list to be trimmed.
            private static <E extends Throwable> void push(final List<Throwables.Iterator<?, E>> stack, final int index, final Throwables.Iterator<?, E> view) {
                if (index == stack.size()) {
                    stack.add(view);
                } else {
                    stack.set(index, view);
                }
            }

            // Probe through a mixed chain without giving each wrapper its own call frame. A
            // concatenation needs two return addresses: the traversal with the path, and the
            // current leaf whose answer may be invalidated by a nested read.
            @SuppressWarnings({ "unchecked", "deprecation" })
            static <E extends Throwable> boolean seek(final Throwables.Iterator<?, E> start) throws E {
                final List<Throwables.Iterator<?, E>> pending = Objectory.createList();
                int size = 0;
                Throwables.Iterator<?, E> input = start;
                boolean inferDepth = start instanceof TransformIterator<?, ?, ?>;
                try {
                    retry: while (true) {
                        boolean available;
                        if (input instanceof DeferredIterator<?, ?> deferred) {
                            final DeferredIterator<?, ?> owner = deferred.resolve();
                            if (owner != null) {
                                push(pending, size++, input);
                                // Suppliers and concat branches can narrow the exception type.
                                input = (Throwables.Iterator<?, E>) owner.iter;
                                continue;
                            }
                            deferred.done = true;
                            available = false;
                        } else if (input instanceof ConcatIterator<?, ?> concat) {
                            inferDepth = false;
                            final ConcatIterator<?, ?> node = concat.nextSource();
                            if (node != null && !node.ready) {
                                node.beginProbe();
                                push(pending, size++, input);
                                push(pending, size++, (Throwables.Iterator<?, E>) node);
                                input = (Throwables.Iterator<?, E>) node.cur;
                                continue;
                            }
                            available = node != null;
                        } else if (input instanceof TransformIterator<?, ?, E> layer && layer.depth > MAX_DIRECT_DEPTH) {
                            if (input instanceof FilteringIterator<?, E> filter) {
                                if (!filter.nextReady && filter.predicateRef != null) {
                                    ImmutableIterator.checkSelection(filter.selecting);
                                    filter.selecting = true;
                                    push(pending, size++, input);
                                    input = filter.iter;
                                    continue;
                                }
                                available = filter.nextReady;
                            } else if (((MappingIterator<?, ?, E>) layer).mapperRef != null) {
                                push(pending, size++, input);
                                input = layer.iter;
                                continue;
                            } else {
                                available = false;
                            }
                        } else {
                            // After suppliers resolve, a short fixed chain can use direct calls.
                            if (inferDepth) {
                                final int levels = size + (input instanceof TransformIterator<?, ?, ?> layer ? layer.depth : 0);
                                if (levels <= MAX_DIRECT_DEPTH) {
                                    ((TransformIterator<?, ?, ?>) start).depth = (byte) levels;
                                }
                                inferDepth = false;
                            }
                            available = input.hasNext();
                        }

                        while (size > 0) {
                            final Throwables.Iterator<?, E> view = pending.get(size - 1);
                            if (view instanceof FilteringIterator<?, E> filter) {
                                if (!available) {
                                    filter.release();
                                } else if (!filter.selectNext()) {
                                    if (filter.predicateRef != null) {
                                        // The predicate can itself prefetch an earlier view.
                                        input = filter.iter;
                                        continue retry;
                                    }
                                    available = false;
                                }
                                filter.selecting = false;
                            } else if (view instanceof MappingIterator<?, ?, E> mapper) {
                                if (!available) {
                                    mapper.release();
                                }
                                available = mapper.mapperRef != null;
                            } else if (view instanceof DeferredIterator<?, ?> deferred) {
                                if (!available || deferred.done || (deferred.resolved != null && deferred.resolved.done)) {
                                    deferred.exhaust(deferred.resolved);
                                    available = false;
                                }
                            } else {
                                size -= 2;
                                input = pending.get(size);
                                if (!((ConcatIterator<?, ?>) view).endProbe(available)) {
                                    continue retry;
                                }
                                continue;
                            }
                            size--;
                        }
                        return available;
                    }
                } finally {
                    // Only outstanding probes belong to this call. A nested failure can be caught
                    // by a source that still intends to return a valid answer to the caller.
                    while (size > 0) {
                        final Throwables.Iterator<?, E> view = pending.get(--size);
                        if (view instanceof FilteringIterator<?, E> filter) {
                            filter.selecting = false;
                        } else if (view instanceof ConcatIterator<?, ?> node) {
                            node.cancelProbe();
                            size--;
                        }
                    }
                    Objectory.recycle(pending);
                }
            }
        }

        private static final class FilteringIterator<T, E extends Throwable> extends TransformIterator<T, T, E> {
            private Throwables.Predicate<? super T, ? extends E> predicateRef;
            private T next;
            private boolean nextReady;
            private boolean selecting;

            private FilteringIterator(final Throwables.Iterator<T, E> iter, final Throwables.Predicate<? super T, ? extends E> predicate) {
                super(iter);
                predicateRef = predicate;
            }

            @Override
            public boolean hasNext() throws E {
                if (nextReady || predicateRef == null) {
                    return nextReady;
                }
                if (depth > MAX_DIRECT_DEPTH) {
                    return seek(this);
                }

                ImmutableIterator.checkSelection(selecting);
                selecting = true;
                try {
                    do {
                        if (!iter.hasNext()) {
                            predicateRef = null;
                            return false;
                        }
                        if (selectNext()) {
                            return true;
                        }
                    } while (predicateRef != null);
                    return false;
                } finally {
                    selecting = false;
                }
            }

            private boolean selectNext() throws E {
                // Closing from hasNext(), next() or the predicate must discard this candidate.
                if (predicateRef != null) {
                    final T candidate = iter.next();
                    if (predicateRef != null && predicateRef.test(candidate) && predicateRef != null) {
                        next = candidate;
                        nextReady = true;
                        return true;
                    }
                }
                return false;
            }

            /**
             * {@inheritDoc}
             * @throws E if advancing the source iterator or evaluating an intermediate operation throws an exception
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws E, NoSuchElementException {
                if (!nextReady && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T result = next;
                next = null;
                nextReady = false;
                return result;
            }

            @Override
            void release() {
                next = null;
                nextReady = false;
                predicateRef = null;
            }
        }

        /**
         * Returns a new iterator that applies the specified mapping function to each element.
         * After {@code hasNext()} returns {@code false}, the mapper is released and the source is no longer polled.
         * Closing the returned iterator closes this source iterator, releases its callback and source
         * references, and leaves the returned iterator exhausted. If the mapper closes the returned iterator, the
         * value it returns is still returned by that {@code next()} call; the iterator is exhausted afterwards. If this
         * source closes the returned iterator during {@code hasNext()} or {@code next()}, the returned iterator
         * immediately reports exhaustion ({@code hasNext()} returns {@code false}; {@code next()} drops the unmapped
         * element without invoking {@code mapper} and throws {@link NoSuchElementException}).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("1", "2", "3");
         * Throwables.Iterator<Integer, RuntimeException> ints = iter.map(Integer::parseInt);
         * ints.next();  // returns 1
         * ints.next();  // returns 2
         * }</pre>
         *
         * @param <U> the type of elements returned by the new iterator
         * @param mapper the function to apply to each element; it may return any subtype of {@code U} and throw any
         *        subtype of {@code E}
         * @return a new iterator with the mapping function applied to each element; exceptions thrown
         *         by the mapper propagate from the returned iterator's {@code next()} calls
         * @throws IllegalArgumentException if {@code mapper} is {@code null}.
         */
        public <U> Throwables.Iterator<U, E> map(final Throwables.Function<? super T, ? extends U, ? extends E> mapper) throws IllegalArgumentException {
            N.checkArgNotNull(mapper, cs.mapper);

            return new MappingIterator<>(this, mapper);
        }

        private static final class MappingIterator<T, U, E extends Throwable> extends TransformIterator<T, U, E> {
            private final byte mapDepth;
            private Throwables.Function<? super T, ? extends U, ? extends E> mapperRef;

            private MappingIterator(final Throwables.Iterator<T, E> iter, final Throwables.Function<? super T, ? extends U, ? extends E> mapper) {
                super(iter);
                mapDepth = iter instanceof MappingIterator<?, ?, ?> previous ? depthAfter(previous.mapDepth) : initialDepth(iter);
                mapperRef = mapper;
            }

            @Override
            public boolean hasNext() throws E {
                if (mapperRef == null) {
                    return false;
                }
                if (depth > MAX_DIRECT_DEPTH) {
                    return seek(this);
                }

                // Keep the source available for closeResource(), but release the mapper immediately at EOF.
                if (!iter.hasNext()) {
                    mapperRef = null;
                }

                return mapperRef != null;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator is closed or has no remaining element
             * @throws E if advancing the source iterator or applying the mapper throws an exception
             */
            @Override
            public U next() throws NoSuchElementException, E {
                if (mapperRef == null) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return depth > MAX_DIRECT_DEPTH && mapDepth > MAX_DIRECT_DEPTH ? read(this) : apply(iter.next());
            }

            private U apply(final T value) throws E {
                // The source can close this wrapper from inside next().
                if (mapperRef == null) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return mapperRef.apply(value);
            }

            // A direct next() must not add a probe. A preceding filter either has a buffered
            // value or searches for its own first match, independently of these mappers.
            @SuppressWarnings({ "unchecked", "deprecation" })
            private static <U, E extends Throwable> U read(final Throwables.Iterator<? extends U, E> source) throws E {
                // Save one entry per block of maps. A concat ends the block because an
                // alias can change its active branch before the mappers run.
                List<MappingIterator<?, ?, E>> waiting = null;
                MappingIterator<?, ?, E> block = null;
                int count = 0;
                boolean crossedConcat = false;
                try {
                    Throwables.Iterator<?, E> input = source;
                    while (true) {
                        if (input instanceof DeferredIterator<?, ?> deferred) {
                            final DeferredIterator<?, ?> owner = deferred.resolve();
                            if (owner == null) {
                                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                            }
                            input = (Throwables.Iterator<?, E>) owner.iter;
                            continue;
                        }
                        if (input instanceof ConcatIterator<?, E> concat) {
                            input = (Throwables.Iterator<?, E>) concat.takeSource();
                            crossedConcat = true;
                            continue;
                        }
                        if (!(input instanceof MappingIterator<?, ?, E> mapper) || mapper.mapDepth <= MAX_DIRECT_DEPTH) {
                            break;
                        }
                        if (mapper.mapperRef == null) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }
                        if (count == MAX_DIRECT_DEPTH || crossedConcat && count > 0) {
                            if (waiting == null) {
                                waiting = Objectory.createList();
                            }
                            waiting.add(block);
                            count = 0;
                        }
                        if (count == 0) {
                            block = mapper;
                        }
                        crossedConcat = false;
                        count++;
                        input = mapper.iter;
                    }

                    Object value = input.next();
                    if (block != null) {
                        value = block.applyBlock(value, count);
                    }
                    if (waiting != null) {
                        for (int i = waiting.size() - 1; i >= 0; i--) {
                            value = waiting.get(i).applyBlock(value, MAX_DIRECT_DEPTH);
                        }
                    }
                    return (U) value;
                } finally {
                    if (waiting != null) {
                        Objectory.recycle(waiting);
                    }
                }
            }

            @SuppressWarnings("unchecked")
            private U applyBlock(final Object value, final int count) throws E {
                if (mapperRef == null) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                if (count == 1) {
                    return apply((T) value);
                }
                Throwables.Iterator<?, ?> previous = iter;
                if (previous instanceof DeferredIterator<?, ?> deferred) {
                    previous = deferred.resolved == null ? deferred.iter : deferred.resolved.iter;
                }
                if (previous instanceof ConcatIterator<?, ?>) {
                    return apply((T) value);
                }
                if (previous == null) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return apply((T) ((MappingIterator<?, ?, E>) previous).applyBlock(value, count - 1));
            }

            @Override
            void release() {
                mapperRef = null;
            }
        }

        /**
         * Returns the first element from this iterator wrapped in a {@code Nullable}.
         * If the iterator is empty, returns an empty {@code Nullable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("a", "b", "c");
         * Nullable<String> first = iter.first(); // returns Nullable.of("a")
         * }</pre>
         *
         * @return a {@code Nullable} containing the first element if present, otherwise an empty Nullable
         * @throws E if checking for or retrieving the first remaining element throws
         */
        public Nullable<T> first() throws E {
            if (hasNext()) {
                return Nullable.of(next());
            } else {
                return Nullable.empty();
            }
        }

        /**
         * Returns the first {@code non-null} element from this iterator wrapped in an Optional.
         * If no {@code non-null} element is found or the iterator is empty, returns an empty Optional.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of(null, "b", "c");
         * u.Optional<String> first = iter.firstNonNull(); // returns Optional.of("b")
         * }</pre>
         *
         * @return an Optional containing the first {@code non-null} element if present, otherwise an empty Optional
         * @throws E if checking for or retrieving an element while searching for the first non-null value throws
         */
        public u.Optional<T> firstNonNull() throws E {
            T next = null;

            while (hasNext()) {
                next = next();

                if (next != null) {
                    return u.Optional.of(next);
                }
            }

            return u.Optional.empty();
        }

        /**
         * Returns the last element from this iterator wrapped in a {@code Nullable}.
         * This method will consume all elements in the iterator.
         * If the iterator is empty, returns an empty {@code Nullable}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("a", "b", "c");
         * Nullable<String> last = iter.last(); // returns Nullable.of("c")
         * }</pre>
         *
         * @return a {@code Nullable} containing the last element if present, otherwise an empty Nullable
         * @throws E if checking for or retrieving a remaining element while finding the last value throws
         */
        public Nullable<T> last() throws E {
            if (hasNext()) {
                T next = next();

                while (hasNext()) {
                    next = next();
                }

                return Nullable.of(next);
            } else {
                return Nullable.empty();
            }
        }

        /**
         * Returns an array containing all remaining elements in this iterator.
         * This method will consume all remaining elements.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("a", "b");
         * Object[] arr = iter.toArray(); // returns ["a", "b"]
         * }</pre>
         *
         * @return an array containing all remaining elements
         * @throws E if checking for or retrieving a remaining element throws
         */
        public Object[] toArray() throws E {
            return toArray(N.EMPTY_OBJECT_ARRAY);
        }

        /**
         * Returns an array containing all remaining elements in this iterator.
         * If the specified array is large enough, the elements are stored in it; following the
         * {@link Collection#toArray(Object[])} contract, if it has room to spare, the element immediately after the
         * last stored element is set to {@code null} and the later elements are left untouched.
         * Otherwise, a new array of the same runtime component type is created.
         * This method will consume all remaining elements.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("a", "b");
         * String[] arr = iter.toArray(new String[0]); // returns ["a", "b"]
         *
         * String[] big = {"x", "x", "x", "x"};
         * Throwables.Iterator.of("a", "b").toArray(big);   // returns big, now ["a", "b", null, "x"]
         * }</pre>
         *
         * @param <A> the component type of the array
         * @param a the array into which the elements are to be stored, if it is big enough
         * @return an array containing all remaining elements
         * @throws IllegalArgumentException if {@code a} is {@code null}; validation occurs before this iterator is
         *         consumed.
         * @throws E if checking for or retrieving a remaining element throws
         * @throws ArrayStoreException if a remaining element cannot be stored in the runtime component type of {@code a}
         */
        public <A> A[] toArray(final A[] a) throws IllegalArgumentException, E, ArrayStoreException {
            N.checkArgNotNull(a, cs.a);

            return toList().toArray(a);
        }

        /**
         * Consumes the remaining elements and returns them in traversal order in a new, modifiable list.
         * Overrides must provide an independent, modifiable list even when the iterator is exhausted.
         * {@link Seq#toList()} may return this list directly.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("a", "b", "c");
         * List<String> list = iter.toList(); // returns ["a", "b", "c"]
         * }</pre>
         *
         * @return a new, modifiable list containing all remaining elements
         * @throws E if checking for or retrieving a remaining element throws
         */
        public List<T> toList() throws E {
            final List<T> list = new ArrayList<>();

            while (hasNext()) {
                list.add(next());
            }

            return list;
        }

        /**
         * Performs the given action for each remaining element in this iterator.
         * This method will consume all remaining elements.
         *
         * <p><b>Naming note:</b> this is the JDK-cased {@code forEachRemaining} that takes an unchecked
         * {@code java.util.function.Consumer}. Its case-twin {@link #foreachRemaining(Throwables.Consumer)}
         * (all-lowercase {@code foreach}) takes a checked {@link Throwables.Consumer} instead; the two
         * differ only by the capital {@code E}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("a", "b", "c");
         * iter.forEachRemaining(System.out::println); // prints a b c
         * }</pre>
         *
         * @param action the action to be performed for each element
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if checking for or retrieving a remaining element throws
         * @see #foreachRemaining(Throwables.Consumer)
         */
        public void forEachRemaining(final java.util.function.Consumer<? super T> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action); // NOSONAR

            while (hasNext()) {
                action.accept(next());
            }
        }

        /**
         * Performs the given action for each remaining element in this iterator.
         * This method will consume all remaining elements.
         *
         * <p><b>Naming note:</b> the all-lowercase {@code foreach} spelling marks the library variant
         * that accepts a checked {@link Throwables.Consumer}. It differs only by one letter's case from
         * the JDK-cased {@link #forEachRemaining(java.util.function.Consumer)}, which takes an unchecked
         * {@code java.util.function.Consumer}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<String> collected = new ArrayList<>();
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("x", "y", "z");
         * iter.foreachRemaining(collected::add); // collected becomes [x, y, z]
         *
         * List<String> rest = new ArrayList<>();
         * Throwables.Iterator<String, RuntimeException> iter2 = Throwables.Iterator.of("x", "y", "z");
         * iter2.next();                       // consumes "x"
         * iter2.foreachRemaining(rest::add);  // rest becomes [y, z]
         * }</pre>
         *
         * @param <E2> the type of exception that the action may throw
         * @param action the action to be performed for each element
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if checking for or retrieving a remaining element throws
         * @throws E2 if the action throws an exception
         * @see #forEachRemaining(java.util.function.Consumer)
         * @see #foreachIndexed(Throwables.IntObjConsumer)
         */
        public <E2 extends Throwable> void foreachRemaining(final Throwables.Consumer<? super T, E2> action) throws IllegalArgumentException, E, E2 {
            N.checkArgNotNull(action, cs.action); // NOSONAR

            while (hasNext()) {
                action.accept(next());
            }
        }

        /**
         * Performs the given action for each remaining element in this iterator,
         * providing both the element and its index (starting from 0).
         * This method will consume all remaining elements.
         *
         * <p><b>Naming note:</b> like {@link #foreachRemaining(Throwables.Consumer)}, the all-lowercase
         * {@code foreach} spelling marks a library variant that accepts a checked action; there is no
         * JDK-cased {@code forEachIndexed} counterpart.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<String> collected = new ArrayList<>();
         * Throwables.Iterator<String, RuntimeException> iter = Throwables.Iterator.of("x", "y", "z");
         * // action receives (index, element): the int index comes first
         * iter.foreachIndexed((idx, val) -> collected.add(idx + "=" + val)); // collected becomes [0=x, 1=y, 2=z]
         * }</pre>
         *
         * @param <E2> the type of exception that the action may throw
         * @param action the action to be performed for each element with its index
         * @throws IllegalArgumentException if {@code action} is {@code null}.
         * @throws E if checking for or retrieving the next element fails
         * @throws IllegalStateException if the iterator holds more elements than an {@code int} index can address,
         *         that is more than {@code Integer.MAX_VALUE + 1} of them (indices {@code 0 .. Integer.MAX_VALUE}
         *         are all delivered first). {@link Seq#forEachIndexed(Throwables.IntObjConsumer)} enforces the same
         *         limit but reports it as an {@link ArithmeticException}
         * @throws E2 if the action throws an exception
         * @see #foreachRemaining(Throwables.Consumer)
         * @see Seq#forEachIndexed(Throwables.IntObjConsumer)
         */
        public <E2 extends Throwable> void foreachIndexed(final Throwables.IntObjConsumer<? super T, E2> action)
                throws IllegalArgumentException, E, IllegalStateException, E2 {
            N.checkArgNotNull(action, cs.action);

            int idx = 0;

            while (hasNext()) {
                if (idx < 0) {
                    throw new IllegalStateException("Index overflow: iterator has more elements than an int index can address");
                }
                action.accept(idx++, next());
            }
        }
    }

    /**
     * Represents an operation that takes no arguments and returns no result, and that may throw
     * a checked exception of type {@code E}. This is the exception-throwing equivalent of
     * {@link java.lang.Runnable}.
     *
     * @param <E> the type of exception that may be thrown
     * @see java.lang.Runnable
     */
    @FunctionalInterface
    public interface Runnable<E extends Throwable> {

        /**
         * Executes this runnable operation.
         *
         * @throws E if the task implementation throws while executing its action
         */
        void run() throws E;

        /**
         * Returns a {@code com.landawn.abacus.util.function.Runnable} (a {@code java.lang.Runnable}) that wraps this Throwables.Runnable.
         * Any checked exception - and any {@link Error} - thrown by this runnable is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * @return a {@code com.landawn.abacus.util.function.Runnable} that executes this runnable and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        default com.landawn.abacus.util.function.Runnable unchecked() {
            return () -> {
                try {
                    run();
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents a task that returns a result and may throw a checked exception of type {@code E}.
     * This is the exception-typed equivalent of {@link java.util.concurrent.Callable}.
     *
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     * @see java.util.concurrent.Callable
     */
    @FunctionalInterface
    public interface Callable<R, E extends Throwable> {

        /**
         * Computes a result.
         *
         * @return the computed result
         * @throws E if the callable implementation throws while computing its result
         */
        R call() throws E;

        /**
         * Returns a {@code com.landawn.abacus.util.function.Callable} (a {@code java.util.concurrent.Callable}) that wraps this Throwables.Callable.
         * Any checked exception - and any {@link Error} - thrown by this callable is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * @return a {@code com.landawn.abacus.util.function.Callable} that executes this callable and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        default com.landawn.abacus.util.function.Callable<R> unchecked() {
            return () -> {
                try {
                    return call();
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents a supplier of results that may throw a checked exception of type {@code E}.
     * This is the exception-throwing equivalent of {@link java.util.function.Supplier}.
     *
     * @param <T> the type of the value supplied
     * @param <E> the type of exception that may be thrown
     * @see java.util.function.Supplier
     */
    @FunctionalInterface
    public interface Supplier<T, E extends Throwable> {

        /**
         * Gets a result.
         *
         * @return the supplied value
         * @throws E if the supplier implementation throws while producing the requested value
         */
        T get() throws E;

        /**
         * Returns a {@code com.landawn.abacus.util.function.Supplier} (a {@code java.util.function.Supplier}) that wraps this Throwables.Supplier.
         * Any checked exception - and any {@link Error} - thrown by this supplier is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * @return a {@code com.landawn.abacus.util.function.Supplier} that executes this supplier and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        default com.landawn.abacus.util.function.Supplier<T> unchecked() {
            return () -> {
                try {
                    return get();
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents a supplier of {@code boolean}-valued results that may throw a checked exception
     * of type {@code E}. This is the {@code boolean}-producing primitive specialization of
     * {@link Supplier}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface BooleanSupplier<E extends Throwable> {

        /**
         * Returns a boolean result from this supplier.
         * Implementations may throw a checked exception while computing the result.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Throwables.BooleanSupplier<Exception> supplier = () -> true;
         * boolean result = supplier.getAsBoolean();
         * }</pre>
         *
         * @return the supplied boolean result
         * @throws E if the supplier implementation throws while producing the requested value
         */
        boolean getAsBoolean() throws E; // NOSONAR
    }

    /**
     * Represents a supplier of {@code char}-valued results that may throw a checked exception
     * of type {@code E}. This is the {@code char}-producing primitive specialization of
     * {@link Supplier}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface CharSupplier<E extends Throwable> {

        /**
         * Gets a char result.
         *
         * @return the char result
         * @throws E if the supplier implementation throws while producing the requested value
         */
        char getAsChar() throws E;
    }

    /**
     * Represents a supplier of {@code byte}-valued results that may throw a checked exception
     * of type {@code E}. This is the {@code byte}-producing primitive specialization of
     * {@link Supplier}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface ByteSupplier<E extends Throwable> {

        /**
         * Gets a byte result.
         *
         * @return the byte result
         * @throws E if the supplier implementation throws while producing the requested value
         */
        byte getAsByte() throws E;
    }

    /**
     * Represents a supplier of {@code short}-valued results that may throw a checked exception
     * of type {@code E}. This is the {@code short}-producing primitive specialization of
     * {@link Supplier}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface ShortSupplier<E extends Throwable> {

        /**
         * Gets a short result.
         *
         * @return the short result
         * @throws E if the supplier implementation throws while producing the requested value
         */
        short getAsShort() throws E;
    }

    /**
     * Represents a supplier of {@code int}-valued results that may throw a checked exception
     * of type {@code E}. This is the {@code int}-producing primitive specialization of
     * {@link Supplier}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface IntSupplier<E extends Throwable> {

        /**
         * Gets an int result.
         *
         * @return the int result
         * @throws E if the supplier implementation throws while producing the requested value
         */
        int getAsInt() throws E;
    }

    /**
     * Represents a supplier of {@code long}-valued results that may throw a checked exception
     * of type {@code E}. This is the {@code long}-producing primitive specialization of
     * {@link Supplier}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface LongSupplier<E extends Throwable> {

        /**
         * Gets a long result.
         *
         * @return the long result
         * @throws E if the supplier implementation throws while producing the requested value
         */
        long getAsLong() throws E;
    }

    /**
     * Represents a supplier of {@code float}-valued results that may throw a checked exception
     * of type {@code E}. This is the {@code float}-producing primitive specialization of
     * {@link Supplier}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface FloatSupplier<E extends Throwable> {

        /**
         * Gets a float result.
         *
         * @return the float result
         * @throws E if the supplier implementation throws while producing the requested value
         */
        float getAsFloat() throws E;
    }

    /**
     * Represents a supplier of {@code double}-valued results that may throw a checked exception
     * of type {@code E}. This is the {@code double}-producing primitive specialization of
     * {@link Supplier}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface DoubleSupplier<E extends Throwable> {

        /**
         * Gets a double result.
         *
         * @return the double result
         * @throws E if the supplier implementation throws while producing the requested value
         */
        double getAsDouble() throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of one argument that may throw a checked
     * exception of type {@code E}. This is the exception-throwing equivalent of
     * {@link java.util.function.Predicate}.
     *
     * @param <T> the type of the input to the predicate
     * @param <E> the type of exception that may be thrown
     * @see java.util.function.Predicate
     */
    @FunctionalInterface
    public interface Predicate<T, E extends Throwable> {

        /**
         * Evaluates this predicate on the given argument.
         *
         * @param t the input argument
         * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}
         */
        boolean test(T t) throws E;

        /**
         * Returns a predicate that represents the logical negation of this predicate.
         *
         * @return a predicate that represents the logical negation of this predicate
         */
        default Predicate<T, E> negate() {
            return t -> !test(t);
        }

        /**
         * Returns a {@code com.landawn.abacus.util.function.Predicate} (a {@code java.util.function.Predicate}) that wraps this Throwables.Predicate.
         * Any checked exception - and any {@link Error} - thrown by this predicate is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * @return a {@code com.landawn.abacus.util.function.Predicate} that executes this predicate and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        default com.landawn.abacus.util.function.Predicate<T> unchecked() {
            return t -> {
                try {
                    return test(t);
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents a predicate (boolean-valued function) of two arguments that may throw a checked
     * exception of type {@code E}. This is the exception-throwing equivalent of
     * {@link java.util.function.BiPredicate}.
     *
     * @param <T> the type of the first input
     * @param <U> the type of the second input
     * @param <E> the type of exception that may be thrown
     * @see java.util.function.BiPredicate
     */
    @FunctionalInterface
    public interface BiPredicate<T, U, E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code u}
         */
        boolean test(T t, U u) throws E;

        /**
         * Returns a {@code com.landawn.abacus.util.function.BiPredicate} (a {@code java.util.function.BiPredicate}) that wraps this Throwables.BiPredicate.
         * Any checked exception - and any {@link Error} - thrown by this predicate is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * @return a {@code com.landawn.abacus.util.function.BiPredicate} that executes this predicate and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        default com.landawn.abacus.util.function.BiPredicate<T, U> unchecked() {
            return (t, u) -> {
                try {
                    return test(t, u);
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents a predicate (boolean-valued function) of three arguments that may throw a checked
     * exception of type {@code E}. This is the three-arity specialization of {@link Predicate}.
     *
     * @param <A> the type of the first input
     * @param <B> the type of the second input
     * @param <C> the type of the third input
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface TriPredicate<A, B, C, E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code a}, {@code b}, {@code c}
         */
        boolean test(A a, B b, C c) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of four arguments that may throw a checked
     * exception of type {@code E}. This is the four-arity specialization of {@link Predicate}.
     *
     * @param <A> the type of the first input
     * @param <B> the type of the second input
     * @param <C> the type of the third input
     * @param <D> the type of the fourth input
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface QuadPredicate<A, B, C, D, E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @param d the fourth input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code a}, {@code b}, {@code c}, {@code d}
         */
        boolean test(A a, B b, C c, D d) throws E;
    }

    /**
     * Represents a function that accepts one argument and produces a result, and that may throw
     * a checked exception of type {@code E}. This is the exception-throwing equivalent of
     * {@link java.util.function.Function}.
     *
     * @param <T> the type of the input to the function
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     * @see java.util.function.Function
     */
    @FunctionalInterface
    public interface Function<T, R, E extends Throwable> {

        /**
         * Applies this function to the given argument.
         *
         * @param t the function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}
         */
        R apply(T t) throws E;

        /**
         * Returns a {@code com.landawn.abacus.util.function.Function} (a {@code java.util.function.Function}) that wraps this Throwables.Function.
         * Any checked exception - and any {@link Error} - thrown by this function is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * @return a {@code com.landawn.abacus.util.function.Function} that executes this function and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        default com.landawn.abacus.util.function.Function<T, R> unchecked() {
            return t -> {
                try {
                    return apply(t);
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents a function that accepts two arguments and produces a result, and that may throw
     * a checked exception of type {@code E}. This is the exception-throwing equivalent of
     * {@link java.util.function.BiFunction}.
     *
     * @param <T> the type of the first input
     * @param <U> the type of the second input
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     * @see java.util.function.BiFunction
     */
    @FunctionalInterface
    public interface BiFunction<T, U, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the first function argument
         * @param u the second function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code u}
         */
        R apply(T t, U u) throws E;

        /**
         * Returns a {@code com.landawn.abacus.util.function.BiFunction} (a {@code java.util.function.BiFunction}) that wraps this Throwables.BiFunction.
         * Any checked exception - and any {@link Error} - thrown by this function is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * @return a {@code com.landawn.abacus.util.function.BiFunction} that executes this function and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        default com.landawn.abacus.util.function.BiFunction<T, U, R> unchecked() {
            return (t, u) -> {
                try {
                    return apply(t, u);
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents a function that accepts three arguments and produces a result, and that may throw
     * a checked exception of type {@code E}. This is the three-arity specialization of
     * {@link Function}.
     *
     * @param <A> the type of the first input
     * @param <B> the type of the second input
     * @param <C> the type of the third input
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface TriFunction<A, B, C, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        R apply(A a, B b, C c) throws E;
    }

    /**
     * Represents a function that accepts four arguments and produces a result, and that may throw
     * a checked exception of type {@code E}. This is the four-arity specialization of
     * {@link Function}.
     *
     * @param <A> the type of the first input
     * @param <B> the type of the second input
     * @param <C> the type of the third input
     * @param <D> the type of the fourth input
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface QuadFunction<A, B, C, D, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @param d the fourth function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}, {@code d}
         */
        R apply(A a, B b, C c, D d) throws E;
    }

    /**
     * Represents an operation that accepts a single input argument and returns no result, and that
     * may throw a checked exception of type {@code E}. This is the exception-throwing equivalent of
     * {@link java.util.function.Consumer}.
     *
     * @param <T> the type of the input to the consumer
     * @param <E> the type of exception that may be thrown
     * @see java.util.function.Consumer
     */
    @FunctionalInterface
    public interface Consumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given argument.
         *
         * @param t the input argument
         * @throws E if the consumer implementation throws while processing {@code t}
         */
        void accept(T t) throws E;

        /**
         * Returns a {@code com.landawn.abacus.util.function.Consumer} (a {@code java.util.function.Consumer}) that wraps this Throwables.Consumer.
         * Any checked exception - and any {@link Error} - thrown by this consumer is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * @return a {@code com.landawn.abacus.util.function.Consumer} that executes this consumer and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        default com.landawn.abacus.util.function.Consumer<T> unchecked() {
            return t -> {
                try {
                    accept(t);
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents an operation that accepts two input arguments and returns no result, and that
     * may throw a checked exception of type {@code E}. This is the exception-throwing equivalent of
     * {@link java.util.function.BiConsumer}.
     *
     * @param <T> the type of the first input
     * @param <U> the type of the second input
     * @param <E> the type of exception that may be thrown
     * @see java.util.function.BiConsumer
     */
    @FunctionalInterface
    public interface BiConsumer<T, U, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code u}
         */
        void accept(T t, U u) throws E;

        /**
         * Returns a {@code com.landawn.abacus.util.function.BiConsumer} (a {@code java.util.function.BiConsumer}) that wraps this Throwables.BiConsumer.
         * Any checked exception - and any {@link Error} - thrown by this consumer is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * @return a {@code com.landawn.abacus.util.function.BiConsumer} that executes this consumer and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        default com.landawn.abacus.util.function.BiConsumer<T, U> unchecked() {
            return (t, u) -> {
                try {
                    accept(t, u);
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents an operation that accepts three input arguments and returns no result, and that
     * may throw a checked exception of type {@code E}. This is the three-arity specialization of
     * {@link Consumer}.
     *
     * @param <A> the type of the first input
     * @param <B> the type of the second input
     * @param <C> the type of the third input
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface TriConsumer<A, B, C, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @throws E if the consumer implementation throws while processing {@code a}, {@code b}, {@code c}
         */
        void accept(A a, B b, C c) throws E;
    }

    /**
     * Represents an operation that accepts four input arguments and returns no result, and that
     * may throw a checked exception of type {@code E}. This is the four-arity specialization of
     * {@link Consumer}.
     *
     * @param <A> the type of the first input
     * @param <B> the type of the second input
     * @param <C> the type of the third input
     * @param <D> the type of the fourth input
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface QuadConsumer<A, B, C, D, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @param d the fourth input argument
         * @throws E if the consumer implementation throws while processing {@code a}, {@code b}, {@code c}, {@code d}
         */
        void accept(A a, B b, C c, D d) throws E;
    }

    /**
     * Represents an operation that accepts a single {@code boolean}-valued argument and returns no
     * result, and that may throw a checked exception of type {@code E}. This is the {@code boolean}
     * primitive specialization of {@link Consumer}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface BooleanConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given boolean argument.
         *
         * @param value the boolean input argument
         * @throws E if the consumer implementation throws while processing {@code value}
         */
        void accept(boolean value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of one {@code boolean}-valued argument that
     * may throw a checked exception of type {@code E}. This is the {@code boolean} primitive
     * specialization of {@link Predicate}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface BooleanPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given boolean argument.
         *
         * @param value the boolean input argument
         * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code value}
         */
        boolean test(boolean value) throws E;
    }

    /**
     * Represents a function that accepts a {@code boolean}-valued argument and produces a result,
     * and that may throw a checked exception of type {@code E}. This is the {@code boolean}
     * primitive specialization of {@link Function}.
     *
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface BooleanFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given boolean argument.
         *
         * @param value the boolean function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        R apply(boolean value) throws E;
    }

    /**
     * Represents an operation that accepts a single {@code char}-valued argument and returns no
     * result, and that may throw a checked exception of type {@code E}. This is the {@code char}
     * primitive specialization of {@link Consumer}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface CharConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given char argument.
         *
         * @param value the char input argument
         * @throws E if the consumer implementation throws while processing {@code value}
         */
        void accept(char value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of one {@code char}-valued argument that
     * may throw a checked exception of type {@code E}. This is the {@code char} primitive
     * specialization of {@link Predicate}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface CharPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given char argument.
         *
         * @param value the char input argument
         * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code value}
         */
        boolean test(char value) throws E;
    }

    /**
     * Represents a function that accepts a {@code char}-valued argument and produces a result,
     * and that may throw a checked exception of type {@code E}. This is the {@code char}
     * primitive specialization of {@link Function}.
     *
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface CharFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given char argument.
         *
         * @param value the char function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        R apply(char value) throws E;
    }

    /**
     * Represents an operation that accepts a single {@code byte}-valued argument and returns no
     * result, and that may throw a checked exception of type {@code E}. This is the {@code byte}
     * primitive specialization of {@link Consumer}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface ByteConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given byte argument.
         *
         * @param value the byte input argument
         * @throws E if the consumer implementation throws while processing {@code value}
         */
        void accept(byte value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of one {@code byte}-valued argument that
     * may throw a checked exception of type {@code E}. This is the {@code byte} primitive
     * specialization of {@link Predicate}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface BytePredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given byte argument.
         *
         * @param value the byte input argument
         * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code value}
         */
        boolean test(byte value) throws E;
    }

    /**
     * Represents a function that accepts a {@code byte}-valued argument and produces a result,
     * and that may throw a checked exception of type {@code E}. This is the {@code byte}
     * primitive specialization of {@link Function}.
     *
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface ByteFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given byte argument.
         *
         * @param value the byte function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        R apply(byte value) throws E;
    }

    /**
     * Represents an operation that accepts a single {@code short}-valued argument and returns no
     * result, and that may throw a checked exception of type {@code E}. This is the {@code short}
     * primitive specialization of {@link Consumer}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface ShortConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given short argument.
         *
         * @param value the short input argument
         * @throws E if the consumer implementation throws while processing {@code value}
         */
        void accept(short value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of one {@code short}-valued argument that
     * may throw a checked exception of type {@code E}. This is the {@code short} primitive
     * specialization of {@link Predicate}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface ShortPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given short argument.
         *
         * @param value the short input argument
         * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code value}
         */
        boolean test(short value) throws E;
    }

    /**
     * Represents a function that accepts a {@code short}-valued argument and produces a result,
     * and that may throw a checked exception of type {@code E}. This is the {@code short}
     * primitive specialization of {@link Function}.
     *
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface ShortFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given short argument.
         *
         * @param value the short function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        R apply(short value) throws E;
    }

    /**
     * Represents an operation that accepts a single {@code int}-valued argument and returns no
     * result, and that may throw a checked exception of type {@code E}. This is the {@code int}
     * primitive specialization of {@link Consumer}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface IntConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given int argument.
         *
         * @param value the int input argument
         * @throws E if the consumer implementation throws while processing {@code value}
         */
        void accept(int value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of one {@code int}-valued argument that
     * may throw a checked exception of type {@code E}. This is the {@code int} primitive
     * specialization of {@link Predicate}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface IntPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given int argument.
         *
         * @param value the int input argument
         * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code value}
         */
        boolean test(int value) throws E;
    }

    /**
     * Represents a function that accepts an {@code int}-valued argument and produces a result,
     * and that may throw a checked exception of type {@code E}. This is the {@code int}
     * primitive specialization of {@link Function}.
     *
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface IntFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given int argument.
         *
         * @param value the int function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        R apply(int value) throws E;
    }

    /**
     * Represents a function that accepts an {@code int}-valued argument and produces a
     * {@code long}-valued result, and that may throw a checked exception of type {@code E}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface IntToLongFunction<E extends Throwable> {

        /**
         * Applies this function to the given int argument and produces a long result.
         *
         * @param value the int function argument
         * @return the long function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        long applyAsLong(int value) throws E;
    }

    /**
     * Represents a function that accepts an {@code int}-valued argument and produces a
     * {@code double}-valued result, and that may throw a checked exception of type {@code E}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface IntToDoubleFunction<E extends Throwable> {

        /**
         * Applies this function to the given int argument and produces a double result.
         *
         * @param value the int function argument
         * @return the double function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        double applyAsDouble(int value) throws E;
    }

    /**
     * Represents an operation that accepts a single {@code long}-valued argument and returns no
     * result, and that may throw a checked exception of type {@code E}. This is the {@code long}
     * primitive specialization of {@link Consumer}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface LongConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given long argument.
         *
         * @param value the long input argument
         * @throws E if the consumer implementation throws while processing {@code value}
         */
        void accept(long value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of one {@code long}-valued argument that
     * may throw a checked exception of type {@code E}. This is the {@code long} primitive
     * specialization of {@link Predicate}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface LongPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given long argument.
         *
         * @param value the long input argument
         * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code value}
         */
        boolean test(long value) throws E;
    }

    /**
     * Represents a function that accepts a {@code long}-valued argument and produces a result,
     * and that may throw a checked exception of type {@code E}. This is the {@code long}
     * primitive specialization of {@link Function}.
     *
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface LongFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given long argument.
         *
         * @param value the long function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        R apply(long value) throws E;
    }

    /**
     * Represents a function that accepts a {@code long}-valued argument and produces an
     * {@code int}-valued result, and that may throw a checked exception of type {@code E}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface LongToIntFunction<E extends Throwable> {

        /**
         * Applies this function to the given long argument and produces an int result.
         *
         * @param value the long function argument
         * @return the int function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        int applyAsInt(long value) throws E;
    }

    /**
     * Represents a function that accepts a {@code long}-valued argument and produces a
     * {@code double}-valued result, and that may throw a checked exception of type {@code E}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface LongToDoubleFunction<E extends Throwable> {

        /**
         * Applies this function to the given long argument and produces a double result.
         *
         * @param value the long function argument
         * @return the double function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        double applyAsDouble(long value) throws E;
    }

    /**
     * Represents a function that accepts a {@code float}-valued argument and produces an
     * {@code int}-valued result, and that may throw a checked exception of type {@code E}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface FloatToIntFunction<E extends Throwable> {
        /**
         * Applies this function to the given float argument and produces an int result.
         *
         * @param value the float function argument
         * @return the int function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        int applyAsInt(float value) throws E;
    }

    /**
     * Represents a function that accepts a {@code float}-valued argument and produces a
     * {@code long}-valued result, and that may throw a checked exception of type {@code E}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface FloatToLongFunction<E extends Throwable> {
        /**
         * Applies this function to the given float argument and produces a long result.
         *
         * @param value the float function argument
         * @return the long function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        long applyAsLong(float value) throws E;
    }

    /**
     * Represents a function that accepts a {@code float}-valued argument and produces a
     * {@code double}-valued result, and that may throw a checked exception of type {@code E}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface FloatToDoubleFunction<E extends Throwable> {
        /**
         * Applies this function to the given float argument and produces a double result.
         *
         * @param value the float function argument
         * @return the double function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        double applyAsDouble(float value) throws E;
    }

    /**
     * Represents an operation that accepts a single {@code float}-valued argument and returns no
     * result, and that may throw a checked exception of type {@code E}. This is the {@code float}
     * primitive specialization of {@link Consumer}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface FloatConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given float argument.
         *
         * @param value the float input argument
         * @throws E if the consumer implementation throws while processing {@code value}
         */
        void accept(float value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of one {@code float}-valued argument that
     * may throw a checked exception of type {@code E}. This is the {@code float} primitive
     * specialization of {@link Predicate}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface FloatPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given float argument.
         *
         * @param value the float input argument
         * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code value}
         */
        boolean test(float value) throws E;
    }

    /**
     * Represents a function that accepts a {@code float}-valued argument and produces a result,
     * and that may throw a checked exception of type {@code E}. This is the {@code float}
     * primitive specialization of {@link Function}.
     *
     * @param <R> the type of the result
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface FloatFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given float argument.
         *
         * @param value the float function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        R apply(float value) throws E;
    }

    /**
     * Represents an operation that accepts a single {@code double}-valued argument and returns no
     * result, and that may throw a checked exception of type {@code E}. This is the {@code double}
     * primitive specialization of {@link Consumer}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface DoubleConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given double argument.
         *
         * @param value the double input argument
         * @throws E if the consumer implementation throws while processing {@code value}
         */
        void accept(double value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of one {@code double}-valued argument that
     * may throw a checked exception of type {@code E}. This is the {@code double} primitive
     * specialization of {@link Predicate}.
     *
     * @param <E> the type of exception that may be thrown
     */
    @FunctionalInterface
    public interface DoublePredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given double argument.
         *
         * @param value the double input argument
         * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code value}
         */
        boolean test(double value) throws E;
    }

    /**
     * Represents a function that accepts a {@code double}-valued argument and produces a result,
     * and that may throw a checked exception of type {@code E}. This is the {@code double}
     * primitive specialization of {@link Function}.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface DoubleFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given double argument.
         *
         * @param value the double function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        R apply(double value) throws E;
    }

    /**
     * Represents a function that accepts a {@code double}-valued argument and produces an
     * {@code int}-valued result, and that may throw a checked exception of type {@code E}.
     *
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface DoubleToIntFunction<E extends Throwable> {

        /**
         * Applies this function to the given double argument and produces an int result.
         *
         * @param value the double function argument
         * @return the int function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        int applyAsInt(double value) throws E;
    }

    /**
     * Represents a function that accepts a {@code double}-valued argument and produces a
     * {@code long}-valued result, and that may throw a checked exception of type {@code E}.
     *
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface DoubleToLongFunction<E extends Throwable> {

        /**
         * Applies this function to the given double argument and produces a long result.
         *
         * @param value the double function argument
         * @return the long function result
         * @throws E if the function implementation throws while computing the result for {@code value}
         */
        long applyAsLong(double value) throws E;
    }

    /**
     * Represents a function that produces a boolean-valued result.
     * This is the boolean-producing primitive specialization for {@code Function}.
     *
     * @param <T> the type of the input to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToBooleanFunction<T, E extends Throwable> {

        /**
         * Applies this function to the given argument and returns a boolean result.
         *
         * @param t the input argument
         * @return the boolean result
         * @throws E if the function implementation throws while computing the result for {@code t}
         */
        boolean applyAsBoolean(T t) throws E;
    }

    /**
     * Represents a function that produces a char-valued result.
     * This is the char-producing primitive specialization for {@code Function}.
     *
     * @param <T> the type of the input to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToCharFunction<T, E extends Throwable> {

        /**
         * Applies this function to the given argument and returns a char result.
         *
         * @param t the input argument
         * @return the char result
         * @throws E if the function implementation throws while computing the result for {@code t}
         */
        char applyAsChar(T t) throws E;
    }

    /**
     * Represents a function that produces a byte-valued result.
     * This is the byte-producing primitive specialization for {@code Function}.
     *
     * @param <T> the type of the input to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToByteFunction<T, E extends Throwable> {

        /**
         * Applies this function to the given argument and returns a byte result.
         *
         * @param t the input argument
         * @return the byte result
         * @throws E if the function implementation throws while computing the result for {@code t}
         */
        byte applyAsByte(T t) throws E;
    }

    /**
     * Represents a function that produces a short-valued result.
     * This is the short-producing primitive specialization for {@code Function}.
     *
     * @param <T> the type of the input to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToShortFunction<T, E extends Throwable> {

        /**
         * Applies this function to the given argument and returns a short result.
         *
         * @param t the input argument
         * @return the short result
         * @throws E if the function implementation throws while computing the result for {@code t}
         */
        short applyAsShort(T t) throws E;
    }

    /**
     * Represents a function that produces an int-valued result.
     * This is the int-producing primitive specialization for {@code Function}.
     *
     * @param <T> the type of the input to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToIntFunction<T, E extends Throwable> {

        /**
         * Applies this function to the given argument and returns an int result.
         *
         * @param t the input argument
         * @return the int result
         * @throws E if the function implementation throws while computing the result for {@code t}
         */
        int applyAsInt(T t) throws E;
    }

    /**
     * Represents a function that produces a long-valued result.
     * This is the long-producing primitive specialization for {@code Function}.
     *
     * @param <T> the type of the input to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToLongFunction<T, E extends Throwable> {

        /**
         * Applies this function to the given argument and returns a long result.
         *
         * @param t the input argument
         * @return the long result
         * @throws E if the function implementation throws while computing the result for {@code t}
         */
        long applyAsLong(T t) throws E;
    }

    /**
     * Represents a function that produces a float-valued result.
     * This is the float-producing primitive specialization for {@code Function}.
     *
     * @param <T> the type of the input to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToFloatFunction<T, E extends Throwable> {

        /**
         * Applies this function to the given argument and returns a float result.
         *
         * @param t the input argument
         * @return the float result
         * @throws E if the function implementation throws while computing the result for {@code t}
         */
        float applyAsFloat(T t) throws E;
    }

    /**
     * Represents a function that produces a double-valued result.
     * This is the double-producing primitive specialization for {@code Function}.
     *
     * @param <T> the type of the input to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToDoubleFunction<T, E extends Throwable> {

        /**
         * Applies this function to the given argument and returns a double result.
         *
         * @param t the input argument
         * @return the double result
         * @throws E if the function implementation throws while computing the result for {@code t}
         */
        double applyAsDouble(T t) throws E;
    }

    /**
     * Represents a function that accepts two arguments and produces a boolean-valued result.
     * This is the boolean-producing primitive specialization for {@code BiFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToBooleanBiFunction<A, B, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns a boolean result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @return the boolean result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}
         */
        boolean applyAsBoolean(A a, B b) throws E;
    }

    /**
     * Represents a function that accepts two arguments and produces a byte-valued result.
     * This is the byte-producing primitive specialization for {@code BiFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToByteBiFunction<A, B, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns a byte result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @return the byte result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}
         */
        byte applyAsByte(A a, B b) throws E;
    }

    /**
     * Represents a function that accepts two arguments and produces a char-valued result.
     * This is the char-producing primitive specialization for {@code BiFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToCharBiFunction<A, B, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns a char result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @return the char result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}
         */
        char applyAsChar(A a, B b) throws E;
    }

    /**
     * Represents a function that accepts two arguments and produces a float-valued result.
     * This is the float-producing primitive specialization for {@code BiFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToFloatBiFunction<A, B, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns a float result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @return the float result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}
         */
        float applyAsFloat(A a, B b) throws E;
    }

    /**
     * Represents a function that accepts two arguments and produces a short-valued result.
     * This is the short-producing primitive specialization for {@code BiFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToShortBiFunction<A, B, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns a short result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @return the short result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}
         */
        short applyAsShort(A a, B b) throws E;
    }

    /**
     * Represents a function that accepts two arguments and produces an int-valued result.
     * This is the int-producing primitive specialization for {@code BiFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToIntBiFunction<A, B, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns an int result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @return the int result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}
         */
        int applyAsInt(A a, B b) throws E;
    }

    /**
     * Represents a function that accepts two arguments and produces a long-valued result.
     * This is the long-producing primitive specialization for {@code BiFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToLongBiFunction<A, B, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns a long result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @return the long result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}
         */
        long applyAsLong(A a, B b) throws E;
    }

    /**
     * Represents a function that accepts two arguments and produces a double-valued result.
     * This is the double-producing primitive specialization for {@code BiFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToDoubleBiFunction<A, B, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns a double result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @return the double result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}
         */
        double applyAsDouble(A a, B b) throws E;
    }

    /**
     * Represents a function that accepts three arguments and produces an int-valued result.
     * This is the int-producing primitive specialization for {@code TriFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <C> the type of the third argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToIntTriFunction<A, B, C, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns an int result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the int result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        int applyAsInt(A a, B b, C c) throws E;
    }

    /**
     * Represents a function that accepts three arguments and produces a long-valued result.
     * This is the long-producing primitive specialization for {@code TriFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <C> the type of the third argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToLongTriFunction<A, B, C, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns a long result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the long result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        long applyAsLong(A a, B b, C c) throws E;
    }

    /**
     * Represents a function that accepts three arguments and produces a double-valued result.
     * This is the double-producing primitive specialization for {@code TriFunction}.
     *
     * @param <A> the type of the first argument to the function
     * @param <B> the type of the second argument to the function
     * @param <C> the type of the third argument to the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ToDoubleTriFunction<A, B, C, E extends Throwable> {

        /**
         * Applies this function to the given arguments and returns a double result.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the double result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        double applyAsDouble(A a, B b, C c) throws E;
    }

    /**
     * Represents an operation on a single operand that produces a result of the same type as its operand.
     * This is a specialization of {@code Function} for the case where the operand and result are of the same type.
     *
     * @param <T> the type of the operand and result of the operator
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface UnaryOperator<T, E extends Throwable> extends Function<T, T, E> {

        /**
         * Returns a {@code com.landawn.abacus.util.function.UnaryOperator} (a {@code java.util.function.UnaryOperator})
         * that wraps this Throwables.UnaryOperator, so the adapter can be passed where an operator is required, such as
         * {@link java.util.List#replaceAll(java.util.function.UnaryOperator)} or
         * {@link java.util.stream.Stream#iterate(Object, java.util.function.UnaryOperator)}.
         * Any checked exception - and any {@link Error} - thrown by this operator is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<String> paths = new ArrayList<>(List.of("a.txt", "b.txt"));
         * Throwables.UnaryOperator<String, IOException> canonical = s -> new File(s).getCanonicalPath();
         * paths.replaceAll(canonical.unchecked());
         * }</pre>
         *
         * @return a {@code com.landawn.abacus.util.function.UnaryOperator} that executes this operator and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        @Override
        default com.landawn.abacus.util.function.UnaryOperator<T> unchecked() {
            // Covariant override of Function.unchecked(): the inherited Function-typed adapter is not an operator, so
            // List.replaceAll / Stream.iterate rejected it.
            return t -> {
                try {
                    return apply(t);
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents an operation upon two operands of the same type, producing a result of the same type as the operands.
     * This is a specialization of {@code BiFunction} for the case where the operands and the result are all of the same type.
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface BinaryOperator<T, E extends Throwable> extends BiFunction<T, T, T, E> {

        /**
         * Returns a {@code com.landawn.abacus.util.function.BinaryOperator} (a {@code java.util.function.BinaryOperator})
         * that wraps this Throwables.BinaryOperator, so the adapter can be passed where an operator is required, such as
         * {@link java.util.stream.Stream#reduce(java.util.function.BinaryOperator)}.
         * Any checked exception - and any {@link Error} - thrown by this operator is converted to a RuntimeException;
         * a RuntimeException is normally rethrown as the same instance. See the class-level &quot;Unchecked adapter behavior&quot; note.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<BigDecimal> amounts = List.of(BigDecimal.ONE, BigDecimal.TEN);
         * Throwables.BinaryOperator<BigDecimal, IOException> add = (a, b) -> {
         *     BigDecimal sum = a.add(b);
         *     if (sum.signum() < 0) {
         *         throw new IOException("Negative balance");
         *     }
         *     return sum;
         * };
         * java.util.Optional<BigDecimal> total = amounts.stream().reduce(add.unchecked());
         * }</pre>
         *
         * @return a {@code com.landawn.abacus.util.function.BinaryOperator} that executes this operator and converts any thrown exception or error to a RuntimeException
         */
        @Beta
        @Override
        default com.landawn.abacus.util.function.BinaryOperator<T> unchecked() {
            // Covariant override of BiFunction.unchecked(): the inherited BiFunction-typed adapter is not an operator,
            // so Stream.reduce rejected it.
            return (t, u) -> {
                try {
                    return apply(t, u);
                } catch (final Throwable e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            };
        }
    }

    /**
     * Represents an operation upon three operands of the same type, producing a result of the same type as the operands.
     * This is a specialization of {@code TriFunction} for the case where the operands and the result are all of the same type.
     *
     * @param <T> the type of the operands and result of the operator
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface TernaryOperator<T, E extends Throwable> extends TriFunction<T, T, T, T, E> {
    }

    /**
     * Represents an operation on a single boolean-valued operand that produces a boolean-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface BooleanUnaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operand.
         *
         * @param operand the input operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code operand}
         */
        boolean applyAsBoolean(boolean operand) throws E;
    }

    /**
     * Represents an operation on a single char-valued operand that produces a char-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface CharUnaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operand.
         *
         * @param operand the input operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code operand}
         */
        char applyAsChar(char operand) throws E;
    }

    /**
     * Represents an operation on a single byte-valued operand that produces a byte-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface ByteUnaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operand.
         *
         * @param operand the input operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code operand}
         */
        byte applyAsByte(byte operand) throws E;
    }

    /**
     * Represents an operation on a single short-valued operand that produces a short-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface ShortUnaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operand.
         *
         * @param operand the input operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code operand}
         */
        short applyAsShort(short operand) throws E;
    }

    /**
     * Represents an operation on a single int-valued operand that produces an int-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface IntUnaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operand.
         *
         * @param operand the input operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code operand}
         */
        int applyAsInt(int operand) throws E;
    }

    /**
     * Represents an operation that accepts an int-valued operand and an object operand, and produces an int-valued result.
     *
     * @param <T> the type of the object operand
     * @param <E> the type of exception that the operator may throw
     */
    @Beta
    @FunctionalInterface
    public interface IntObjOperator<T, E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param operand the int operand
         * @param obj the object operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code operand}, {@code obj}
         */
        int applyAsInt(int operand, T obj) throws E;
    }

    /**
     * Represents an operation on a single long-valued operand that produces a long-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface LongUnaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operand.
         *
         * @param operand the input operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code operand}
         */
        long applyAsLong(long operand) throws E;
    }

    /**
     * Represents an operation on a single float-valued operand that produces a float-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface FloatUnaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operand.
         *
         * @param operand the input operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code operand}
         */
        float applyAsFloat(float operand) throws E;
    }

    /**
     * Represents an operation on a single double-valued operand that produces a double-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface DoubleUnaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operand.
         *
         * @param operand the input operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code operand}
         */
        double applyAsDouble(double operand) throws E;
    }

    /**
     * Represents an operation upon two boolean-valued operands and producing a boolean-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface BooleanBinaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param left the first operand
         * @param right the second operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code left}, {@code right}
         */
        boolean applyAsBoolean(boolean left, boolean right) throws E;
    }

    /**
     * Represents an operation upon two char-valued operands and producing a char-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface CharBinaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param left the first operand
         * @param right the second operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code left}, {@code right}
         */
        char applyAsChar(char left, char right) throws E;
    }

    /**
     * Represents an operation upon two byte-valued operands and producing a byte-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface ByteBinaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param left the first operand
         * @param right the second operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code left}, {@code right}
         */
        byte applyAsByte(byte left, byte right) throws E;
    }

    /**
     * Represents an operation upon two short-valued operands and producing a short-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface ShortBinaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param left the first operand
         * @param right the second operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code left}, {@code right}
         */
        short applyAsShort(short left, short right) throws E;
    }

    /**
     * Represents an operation upon two int-valued operands and producing an int-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface IntBinaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param left the first operand
         * @param right the second operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code left}, {@code right}
         */
        int applyAsInt(int left, int right) throws E;
    }

    /**
     * Represents an operation upon two long-valued operands and producing a long-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface LongBinaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param left the first operand
         * @param right the second operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code left}, {@code right}
         */
        long applyAsLong(long left, long right) throws E;
    }

    /**
     * Represents an operation upon two float-valued operands and producing a float-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface FloatBinaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param left the first operand
         * @param right the second operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code left}, {@code right}
         */
        float applyAsFloat(float left, float right) throws E;
    }

    /**
     * Represents an operation upon two double-valued operands and producing a double-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface DoubleBinaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param left the first operand
         * @param right the second operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code left}, {@code right}
         */
        double applyAsDouble(double left, double right) throws E;
    }

    /**
     * Represents an operation upon three boolean-valued operands and producing a boolean-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface BooleanTernaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param a the first operand
         * @param b the second operand
         * @param c the third operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        boolean applyAsBoolean(boolean a, boolean b, boolean c) throws E;
    }

    /**
     * Represents an operation upon three char-valued operands and producing a char-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface CharTernaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param a the first operand
         * @param b the second operand
         * @param c the third operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        char applyAsChar(char a, char b, char c) throws E;
    }

    /**
     * Represents an operation upon three byte-valued operands and producing a byte-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface ByteTernaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param a the first operand
         * @param b the second operand
         * @param c the third operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        byte applyAsByte(byte a, byte b, byte c) throws E;
    }

    /**
     * Represents an operation upon three short-valued operands and producing a short-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface ShortTernaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param a the first operand
         * @param b the second operand
         * @param c the third operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        short applyAsShort(short a, short b, short c) throws E;
    }

    /**
     * Represents an operation upon three int-valued operands and producing an int-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface IntTernaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param a the first operand
         * @param b the second operand
         * @param c the third operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        int applyAsInt(int a, int b, int c) throws E;
    }

    /**
     * Represents an operation upon three long-valued operands and producing a long-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface LongTernaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param a the first operand
         * @param b the second operand
         * @param c the third operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        long applyAsLong(long a, long b, long c) throws E;
    }

    /**
     * Represents an operation upon three float-valued operands and producing a float-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface FloatTernaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param a the first operand
         * @param b the second operand
         * @param c the third operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        float applyAsFloat(float a, float b, float c) throws E;
    }

    /**
     * Represents an operation upon three double-valued operands and producing a double-valued result.
     *
     * @param <E> the type of exception that the operator may throw
     */
    @FunctionalInterface
    public interface DoubleTernaryOperator<E extends Throwable> {

        /**
         * Applies this operator to the given operands.
         *
         * @param a the first operand
         * @param b the second operand
         * @param c the third operand
         * @return the result of applying this operator
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        double applyAsDouble(double a, double b, double c) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of two boolean-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface BooleanBiPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code u}
         */
        boolean test(boolean t, boolean u) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of two char-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface CharBiPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code u}
         */
        boolean test(char t, char u) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of two byte-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface ByteBiPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code u}
         */
        boolean test(byte t, byte u) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of two short-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface ShortBiPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code u}
         */
        boolean test(short t, short u) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of two int-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface IntBiPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code u}
         */
        boolean test(int t, int u) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of two long-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface LongBiPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code u}
         */
        boolean test(long t, long u) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of two float-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface FloatBiPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code u}
         */
        boolean test(float t, float u) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of two double-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface DoubleBiPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code u}
         */
        boolean test(double t, double u) throws E;
    }

    /**
     * Represents a function that accepts two boolean-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface BooleanBiFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the first function argument
         * @param u the second function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code u}
         */
        R apply(boolean t, boolean u) throws E;
    }

    /**
     * Represents a function that accepts two char-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface CharBiFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the first function argument
         * @param u the second function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code u}
         */
        R apply(char t, char u) throws E;
    }

    /**
     * Represents a function that accepts two byte-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ByteBiFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the first function argument
         * @param u the second function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code u}
         */
        R apply(byte t, byte u) throws E;
    }

    /**
     * Represents a function that accepts two short-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ShortBiFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the first function argument
         * @param u the second function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code u}
         */
        R apply(short t, short u) throws E;
    }

    /**
     * Represents a function that accepts two int-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface IntBiFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the first function argument
         * @param u the second function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code u}
         */
        R apply(int t, int u) throws E;
    }

    /**
     * Represents a function that accepts two long-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface LongBiFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the first function argument
         * @param u the second function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code u}
         */
        R apply(long t, long u) throws E;
    }

    /**
     * Represents a function that accepts two float-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface FloatBiFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the first function argument
         * @param u the second function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code u}
         */
        R apply(float t, float u) throws E;
    }

    /**
     * Represents a function that accepts two double-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface DoubleBiFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the first function argument
         * @param u the second function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code u}
         */
        R apply(double t, double u) throws E;
    }

    /**
     * Represents an operation that accepts two boolean-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface BooleanBiConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code u}
         */
        void accept(boolean t, boolean u) throws E;
    }

    /**
     * Represents an operation that accepts two char-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface CharBiConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code u}
         */
        void accept(char t, char u) throws E;
    }

    /**
     * Represents an operation that accepts two byte-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ByteBiConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code u}
         */
        void accept(byte t, byte u) throws E;
    }

    /**
     * Represents an operation that accepts two short-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ShortBiConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code u}
         */
        void accept(short t, short u) throws E;
    }

    /**
     * Represents an operation that accepts two int-valued arguments and returns no result.
     * This is the {@code int} primitive specialization of {@code BiConsumer}.
     *
     * <p>Extends {@link IntIntConsumer} (whose two {@code int} parameters are conventionally an
     * index and a value) since the two interfaces share the same {@code accept(int, int)} shape,
     * allowing an {@code IntBiConsumer} to be used wherever an {@code IntIntConsumer} is expected.</p>
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntBiConsumer<E extends Throwable> extends IntIntConsumer<E> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code u}
         */
        @Override
        void accept(int t, int u) throws E;
    }

    /**
     * Represents an operation that accepts two long-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface LongBiConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code u}
         */
        void accept(long t, long u) throws E;
    }

    /**
     * Represents an operation that accepts two float-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface FloatBiConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code u}
         */
        void accept(float t, float u) throws E;
    }

    /**
     * Represents an operation that accepts two double-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface DoubleBiConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the first input argument
         * @param u the second input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code u}
         */
        void accept(double t, double u) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of three boolean-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface BooleanTriPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code a}, {@code b}, {@code c}
         */
        boolean test(boolean a, boolean b, boolean c) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of three char-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface CharTriPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code a}, {@code b}, {@code c}
         */
        boolean test(char a, char b, char c) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of three byte-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface ByteTriPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code a}, {@code b}, {@code c}
         */
        boolean test(byte a, byte b, byte c) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of three short-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface ShortTriPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code a}, {@code b}, {@code c}
         */
        boolean test(short a, short b, short c) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of three int-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface IntTriPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code a}, {@code b}, {@code c}
         */
        boolean test(int a, int b, int c) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of three long-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface LongTriPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code a}, {@code b}, {@code c}
         */
        boolean test(long a, long b, long c) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of three float-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface FloatTriPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code a}, {@code b}, {@code c}
         */
        boolean test(float a, float b, float c) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of three double-valued arguments.
     *
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface DoubleTriPredicate<E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code a}, {@code b}, {@code c}
         */
        boolean test(double a, double b, double c) throws E;
    }

    /**
     * Represents a function that accepts three boolean-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface BooleanTriFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        R apply(boolean a, boolean b, boolean c) throws E;
    }

    /**
     * Represents a function that accepts three char-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface CharTriFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        R apply(char a, char b, char c) throws E;
    }

    /**
     * Represents a function that accepts three byte-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ByteTriFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        R apply(byte a, byte b, byte c) throws E;
    }

    /**
     * Represents a function that accepts three short-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ShortTriFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        R apply(short a, short b, short c) throws E;
    }

    /**
     * Represents a function that accepts three int-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface IntTriFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        R apply(int a, int b, int c) throws E;
    }

    /**
     * Represents a function that accepts three long-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface LongTriFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        R apply(long a, long b, long c) throws E;
    }

    /**
     * Represents a function that accepts three float-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface FloatTriFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        R apply(float a, float b, float c) throws E;
    }

    /**
     * Represents a function that accepts three double-valued arguments and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface DoubleTriFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param a the first function argument
         * @param b the second function argument
         * @param c the third function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code a}, {@code b}, {@code c}
         */
        R apply(double a, double b, double c) throws E;
    }

    /**
     * Represents an operation that accepts three boolean-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface BooleanTriConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @throws E if the consumer implementation throws while processing {@code a}, {@code b}, {@code c}
         */
        void accept(boolean a, boolean b, boolean c) throws E;
    }

    /**
     * Represents an operation that accepts three char-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface CharTriConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @throws E if the consumer implementation throws while processing {@code a}, {@code b}, {@code c}
         */
        void accept(char a, char b, char c) throws E;
    }

    /**
     * Represents an operation that accepts three byte-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ByteTriConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @throws E if the consumer implementation throws while processing {@code a}, {@code b}, {@code c}
         */
        void accept(byte a, byte b, byte c) throws E;
    }

    /**
     * Represents an operation that accepts three short-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ShortTriConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @throws E if the consumer implementation throws while processing {@code a}, {@code b}, {@code c}
         */
        void accept(short a, short b, short c) throws E;
    }

    /**
     * Represents an operation that accepts three int-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntTriConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @throws E if the consumer implementation throws while processing {@code a}, {@code b}, {@code c}
         */
        void accept(int a, int b, int c) throws E;
    }

    /**
     * Represents an operation that accepts three long-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface LongTriConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @throws E if the consumer implementation throws while processing {@code a}, {@code b}, {@code c}
         */
        void accept(long a, long b, long c) throws E;
    }

    /**
     * Represents an operation that accepts three float-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface FloatTriConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @throws E if the consumer implementation throws while processing {@code a}, {@code b}, {@code c}
         */
        void accept(float a, float b, float c) throws E;
    }

    /**
     * Represents an operation that accepts three double-valued arguments and returns no result.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface DoubleTriConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param a the first input argument
         * @param b the second input argument
         * @param c the third input argument
         * @throws E if the consumer implementation throws while processing {@code a}, {@code b}, {@code c}
         */
        void accept(double a, double b, double c) throws E;
    }

    /**
     * Represents an operation that accepts an object and a boolean value and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ObjBooleanConsumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the object input argument
         * @param value the boolean input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code value}
         */
        void accept(T t, boolean value) throws E;
    }

    /**
     * Represents an operation that accepts an object and a char value and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ObjCharConsumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the object input argument
         * @param value the char input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code value}
         */
        void accept(T t, char value) throws E;
    }

    /**
     * Represents an operation that accepts an object and a byte value and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ObjByteConsumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the object input argument
         * @param value the byte input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code value}
         */
        void accept(T t, byte value) throws E;
    }

    /**
     * Represents an operation that accepts an object and a short value and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ObjShortConsumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the object input argument
         * @param value the short input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code value}
         */
        void accept(T t, short value) throws E;
    }

    /**
     * Represents an operation that accepts an object and an int value and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ObjIntConsumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the object input argument
         * @param value the int input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code value}
         */
        void accept(T t, int value) throws E;
    }

    /**
     * Represents a function that accepts an object and an int value and produces a result.
     *
     * @param <T> the type of the object argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ObjIntFunction<T, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the object function argument
         * @param value the int function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code value}
         */
        R apply(T t, int value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of an object and an int value.
     *
     * @param <T> the type of the object argument to the predicate
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface ObjIntPredicate<T, E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the object input argument
         * @param value the int input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code value}
         */
        boolean test(T t, int value) throws E;
    }

    /**
     * Represents an operation that accepts an object and a long value and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ObjLongConsumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the object input argument
         * @param value the long input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code value}
         */
        void accept(T t, long value) throws E;
    }

    /**
     * Represents a function that accepts an object and a long value and produces a result.
     *
     * @param <T> the type of the object argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ObjLongFunction<T, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the object function argument
         * @param value the long function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code value}
         */
        R apply(T t, long value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of an object and a long value.
     *
     * @param <T> the type of the object argument to the predicate
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface ObjLongPredicate<T, E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the object input argument
         * @param value the long input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code value}
         */
        boolean test(T t, long value) throws E;
    }

    /**
     * Represents an operation that accepts an object and a float value and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ObjFloatConsumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the object input argument
         * @param value the float input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code value}
         */
        void accept(T t, float value) throws E;
    }

    /**
     * Represents an operation that accepts an object and a double value and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ObjDoubleConsumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the object input argument
         * @param value the double input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code value}
         */
        void accept(T t, double value) throws E;
    }

    /**
     * Represents a function that accepts an object and a double value and produces a result.
     *
     * @param <T> the type of the object argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ObjDoubleFunction<T, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the object function argument
         * @param value the double function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code value}
         */
        R apply(T t, double value) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of an object and a double value.
     *
     * @param <T> the type of the object argument to the predicate
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface ObjDoublePredicate<T, E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the object input argument
         * @param value the double input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code value}
         */
        boolean test(T t, double value) throws E;
    }

    /**
     * Represents an operation that accepts an object and two int values and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface ObjBiIntConsumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the object input argument
         * @param i the first int input argument
         * @param j the second int input argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code i}, {@code j}
         */
        void accept(T t, int i, int j) throws E;
    }

    /**
     * Represents a function that accepts an object and two int values and produces a result.
     *
     * @param <T> the type of the object argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ObjBiIntFunction<T, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the object function argument
         * @param i the first int function argument
         * @param j the second int function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code i}, {@code j}
         */
        R apply(T t, int i, int j) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of an object and two int values.
     *
     * @param <T> the type of the object argument to the predicate
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface ObjBiIntPredicate<T, E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the object input argument
         * @param i the first int input argument
         * @param j the second int input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code i}, {@code j}
         */
        boolean test(T t, int i, int j) throws E;
    }

    /**
     * Represents an operation that accepts two objects and an int value and returns no result.
     * This is the indexed variant of BiConsumer.
     *
     * @param <T> the type of the first object argument to the operation
     * @param <U> the type of the second object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface BiObjIntConsumer<T, U, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param t the first object input argument
         * @param u the second object input argument
         * @param i the int index argument
         * @throws E if the consumer implementation throws while processing {@code t}, {@code u}, {@code i}
         */
        void accept(T t, U u, int i) throws E;
    }

    /**
     * Represents a function that accepts two objects and an int value and produces a result.
     * This is the indexed variant of BiFunction.
     *
     * @param <T> the type of the first object argument to the function
     * @param <U> the type of the second object argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface BiObjIntFunction<T, U, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param t the first object function argument
         * @param u the second object function argument
         * @param i the int index argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code t}, {@code u}, {@code i}
         */
        R apply(T t, U u, int i) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of two objects and an int value.
     * This is the indexed variant of BiPredicate.
     *
     * @param <T> the type of the first object argument to the predicate
     * @param <U> the type of the second object argument to the predicate
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface BiObjIntPredicate<T, U, E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param t the first object input argument
         * @param u the second object input argument
         * @param i the int index argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code t}, {@code u}, {@code i}
         */
        boolean test(T t, U u, int i) throws E;
    }

    /**
     * Represents an operation that accepts an int value and an object and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntObjConsumer<T, E extends Throwable> {

        /**
         * Returns the given consumer instance. This is a convenience method for type inference.
         *
         * @param <T> the type of the object argument to the consumer
         * @param <E> the type of exception that may be thrown
         * @param consumer the consumer to return
         * @return the same consumer instance
         * @throws IllegalArgumentException if {@code consumer} is {@code null}.
         */
        static <T, E extends Throwable> IntObjConsumer<T, E> of(final IntObjConsumer<T, E> consumer) throws IllegalArgumentException {
            N.checkArgNotNull(consumer, cs.consumer);

            return consumer;
        }

        /**
         * Performs this operation on the given arguments.
         *
         * @param i the int input argument
         * @param t the object input argument
         * @throws E if the consumer implementation throws while processing {@code i}, {@code t}
         */
        void accept(int i, T t) throws E;
    }

    /**
     * Represents a function that accepts an int value and an object and produces a result.
     *
     * @param <T> the type of the object argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface IntObjFunction<T, R, E extends Throwable> {

        /**
         * Returns the given function instance. This is a convenience method for type inference.
         *
         * @param <T> the type of the object argument to the function
         * @param <R> the type of the result of the function
         * @param <E> the type of exception that may be thrown
         * @param function the function to return
         * @return the same function instance
         * @throws IllegalArgumentException if {@code function} is {@code null}.
         */
        static <T, R, E extends Throwable> IntObjFunction<T, R, E> of(final IntObjFunction<T, R, E> function) throws IllegalArgumentException {
            N.checkArgNotNull(function, cs.function);

            return function;
        }

        /**
         * Applies this function to the given arguments.
         *
         * @param i the int function argument
         * @param t the object function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code i}, {@code t}
         */
        R apply(int i, T t) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of an int value and an object.
     *
     * @param <T> the type of the object argument to the predicate
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface IntObjPredicate<T, E extends Throwable> {

        /**
         * Returns the given predicate instance. This is a convenience method for type inference.
         *
         * @param <T> the type of the object argument to the predicate
         * @param <E> the type of exception that may be thrown
         * @param predicate the predicate to return
         * @return the same predicate instance
         * @throws IllegalArgumentException if {@code predicate} is {@code null}.
         */
        static <T, E extends Throwable> IntObjPredicate<T, E> of(final IntObjPredicate<T, E> predicate) throws IllegalArgumentException {
            N.checkArgNotNull(predicate, cs.predicate);

            return predicate;
        }

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param i the int input argument
         * @param t the object input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code i}, {@code t}
         */
        boolean test(int i, T t) throws E;
    }

    /**
     * Represents an operation that accepts an int value and two objects and returns no result.
     *
     * @param <T> the type of the first object argument to the operation
     * @param <U> the type of the second object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntBiObjConsumer<T, U, E extends Throwable> {
        /**
         * Performs this operation on the given arguments.
         *
         * @param i the int input argument
         * @param t the first object input argument
         * @param u the second object input argument
         * @throws E if the consumer implementation throws while processing {@code i}, {@code t}, {@code u}
         */
        void accept(int i, T t, U u) throws E;
    }

    /**
     * Represents a function that accepts an int value and two objects and produces a result.
     *
     * @param <T> the type of the first object argument to the function
     * @param <U> the type of the second object argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface IntBiObjFunction<T, U, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param i the int function argument
         * @param t the first object function argument
         * @param u the second object function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code i}, {@code t}, {@code u}
         */
        R apply(int i, T t, U u) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of an int value and two objects.
     *
     * @param <T> the type of the first object argument to the predicate
     * @param <U> the type of the second object argument to the predicate
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface IntBiObjPredicate<T, U, E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param i the int input argument
         * @param t the first object input argument
         * @param u the second object input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code i}, {@code t}, {@code u}
         */
        boolean test(int i, T t, U u) throws E;
    }

    /**
     * Represents an operation that accepts two int values and an object and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface BiIntObjConsumer<T, E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param i the first int input argument
         * @param j the second int input argument
         * @param t the object input argument
         * @throws E if the consumer implementation throws while processing {@code i}, {@code j}, {@code t}
         */
        void accept(int i, int j, T t) throws E;
    }

    /**
     * Represents a function that accepts two int values and an object and produces a result.
     *
     * @param <T> the type of the object argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface BiIntObjFunction<T, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param i the first int function argument
         * @param j the second int function argument
         * @param t the object function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code i}, {@code j}, {@code t}
         */
        R apply(int i, int j, T t) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of two int values and an object.
     *
     * @param <T> the type of the object argument to the predicate
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface BiIntObjPredicate<T, E extends Throwable> {

        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param i the first int input argument
         * @param j the second int input argument
         * @param t the object input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code i}, {@code j}, {@code t}
         */
        boolean test(int i, int j, T t) throws E;
    }

    /**
     * Represents an operation that accepts a long value and an object and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface LongObjConsumer<T, E extends Throwable> {
        /**
         * Performs this operation on the given arguments.
         *
         * @param value the long input argument
         * @param t the object input argument
         * @throws E if the consumer implementation throws while processing {@code value}, {@code t}
         */
        void accept(long value, T t) throws E;
    }

    /**
     * Represents a function that accepts a long value and an object and produces a result.
     *
     * @param <T> the type of the object argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface LongObjFunction<T, R, E extends Throwable> {
        /**
         * Applies this function to the given arguments.
         *
         * @param value the long function argument
         * @param t the object function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code value}, {@code t}
         */
        R apply(long value, T t) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of a long value and an object.
     *
     * @param <T> the type of the object argument to the predicate
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface LongObjPredicate<T, E extends Throwable> {
        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param value the long input argument
         * @param t the object input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code value}, {@code t}
         */
        boolean test(long value, T t) throws E;
    }

    /**
     * Represents an operation that accepts a double value and an object and returns no result.
     *
     * @param <T> the type of the object argument to the operation
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface DoubleObjConsumer<T, E extends Throwable> {
        /**
         * Performs this operation on the given arguments.
         *
         * @param value the double input argument
         * @param t the object input argument
         * @throws E if the consumer implementation throws while processing {@code value}, {@code t}
         */
        void accept(double value, T t) throws E;
    }

    /**
     * Represents a function that accepts a double value and an object and produces a result.
     *
     * @param <T> the type of the object argument to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface DoubleObjFunction<T, R, E extends Throwable> {
        /**
         * Applies this function to the given arguments.
         *
         * @param value the double function argument
         * @param t the object function argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code value}, {@code t}
         */
        R apply(double value, T t) throws E;
    }

    /**
     * Represents a predicate (boolean-valued function) of a double value and an object.
     *
     * @param <T> the type of the object argument to the predicate
     * @param <E> the type of exception that the predicate may throw
     */
    @FunctionalInterface
    public interface DoubleObjPredicate<T, E extends Throwable> {
        /**
         * Evaluates this predicate on the given arguments.
         *
         * @param value the double input argument
         * @param t the object input argument
         * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
         * @throws E if the predicate implementation throws while testing {@code value}, {@code t}
         */
        boolean test(double value, T t) throws E;
    }

    /**
     * Represents a function that accepts a boolean array and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface BooleanNFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given boolean array.
         *
         * @param arguments the boolean array argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code arguments}
         */
        R apply(boolean... arguments) throws E;

        /**
         * Returns a composed function that first applies this function to its input,
         * and then applies the {@code after} function to the result.
         *
         * @param <V> the type of output of the {@code after} function, and of the composed function
         * @param after the function to apply after this function is applied
         * @return a composed function that first applies this function and then applies the {@code after} function
         * @throws IllegalArgumentException if {@code after} is {@code null}.
         */
        default <V> BooleanNFunction<V, E> andThen(final java.util.function.Function<? super R, ? extends V> after) throws IllegalArgumentException {
            N.checkArgNotNull(after, cs.after);

            return args -> after.apply(apply(args));
        }
    }

    /**
     * Represents a function that accepts a char array and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface CharNFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given char array.
         *
         * @param arguments the char array argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code arguments}
         */
        R apply(char... arguments) throws E;

        /**
         * Returns a composed function that first applies this function to its input,
         * and then applies the {@code after} function to the result.
         *
         * @param <V> the type of output of the {@code after} function, and of the composed function
         * @param after the function to apply after this function is applied
         * @return a composed function that first applies this function and then applies the {@code after} function
         * @throws IllegalArgumentException if {@code after} is {@code null}.
         */
        default <V> CharNFunction<V, E> andThen(final java.util.function.Function<? super R, ? extends V> after) throws IllegalArgumentException {
            N.checkArgNotNull(after, cs.after);

            return args -> after.apply(apply(args));
        }
    }

    /**
     * Represents a function that accepts a byte array and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ByteNFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given byte array.
         *
         * @param arguments the byte array argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code arguments}
         */
        R apply(byte... arguments) throws E;

        /**
         * Returns a composed function that first applies this function to its input,
         * and then applies the {@code after} function to the result.
         *
         * @param <V> the type of output of the {@code after} function, and of the composed function
         * @param after the function to apply after this function is applied
         * @return a composed function that first applies this function and then applies the {@code after} function
         * @throws IllegalArgumentException if {@code after} is {@code null}.
         */
        default <V> ByteNFunction<V, E> andThen(final java.util.function.Function<? super R, ? extends V> after) throws IllegalArgumentException {
            N.checkArgNotNull(after, cs.after);

            return args -> after.apply(apply(args));
        }
    }

    /**
     * Represents a function that accepts a short array and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface ShortNFunction<R, E extends Throwable> {
        /**
         * Applies this function to the given short array.
         *
         * @param arguments the short array argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code arguments}
         */
        R apply(short... arguments) throws E;

        /**
         * Returns a composed function that first applies this function to its input,
         * and then applies the {@code after} function to the result.
         *
         * @param <V> the type of output of the {@code after} function, and of the composed function
         * @param after the function to apply after this function is applied
         * @return a composed function that first applies this function and then applies the {@code after} function
         * @throws IllegalArgumentException if {@code after} is {@code null}.
         */
        default <V> ShortNFunction<V, E> andThen(final java.util.function.Function<? super R, ? extends V> after) throws IllegalArgumentException {
            N.checkArgNotNull(after, cs.after);

            return args -> after.apply(apply(args));
        }
    }

    /**
     * Represents a function that accepts an int array and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface IntNFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given int array.
         *
         * @param arguments the int array argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code arguments}
         */
        R apply(int... arguments) throws E;

        /**
         * Returns a composed function that first applies this function to its input,
         * and then applies the {@code after} function to the result.
         *
         * @param <V> the type of output of the {@code after} function, and of the composed function
         * @param after the function to apply after this function is applied
         * @return a composed function that first applies this function and then applies the {@code after} function
         * @throws IllegalArgumentException if {@code after} is {@code null}.
         */
        default <V> IntNFunction<V, E> andThen(final java.util.function.Function<? super R, ? extends V> after) throws IllegalArgumentException {
            N.checkArgNotNull(after, cs.after);

            return args -> after.apply(apply(args));
        }
    }

    /**
     * Represents a function that accepts a long array and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface LongNFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given long array.
         *
         * @param arguments the long array argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code arguments}
         */
        R apply(long... arguments) throws E;

        /**
         * Returns a composed function that first applies this function to its input,
         * and then applies the {@code after} function to the result.
         *
         * @param <V> the type of output of the {@code after} function, and of the composed function
         * @param after the function to apply after this function is applied
         * @return a composed function that first applies this function and then applies the {@code after} function
         * @throws IllegalArgumentException if {@code after} is {@code null}.
         */
        default <V> LongNFunction<V, E> andThen(final java.util.function.Function<? super R, ? extends V> after) throws IllegalArgumentException {
            N.checkArgNotNull(after, cs.after);

            return args -> after.apply(apply(args));
        }
    }

    /**
     * Represents a function that accepts a float array and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface FloatNFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given float array.
         *
         * @param arguments the float array argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code arguments}
         */
        R apply(float... arguments) throws E;

        /**
         * Returns a composed function that first applies this function to its input,
         * and then applies the {@code after} function to the result.
         *
         * @param <V> the type of output of the {@code after} function, and of the composed function
         * @param after the function to apply after this function is applied
         * @return a composed function that first applies this function and then applies the {@code after} function
         * @throws IllegalArgumentException if {@code after} is {@code null}.
         */
        default <V> FloatNFunction<V, E> andThen(final java.util.function.Function<? super R, ? extends V> after) throws IllegalArgumentException {
            N.checkArgNotNull(after, cs.after);

            return args -> after.apply(apply(args));
        }
    }

    /**
     * Represents a function that accepts a double array and produces a result.
     *
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface DoubleNFunction<R, E extends Throwable> {

        /**
         * Applies this function to the given double array.
         *
         * @param arguments the double array argument
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code arguments}
         */
        R apply(double... arguments) throws E;

        /**
         * Returns a composed function that first applies this function to its input,
         * and then applies the {@code after} function to the result.
         *
         * @param <V> the type of output of the {@code after} function, and of the composed function
         * @param after the function to apply after this function is applied
         * @return a composed function that first applies this function and then applies the {@code after} function
         * @throws IllegalArgumentException if {@code after} is {@code null}.
         */
        default <V> DoubleNFunction<V, E> andThen(final java.util.function.Function<? super R, ? extends V> after) throws IllegalArgumentException {
            N.checkArgNotNull(after, cs.after);

            return args -> after.apply(apply(args));
        }
    }

    /**
     * Represents a function that accepts a variable number of arguments and produces a result.
     *
     * @param <T> the type of the input arguments to the function
     * @param <R> the type of the result of the function
     * @param <E> the type of exception that the function may throw
     */
    @FunctionalInterface
    public interface NFunction<T, R, E extends Throwable> {

        /**
         * Applies this function to the given arguments.
         *
         * @param arguments the variable arguments of type T
         * @return the function result
         * @throws E if the function implementation throws while computing the result for {@code arguments}
         */
        @SuppressWarnings("unchecked")
        R apply(T... arguments) throws E;

        /**
         * Returns a composed function that first applies this function to its input,
         * and then applies the {@code after} function to the result.
         *
         * @param <V> the type of output of the {@code after} function, and of the composed function
         * @param after the function to apply after this function is applied
         * @return a composed function that first applies this function and then applies the {@code after} function
         * @throws IllegalArgumentException if {@code after} is {@code null}.
         */
        default <V> NFunction<T, V, E> andThen(final java.util.function.Function<? super R, ? extends V> after) throws IllegalArgumentException {
            N.checkArgNotNull(after, cs.after);

            return args -> after.apply(apply(args));
        }
    }

    /**
     * Represents an operation that accepts an int index and a boolean value and returns no result.
     * This is the indexed variant of BooleanConsumer.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntBooleanConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param idx the zero-based index associated with the value
         * @param e the boolean element at the index
         * @throws E if the consumer implementation throws while processing {@code idx}, {@code e}
         */
        void accept(int idx, boolean e) throws E;
    }

    /**
     * Represents an operation that accepts an int index and a char value and returns no result.
     * This is the indexed variant of CharConsumer.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntCharConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param idx the zero-based index associated with the value
         * @param e the char element at the index
         * @throws E if the consumer implementation throws while processing {@code idx}, {@code e}
         */
        void accept(int idx, char e) throws E;
    }

    /**
     * Represents an operation that accepts an int index and a byte value and returns no result.
     * This is the indexed variant of ByteConsumer.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntByteConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param idx the zero-based index associated with the value
         * @param e the byte element at the index
         * @throws E if the consumer implementation throws while processing {@code idx}, {@code e}
         */
        void accept(int idx, byte e) throws E;
    }

    /**
     * Represents an operation that accepts an int index and a short value and returns no result.
     * This is the indexed variant of ShortConsumer.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntShortConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param idx the zero-based index associated with the value
         * @param e the short element at the index
         * @throws E if the consumer implementation throws while processing {@code idx}, {@code e}
         */
        void accept(int idx, short e) throws E;
    }

    /**
     * Represents an operation that accepts two int values and returns no result.
     * The first int typically represents an index.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntIntConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param idx the zero-based index associated with the value
         * @param e the int element at the index
         * @throws E if the consumer implementation throws while processing {@code idx}, {@code e}
         */
        void accept(int idx, int e) throws E;
    }

    /**
     * Represents an operation that accepts an int index and a long value and returns no result.
     * This is the indexed variant of LongConsumer.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntLongConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param idx the zero-based index associated with the value
         * @param e the long element at the index
         * @throws E if the consumer implementation throws while processing {@code idx}, {@code e}
         */
        void accept(int idx, long e) throws E;
    }

    /**
     * Represents an operation that accepts an int index and a float value and returns no result.
     * This is the indexed variant of FloatConsumer.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntFloatConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param idx the zero-based index associated with the value
         * @param e the float element at the index
         * @throws E if the consumer implementation throws while processing {@code idx}, {@code e}
         */
        void accept(int idx, float e) throws E;
    }

    /**
     * Represents an operation that accepts an int index and a double value and returns no result.
     * This is the indexed variant of DoubleConsumer.
     *
     * @param <E> the type of exception that the consumer may throw
     */
    @FunctionalInterface
    public interface IntDoubleConsumer<E extends Throwable> {

        /**
         * Performs this operation on the given arguments.
         *
         * @param idx the zero-based index associated with the value
         * @param e the double element at the index
         * @throws E if the consumer implementation throws while processing {@code idx}, {@code e}
         */
        void accept(int idx, double e) throws E;
    }

    /**
     * Utility class containing functional interfaces that can throw two different types of exceptions.
     */
    public static final class EE {
        /** Prevents instantiation of this utility class. */
        private EE() {
            // Utility class.
        }

        /**
         * Represents a task that returns no result and may throw two types of exceptions.
         *
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface Runnable<E extends Throwable, E2 extends Throwable> {

            /**
             * Executes the task.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.Runnable<IOException, URISyntaxException> task = () -> {
             *     String text = Files.readString(Path.of("endpoint.txt"));
             *     System.out.println(new URI(text.trim()));
             * };
             * task.run();
             * }</pre>
             *
             * @throws E if the first type of error occurs during execution
             * @throws E2 if the second type of error occurs during execution
             */
            void run() throws E, E2;
        }

        /**
         * Represents a task that returns a result and may throw two types of exceptions.
         *
         * @param <R> the type of the result
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface Callable<R, E extends Throwable, E2 extends Throwable> {

            /**
             * Computes a result.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.Callable<URI, IOException, URISyntaxException> task = () -> {
             *     String text = Files.readString(Path.of("endpoint.txt"));
             *     return new URI(text.trim());
             * };
             * URI endpoint = task.call();
             * }</pre>
             *
             * @return the computed result
             * @throws E if the first type of error occurs during computation
             * @throws E2 if the second type of error occurs during computation
             */
            R call() throws E, E2;
        }

        /**
         * Represents a supplier of results that may throw two types of exceptions.
         *
         * @param <T> the type of results supplied by this supplier
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface Supplier<T, E extends Throwable, E2 extends Throwable> {

            /**
             * Gets a result.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.Supplier<URI, IOException, URISyntaxException> supplier = () -> {
             *     String text = Files.readString(Path.of("endpoint.txt"));
             *     return new URI(text.trim());
             * };
             * URI endpoint = supplier.get();
             * }</pre>
             *
             * @return a result
             * @throws E if the first type of error occurs while getting the result
             * @throws E2 if the second type of error occurs while getting the result
             */
            T get() throws E, E2;
        }

        /**
         * Represents a predicate (boolean-valued function) of one argument that may throw two types of exceptions.
         *
         * @param <T> the type of the input to the predicate
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface Predicate<T, E extends Throwable, E2 extends Throwable> {

            /**
             * Evaluates this predicate on the given argument.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.Predicate<Path, IOException, URISyntaxException> absolute = file -> {
             *     return new URI(Files.readString(file).trim()).isAbsolute();
             * };
             * }</pre>
             *
             * @param t the input argument
             * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
             * @throws E if the first type of error occurs during evaluation
             * @throws E2 if the second type of error occurs during evaluation
             */
            boolean test(T t) throws E, E2;
        }

        /**
         * Represents a predicate (boolean-valued function) of two arguments that may throw two types of exceptions.
         *
         * @param <T> the type of the first argument to the predicate
         * @param <U> the type of the second argument to the predicate
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface BiPredicate<T, U, E extends Throwable, E2 extends Throwable> {

            /**
             * Evaluates this predicate on the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.BiPredicate<Path, String, IOException, URISyntaxException> matchesScheme = (file, scheme) -> {
             *     URI endpoint = new URI(Files.readString(file).trim());
             *     return scheme.equalsIgnoreCase(endpoint.getScheme());
             * };
             * }</pre>
             *
             * @param t the first input argument
             * @param u the second input argument
             * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
             * @throws E if the first type of error occurs during evaluation
             * @throws E2 if the second type of error occurs during evaluation
             */
            boolean test(T t, U u) throws E, E2;
        }

        /**
         * Represents a predicate (boolean-valued function) of three arguments that may throw two types of exceptions.
         *
         * @param <A> the type of the first argument to the predicate
         * @param <B> the type of the second argument to the predicate
         * @param <C> the type of the third argument to the predicate
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface TriPredicate<A, B, C, E extends Throwable, E2 extends Throwable> {

            /**
             * Evaluates this predicate on the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.TriPredicate<Path, String, String, IOException, URISyntaxException> matchesServer = (file, scheme, host) -> {
             *     URI endpoint = new URI(Files.readString(file).trim());
             *     return scheme.equalsIgnoreCase(endpoint.getScheme()) && host.equalsIgnoreCase(endpoint.getHost());
             * };
             * }</pre>
             *
             * @param a the first input argument
             * @param b the second input argument
             * @param c the third input argument
             * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
             * @throws E if the first type of error occurs during evaluation
             * @throws E2 if the second type of error occurs during evaluation
             */
            boolean test(A a, B b, C c) throws E, E2;
        }

        /**
         * Represents a function that accepts one argument and produces a result, and may throw two types of exceptions.
         *
         * @param <T> the type of the input to the function
         * @param <R> the type of the result of the function
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface Function<T, R, E extends Throwable, E2 extends Throwable> {

            /**
             * Applies this function to the given argument.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.Function<Path, URI, IOException, URISyntaxException> load = file -> {
             *     return new URI(Files.readString(file).trim());
             * };
             * }</pre>
             *
             * @param t the function argument
             * @return the function result
             * @throws E if the first type of error occurs during function execution
             * @throws E2 if the second type of error occurs during function execution
             */
            R apply(T t) throws E, E2;
        }

        /**
         * Represents a function that accepts two arguments and produces a result, and may throw two types of exceptions.
         *
         * @param <T> the type of the first argument to the function
         * @param <U> the type of the second argument to the function
         * @param <R> the type of the result of the function
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface BiFunction<T, U, R, E extends Throwable, E2 extends Throwable> {

            /**
             * Applies this function to the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.BiFunction<Path, String, URI, IOException, URISyntaxException> resolve = (file, relative) -> {
             *     URI base = new URI(Files.readString(file).trim());
             *     return base.resolve(new URI(relative));
             * };
             * }</pre>
             *
             * @param t the first function argument
             * @param u the second function argument
             * @return the function result
             * @throws E if the first type of error occurs during function execution
             * @throws E2 if the second type of error occurs during function execution
             */
            R apply(T t, U u) throws E, E2;
        }

        /**
         * Represents a function that accepts three arguments and produces a result, and may throw two types of exceptions.
         *
         * @param <A> the type of the first argument to the function
         * @param <B> the type of the second argument to the function
         * @param <C> the type of the third argument to the function
         * @param <R> the type of the result of the function
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface TriFunction<A, B, C, R, E extends Throwable, E2 extends Throwable> {

            /**
             * Applies this function to the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.TriFunction<Path, String, String, URI, IOException, URISyntaxException> resolve = (file, folder, name) -> {
             *     URI base = new URI(Files.readString(file).trim());
             *     return base.resolve(new URI(folder)).resolve(new URI(name));
             * };
             * }</pre>
             *
             * @param a the first function argument
             * @param b the second function argument
             * @param c the third function argument
             * @return the function result
             * @throws E if the first type of error occurs during function execution
             * @throws E2 if the second type of error occurs during function execution
             */
            R apply(A a, B b, C c) throws E, E2;
        }

        /**
         * Represents an operation that accepts a single input argument and returns no result, and may throw two types of exceptions.
         *
         * @param <T> the type of the input to the operation
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface Consumer<T, E extends Throwable, E2 extends Throwable> {

            /**
             * Performs this operation on the given argument.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.Consumer<Path, IOException, URISyntaxException> show = file -> {
             *     System.out.println(new URI(Files.readString(file).trim()));
             * };
             * }</pre>
             *
             * @param t the input argument
             * @throws E if the first type of error occurs during operation execution
             * @throws E2 if the second type of error occurs during operation execution
             */
            void accept(T t) throws E, E2;
        }

        /**
         * Represents an operation that accepts two input arguments and returns no result, and may throw two types of exceptions.
         *
         * @param <T> the type of the first argument to the operation
         * @param <U> the type of the second argument to the operation
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface BiConsumer<T, U, E extends Throwable, E2 extends Throwable> {

            /**
             * Performs this operation on the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.BiConsumer<Path, PrintStream, IOException, URISyntaxException> print = (file, out) -> {
             *     URI endpoint = new URI(Files.readString(file).trim());
             *     out.println(endpoint.toASCIIString());
             * };
             * }</pre>
             *
             * @param t the first input argument
             * @param u the second input argument
             * @throws E if the first type of error occurs during operation execution
             * @throws E2 if the second type of error occurs during operation execution
             */
            void accept(T t, U u) throws E, E2;
        }

        /**
         * Represents an operation that accepts three input arguments and returns no result, and may throw two types of exceptions.
         *
         * @param <A> the type of the first argument to the operation
         * @param <B> the type of the second argument to the operation
         * @param <C> the type of the third argument to the operation
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         */
        @FunctionalInterface
        public interface TriConsumer<A, B, C, E extends Throwable, E2 extends Throwable> {

            /**
             * Performs this operation on the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EE.TriConsumer<Path, String, PrintStream, IOException, URISyntaxException> print = (file, label, out) -> {
             *     URI endpoint = new URI(Files.readString(file).trim());
             *     out.println(label + " = " + endpoint.toASCIIString());
             * };
             * }</pre>
             *
             * @param a the first input argument
             * @param b the second input argument
             * @param c the third input argument
             * @throws E if the first type of error occurs during operation execution
             * @throws E2 if the second type of error occurs during operation execution
             */
            void accept(A a, B b, C c) throws E, E2;
        }
    }

    /**
     * Utility class containing functional interfaces that can throw three different types of exceptions.
     */
    public static final class EEE {

        /** Prevents instantiation of this utility class. */
        private EEE() {
            // Utility class.
        }

        /**
         * Represents a task that returns no result and may throw three types of exceptions.
         *
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface Runnable<E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Executes the task.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * BlockingQueue<Path> files = new LinkedBlockingQueue<>(List.of(Path.of("endpoint.txt")));
             * Throwables.EEE.Runnable<IOException, URISyntaxException, InterruptedException> task = () -> {
             *     String text = Files.readString(files.take());
             *     System.out.println(new URI(text.trim()));
             * };
             * task.run();
             * }</pre>
             *
             * @throws E if the first type of error occurs during execution
             * @throws E2 if the second type of error occurs during execution
             * @throws E3 if the third type of error occurs during execution
             */
            void run() throws E, E2, E3;
        }

        /**
         * Represents a task that returns a result and may throw three types of exceptions.
         *
         * @param <R> the type of the result
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface Callable<R, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Computes a result.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * BlockingQueue<Path> files = new LinkedBlockingQueue<>(List.of(Path.of("endpoint.txt")));
             * Throwables.EEE.Callable<URI, IOException, URISyntaxException, InterruptedException> task = () -> {
             *     String text = Files.readString(files.take());
             *     return new URI(text.trim());
             * };
             * URI endpoint = task.call();
             * }</pre>
             *
             * @return the computed result
             * @throws E if the first type of error occurs during computation
             * @throws E2 if the second type of error occurs during computation
             * @throws E3 if the third type of error occurs during computation
             */
            R call() throws E, E2, E3;
        }

        /**
         * Represents a supplier of results that may throw three types of exceptions.
         *
         * @param <T> the type of results supplied by this supplier
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface Supplier<T, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Gets a result.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * BlockingQueue<Path> files = new LinkedBlockingQueue<>(List.of(Path.of("endpoint.txt")));
             * Throwables.EEE.Supplier<URI, IOException, URISyntaxException, InterruptedException> supplier = () -> {
             *     String text = Files.readString(files.take());
             *     return new URI(text.trim());
             * };
             * URI endpoint = supplier.get();
             * }</pre>
             *
             * @return a result
             * @throws E if the first type of error occurs while getting the result
             * @throws E2 if the second type of error occurs while getting the result
             * @throws E3 if the third type of error occurs while getting the result
             */
            T get() throws E, E2, E3;
        }

        /**
         * Represents a predicate (boolean-valued function) of one argument that may throw three types of exceptions.
         *
         * @param <T> the type of the input to the predicate
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface Predicate<T, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Evaluates this predicate on the given argument.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EEE.Predicate<BlockingQueue<Path>, IOException, URISyntaxException, InterruptedException> absolute = files -> {
             *     return new URI(Files.readString(files.take()).trim()).isAbsolute();
             * };
             * }</pre>
             *
             * @param t the input argument
             * @return {@code true} if the input argument matches the predicate, otherwise {@code false}
             * @throws E if the first type of error occurs during evaluation
             * @throws E2 if the second type of error occurs during evaluation
             * @throws E3 if the third type of error occurs during evaluation
             */
            boolean test(T t) throws E, E2, E3;
        }

        /**
         * Represents a predicate (boolean-valued function) of two arguments that may throw three types of exceptions.
         *
         * @param <T> the type of the first argument to the predicate
         * @param <U> the type of the second argument to the predicate
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface BiPredicate<T, U, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Evaluates this predicate on the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EEE.BiPredicate<BlockingQueue<Path>, String,
             *         IOException, URISyntaxException, InterruptedException> matchesScheme = (files, scheme) -> {
             *     URI endpoint = new URI(Files.readString(files.take()).trim());
             *     return scheme.equalsIgnoreCase(endpoint.getScheme());
             * };
             * }</pre>
             *
             * @param t the first input argument
             * @param u the second input argument
             * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
             * @throws E if the first type of error occurs during evaluation
             * @throws E2 if the second type of error occurs during evaluation
             * @throws E3 if the third type of error occurs during evaluation
             */
            boolean test(T t, U u) throws E, E2, E3;
        }

        /**
         * Represents a predicate (boolean-valued function) of three arguments that may throw three types of exceptions.
         *
         * @param <A> the type of the first argument to the predicate
         * @param <B> the type of the second argument to the predicate
         * @param <C> the type of the third argument to the predicate
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface TriPredicate<A, B, C, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Evaluates this predicate on the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EEE.TriPredicate<BlockingQueue<Path>, String, String,
             *         IOException, URISyntaxException, InterruptedException> matchesServer = (files, scheme, host) -> {
             *     URI endpoint = new URI(Files.readString(files.take()).trim());
             *     return scheme.equalsIgnoreCase(endpoint.getScheme()) && host.equalsIgnoreCase(endpoint.getHost());
             * };
             * }</pre>
             *
             * @param a the first input argument
             * @param b the second input argument
             * @param c the third input argument
             * @return {@code true} if the input arguments match the predicate, otherwise {@code false}
             * @throws E if the first type of error occurs during evaluation
             * @throws E2 if the second type of error occurs during evaluation
             * @throws E3 if the third type of error occurs during evaluation
             */
            boolean test(A a, B b, C c) throws E, E2, E3;
        }

        /**
         * Represents a function that accepts one argument and produces a result, and may throw three types of exceptions.
         *
         * @param <T> the type of the input to the function
         * @param <R> the type of the result of the function
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface Function<T, R, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Applies this function to the given argument.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EEE.Function<BlockingQueue<Path>, URI, IOException, URISyntaxException, InterruptedException> load = files -> {
             *     return new URI(Files.readString(files.take()).trim());
             * };
             * }</pre>
             *
             * @param t the function argument
             * @return the function result
             * @throws E if the first type of error occurs during function execution
             * @throws E2 if the second type of error occurs during function execution
             * @throws E3 if the third type of error occurs during function execution
             */
            R apply(T t) throws E, E2, E3;
        }

        /**
         * Represents a function that accepts two arguments and produces a result, and may throw three types of exceptions.
         *
         * @param <T> the type of the first argument to the function
         * @param <U> the type of the second argument to the function
         * @param <R> the type of the result of the function
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface BiFunction<T, U, R, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Applies this function to the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EEE.BiFunction<BlockingQueue<Path>, String, URI,
             *         IOException, URISyntaxException, InterruptedException> resolve = (files, relative) -> {
             *     URI base = new URI(Files.readString(files.take()).trim());
             *     return base.resolve(new URI(relative));
             * };
             * }</pre>
             *
             * @param t the first function argument
             * @param u the second function argument
             * @return the function result
             * @throws E if the first type of error occurs during function execution
             * @throws E2 if the second type of error occurs during function execution
             * @throws E3 if the third type of error occurs during function execution
             */
            R apply(T t, U u) throws E, E2, E3;
        }

        /**
         * Represents a function that accepts three arguments and produces a result, and may throw three types of exceptions.
         *
         * @param <A> the type of the first argument to the function
         * @param <B> the type of the second argument to the function
         * @param <C> the type of the third argument to the function
         * @param <R> the type of the result of the function
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface TriFunction<A, B, C, R, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Applies this function to the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EEE.TriFunction<BlockingQueue<Path>, String, String, URI,
             *         IOException, URISyntaxException, InterruptedException> resolve = (files, folder, name) -> {
             *     URI base = new URI(Files.readString(files.take()).trim());
             *     return base.resolve(new URI(folder)).resolve(new URI(name));
             * };
             * }</pre>
             *
             * @param a the first function argument
             * @param b the second function argument
             * @param c the third function argument
             * @return the function result
             * @throws E if the first type of error occurs during function execution
             * @throws E2 if the second type of error occurs during function execution
             * @throws E3 if the third type of error occurs during function execution
             */
            R apply(A a, B b, C c) throws E, E2, E3;
        }

        /**
         * Represents an operation that accepts a single input argument and returns no result, and may throw three types of exceptions.
         *
         * @param <T> the type of the input to the operation
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface Consumer<T, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Performs this operation on the given argument.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EEE.Consumer<BlockingQueue<Path>, IOException, URISyntaxException, InterruptedException> show = files -> {
             *     System.out.println(new URI(Files.readString(files.take()).trim()));
             * };
             * }</pre>
             *
             * @param t the input argument
             * @throws E if the first type of error occurs during operation execution
             * @throws E2 if the second type of error occurs during operation execution
             * @throws E3 if the third type of error occurs during operation execution
             */
            void accept(T t) throws E, E2, E3;
        }

        /**
         * Represents an operation that accepts two input arguments and returns no result, and may throw three types of exceptions.
         *
         * @param <T> the type of the first argument to the operation
         * @param <U> the type of the second argument to the operation
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface BiConsumer<T, U, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Performs this operation on the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EEE.BiConsumer<BlockingQueue<Path>, PrintStream,
             *         IOException, URISyntaxException, InterruptedException> print = (files, out) -> {
             *     URI endpoint = new URI(Files.readString(files.take()).trim());
             *     out.println(endpoint.toASCIIString());
             * };
             * }</pre>
             *
             * @param t the first input argument
             * @param u the second input argument
             * @throws E if the first type of error occurs during operation execution
             * @throws E2 if the second type of error occurs during operation execution
             * @throws E3 if the third type of error occurs during operation execution
             */
            void accept(T t, U u) throws E, E2, E3;
        }

        /**
         * Represents an operation that accepts three input arguments and returns no result, and may throw three types of exceptions.
         *
         * @param <A> the type of the first argument to the operation
         * @param <B> the type of the second argument to the operation
         * @param <C> the type of the third argument to the operation
         * @param <E> the type of the first exception that may be thrown
         * @param <E2> the type of the second exception that may be thrown
         * @param <E3> the type of the third exception that may be thrown
         */
        @FunctionalInterface
        public interface TriConsumer<A, B, C, E extends Throwable, E2 extends Throwable, E3 extends Throwable> {

            /**
             * Performs this operation on the given arguments.
             *
             * <p><b>Usage Examples:</b></p>
             * <pre>{@code
             * Throwables.EEE.TriConsumer<BlockingQueue<Path>, String, PrintStream,
             *         IOException, URISyntaxException, InterruptedException> print = (files, label, out) -> {
             *     URI endpoint = new URI(Files.readString(files.take()).trim());
             *     out.println(label + " = " + endpoint.toASCIIString());
             * };
             * }</pre>
             *
             * @param a the first input argument
             * @param b the second input argument
             * @param c the third input argument
             * @throws E if the first type of error occurs during operation execution
             * @throws E2 if the second type of error occurs during operation execution
             * @throws E3 if the third type of error occurs during operation execution
             */
            void accept(A a, B b, C c) throws E, E2, E3;
        }
    }

    /**
     * A thread-safe lazy initializer that defers the creation of the underlying value until first access.
     * The value is computed using the provided supplier; once initialization succeeds, subsequent calls return the cached value (a failed initialization is retried on the next call).
     *
     * @param <T> the type of the value to be lazily initialized
     * @param <E> the type of exception that may be thrown during initialization
     */
    static final class LazyInitializer<T, E extends Throwable> implements Throwables.Supplier<T, E> {
        /**
         * A private monitor rather than {@code this}: this object is what the caller receives from
         * {@code Fnn.memoize(Throwables.Supplier)} and {@code N.lazyInitChecked(Throwables.Supplier)}, and a caller
         * doing {@code synchronized (lazy) { ... }} does not acquire the initialization monitor.
         */
        private final Object lock = new Object();

        /** Supplier retained until initialization succeeds. */
        private Supplier<T, E> supplier;

        /** Whether a value, including {@code null}, has been initialized successfully. */
        private volatile boolean initialized = false;

        /** Cached value; published by the volatile write to {@link #initialized}. */
        private T value = null;

        /** Guards against recursive access while the supplier is running. */
        private boolean initializing = false;

        /** Shared by all recursive accesses in one attempt, then cleared so failures remain retryable. */
        private IllegalStateException recursiveFailure = null;

        /**
         * Creates an initializer backed by {@code supplier}.
         *
         * @param supplier the non-null supplier to invoke on first access
         * @throws IllegalArgumentException if {@code supplier} is {@code null}
         */
        LazyInitializer(final Throwables.Supplier<T, E> supplier) throws IllegalArgumentException {
            this.supplier = N.checkArgNotNull(supplier, cs.supplier);
        }

        /**
         * Creates a new LazyInitializer with the specified supplier.
         * If the supplier is already a LazyInitializer, it is returned as-is to avoid double-wrapping.
         *
         * <p>The returned LazyInitializer calls the supplier on the first invocation of {@code get()}; once it
         * succeeds the result is cached and the supplier is never called again (a failed initialization is retried
         * on the next call). The initialization is thread-safe using double-checked locking.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // LazyInitializer is internal. Callers obtain one through N.lazyInitChecked.
         * Throwables.Supplier<String, IOException> load = N.lazyInitChecked(() ->
         *     Files.readString(Path.of("config.txt"))
         * );
         * String config = load.get();   // reads the file on the first call
         * String cached = load.get();   // returns the cached value
         * }</pre>
         *
         * @param <T> the type of the value to be lazily initialized
         * @param <E> the type of exception that may be thrown during initialization
         * @param supplier the supplier that will provide the value when first requested
         * @return a LazyInitializer that will use the provided supplier
         * @throws IllegalArgumentException if {@code supplier} is {@code null}.
         */
        public static <T, E extends Throwable> LazyInitializer<T, E> of(final Throwables.Supplier<T, E> supplier) throws IllegalArgumentException {
            if (supplier instanceof LazyInitializer<T, E> lazy) {
                return lazy;
            }

            return new LazyInitializer<>(supplier);
        }

        /**
         * Gets the lazily initialized value. On first access, the value is computed using the supplier
         * and cached for subsequent calls. After successful initialization, the supplier reference is
         * released so objects captured only for construction can be reclaimed. This method is thread-safe:
         * initialization is serialized on a private monitor, not on this object. Synchronizing on this
         * initializer does not prevent another thread from initializing it or accessing its cached value.
         *
         * @return the lazily initialized value
         * @throws IllegalStateException if the value is accessed recursively from within its own initialization
         * @throws E if the supplier throws an exception during initialization
         */
        @Override
        public T get() throws IllegalStateException, E {
            if (!initialized) {
                synchronized (lock) {
                    if (!initialized) {
                        if (initializing) {
                            if (recursiveFailure == null) {
                                recursiveFailure = new IllegalStateException("Recursive initialization of deferred value");
                            }

                            throw recursiveFailure;
                        }

                        initializing = true;

                        try {
                            final T computed = supplier.get();

                            // A supplier may catch the recursive-access exception. Do not publish a
                            // value from an initialization attempt that already violated the invariant, and do not
                            // even store it: the rejected object would otherwise stay reachable from this
                            // initializer until some later attempt succeeded (forever, if none does).
                            if (recursiveFailure != null) {
                                throw recursiveFailure;
                            }

                            value = computed;
                            supplier = null;
                            initialized = true;
                        } finally {
                            initializing = false;
                            recursiveFailure = null;
                        }
                    }
                }
            }

            return value;
        }
    }
}
