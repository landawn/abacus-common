/*
 * Copyright (c) 2015, Haiyang Li.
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

import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.u.Optional;

/**
 * A container class that holds three values of potentially different types.
 * This class is mutable and provides various utility methods for accessing and modifying
 * the three elements (left, middle, and right).
 *
 * <p>Triple is commonly used to return multiple values from a method or to group
 * three related values together without creating a dedicated class.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Triple<String, Integer, Boolean> triple = Triple.of("Hello", 42, true);
 * String left = triple.left();       // returns "Hello"
 * Integer middle = triple.middle();  // returns 42
 * Boolean right = triple.right();    // returns true
 * }</pre>
 *
 * <h2>{@code Triple} vs {@link Tuple3}</h2>
 *
 * <p>{@code Triple} and {@code Tuple3} both hold three heterogeneous values. The choice
 * mirrors the {@link Pair} vs {@link com.landawn.abacus.util.Tuple.Tuple2 Tuple2} trade-off:
 * pick {@code Triple} for a mutable, named-accessor container; pick {@code Tuple3} for a
 * structurally immutable, value-style tuple with a richer functional API.</p>
 *
 * <table>
 *   <caption>Triple vs Tuple3</caption>
 *   <thead>
 *     <tr>
 *       <th>Aspect</th>
 *       <th>{@code Triple<L, M, R>}</th>
 *       <th>{@code Tuple3<T1, T2, T3>}</th>
 *     </tr>
 *   </thead>
 *   <tbody>
 *     <tr>
 *       <td>Mutability</td>
 *       <td><b>Mutable</b> — implements {@link Mutable}; values can be reassigned via
 *           {@link #setLeft(Object)}, {@link #setMiddle(Object)}, {@link #setRight(Object)}</td>
 *       <td><b>Structurally immutable</b> — {@code _1}, {@code _2}, {@code _3} are {@code public final}; referenced objects may still be mutable</td>
 *     </tr>
 *     <tr>
 *       <td>Field access</td>
 *       <td>Named getters/setters: {@link #left()}, {@link #middle()}, {@link #right()}</td>
 *       <td>Direct field access: {@code t._1}, {@code t._2}, {@code t._3}</td>
 *     </tr>
 *     <tr>
 *       <td>Functional/tuple API</td>
 *       <td>Minimal: {@code map}, {@code filter}, {@code accept}, {@code forEach} (overloads accept either the three elements or the triple as a whole)</td>
 *       <td>Rich: {@code accept(TriConsumer)}, {@code map(TriFunction)}, {@code filter(TriPredicate)},
 *           {@code reversed()}, {@code Tuple.toList(t)}, {@code toArray()}, plus integration with the
 *           {@link Tuple} hierarchy ({@code Tuple1}..{@code Tuple9})</td>
 *     </tr>
 *     <tr>
 *       <td>Hash/equals stability</td>
 *       <td>Hash code changes when elements are mutated — <b>do not use as a {@code HashMap} key
 *           or {@code HashSet} element while mutating</b></td>
 *       <td>Stable only while the equality/hash state of all referenced elements remains unchanged</td>
 *     </tr>
 *     <tr>
 *       <td>Use when</td>
 *       <td>You need to mutate elements after construction, or prefer self-documenting
 *           left/middle/right accessors over positional indexing</td>
 *       <td>You want immutable, value-style semantics, a richer functional API, or a tuple that
 *           composes with the rest of the {@link Tuple} family</td>
 *     </tr>
 *   </tbody>
 * </table>
 *
 * <p>Conversion: use {@link #toTuple()} to obtain a structurally immutable snapshot of the element references as a {@code Tuple3},
 * and {@link Tuple3#toTriple()} to obtain a fresh mutable {@code Triple}.</p>
 *
 * @param <L> the type of the left element.
 * @param <M> the type of the middle element.
 * @param <R> the type of the right element.
 * @see com.landawn.abacus.util.u.Optional
 * @see com.landawn.abacus.util.u.Nullable
 * @see com.landawn.abacus.util.Holder
 * @see com.landawn.abacus.util.Result
 * @see com.landawn.abacus.util.Pair
 * @see com.landawn.abacus.util.Tuple
 * @see com.landawn.abacus.util.Tuple.Tuple3
 */
