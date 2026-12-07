/*
 * Copyright (c) 2022, Haiyang Li.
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

import java.util.NoSuchElementException;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;

/**
 * This class represents a Holder that can hold a value of type {@code T}.
 * It implements the {@link Mutable} interface, indicating that the value it holds can be changed.
 * The class provides methods to set and get the value, as well as other utility methods for operations like checking if the value is {@code null},
 * updating the value, and performing actions if the value is not {@code null}.
 *
 * <p><b>Thread safety:</b> The internal value field is declared {@code volatile}, so individual
 * reads via {@link #value()} / {@link #getValue()} and individual writes via {@link #setValue(Object)}
 * have happens-before semantics across threads. However, compound operations such as
 * {@link #getAndSet(Object)}, {@link #setAndGet(Object)}, {@link #getAndUpdate(Throwables.UnaryOperator)},
 * {@link #updateAndGet(Throwables.UnaryOperator)} and {@link #setIf(Throwables.Predicate, Object)} are
 * <em>not</em> atomic and do not provide compare-and-set semantics. If multiple threads use this class
 * concurrently and at least one performs a compound update, external synchronization (or a different
 * primitive such as {@link java.util.concurrent.atomic.AtomicReference}) is required.</p>
 *
 * <h2>{@code Holder} vs {@link Nullable}</h2>
 *
 * <p>Both types wrap a single value of {@code T}, but they answer different questions.
 * {@code Holder} is a <b>mutable single-slot box</b> — a place to stash and reassign a value,
 * useful inside lambdas, as an out-parameter, or as a single-value accumulator. {@link Nullable}
 * is an <b>immutable, tri-state Optional</b> — it distinguishes <em>absent</em> from
 * <em>present-with-{@code null}</em> from <em>present-with-non-null</em>, and exposes a
 * functional API for safe, non-mutating access.</p>
 *
 * <table>
 *   <caption>Holder vs Nullable</caption>
 *   <tr>
 *     <th>Aspect</th>
 *     <th>{@code Holder<T>}</th>
 *     <th>{@code Nullable<T>}</th>
 *   </tr>
 *   <tr>
 *     <td>Mutability</td>
 *     <td><b>Mutable</b> — implements {@link Mutable}; the held value can be reassigned</td>
 *     <td><b>Immutable</b> — implements {@link Immutable}; both the value and the present/absent
 *         state are fixed at construction</td>
 *   </tr>
 *   <tr>
 *     <td>State model</td>
 *     <td>Single slot: always "present" (it may contain {@code null} or a {@code non-null} value, but
 *         the holder itself always exists). No notion of "absent."</td>
 *     <td>Tri-state: {@code absent} | {@code present(null)} | {@code present(non-null)} —
 *         use {@link Nullable#isPresent()} together with {@link Nullable#isNull()} /
 *         {@link Nullable#isNotNull()} to distinguish.</td>
 *   </tr>
 *   <tr>
 *     <td>Thread visibility</td>
 *     <td>{@code volatile} field — single reads/writes are visible across threads, but
 *         compound operations are <em>not</em> atomic. Use {@link java.util.concurrent.atomic.AtomicReference}
 *         for true CAS semantics.</td>
 *     <td>Not applicable — instances are immutable and freely shareable.</td>
 *   </tr>
 *   <tr>
 *     <td>Hash/equals stability</td>
 *     <td>Hash code changes when the value is mutated — unsafe as a hash-table key while mutating</td>
 *     <td>The wrapper state is fixed, but hash stability still requires the contained value's
 *         {@code equals}/{@code hashCode} behavior to remain stable</td>
 *   </tr>
 *   <tr>
 *     <td>API style</td>
 *     <td>Read/write: {@link #value()}, {@link #setValue(Object)}, {@link #getAndSet(Object)},
 *         {@link #updateAndGet(Throwables.UnaryOperator)}, {@link #setIf(Throwables.Predicate, Object)}.
 *         Also offers {@link #ifNotNull(Throwables.Consumer)} for side-effects.</td>
 *     <td>Functional, Optional-like: {@code orElse}, {@code orElseGet}, {@code orElseThrow},
 *         {@code map}, {@code filter}, {@code ifPresent}, {@code ifPresentOrElse}, plus the tri-state
 *         predicates {@code isPresent}, {@code isNull}, {@code isNotNull}.</td>
 *   </tr>
 *   <tr>
 *     <td>Use when</td>
 *     <td>You need a mutable single-value box — e.g. capturing a value from inside a lambda,
 *         passing a value back from a callback, building up state across iterations, or an
 *         "out parameter" idiom.</td>
 *     <td>You are returning or modeling a query result and {@code null} is a meaningful, distinct
 *         outcome (e.g. "key exists but value is {@code null}" vs "key absent"), or you want
 *         {@link java.util.Optional}-style chaining without losing the ability to represent {@code null}.</td>
 *   </tr>
 * </table>
 *
 * <p><b>Quick rule of thumb:</b> if you are about to <em>write</em> to it, you want
 * {@code Holder}. If you are about to <em>read</em> from it and may need to express "no result"
 * separately from "result was {@code null}", you want {@code Nullable}.</p>
 *
 * @param <T> The type of the value this Holder can hold.
 * @see com.landawn.abacus.util.u.Optional
 * @see com.landawn.abacus.util.u.Nullable
 * @see com.landawn.abacus.util.Result
 * @see com.landawn.abacus.util.Pair
 * @see com.landawn.abacus.util.Triple
 * @see com.landawn.abacus.util.Tuple
 * @see java.util.concurrent.atomic.AtomicReference
 */
