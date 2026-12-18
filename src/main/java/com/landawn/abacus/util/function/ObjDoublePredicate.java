/*
 * Copyright (C) 2016 HaiYang Li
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
package com.landawn.abacus.util.function;

import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;

/**
 * A functional interface that represents a predicate (boolean-valued function) of an
 * object-valued argument and a double-valued argument. This is a specialization of
 * BiPredicate for the case where the second argument is a primitive double.
 *
 * <p>This is a functional interface whose functional method is {@link #test(Object, double)}.
 *
 * <p>Refer to JDK API documentation at: <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html">https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html</a></p>
 *
 * @param <T> the type of the object argument to the predicate
 * @see java.util.function.BiPredicate
 * @see java.util.function.Predicate
 */
@FunctionalInterface
public interface ObjDoublePredicate<T> extends Throwables.ObjDoublePredicate<T, RuntimeException> { //NOSONAR
    /**
     * Evaluates this predicate on the given arguments.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjDoublePredicate<String> isLengthAbove = (str, threshold) ->
     *     str.length() > threshold;
     * boolean isLong = isLengthAbove.test("Hello World", 5.0);   // Returns true
     * }</pre>
     *
     * @param t the first input argument of type T
     * @param u the second input argument, a primitive double value
     * @return {@code true} if the input arguments match the predicate, {@code false} otherwise
     */
    @Override
    boolean test(T t, double u);

    /**
     * Returns a predicate that represents the logical negation of this predicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record Product(double price) {}
     * ObjDoublePredicate<Product> above = (product, limit) -> product.price() > limit;
     * ObjDoublePredicate<Product> notAbove = above.negate();
     * notAbove.test(new Product(8.0), 10.0);          // true
     * notAbove.test(new Product(Double.NaN), 10.0);   // true because NaN > 10.0 is false
     * }</pre>
     *
     * @return a predicate that represents the logical negation of this predicate
     */
    default ObjDoublePredicate<T> negate() {
        return (t, u) -> !test(t, u);
    }

    /**
     * Returns a composed predicate that represents a short-circuiting logical
     * AND of this predicate and another. When evaluating the composed predicate,
     * if this predicate is {@code false}, then the {@code other} predicate is
     * not evaluated.
     *
     * <p>Any exceptions thrown during evaluation of either predicate are relayed
     * to the caller; if evaluation of this predicate throws an exception, the
     * {@code other} predicate will not be evaluated.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record Product(double price, boolean inStock) {}
     * ObjDoublePredicate<Product> affordable = (product, max) -> product.price() >= 0 && product.price() <= max;
     * ObjDoublePredicate<Product> available = (product, ignored) -> product.inStock();
     * affordable.and(available).test(new Product(8.0, true), 10.0);   // true
     * }</pre>
     *
     * @param other a predicate that will be logically-ANDed with this predicate.
     * @return a composed predicate that represents the short-circuiting logical
     *         AND of this predicate and the {@code other} predicate
     * @throws IllegalArgumentException if {@code other} is {@code null}.
     */
    default ObjDoublePredicate<T> and(final ObjDoublePredicate<? super T> other) throws IllegalArgumentException {
        N.checkArgNotNull(other, cs.other);

        return (t, u) -> test(t, u) && other.test(t, u);
    }

    /**
     * Returns a composed predicate that represents a short-circuiting logical
     * OR of this predicate and another. When evaluating the composed predicate,
     * if this predicate is {@code true}, then the {@code other} predicate is
     * not evaluated.
     *
     * <p>Any exceptions thrown during evaluation of either predicate are relayed
     * to the caller; if evaluation of this predicate throws an exception, the
     * {@code other} predicate will not be evaluated.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record Product(double price, boolean onSale) {}
     * ObjDoublePredicate<Product> cheap = (product, limit) -> product.price() < limit;
     * ObjDoublePredicate<Product> discounted = (product, ignored) -> product.onSale();
     * cheap.or(discounted).test(new Product(12.0, true), 10.0);   // true
     * }</pre>
     *
     * @param other a predicate that will be logically-ORed with this predicate.
     * @return a composed predicate that represents the short-circuiting logical
     *         OR of this predicate and the {@code other} predicate
     * @throws IllegalArgumentException if {@code other} is {@code null}.
     */
    default ObjDoublePredicate<T> or(final ObjDoublePredicate<? super T> other) throws IllegalArgumentException {
        N.checkArgNotNull(other, cs.other);

        return (t, u) -> test(t, u) || other.test(t, u);
    }

    /**
     * Returns this object as a {@link Throwables.ObjDoublePredicate} view.
     *
     * <p>The returned object has the same behavior as this one. This method does not translate
     * exceptions or make the original implementation capable of throwing new checked exceptions; the
     * exception type parameter is for target-type compatibility with APIs that accept {@code Throwables.ObjDoublePredicate}.
     *
     * @param <E> the target exception type for compatibility with {@code Throwables.ObjDoublePredicate}
     * @return a {@link Throwables.ObjDoublePredicate} view of this object
     */
    default <E extends Throwable> Throwables.ObjDoublePredicate<T, E> toThrowable() {
        return (Throwables.ObjDoublePredicate<T, E>) this;
    }
}