@SuppressFBWarnings("PA_PUBLIC_PRIMITIVE_ATTRIBUTE")
public final class Triple<L, M, R> implements Mutable {

    private L left; //NOSONAR

    private M middle; //NOSONAR

    private R right; //NOSONAR

    /**
     * Constructs an empty Triple with all elements set to {@code null}.
     * This constructor is typically used when the values will be set later
     * using the setter methods.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = new Triple<>();
     * triple.setLeft("Hello");
     * triple.setMiddle(42);
     * triple.setRight(true);
     * }</pre>
     *
     */
    public Triple() {
    }

    /**
     * Constructs a Triple with the specified left, middle, and right values.
     *
     * @param leftValue the left element value, may be {@code null}.
     * @param middleValue the middle element value, may be {@code null}.
     * @param rightValue the right element value, may be {@code null}.
     */
    Triple(final L leftValue, final M middleValue, final R rightValue) {
        setLeft(leftValue);
        setMiddle(middleValue);
        setRight(rightValue);
    }

    /**
     * Creates a new Triple instance containing the specified left, middle, and right elements.
     *
     * <p>This is a static factory method that provides a convenient and type-safe way to create
     * a Triple instance. The method allows for type inference, making the code more concise.
     * All elements can be {@code null}. The returned triple is mutable, allowing
     * modification of its elements after creation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 100, false);
     * }</pre>
     *
     * @param <L> the type of the left element.
     * @param <M> the type of the middle element.
     * @param <R> the type of the right element.
     * @param leftValue the left element, may be {@code null}.
     * @param middleValue the middle element, may be {@code null}.
     * @param rightValue the right element, may be {@code null}.
     * @return a new Triple instance containing the specified elements.
     */
    public static <L, M, R> Triple<L, M, R> of(final L leftValue, final M middleValue, final R rightValue) {
        return new Triple<>(leftValue, middleValue, rightValue);
    }

    private static final Triple<?, ?, ?>[] EMPTY_ARRAY = new Triple[0];

    /**
     * Returns a type-safe empty array of Triple instances.
     *
     * <p>This method provides a reusable empty array, avoiding the need to create
     * a new empty array each time. The returned array is shared across
     * all calls to this method.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean>[] emptyTriples = Triple.emptyArray();
     * // emptyTriples.length == 0
     * }</pre>
     *
     * @param <L> the type of the left element.
     * @param <M> the type of the middle element.
     * @param <R> the type of the right element.
     * @return a shared empty array of Triple instances with length zero.
     */
    @SuppressWarnings("unchecked")
    public static <L, M, R> Triple<L, M, R>[] emptyArray() {
        return (Triple<L, M, R>[]) EMPTY_ARRAY;
    }

    /**
     * Returns the left element of this triple.
     *
     * <p>This is the preferred method for accessing the left element,
     * providing a more concise alternative to {@link #getLeft()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("Hello", 42, true);
     * String left = triple.left();   // returns "Hello"
     * }</pre>
     *
     * @return the left element of this triple, may be {@code null}.
     */
    public L left() {
        return left;
    }

    /**
     * Returns the middle element of this triple.
     *
     * <p>This is the preferred method for accessing the middle element,
     * providing a more concise alternative to {@link #getMiddle()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("Hello", 42, true);
     * Integer middle = triple.middle();   // returns 42
     * }</pre>
     *
     * @return the middle element of this triple, may be {@code null}.
     */
    public M middle() {
        return middle;
    }

    /**
     * Returns the right element of this triple.
     *
     * <p>This is the preferred method for accessing the right element,
     * providing a more concise alternative to {@link #getRight()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("Hello", 42, true);
     * Boolean right = triple.right();   // returns true
     * }</pre>
     *
     * @return the right element of this triple, may be {@code null}.
     */
    public R right() {
        return right;
    }

    /**
     * Returns the left element of this Triple.
     * This method provides JavaBean-style access to the left element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("Hello", 42, true);
     * @SuppressWarnings("deprecation")
     * String left = triple.getLeft();   // returns "Hello"
     * }</pre>
     *
     * @return the left element, may be {@code null}.
     * @deprecated This method is deprecated in favor of the more concise {@link #left()} method.
     * @see #left()
     */
    @Deprecated
    public L getLeft() {
        return left;
    }