public final class Holder<T> implements Mutable {

    private volatile T value;

    /**
     * Constructs a new Holder with a {@code null} value.
     *
     * <p>The created Holder can later be populated with a value using
     * {@link #setValue(Object)} or other setter methods.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = new Holder<>();
     * holder.setValue("Hello");
     * }</pre>
     */
    public Holder() {
        this(null);
    }

    /**
     * Constructs a new Holder with the specified initial value.
     * This constructor is package-private and intended for internal use.
     * Use {@link #of(Object)} to create new Holder instances.
     *
     * @param value the initial value to be held by this Holder, may be {@code null}.
     */
    Holder(final T value) {
        this.value = value;
    }

    /**
     * Creates a new Holder instance containing the specified value.
     *
     * <p>This is a static factory method that provides a convenient and type-safe way to create
     * a Holder instance. The method allows for type inference, making the code more concise.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Integer> holder = Holder.of(42);
     * Holder<String> nullHolder = Holder.of(null);
     * }</pre>
     *
     * @param <T> the type of the value to be held.
     * @param value the value to be held by the new Holder, may be {@code null}.
     * @return a new Holder instance containing the specified value.
     */
    public static <T> Holder<T> of(final T value) {
        return new Holder<>(value);
    }

    /**
     * Returns the value held by this Holder.
     *
     * <p>This method provides direct access to the held value without any {@code null} checks or
     * validation. The caller is responsible for handling potential {@code null} values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("test");
     * String value = holder.value();   // returns "test"
     * }</pre>
     *
     * @return the value held by this Holder, may be {@code null}.
     */
    public T value() {
        return value;
    }

    /**
     * Returns the value held by this Holder.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("test");
     * String value = holder.getValue();   // returns "test"
     * }</pre>
     *
     * @return the value held by this Holder, may be {@code null}.
     * @deprecated Use the more concise {@link #value()} method instead.
     */
    @Deprecated
    public T getValue() {
        return value;
    }

    /**
     * Sets the value held by this Holder to the specified value.
     *
     * <p>This method replaces any existing value with the new value. The new value can be
     * {@code null}, which effectively clears the Holder. No value is returned; use
     * {@link #setAndGet(Object)} if you need the value returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Integer> holder = Holder.of(10);
     * holder.setValue(20);   // holder now contains 20
     * }</pre>
     *
     * @param value the new value to be held by this Holder, may be {@code null}.
     */
    public void setValue(final T value) {
        this.value = value;
    }

    /**
     * Sets the value to the given updated value and returns the previous value.
     *
     * <p>This method performs a swap operation: it sets the new value and returns what was
     * previously held. This is particularly useful in scenarios where you need to track state
     * changes or implement swap-based algorithms.</p>
     *
     * <p><b>Note:</b> This operation is <b>not</b> atomic or thread-safe.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("old");
     * String previous = holder.getAndSet("new");   // returns previous = "old", holder now contains "new"
     * }</pre>
     *
     * @param value the new value to be set, may be {@code null}.
     * @return the previous value held by this Holder before the update, may be {@code null}.
     */
    public T getAndSet(final T value) {
        final T result = this.value;
        this.value = value;
        return result;
    }

    /**
     * Sets the value to the given updated value and returns the new value.
     *
     * <p>This method sets a new value and returns that same value, allowing for method chaining
     * or immediate usage of the newly set value. While the return value is the same as the
     * parameter, this pattern is useful in functional programming contexts.</p>
     *
     * <p><b>Note:</b> Despite its {@code AtomicReference}-style name, this operation is <b>not</b>
     * atomic or thread-safe.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Integer> holder = Holder.of(10);
     * Integer newValue = holder.setAndGet(20);   // returns newValue = 20, holder contains 20
     * }</pre>
     *
     * @param value the new value to be set, may be {@code null}.
     * @return the new value that was just set (same as the parameter), may be {@code null}.
     */
    public T setAndGet(final T value) {
        this.value = value;
        return value;
    }

