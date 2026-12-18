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
 * Represents a function that accepts a variable number of double-valued arguments and produces a result.
 * This is the N-arity specialization of {@link DoubleFunction}.
 *
 * <p>This is a functional interface whose functional method is {@link #apply(double...)}.
 *
 * <p>Refer to JDK API documentation at: <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html">https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html</a></p>
 *
 * @param <R> the type of the result of the function
 *
 * @see DoubleFunction
 * @see DoubleBiFunction
 */
@FunctionalInterface
public interface DoubleNFunction<R> extends Throwables.DoubleNFunction<R, RuntimeException> { //NOSONAR
    /**
     * Applies this function to the given arguments.
     *
     * <p>The function processes a variable number of double values and produces
     * a result of type R. The varargs parameter allows for flexible argument
     * counts, from zero to many values.
     *
     * <p>Common use cases include:
     * <ul>
     *   <li>Computing statistical measures (mean, median, standard deviation, etc.)</li>
     *   <li>Performing numerical analysis on datasets</li>
     *   <li>Converting arrays of double values into formatted outputs</li>
     *   <li>Implementing variadic mathematical functions</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleNFunction<Double> average = args -> {
     *     if (args.length == 0) return 0.0;
     *     double sum = 0.0;
     *     for (double value : args) sum += value;
     *     return sum / args.length;
     * };
     * Double avg = average.apply(1.5, 2.5, 3.5);   // Returns 2.5
     * }</pre>
     *
     * @param arguments the double input arguments as a varargs array. Can be empty,
     *             contain a single value, or multiple values
     * @return the function result
     */
    @Override
    R apply(double... arguments);

    /**
     * Returns a composed function that first applies this function to its input, and then applies the {@code after} function to the result.
     * If evaluation of either function throws an exception, it is relayed to the caller of the composed function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleNFunction<Double> sum = args -> DoubleStream.of(args).sum();
     * DoubleNFunction<String> formatted = sum.andThen(d -> String.format(Locale.ROOT, "%.2f", d));
     * String result = formatted.apply(1.1, 2.2, 3.3);   // "6.60"
     * }</pre>
     *
     * @param <V> the type of output of the {@code after} function, and of the composed function
     * @param after the function to apply after this function is applied.
     * @return a composed function that first applies this function and then applies the {@code after} function
     * @throws IllegalArgumentException if {@code after} is {@code null}.
     */
    @Override
    default <V> DoubleNFunction<V> andThen(final java.util.function.Function<? super R, ? extends V> after) throws IllegalArgumentException {
        N.checkArgNotNull(after, cs.after);

        return args -> after.apply(apply(args));
    }

    /**
     * Returns this object as a {@link Throwables.DoubleNFunction} view.
     *
     * <p>The returned object has the same behavior as this one. This method does not translate
     * exceptions or make the original implementation capable of throwing new checked exceptions; the
     * exception type parameter is for target-type compatibility with APIs that accept {@code Throwables.DoubleNFunction}.
     *
     * @param <E> the target exception type for compatibility with {@code Throwables.DoubleNFunction}
     * @return a {@link Throwables.DoubleNFunction} view of this object
     */
    default <E extends Throwable> Throwables.DoubleNFunction<R, E> toThrowable() {
        return (Throwables.DoubleNFunction<R, E>) this;
    }
}