    /**
     * Sets the left element of this triple to the specified value.
     *
     * <p>This method modifies the triple in place. The value may be {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("old", 42, true);
     * triple.setLeft("new");
     * // triple.left() now returns "new"
     * }</pre>
     *
     * @param left the new value for the left element, may be {@code null}.
     */
    public void setLeft(final L left) {
        this.left = left;
    }

    /**
     * Returns the middle element of this Triple.
     * This method provides JavaBean-style access to the middle element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("Hello", 42, true);
     * @SuppressWarnings("deprecation")
     * Integer middle = triple.getMiddle();   // returns 42
     * }</pre>
     *
     * @return the middle element, may be {@code null}.
     * @deprecated This method is deprecated in favor of the more concise {@link #middle()} method.
     * @see #middle()
     */
    @Deprecated
    public M getMiddle() {
        return middle;
    }

    /**
     * Sets the middle element of this triple to the specified value.
     *
     * <p>This method modifies the triple in place. The value may be {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * triple.setMiddle(100);
     * // triple.middle() now returns 100
     * }</pre>
     *
     * @param middle the new value for the middle element, may be {@code null}.
     */
    public void setMiddle(final M middle) {
        this.middle = middle;
    }

    /**
     * Returns the right element of this Triple.
     * This method provides JavaBean-style access to the right element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("Hello", 42, true);
     * @SuppressWarnings("deprecation")
     * Boolean right = triple.getRight();   // returns true
     * }</pre>
     *
     * @return the right element, may be {@code null}.
     * @deprecated This method is deprecated in favor of the more concise {@link #right()} method.
     * @see #right()
     */
    @Deprecated
    public R getRight() {
        return right;
    }

    /**
     * Sets the right element of this triple to the specified value.
     *
     * <p>This method modifies the triple in place. The value may be {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * triple.setRight(false);
     * // triple.right() now returns false
     * }</pre>
     *
     * @param right the new value for the right element, may be {@code null}.
     */
    public void setRight(final R right) {
        this.right = right;
    }

    /**
     * Sets all three elements of this Triple to the specified values in a single method call.
     * This is a convenience method that calls {@link #setLeft(Object)}, {@link #setMiddle(Object)},
     * and {@link #setRight(Object)} in sequence.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("old", 1, true);
     * triple.set("new", 2, false);
     * // triple now contains ("new", 2, false)
     * }</pre>
     *
     * @param left the new value for the left element, may be {@code null}.
     * @param middle the new value for the middle element, may be {@code null}.
     * @param right the new value for the right element, may be {@code null}.
     */
    public void set(final L left, final M middle, final R right) {
        this.setLeft(left);
        this.setMiddle(middle);
        this.setRight(right);
    }

    /**
     * Returns the current value of the left element and then updates it with the specified new value.
     * This method is useful when you need to retrieve the old value while setting a new one
     * in a single method call. Note: this is not atomic and is not safe for concurrent use without
     * external synchronization.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("old", 42, true);
     * String oldValue = triple.getAndSetLeft("new");
     * // oldValue is "old", triple.left() is now "new"
     * }</pre>
     *
     * @param newLeft the new value to set for the left element, may be {@code null}.
     * @return the previous value of the left element, may be {@code null}.
     */
    public L getAndSetLeft(final L newLeft) {
        final L res = left;
        setLeft(newLeft);
        return res;
    }

    /**
     * Sets the left element to the specified new value and then returns the new value.
     * This method is useful when you want to set a value and immediately use it
     * in a fluent style or chain of operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("old", 42, true);
     * String newValue = triple.setAndGetLeft("new");
     * // newValue is "new", triple.left() is also "new"
     * }</pre>
     *
     * @param newLeft the new value to set for the left element, may be {@code null}.
     * @return the new value of the left element (same as the parameter), may be {@code null}.
     */
    public L setAndGetLeft(final L newLeft) {
        setLeft(newLeft);
        return left;
    }

    /**
     * Returns the current value of the middle element and then updates it with the specified new value.
     * This method is useful when you need to retrieve the old value while setting a new one
     * in a single method call. Note: this is not atomic and is not safe for concurrent use without
     * external synchronization.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * Integer oldValue = triple.getAndSetMiddle(100);
     * // oldValue is 42, triple.middle() is now 100
     * }</pre>
     *
     * @param newMiddle the new value to set for the middle element, may be {@code null}.
     * @return the previous value of the middle element, may be {@code null}.
     */
    public M getAndSetMiddle(final M newMiddle) {
        final M res = middle;
        setMiddle(newMiddle);
        return res;
    }