    /**
     * Updates the current value with the result of applying the given function,
     * returning the previous value.
     *
     * <p>The function is applied to the current value to compute a new value, which then replaces
     * the current value. This method returns the original value before the update. This is useful
     * when you need to perform transformations while keeping track of the old state.</p>
     *
     * <p><b>Note:</b> This operation is <b>not</b> atomic or thread-safe.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Integer> holder = Holder.of(5);
     * Integer old = holder.getAndUpdate(n -> n * 2);   // returns old = 5, holder now contains 10
     * }</pre>
     *
     * @param <E> the type of exception that the update function may throw.
     * @param updateFunction the function that takes the current value and returns a new value
     * @return the previous value held by this Holder before the update, may be {@code null}.
     * @throws IllegalArgumentException if {@code updateFunction} is {@code null}.
     * @throws E if the update function throws an exception.
     */
    public <E extends Exception> T getAndUpdate(final Throwables.UnaryOperator<T, E> updateFunction) throws IllegalArgumentException, E {
        N.checkArgNotNull(updateFunction, cs.updateFunction);

        final T oldValue = value;
        value = updateFunction.apply(oldValue);
        return oldValue;
    }

    /**
     * Updates the current value with the result of applying the given function,
     * returning the updated value.
     *
     * <p>The function is applied to the current value to compute a new value, which then replaces
     * the current value. Unlike {@link #getAndUpdate(Throwables.UnaryOperator)}, this method
     * returns the new value after the update rather than the old value.</p>
     *
     * <p><b>Note:</b> This operation is <b>not</b> atomic or thread-safe.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Integer> holder = Holder.of(5);
     * Integer updated = holder.updateAndGet(n -> n * 2);   // returns updated = 10, holder contains 10
     * }</pre>
     *
     * @param <E> the type of exception that the update function may throw.
     * @param updateFunction the function that takes the current value and returns a new value
     * @return the new value held by this Holder after the update, may be {@code null}.
     * @throws IllegalArgumentException if {@code updateFunction} is {@code null}.
     * @throws E if the update function throws an exception.
     */
    public <E extends Exception> T updateAndGet(final Throwables.UnaryOperator<T, E> updateFunction) throws IllegalArgumentException, E {
        N.checkArgNotNull(updateFunction, cs.updateFunction);

        final T newValue = updateFunction.apply(value);
        value = newValue;
        return newValue;
    }

    /**
     * Sets the value to the specified new value if the given predicate returns {@code true}
     * when tested with the current value.
     *
     * <p>This method provides conditional update functionality. The predicate is evaluated
     * against the current value, and only if it returns {@code true} will the new value be set.
     * This is useful for implementing compare-and-set semantics or conditional updates based
     * on the current state.</p>
     *
     * <p><b>Note:</b> This operation is <b>not</b> atomic and does not provide true
     * compare-and-set semantics; the predicate test and the subsequent assignment are
     * performed in two separate steps without synchronization.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Integer> holder = Holder.of(5);
     * boolean updated = holder.setIf(n -> n != null && n < 10, 10);   // returns true, holder now contains 10
     * boolean notUpdated = holder.setIf(n -> n != null && n < 5, 3);  // returns false, holder still contains 10
     * }</pre>
     *
     * @param <E> the type of exception that the predicate may throw.
     * @param predicate the predicate that tests the current value
     * @param newValue the new value to set if the predicate returns {@code true}, may be {@code null}.
     * @return {@code true} if the value was updated, {@code false} otherwise.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception.
     */
    public <E extends Exception> boolean setIf(final Throwables.Predicate<? super T, E> predicate, final T newValue) throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        if (predicate.test(value)) {
            value = newValue;
            return true;
        }

