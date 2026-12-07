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

import java.util.Objects;

import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.UnaryOperators;
import com.landawn.abacus.util.cs;

/**
 * Represents an operation on a single operand that produces a result of the same type as its operand.
 * This is a specialization of {@link Function} for the case where the operand and result are of the same type.
 *
 * <p>This is a functional interface whose functional method is {@link #apply(Object)}.
 *
 * <p>Refer to JDK API documentation at: <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html">https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html</a></p>
 *
 * @param <T> the type of the operand and result of the operator
 * @see Function
 * @see java.util.function.UnaryOperator
 */
@FunctionalInterface
public interface UnaryOperator<T> extends Function<T, T>, Throwables.UnaryOperator<T, RuntimeException>, java.util.function.UnaryOperator<T> { //NOSONAR
    /**
     * Applies this operator to the given operand.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UnaryOperator<Integer> doubleIt = n -> n * 2;
     * Integer result = doubleIt.apply(5);   // Returns 10
     *
     * UnaryOperator<String> trim = String::trim;
     * String trimmed = trim.apply("  hello  ");   // Returns "hello"
     * }</pre>
     *
     * @param t the operand
     * @return the operator result
     */
    @Override
    T apply(T t);

    /**
     * Returns a composed operator that first applies the before operator to its input,
     * and then applies this operator to the result. If evaluation of either operator
     * throws an exception, it is relayed to the caller of the composed operator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UnaryOperator<String> trim = String::trim;
     * UnaryOperator<String> upperCase = String::toUpperCase;
     *
     * UnaryOperator<String> trimThenUpper = upperCase.compose(trim);
     * String result = trimThenUpper.apply("  hello  ");   // returns "HELLO"
     *
     * UnaryOperator<Integer> doubleIt = x -> x * 2;
     * UnaryOperator<Integer> addTen = x -> x + 10;
     *
     * UnaryOperator<Integer> addTenThenDouble = doubleIt.compose(addTen);
     * Integer result2 = addTenThenDouble.apply(5);   // returns 30 ((5 + 10) * 2)
     * }</pre>
     *
     * <p><b>Overload note:</b> This overload is more specific than the inherited
     * {@link Function#compose(java.util.function.Function)}. When composing with an implicitly-typed lambda or
     * inexact method reference whose input type differs from {@code T}, supply an explicit parameter type or
     * widen the receiver to {@code Function<T, T>}.</p>
     *
     * @param before the operator to apply before this operator is applied.
     * @return a composed operator that first applies the before operator and then applies this operator
     * @throws NullPointerException if {@code before} is {@code null}.
     * @see #andThen(java.util.function.UnaryOperator)
     */
    default UnaryOperator<T> compose(final java.util.function.UnaryOperator<T> before) throws NullPointerException {
        Objects.requireNonNull(before, cs.before);

        return t -> apply(before.apply(t));
    }

    /**
     * Returns a composed operator that first applies this operator to its input, and then
     * applies the after operator to the result. If evaluation of either operator throws an
     * exception, it is relayed to the caller of the composed operator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UnaryOperator<String> trim = String::trim;
     * UnaryOperator<String> upperCase = String::toUpperCase;
     *
     * UnaryOperator<String> trimAndUpper = trim.andThen(upperCase);
     * String result = trimAndUpper.apply("  hello  ");   // returns "HELLO"
     *
     * UnaryOperator<Integer> doubleIt = x -> x * 2;
     * UnaryOperator<Integer> addTen = x -> x + 10;
     *
     * UnaryOperator<Integer> doubleThenAddTen = doubleIt.andThen(addTen);
     * Integer result2 = doubleThenAddTen.apply(5);   // returns 20 ((5 * 2) + 10)
     * }</pre>
     *
     * <p><b>Overload note:</b> This overload is more specific than the inherited
     * {@link Function#andThen(java.util.function.Function)}. When composing with an implicitly-typed lambda or
     * inexact method reference whose return type differs from {@code T}, supply an explicit parameter type or
     * widen the receiver to {@code Function<T, T>}.</p>
     *
     * @param after the operator to apply after this operator is applied.
     * @return a composed operator that first applies this operator and then applies the after operator
     * @throws NullPointerException if {@code after} is {@code null}.
     * @see #compose(java.util.function.UnaryOperator)
     */
    default UnaryOperator<T> andThen(final java.util.function.UnaryOperator<T> after) throws NullPointerException {
        Objects.requireNonNull(after, cs.after);

        return t -> after.apply(apply(t));
    }

    /**
     * Returns a unary operator that always returns its input argument unchanged.
     * This is useful as a default or no-op operator in functional compositions.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UnaryOperator<String> identity = UnaryOperator.identity();
     * String result = identity.apply("hello");   // returns "hello"
     *
     * // Useful as a conditional no-op in a composition
     * boolean shouldDouble = false;
     * UnaryOperator<Integer> step = shouldDouble ? x -> x * 2 : UnaryOperator.identity();
     * Integer value = step.apply(21);   // returns 21
     * }</pre>
     *
     * @param <T> the type of the input and output of the operator
     * @return a unary operator that always returns its input argument
     */
    static <T> UnaryOperator<T> identity() {
        return UnaryOperators.identity();
    }

    /**
     * Returns this operator as a {@link Throwables.UnaryOperator} view.
     * This method does not translate exceptions or make the original implementation capable of
     * throwing new checked exceptions; the exception type parameter is for target-type compatibility.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UnaryOperator<String> operator = s -> s.toUpperCase();
     * Throwables.UnaryOperator<String, RuntimeException> throwableOperator = operator.toThrowable();
     * }</pre>
     *
     * @param <E> the target exception type for compatibility with {@code Throwables.UnaryOperator}
     * @return a {@code Throwables.UnaryOperator} view of this operator
     */
    @Override
    default <E extends Throwable> Throwables.UnaryOperator<T, E> toThrowable() {
        return (Throwables.UnaryOperator<T, E>) this;
    }
}