    /**
     * Sets the middle element to the specified new value and then returns the new value.
     * This method is useful when you want to set a value and immediately use it
     * in a fluent style or chain of operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * Integer newValue = triple.setAndGetMiddle(100);
     * // newValue is 100, triple.middle() is also 100
     * }</pre>
     *
     * @param newMiddle the new value to set for the middle element, may be {@code null}.
     * @return the new value of the middle element (same as the parameter), may be {@code null}.
     */
    public M setAndGetMiddle(final M newMiddle) {
        setMiddle(newMiddle);
        return middle;
    }

    /**
     * Returns the current value of the right element and then updates it with the specified new value.
     * This method is useful when you need to retrieve the old value while setting a new one
     * in a single method call. Note: this is not atomic and is not safe for concurrent use without
     * external synchronization.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * Boolean oldValue = triple.getAndSetRight(false);
     * // oldValue is true, triple.right() is now false
     * }</pre>
     *
     * @param newRight the new value to set for the right element, may be {@code null}.
     * @return the previous value of the right element, may be {@code null}.
     */
    public R getAndSetRight(final R newRight) {
        final R res = right;
        setRight(newRight);
        return res;
    }

    /**
     * Sets the right element to the specified new value and then returns the new value.
     * This method is useful when you want to set a value and immediately use it
     * in a fluent style or chain of operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * Boolean newValue = triple.setAndGetRight(false);
     * // newValue is false, triple.right() is also false
     * }</pre>
     *
     * @param newRight the new value to set for the right element, may be {@code null}.
     * @return the new value of the right element (same as the parameter), may be {@code null}.
     */
    public R setAndGetRight(final R newRight) {
        setRight(newRight);
        return right;
    }

