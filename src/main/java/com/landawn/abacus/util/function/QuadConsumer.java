/*
 * Copyright 2017 Haiyang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.landawn.abacus.util.function;

import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;

/**
 * A functional interface that represents an operation that accepts four input arguments
 * and returns no result. This is the four-arity specialization of {@link java.util.function.Consumer}.
 * Unlike most other functional interfaces, {@code QuadConsumer} is expected to operate via side-effects.
 *
 * <p>This is a functional interface whose functional method is {@link #accept(Object, Object, Object, Object)}.
 *
 * <p>Refer to JDK API documentation at: <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html">https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html</a></p>
 *
 * @param <A> the type of the first argument to the operation
 * @param <B> the type of the second argument to the operation
 * @param <C> the type of the third argument to the operation
 * @param <D> the type of the fourth argument to the operation
 * @see java.util.function.Consumer
 * @see java.util.function.BiConsumer
 * @see TriConsumer
 */
@FunctionalInterface
public interface QuadConsumer<A, B, C, D> extends Throwables.QuadConsumer<A, B, C, D, RuntimeException> { //NOSONAR
    /**
     * Performs this operation on the given arguments.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> inventory = new HashMap<>();
     * QuadConsumer<String, String, Integer, Integer> recordSale =
     *         (store, item, stock, sold) -> inventory.put(store + "/" + item, stock - sold);
     * recordSale.accept("north", "tea", 12, 4);
     * inventory.get("north/tea");   // 8
     * }</pre>
     *
     * @param a the first input argument
     * @param b the second input argument
     * @param c the third input argument
     * @param d the fourth input argument
     */
    @Override
    void accept(A a, B b, C c, D d);

    /**
     * Returns a composed {@code QuadConsumer} that performs, in sequence, this
     * operation followed by the {@code after} operation. If performing either
     * operation throws an exception, it is relayed to the caller of the
     * composed operation. If performing this operation throws an exception,
     * the {@code after} operation will not be performed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> events = new ArrayList<>();
     * QuadConsumer<String, String, Integer, String> record =
     *         (name, item, count, unit) -> events.add(name + " bought " + count + " " + unit + " of " + item);
     * QuadConsumer<String, String, Integer, String> notify =
     *         (name, item, count, unit) -> events.add("Thank you, " + name);
     * record.andThen(notify).accept("Sam", "tea", 2, "boxes");
     * // events contains ["Sam bought 2 boxes of tea", "Thank you, Sam"]
     * }</pre>
     *
     * @param after the operation to perform after this operation.
     * @return a composed {@code QuadConsumer} that performs in sequence this
     *         operation followed by the {@code after} operation
     * @throws IllegalArgumentException if {@code after} is {@code null}.
     */
    default QuadConsumer<A, B, C, D> andThen(final QuadConsumer<? super A, ? super B, ? super C, ? super D> after) throws IllegalArgumentException {
        N.checkArgNotNull(after, cs.after);

        return (a, b, c, d) -> {
            accept(a, b, c, d);
            after.accept(a, b, c, d);
        };
    }

    /**
     * Returns this consumer as a {@link Throwables.QuadConsumer} view.
     * This method does not translate exceptions or make the original implementation capable of
     * throwing new checked exceptions; the exception type parameter is for target-type compatibility.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * QuadConsumer<String, Integer, Boolean, Long> consumer = (s, i, b, id) -> { };
     * Throwables.QuadConsumer<String, Integer, Boolean, Long, RuntimeException> throwableConsumer = consumer.toThrowable();
     * }</pre>
     *
     * @param <E> the target exception type for compatibility with {@code Throwables.QuadConsumer}
     * @return a {@code Throwables.QuadConsumer} view of this consumer
     */
    default <E extends Throwable> Throwables.QuadConsumer<A, B, C, D, E> toThrowable() {
        return (Throwables.QuadConsumer<A, B, C, D, E>) this;
    }
}