        return false;
    }

    /**
     * Checks whether the value held by this Holder is {@code null}.
     *
     * <p>This is a convenience method for null-checking the held value without directly
     * accessing it. It's particularly useful in conditional logic and stream operations.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of(null);
     * if (holder.isNull()) {
     *     holder.setValue("default");
     * }
     * }</pre>
     *
     * @return {@code true} if the value is {@code null}, {@code false} otherwise.
     */
    public boolean isNull() {
        return value == null;
    }

    /**
     * Checks whether the value held by this Holder is not {@code null}.
     *
     * <p>This is the inverse of {@link #isNull()}. It provides a convenient way to check
     * if the Holder contains a {@code non-null} value before performing operations on it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("test");
     * if (holder.isNotNull()) {
     *     System.out.println(holder.value().length());   // safe to use
     * }
     * }</pre>
     *
     * @return {@code true} if the value is not {@code null}, {@code false} otherwise.
     */
    public boolean isNotNull() {
        return value != null;
    }

    /**
     * Performs the given action with the value if the value is not {@code null}.
     *
     * <p>This method enables conditional execution based on the presence of a value. The action
     * is only executed if the value is not {@code null}, making it similar to {@code Optional.ifPresent()}.
     * This is particularly useful for side-effect operations in functional-style code.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("Hello");
     * holder.ifNotNull(value -> System.out.println(value));   // prints "Hello"
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw.
     * @param action the action to be performed with the {@code non-null} value
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the held value is non-null and the supplied callback throws while processing it
     */
    public <E extends Exception> void ifNotNull(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        final T currentValue = value;

        if (currentValue != null) {
            action.accept(currentValue);
        }
    }

    /**
     * Performs the given action with the value if the value is not {@code null},
     * otherwise performs the given empty action.
     *
     * <p>This method provides an if-else pattern for handling both the presence and absence of
     * a value. Exactly one of the two actions will be performed. This is similar to
     * {@code Optional.ifPresentOrElse()} and is useful when you need to handle both cases.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of(null);
     * holder.ifNotNullOrElse(
     *     value -> System.out.println("Value: " + value),
     *     () -> System.out.println("No value present")
     * );
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw.
     * @param <E2> the type of exception that the empty action may throw.
     * @param action the action to be performed with the {@code non-null} value
     * @param emptyAction the action to be performed when the value is {@code null}
     * @throws IllegalArgumentException if any of {@code action}, {@code emptyAction} is {@code null}.
     * @throws E if the held value is non-null and {@code action} throws while processing it
     * @throws E2 if the held value is null and {@code emptyAction} throws
     */
    public <E extends Exception, E2 extends Exception> void ifNotNullOrElse(final Throwables.Consumer<? super T, E> action,
            final Throwables.Runnable<E2> emptyAction) throws IllegalArgumentException, E, E2 {
        N.checkArgNotNull(action, cs.action);
        N.checkArgNotNull(emptyAction, cs.emptyAction);

        final T currentValue = value;

        if (currentValue != null) {
            action.accept(currentValue);
        } else {
            emptyAction.run();
        }
    }

    /**
     * Performs the given action with the value held by this Holder.
     * The action is performed regardless of whether the value is {@code null} or not.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("test");
     * holder.accept(value -> System.out.println(value));   // prints "test"
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw.
     * @param action the action to be performed with the value
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception.
     * @deprecated Use {@link #ifNotNull(Throwables.Consumer)} for null-conditional execution,
     *             or access the value directly via {@link #value()} for unconditional use.
     */
    @Deprecated
    public <E extends Exception> void accept(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        action.accept(value);
    }

    /**
     * Performs the given action with the value if the value is not {@code null}.
     * If the value is {@code null}, no action is performed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("test");
     * holder.acceptIfNotNull(value -> System.out.println(value.toUpperCase()));   // prints "TEST"
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw.
     * @param action the action to be performed with the {@code non-null} value
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the held value is non-null and the supplied callback throws while processing it
     * @deprecated replaced by {@link #ifNotNull(Throwables.Consumer)}.
     */
    @Deprecated
    public <E extends Exception> void acceptIfNotNull(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        final T currentValue = value;

        if (currentValue != null) {
            action.accept(currentValue);
        }
    }

    /**
     * Applies the given mapping function to the value held by this Holder and returns the result.
     *
     * <p>This method unconditionally applies the mapper function to the current value, even if
     * it is {@code null}. The mapper is responsible for handling {@code null} inputs if necessary.
     * For null-safe mapping, use {@link #mapIfNotNull(Throwables.Function)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("hello");
     * Integer length = holder.map(s -> s == null ? 0 : s.length());   // returns 5
     * }</pre>
     *
     * @param <U> the type of the result of the mapping function.
     * @param <E> the type of exception that the mapping function may throw.
     * @param mapper the mapping function to apply to the value
     * @return the result of applying the mapping function to the value, may be {@code null}.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @throws E if the mapping function throws an exception.
     */
    public <U, E extends Exception> U map(final Throwables.Function<? super T, ? extends U, E> mapper) throws IllegalArgumentException, E {
        N.checkArgNotNull(mapper, cs.mapper);

        return mapper.apply(value);
    }

    /**
     * Applies the given mapping function to the value if the value is not {@code null},
     * and returns a {@code Nullable} containing the mapped value.
     *
     * <p>This method provides safe, null-aware mapping. The mapper is only invoked when the
     * value is not {@code null}, eliminating the need for {@code null} checks within the mapper.
     * The result is wrapped in a {@code Nullable}, which can itself contain {@code null}.
     * If the held value is {@code null}, an empty {@code Nullable} is returned without invoking
     * the mapper.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("hello");
     * Nullable<Integer> length = holder.mapIfNotNull(String::length);   // returns Nullable.of(5)
     *
     * Holder<String> nullHolder = Holder.of(null);
     * Nullable<Integer> empty = nullHolder.mapIfNotNull(String::length);   // returns Nullable.empty()
     * }</pre>
     *
     * @param <U> the type of the result of the mapping function.
     * @param <E> the type of exception that the mapping function may throw.
     * @param mapper the mapping function to apply to the non-{@code null} value
     * @return a {@code Nullable} containing the mapped value if the held value was not {@code null},
     *         otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @throws E if the held value is non-null and the supplied callback throws while processing it
     */
    public <U, E extends Exception> Nullable<U> mapIfNotNull(final Throwables.Function<? super T, ? extends U, E> mapper) throws IllegalArgumentException, E {
        N.checkArgNotNull(mapper, cs.mapper);

        final T currentValue = value;

        if (currentValue != null) {
            return Nullable.of(mapper.apply(currentValue));
        } else {
            return Nullable.empty();
        }
    }

    /**
     * Applies the given mapping function to the value if the value is not {@code null},
     * and returns an {@code Optional} containing the mapped value.
     *
     * <p>This method is similar to {@link #mapIfNotNull(Throwables.Function)} but returns an
     * {@code Optional} instead of a {@code Nullable}. Because {@code Optional} cannot hold
     * {@code null}, the mapper must return a non-{@code null} result; if it returns {@code null},
     * a {@code NullPointerException} is thrown. If the original held value is {@code null},
     * an empty {@code Optional} is returned without invoking the mapper.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("test");
     * Optional<Integer> length = holder.mapToNonNullIfNotNull(String::length);   // returns Optional.of(4)
     *
     * Holder<String> nullHolder = Holder.of(null);
     * Optional<Integer> empty = nullHolder.mapToNonNullIfNotNull(String::length);   // returns Optional.empty()
     * }</pre>
     *
     * @param <U> the type of the result of the mapping function.
     * @param <E> the type of exception that the mapping function may throw.
     * @param mapper the mapping function to apply to the non-{@code null} value;
     *               must not return {@code null}.
     * @return an {@code Optional} containing the mapped value if the held value was not {@code null},
     *         otherwise an empty {@code Optional}.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @throws E if the held value is non-null and {@code mapper} throws while mapping it
     * @throws NullPointerException if the held value is non-null and {@code mapper} returns {@code null}
     */
    public <U, E extends Exception> Optional<U> mapToNonNullIfNotNull(final Throwables.Function<? super T, ? extends U, E> mapper)
            throws IllegalArgumentException, E, NullPointerException {
        N.checkArgNotNull(mapper, cs.mapper);

        final T currentValue = value;

        if (currentValue != null) {
            return Optional.of(N.requireNonNull(mapper.apply(currentValue), "The mapping function must not return null"));
        } else {
            return Optional.empty();
        }
    }

    /**
     * Tests the value with the given predicate and returns a {@code Nullable} containing the value
     * if the predicate returns {@code true}, otherwise returns an empty {@code Nullable}.
     *
     * <p>This method applies the predicate unconditionally to the current value, even if it is
     * {@code null}. The predicate must handle {@code null} inputs appropriately. For null-safe
     * filtering that skips {@code null} values entirely, use {@link #filterIfNotNull(Throwables.Predicate)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Integer> holder = Holder.of(10);
     * Nullable<Integer> filtered = holder.filter(n -> n != null && n > 5);   // returns Nullable.of(10)
     * }</pre>
     *
     * @param <E> the type of exception that the predicate may throw.
     * @param predicate the predicate to test the value
     * @return a {@code Nullable} containing the value if the predicate returns {@code true},
     *         otherwise an empty {@code Nullable}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception.
     */
    public <E extends Exception> Nullable<T> filter(final Throwables.Predicate<? super T, E> predicate) throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        final T currentValue = value;

        if (predicate.test(currentValue)) {
            return Nullable.of(currentValue);
        } else {
            return Nullable.empty();
        }
    }

    /**
     * Tests the value with the given predicate if the value is not {@code null}, and returns
     * an {@code Optional} containing the value if the predicate returns {@code true}.
     *
     * <p>This method provides safe, null-aware filtering. The predicate is only invoked when the
     * value is not {@code null}, eliminating the need for {@code null} checks within the predicate.
     * If the value is {@code null} or the predicate returns {@code false}, an empty {@code Optional}
     * is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Integer> holder = Holder.of(10);
     * Optional<Integer> filtered = holder.filterIfNotNull(n -> n > 5);   // returns Optional.of(10)
     *
     * Holder<Integer> nullHolder = Holder.of(null);
     * Optional<Integer> empty = nullHolder.filterIfNotNull(n -> n > 5);  // returns Optional.empty()
     * }</pre>
     *
     * @param <E> the type of exception that the predicate may throw.
     * @param predicate the predicate to test the non-{@code null} value
     * @return an {@code Optional} containing the value if it is not {@code null} and the predicate
     *         returns {@code true}, otherwise an empty {@code Optional}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the held value is non-null and the supplied callback throws while processing it
     */
    public <E extends Exception> Optional<T> filterIfNotNull(final Throwables.Predicate<? super T, E> predicate) throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        final T currentValue = value;

        if (currentValue != null && predicate.test(currentValue)) {
            return Optional.of(currentValue);
        } else {
            return Optional.empty();
        }
    }

    /**
     * Returns the value if it is not {@code null}, otherwise returns the given default value.
     *
     * <p>This method provides a simple way to supply a default value when the Holder contains
     * {@code null}. The default value is evaluated eagerly (always computed before this method
     * is called). For lazy evaluation of the default, use {@link #orElseGetIfNull(Supplier)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of(null);
     * String value = holder.orElseIfNull("default");   // returns "default"
     *
     * Holder<String> nonNull = Holder.of("hello");
     * String value2 = nonNull.orElseIfNull("default");   // returns "hello"
     * }</pre>
     *
     * @param other the value to be returned if the held value is {@code null}; may be {@code null}.
     * @return the held value if not {@code null}, otherwise {@code other}.
     */
    public T orElseIfNull(final T other) {
        final T currentValue = value;
        return currentValue == null ? other : currentValue;
    }

    /**
     * Returns the value if it is not {@code null}, otherwise returns the result produced by the supplying function.
     *
     * <p>This method provides lazy evaluation of the default value. The supplier is only invoked
     * when the value is {@code null}, which is useful when computing the default value is expensive
     * or has side effects. For a simple eager default, use {@link #orElseIfNull(Object)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of(null);
     * String value = holder.orElseGetIfNull(() -> computeExpensiveDefault());
     * }</pre>
     *
     * @param other the supplier whose result is returned if the held value is {@code null}
     * @return the held value if not {@code null}, otherwise the result of {@code other.get()},
     *         which may itself be {@code null}.
     * @throws IllegalArgumentException if {@code other} is {@code null}.
     */
    public T orElseGetIfNull(final Supplier<? extends T> other) throws IllegalArgumentException {
        N.checkArgNotNull(other, cs.other);

        final T currentValue = value;

        if (currentValue != null) {
            return currentValue;
        } else {
            return other.get();
        }
    }

    /**
     * Returns the value if it is not {@code null}, otherwise throws {@code NoSuchElementException}.
     *
     * <p>This method is useful when the absence of a value should be treated as an error condition.
     * It enforces that a non-{@code null} value must be present or an exception will be thrown.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("value");
     * String value = holder.orElseThrowIfNull();   // returns "value"
     * }</pre>
     *
     * @return the non-{@code null} value held by this Holder.
     * @throws NoSuchElementException if the value is {@code null}.
     */
    public T orElseThrowIfNull() throws NoSuchElementException {
        final T currentValue = value;

        if (currentValue != null) {
            return currentValue;
        } else {
            throw new NoSuchElementException("The value held by this Holder is null");
        }
    }

    /**
     * Returns the value if it is not {@code null}, otherwise throws {@code NoSuchElementException}
     * with the specified error message.
     *
     * <p>This method allows you to provide a custom error message that will be included in the
     * exception when the value is {@code null}, helping provide more context about what went wrong.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of(null);
     * String value = holder.orElseThrowIfNull("User name is required");   // throws with custom message
     * }</pre>
     *
     * @param errorMessage the detail message for the exception if the value is {@code null}; used verbatim, no placeholders are substituted.
     * @return the non-{@code null} value held by this Holder.
     * @throws NoSuchElementException if the value is {@code null}.
     */
    @Beta
    public T orElseThrowIfNull(final String errorMessage) throws NoSuchElementException {
        final T currentValue = value;

        if (currentValue != null) {
            return currentValue;
        } else {
            throw new NoSuchElementException(errorMessage);
        }
    }

    /**
     * Returns the value if it is not {@code null}, otherwise throws {@code NoSuchElementException}
     * with a formatted error message using the specified message template and parameter.
     *
     * <p><b>Placeholder syntax:</b> the template is formatted with {@code N.format}, which
     * substitutes <b>{@code {}}</b> placeholders positionally. {@code %s} is accepted only as a
     * fallback, and only when the template contains no {@code {}} at all - the two styles cannot
     * be mixed. An argument with no placeholder to fill is appended in square brackets rather
     * than dropped, so {@code orElseThrowIfNull("not found", 42)} yields
     * {@code "not found: [42]"}. A template that legitimately contains {@code {}} will have it
     * substituted.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<User> holder = Holder.of(null);
     * User user = holder.orElseThrowIfNull("User with id {} not found", userId);
     * User u2 = holder.orElseThrowIfNull("User with id %s not found", userId);   // %s fallback: no {} present
     * }</pre>
     *
     * @param errorMessage the error message template, which may contain a {@code {}} (or, failing that, {@code %s}) placeholder.
     * @param param the parameter to be substituted into the error message.
     * @return the non-{@code null} value held by this Holder.
     * @throws NoSuchElementException if the value is {@code null}.
     */
    @Beta
    public T orElseThrowIfNull(final String errorMessage, final Object param) throws NoSuchElementException {
        final T currentValue = value;

        if (currentValue != null) {
            return currentValue;
        } else {
            throw new NoSuchElementException(N.format(errorMessage, param));
        }
    }

    /**
     * Returns the value if it is not {@code null}, otherwise throws {@code NoSuchElementException}
     * with a formatted error message using the specified message template and two parameters.
     *
     * <p>This overload allows formatting an error message with two parameters, useful for more
     * detailed error reporting.</p>
     *
     * <p>Placeholders follow the {@code N.format} rules described on
     * {@link #orElseThrowIfNull(String, Object)}: {@code {}} first, {@code %s} only when no
     * {@code {}} occurs, and surplus arguments appended in square brackets.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Item> holder = Holder.of(null);
     * Item item = holder.orElseThrowIfNull("Item {} in category {} not found", itemId, categoryId);
     * }</pre>
     *
     * @param errorMessage the error message template, which may contain {@code {}} (or, failing that, {@code %s}) placeholders.
     * @param param1 the first parameter to be substituted into the error message.
     * @param param2 the second parameter to be substituted into the error message.
     * @return the non-{@code null} value held by this Holder.
     * @throws NoSuchElementException if the value is {@code null}.
     */
    @Beta
    public T orElseThrowIfNull(final String errorMessage, final Object param1, final Object param2) throws NoSuchElementException {
        final T currentValue = value;

        if (currentValue != null) {
            return currentValue;
        } else {
            throw new NoSuchElementException(N.format(errorMessage, param1, param2));
        }
    }

    /**
     * Returns the value if it is not {@code null}, otherwise throws {@code NoSuchElementException}
     * with a formatted error message using the specified message template and three parameters.
     *
     * <p>This overload allows formatting an error message with three parameters.</p>
     *
     * <p>Placeholders follow the {@code N.format} rules described on
     * {@link #orElseThrowIfNull(String, Object)}: {@code {}} first, {@code %s} only when no
     * {@code {}} occurs, and surplus arguments appended in square brackets.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Record> holder = Holder.of(null);
     * Record rec = holder.orElseThrowIfNull("Record {}-{} in table {} not found", id1, id2, tableName);
     * }</pre>
     *
     * @param errorMessage the error message template, which may contain {@code {}} (or, failing that, {@code %s}) placeholders.
     * @param param1 the first parameter to be substituted into the error message.
     * @param param2 the second parameter to be substituted into the error message.
     * @param param3 the third parameter to be substituted into the error message.
     * @return the non-{@code null} value held by this Holder.
     * @throws NoSuchElementException if the value is {@code null}.
     */
    @Beta
    public T orElseThrowIfNull(final String errorMessage, final Object param1, final Object param2, final Object param3) throws NoSuchElementException {
        final T currentValue = value;

        if (currentValue != null) {
            return currentValue;
        } else {
            throw new NoSuchElementException(N.format(errorMessage, param1, param2, param3));
        }
    }

    /**
     * Returns the value if it is not {@code null}, otherwise throws {@code NoSuchElementException}
     * with a formatted error message using the specified message template and parameters.
     *
     * <p>This is the varargs overload that accepts any number of parameters. Prefer this overload
     * when four or more substitution parameters are needed; use the fixed-arity overloads for
     * one, two, or three parameters to avoid varargs array allocation.</p>
     *
     * <p>Placeholders follow the {@code N.format} rules described on
     * {@link #orElseThrowIfNull(String, Object)}: {@code {}} first, {@code %s} only when no
     * {@code {}} occurs, and surplus arguments appended in square brackets (separated by a single
     * space {@code " [...]"} on this varargs overload rather than {@code ": [...]"}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<Data> holder = Holder.of(null);
     * Data data = holder.orElseThrowIfNull("Data not found: {}, {}, {}, {}", p1, p2, p3, p4);
     * }</pre>
     *
     * @param errorMessage the error message template, which may contain {@code {}} (or, failing that, {@code %s}) placeholders.
     * @param params the parameters to be substituted into the error message.
     * @return the non-{@code null} value held by this Holder.
     * @throws NoSuchElementException if the value is {@code null}.
     */
    @Beta
    public final T orElseThrowIfNull(final String errorMessage, final Object... params) throws NoSuchElementException {
        final T currentValue = value;

        if (currentValue != null) {
            return currentValue;
        } else {
            throw new NoSuchElementException(N.format(errorMessage, params));
        }
    }

    /**
     * Returns the value if it is not {@code null}, otherwise throws an exception provided by the given supplier.
     *
     * <p>This method provides maximum flexibility for exception handling: any type of exception
     * (checked or unchecked) may be supplied with custom construction logic. The supplier is
     * only invoked when the value is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<User> holder = Holder.of(null);
     * User user = holder.orElseThrowIfNull(() -> new UserNotFoundException("User not in cache"));
     * }</pre>
     *
     * @param <E> the type of exception to be thrown.
     * @param exceptionSupplier the supplier that provides the exception to throw if the value is
     *                          {@code null}
     * @return the non-{@code null} value held by this Holder.
     * @throws IllegalArgumentException if {@code exceptionSupplier} is {@code null}.
     * @throws NullPointerException if the supplier returns {@code null} while the held value is {@code null}.
     * @throws E if the value is {@code null}.
     */
    public <E extends Throwable> T orElseThrowIfNull(final Supplier<? extends E> exceptionSupplier) throws IllegalArgumentException, NullPointerException, E {
        N.checkArgNotNull(exceptionSupplier, cs.exceptionSupplier);

        final T currentValue = value;

        if (currentValue != null) {
            return currentValue;
        } else {
            throw exceptionSupplier.get();
        }
    }

    /**
     * Returns the hash code of the value held by this Holder.
     *
     * <p>The hash code is computed based on the held value. If the value is {@code null}, this
     * method returns 0. This implementation ensures that equal Holders (as determined by
     * {@link #equals(Object)}) have the same hash code.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("test");
     * int hash = holder.hashCode();   // returns "test".hashCode()
     * }</pre>
     *
     * @return the hash code of the value, or 0 if the value is {@code null}.
     */
    @Override
    public int hashCode() {
        return N.hashCode(value);
    }

    /**
     * Compares this Holder to the specified object for equality.
     *
     * <p>Two Holders are considered equal if and only if:</p>
     * <ul>
     * <li>They are the same instance (identity equality), OR</li>
     * <li>The other object is also a Holder AND both Holders contain equal values (as determined by {@code N.equals()})</li>
     * </ul>
     *
     * <p>Note that two Holders containing {@code null} are considered equal.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> h1 = Holder.of("test");
     * Holder<String> h2 = Holder.of("test");
     * boolean areEqual = h1.equals(h2);   // returns true
     * }</pre>
     *
     * @param obj the object to compare with this Holder for equality.
     * @return {@code true} if the specified object is equal to this Holder, {@code false} otherwise.
     */
    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof Holder<?> other && N.equals(other.value, value));
    }

    /**
     * Returns a string representation of this Holder.
     *
     * <p>The string representation consists of "Holder[" followed by the string representation
     * of the value and "]". The value's string representation is obtained using {@code N.toString()},
     * which handles the conversion appropriately. If the value is {@code null}, returns "Holder[null]".</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Holder<String> holder = Holder.of("test");
     * String str = holder.toString();   // returns "Holder[test]"
     * }</pre>
     *
     * @return a string representation of this Holder in the format "Holder[value]".
     */
    @Override
    public String toString() {
        return "Holder[" + N.toString(value) + "]";
    }
}