    /**
     * Conditionally sets the left element to the specified new value.
     *
     * <p>The given predicate is evaluated against the current left, middle and right
     * values of this triple. If the predicate returns {@code true}, the left element
     * is updated to {@code newLeft}; otherwise this triple remains unchanged.</p>
     *
     * <p>The predicate is evaluated at most once. If it throws an exception, the left
     * element is not modified and the exception is propagated to the caller.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("old", 42, true);
     *
     * boolean wasSet = triple.setLeftIf((l, m, r) -> m > 40 && r,
     *         "new");
     * // wasSet == true, triple.left() == "new" because 42 > 40 and true
     *
     * wasSet = triple.setLeftIf((l, m, r) -> m < 0,
     *         "another");
     * // wasSet == false, triple.left() is still "new" because 42 is not < 0
     * }</pre>
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a tri-predicate evaluated against the current left, middle and right
     *                  values; if it returns {@code true}, the left element is updated
     * @param newLeft the new value to assign to the left element if the predicate passes;
     *                may be {@code null}
     * @return {@code true} if the left element was updated, {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    public <E extends Exception> boolean setLeftIf(final Throwables.TriPredicate<? super L, ? super M, ? super R, E> predicate, final L newLeft)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        if (predicate.test(left, middle, right)) {
            setLeft(newLeft);
            return true;
        }

        return false;
    }

    /**
     * Conditionally sets the middle element to the specified new value.
     *
     * <p>The given predicate is evaluated against the current left, middle and right
     * values of this triple. If the predicate returns {@code true}, the middle element
     * is updated to {@code newMiddle}; otherwise this triple remains unchanged.</p>
     *
     * <p>The predicate is evaluated at most once. If it throws an exception, the middle
     * element is not modified and the exception is propagated to the caller.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     *
     * boolean wasSet = triple.setMiddleIf((l, m, r) -> r && m < 50,
     *         100);
     * // wasSet == true, triple.middle() == 100 because true && 42 < 50
     *
     * wasSet = triple.setMiddleIf((l, m, r) -> m > 1000,
     *         200);
     * // wasSet == false, triple.middle() is still 100 because 100 is not > 1000
     * }</pre>
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a tri-predicate evaluated against the current left, middle and right
     *                  values; if it returns {@code true}, the middle element is updated
     * @param newMiddle the new value to assign to the middle element if the predicate passes;
     *                  may be {@code null}
     * @return {@code true} if the middle element was updated, {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    public <E extends Exception> boolean setMiddleIf(final Throwables.TriPredicate<? super L, ? super M, ? super R, E> predicate, final M newMiddle)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        if (predicate.test(left, middle, right)) {
            setMiddle(newMiddle);
            return true;
        }

        return false;
    }

    /**
     * Conditionally sets the right element to the specified new value.
     *
     * <p>The given predicate is evaluated against the current left, middle and right
     * values of this triple. If the predicate returns {@code true}, the right element
     * is updated to {@code newRight}; otherwise this triple remains unchanged.</p>
     *
     * <p>The predicate is evaluated at most once. If it throws an exception, the right
     * element is not modified and the exception is propagated to the caller.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     *
     * boolean wasSet = triple.setRightIf((l, m, r) -> r && m > 40,
     *         false);
     * // wasSet == true, triple.right() == false because true && 42 > 40
     *
     * wasSet = triple.setRightIf((l, m, r) -> m < 0,
     *         true);
     * // wasSet == false, triple.right() is still false because 42 is not < 0
     * }</pre>
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a tri-predicate evaluated against the current left, middle and right
     *                  values; if it returns {@code true}, the right element is updated
     * @param newRight the new value to assign to the right element if the predicate passes;
     *                 may be {@code null}
     * @return {@code true} if the right element was updated, {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    public <E extends Exception> boolean setRightIf(final Throwables.TriPredicate<? super L, ? super M, ? super R, E> predicate, final R newRight)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        if (predicate.test(left, middle, right)) {
            setRight(newRight);
            return true;
        }

        return false;
    }

    /**
     * Conditionally sets all three elements to the specified new values.
     *
     * <p>The given predicate is evaluated against the current left, middle and right
     * values of this triple. If the predicate returns {@code true}, all three elements
     * are updated to {@code newLeft}, {@code newMiddle} and {@code newRight}
     * respectively. If the predicate returns {@code false}, this triple remains unchanged.</p>
     *
     * <p>The update of all three fields is performed sequentially within a single method call;
     * either all three values are changed (when the predicate returns {@code true}), or none
     * are (when it returns {@code false}). This method is not atomic and provides no thread-safety
     * guarantees: concurrent readers from other threads may observe a partially-updated state and
     * external synchronization is required for safe concurrent use. The predicate is evaluated at
     * most once; if it throws an exception, no element is modified and the exception is propagated
     * to the caller.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("old", 42, true);
     *
     * boolean wasSet = triple.setIf((l, m, r) -> m < 50 && r,
     *         "new", 100, false);
     * // wasSet == true, triple is now ("new", 100, false)
     *
     * wasSet = triple.setIf((l, m, r) -> m > 1000,
     *         "another", 1, true);
     * // wasSet == false, triple remains ("new", 100, false)
     * }</pre>
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a tri-predicate evaluated against the current left, middle and right
     *                  values; if it returns {@code true}, all three elements are updated
     * @param newLeft   the new value to assign to the left element if the predicate passes;
     *                  may be {@code null}
     * @param newMiddle the new value to assign to the middle element if the predicate passes;
     *                  may be {@code null}
     * @param newRight  the new value to assign to the right element if the predicate passes;
     *                  may be {@code null}
     * @return {@code true} if all three elements were updated, {@code false} otherwise
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    public <E extends Exception> boolean setIf(final Throwables.TriPredicate<? super L, ? super M, ? super R, E> predicate, final L newLeft, final M newMiddle,
            final R newRight) throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        if (predicate.test(left, middle, right)) {
            setLeft(newLeft);
            setMiddle(newMiddle);
            setRight(newRight);
            return true;
        }

        return false;
    }

    /**
     * Creates and returns a shallow copy of this Triple.
     * The new Triple contains the same element references as the original
     * (the elements themselves are not cloned).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> original = Triple.of("text", 42, true);
     * Triple<String, Integer, Boolean> copy = original.copy();
     * // copy contains the same values as original
     * // Modifying copy does not affect original
     * copy.setLeft("modified");
     * // original.left() still returns "text"
     * }</pre>
     *
     * @return a new Triple instance containing the same elements as this Triple.
     */
    public Triple<L, M, R> copy() {
        return new Triple<>(left, middle, right);
    }

