/*
 * Copyright (c) 2026, Haiyang Li.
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

import com.landawn.abacus.util.function.UnaryOperator;

/**
 * Utility class providing various UnaryOperator implementations and factory methods.
 * This class contains the identity operator.
 *
 * <p>This class is a top-level sibling of {@link Fn} (formerly nested as {@code Fn.UnaryOperators}),
 * not a nested type. Use {@link Fn} for the general functional-interface factory and {@link Fnn}
 * for {@link Throwables} variants that can declare checked exceptions. For one-argument functions
 * that may return a different type see {@link Functions}; for two-argument operators see
 * {@link BinaryOperators}.</p>
 *
 * @see Fn
 * @see Fnn
 * @see Functions
 * @see BinaryOperators
 */
public final class UnaryOperators {

    /** The Constant IDENTITY. */
    @SuppressWarnings("rawtypes")
    private static final UnaryOperator IDENTITY = t -> t;

    private UnaryOperators() {
    }

    /**
     * Returns a {@link UnaryOperator} that always returns its input argument unchanged.
     * This is the identity function for {@code UnaryOperator}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * UnaryOperators.identity().apply("hello");  // returns "hello"
     * UnaryOperators.identity().apply(42);       // returns 42
     * UnaryOperators.identity().apply(null);     // returns null
     * }</pre>
     *
     * @param <T> the type of the operand and result of the operator
     * @return a {@code UnaryOperator} that always returns its input argument unchanged
     * @see UnaryOperator#identity()
     */
    @SuppressWarnings("unchecked")
    public static <T> UnaryOperator<T> identity() {
        return IDENTITY;
    }
}
