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
import com.landawn.abacus.util.cs;

/**
 * Represents an operation that accepts a variable number of {@code int}-valued arguments and returns no result.
 * This is the N-arity specialization of {@link IntConsumer}.
 * Unlike most other functional interfaces, {@code IntNConsumer} is expected to operate via side-effects.
 *
 * <p>This is a functional interface whose functional method is {@link #accept(int...)}.
 *
 * <p>Refer to JDK API documentation at: <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html">https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html</a></p>
 *
 * @see IntConsumer
 * @see IntBiConsumer
 */
@FunctionalInterface
public interface IntNConsumer {
    /**
     * Performs this operation on the given arguments.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntNConsumer summer = values -> {
     *     long sum = 0;
     *     for (int v : values) sum += v;
     *     System.out.println("Sum: " + sum);
     * };
     * summer.accept(1, 2, 3, 4);   // Prints: Sum: 10
     * }</pre>
     *
     * @param arguments the input arguments as a variable-length array of {@code int} values
     */
    void accept(int... arguments);

    /**
     * Returns a composed {@code IntNConsumer} that performs, in sequence, this operation followed by
     * the {@code after} operation. If performing either operation throws an exception, it is relayed
     * to the caller of the composed operation. If performing this operation throws an exception,
     * the {@code after} operation will not be performed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntNConsumer logger = values -> System.out.println("Count: " + values.length);
     * IntNConsumer summer = values -> {
     *     long sum = 0;
     *     for (int v : values) sum += v;
     *     System.out.println("Sum: " + sum);
     * };
     * IntNConsumer combined = logger.andThen(summer);
     * combined.accept(1, 2, 3, 4);
     * // Prints:
     * // Count: 4
     * // Sum: 10
     * }</pre>
     *
     * @param after the operation to perform after this operation.
     * @return a composed {@code IntNConsumer} that performs in sequence this operation followed by
     *         the {@code after} operation
     * @throws IllegalArgumentException if {@code after} is {@code null}.
     */
    default IntNConsumer andThen(final IntNConsumer after) throws IllegalArgumentException {
        N.checkArgNotNull(after, cs.after);

        return args -> {
            accept(args);
            after.accept(args);
        };
    }
}