    /**
     * Converts this Triple into an array containing the three elements in order: left, middle, right.
     * The returned array is of type Object[] and has a length of 3.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * Object[] array = triple.toArray();
     * // array[0] is "text", array[1] is 42, array[2] is true
     * }</pre>
     *
     * @return a new Object array of length 3 containing the left, middle, and right elements.
     */
    public Object[] toArray() {
        return new Object[] { left, middle, right };
    }

    /**
     * Converts this Triple into an array of the specified type, storing the three elements
     * in order: left, middle, right. If the provided array has a length of at least 3,
     * the elements are stored in it; otherwise, a new array of the same type with length 3
     * is created and returned.
     *
     * <p>Note: Unlike {@link java.util.Collection#toArray(Object[])}, this method does not
     * null-terminate the returned array when the supplied array has length &gt; 3; any elements
     * at indices &gt;= 3 are left untouched.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, String, String> triple = Triple.of("one", "two", "three");
     * String[] array = triple.toArray(new String[3]);
     * // array[0] is "one", array[1] is "two", array[2] is "three"
     * }</pre>
     *
     * @param <A> the component type of the array.
     * @param a the array into which the elements are to be stored, if it has length &gt;= 3;
     *          otherwise, a new array of the same runtime type is allocated
     * @return an array containing the three elements of this Triple.
     * @throws NullPointerException if {@code a} is {@code null}
     * @throws ArrayStoreException if an element is incompatible with the runtime component type of {@code a}
     */
    public <A> A[] toArray(A[] a) throws NullPointerException, ArrayStoreException {
        if (a.length < 3) {
            a = N.newArray(a.getClass().getComponentType(), 3);
        }

        final Object[] result = a;
        result[0] = left;
        result[1] = middle;
        result[2] = right;

        return a;
    }

    /**
     * Applies the given consumer function to each element of this Triple in order:
     * left, middle, then right. This method is useful for performing the same operation
     * on all three elements.
     *
     * <p>Because the three elements may have unrelated types, the consumer must accept {@code Object}.
     * To process the triple with element-typed parameters, use
     * {@link #accept(Throwables.TriConsumer)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, String, String> triple = Triple.of("one", "two", "three");
     * triple.forEach(System.out::println);
     * // Prints:
     * // one
     * // two
     * // three
     *
     * // Element-typed processing goes through accept(TriConsumer):
     * Triple<String, Integer, Boolean> mixed = Triple.of("a", 1, true);
     * mixed.accept((l, m, r) -> System.out.println(l + m + r));
     * }</pre>
     *
     * @param <E> the type of exception that the consumer may throw.
     * @param consumer the consumer function to apply to each element; must accept {@code Object},
     *                 since the three elements may have unrelated types; must not be {@code null}.
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @throws E if the consumer throws an exception.
     * @see #accept(Throwables.TriConsumer)
     */
    public <E extends Exception> void forEach(final Throwables.Consumer<? super Object, E> consumer) throws IllegalArgumentException, E {
        N.checkArgNotNull(consumer, cs.consumer);

        consumer.accept(left);
        consumer.accept(middle);
        consumer.accept(right);
    }

    /**
     * Applies the given tri-consumer action to the three elements of this Triple.
     * The action receives the left, middle, and right elements as separate parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * triple.accept((l, m, r) -> {
     *     System.out.println("Left: " + l);
     *     System.out.println("Middle: " + m);
     *     System.out.println("Right: " + r);
     * });
     * }</pre>
     *
     * <p><b>Method references:</b> a lambda always resolves cleanly here because its arity is
     * written out; a <em>method reference</em> may not. One whose target has both a one-argument
     * and a multi-argument form fits this overload and {@link #accept(Throwables.Consumer)} equally, so the call is
     * ambiguous and does not compile. Disambiguate with a cast, e.g.
     * {@code (Throwables.TriConsumer<L, M, R, RuntimeException>) Foo::bar}.</p>
     *
     * @param <E> the type of exception that the action may throw.
     * @param action the tri-consumer action to apply to the three elements.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception.
     */
    public <E extends Exception> void accept(final Throwables.TriConsumer<? super L, ? super M, ? super R, E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        action.accept(left, middle, right);
    }

    /**
     * Applies the given consumer action to this Triple instance as a whole.
     * The action receives the entire Triple object rather than individual elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * triple.accept(t -> {
     *     System.out.println("Triple: " + t);
     *     // Can access elements via t.left(), t.middle(), t.right()
     * });
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw.
     * @param action the consumer action to apply to this Triple.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception.
     */
    public <E extends Exception> void accept(final Throwables.Consumer<? super Triple<L, M, R>, E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        action.accept(this);
    }

    /**
     * Applies the given tri-function to the three elements of this Triple and returns the result.
     * The function receives the left, middle, and right elements as separate parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("Hello", 5, true);
     * String result = triple.map((l, m, r) -> l + " has " + m + " letters: " + r);
     * // result is "Hello has 5 letters: true"
     * }</pre>
     *
     * <p><b>Method references:</b> a lambda always resolves cleanly here because its arity is
     * written out; a <em>method reference</em> may not. One whose target has both a one-argument
     * and a multi-argument form fits this overload and {@link #map(Throwables.Function)} equally, so the call is
     * ambiguous and does not compile. Disambiguate with a cast, e.g.
     * {@code (Throwables.TriFunction<L, M, R, U, RuntimeException>) Foo::bar}.</p>
     *
     * @param <U> the type of the result.
     * @param <E> the type of exception that the mapper may throw.
     * @param mapper the tri-function to apply to the three elements.
     * @return the result of applying the mapper function, may be {@code null}.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @throws E if the mapper throws an exception.
     */
    public <U, E extends Exception> U map(final Throwables.TriFunction<? super L, ? super M, ? super R, ? extends U, E> mapper)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(mapper, cs.mapper);

        return mapper.apply(left, middle, right);
    }

    /**
     * Applies the given function to this Triple instance as a whole and returns the result.
     * The function receives the entire Triple object rather than individual elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * String result = triple.map(t ->
     *     String.format("(%s, %d, %b)", t.left(), t.middle(), t.right())
     * );
     * // result is "(text, 42, true)"
     * }</pre>
     *
     * @param <U> the type of the result.
     * @param <E> the type of exception that the mapper may throw.
     * @param mapper the function to apply to this Triple.
     * @return the result of applying the mapper function, may be {@code null}.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @throws E if the mapper throws an exception.
     */
    public <U, E extends Exception> U map(final Throwables.Function<? super Triple<L, M, R>, ? extends U, E> mapper) throws IllegalArgumentException, E {
        N.checkArgNotNull(mapper, cs.mapper);

        return mapper.apply(this);
    }

    /**
     * Returns an Optional containing this Triple if the given tri-predicate returns true
     * when applied to the three elements, otherwise returns an empty Optional.
     * The predicate receives the left, middle, and right elements as separate parameters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * Optional<Triple<String, Integer, Boolean>> filtered =
     *     triple.filter((l, m, r) -> l.length() == 4 && m > 40 && r);
     * // filtered contains the triple because all conditions are met
     * }</pre>
     *
     * <p><b>Method references:</b> a lambda always resolves cleanly here because its arity is
     * written out; a <em>method reference</em> may not. One whose target has both a one-argument
     * and a multi-argument form fits this overload and {@link #filter(Throwables.Predicate)} equally, so the call is
     * ambiguous and does not compile. Disambiguate with a cast, e.g.
     * {@code (Throwables.TriPredicate<L, M, R, RuntimeException>) Foo::bar}.</p>
     *
     * @param <E> the type of exception that the predicate may throw.
     * @param predicate the tri-predicate to test the three elements.
     * @return an Optional containing this Triple if the predicate returns {@code true},
     *         otherwise an empty Optional
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception.
     */
    public <E extends Exception> Optional<Triple<L, M, R>> filter(final Throwables.TriPredicate<? super L, ? super M, ? super R, E> predicate)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        return predicate.test(left, middle, right) ? Optional.of(this) : Optional.empty();
    }

    /**
     * Returns an Optional containing this Triple if the given predicate returns true
     * when applied to this Triple instance, otherwise returns an empty Optional.
     * The predicate receives the entire Triple object rather than individual elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * Optional<Triple<String, Integer, Boolean>> filtered =
     *     triple.filter(t -> t.left().startsWith("t") && t.middle() % 2 == 0);
     * // filtered contains the triple because both conditions are met
     * }</pre>
     *
     * @param <E> the type of exception that the predicate may throw.
     * @param predicate the predicate to test this Triple.
     * @return an Optional containing this Triple if the predicate returns {@code true},
     *         otherwise an empty Optional
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception.
     */
    public <E extends Exception> Optional<Triple<L, M, R>> filter(final Throwables.Predicate<? super Triple<L, M, R>, E> predicate)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(predicate, cs.predicate);

        return predicate.test(this) ? Optional.of(this) : Optional.empty();
    }

    /**
     * Returns a new {@link Tuple3} holding the same three element references, in the order
     * left, middle, right. The returned tuple is structurally immutable and is a snapshot:
     * later changes to this Triple are not reflected in it. See the class-level
     * "{@code Triple} vs {@code Tuple3}" comparison for when to prefer each type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * Tuple.Tuple3<String, Integer, Boolean> tuple = triple.toTuple();
     * // tuple contains the same elements as triple
     * }</pre>
     *
     * @return a new Tuple3 instance containing the same elements as this Triple.
     * @see Tuple3#toTriple()
     */
    public Tuple3<L, M, R> toTuple() {
        return Tuple.of(left, middle, right);
    }

    /**
     * Returns a hash code value for this Triple.
     * The hash code is calculated based on the hash codes of the three elements.
     * Two Triple objects with equal elements (as determined by {@link N#equals(Object, Object)})
     * will have the same hash code.
     *
     * <p><b>A {@code Triple} is mutable, so its hash code changes when an element is replaced:
     * do not mutate a triple while it is a key in a {@code HashMap} or an element of a
     * {@code HashSet}.</b> Use {@link #toTuple()} for a snapshot whose element references cannot
     * be reassigned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> t1 = Triple.of("text", 42, true);
     * Triple<String, Integer, Boolean> t2 = Triple.of("text", 42, true);
     * // t1.hashCode() == t2.hashCode()
     * }</pre>
     *
     * @return a hash code value for this Triple.
     */
    @Override
    public int hashCode() {
        final int prime = 31;
        int result = 1;
        result = prime * result + N.hashCode(left);
        result = prime * result + N.hashCode(middle);
        return prime * result + N.hashCode(right);
    }

    /**
     * Compares this Triple with the specified object for equality.
     * Returns {@code true} if and only if the specified object is also a Triple
     * and both Triples have equal left, middle, and right elements.
     * Element equality is determined using {@link N#equals(Object, Object)},
     * which handles {@code null} values correctly. Array-valued elements use identity
     * semantics, with matching identity-based hashing in {@link #hashCode()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> t1 = Triple.of("text", 42, true);
     * Triple<String, Integer, Boolean> t2 = Triple.of("text", 42, true);
     * Triple<String, Integer, Boolean> t3 = Triple.of("other", 42, true);
     *
     * t1.equals(t2);    // returns true
     * t1.equals(t3);    // returns false
     * t1.equals(null);  // returns false
     * }</pre>
     *
     * @param obj the object to compare with this Triple for equality.
     * @return {@code true} if the specified object is a Triple with equal elements,
     *         {@code false} otherwise
     */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof Triple<?, ?, ?> other) {
            return N.equals(left, other.left) && N.equals(middle, other.middle) && N.equals(right, other.right);
        }

        return false;
    }

    /**
     * Returns a string representation of this Triple in the format "(left, middle, right)".
     * The string representations of the individual elements are obtained using
     * the N.toString utility method, which handles {@code null} values by converting them
     * to the string "null".
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Triple<String, Integer, Boolean> triple = Triple.of("text", 42, true);
     * System.out.println(triple);   // prints (text, 42, true)
     *
     * Triple<String, Integer, Boolean> nullTriple = Triple.of(null, null, null);
     * System.out.println(nullTriple);   // prints (null, null, null)
     * }</pre>
     *
     * @return a string representation of this Triple.
     */
    @Override
    public String toString() {
        return "(" + N.toString(left) + ", " + N.toString(middle) + ", " + N.toString(right) + ")"; // Same "(l,m,r)" shape as Apache Commons Lang's Triple, but with a space after each comma.
    }
}
