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

import java.util.concurrent.ThreadLocalRandom;

import com.landawn.abacus.util.Throwables;

/**
 * Represents a supplier of {@code char}-valued results. This is the {@code char}-producing
 * primitive specialization of {@link java.util.function.Supplier}.
 *
 * <p>There is no requirement that a new or distinct result be returned each time the supplier is invoked.
 *
 * <p>This is a functional interface whose functional method is {@link #getAsChar()}.
 *
 * <p>Refer to JDK API documentation at: <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html">https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/function/package-summary.html</a></p>
 *
 * @see java.util.function.Supplier
 */
@FunctionalInterface
public interface CharSupplier extends Throwables.CharSupplier<RuntimeException> { //NOSONAR
    /**
     * A supplier that always returns the NUL character ({@code '\0'}, Unicode U+0000).
     * This is useful as a default value or for initialization purposes.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char nul = CharSupplier.ZERO.getAsChar();   // Returns '\0'
     * }</pre>
     *
     */
    CharSupplier ZERO = () -> 0;
    /**
     * A supplier that returns random {@code char} values.
     * Each invocation draws a UTF-16 code unit for which {@link Character#isDefined(char)} returns
     * {@code true}. Because a {@code char} is a single UTF-16 code unit, the result is not necessarily
     * a complete Unicode code point (for example, it may be a surrogate).
     * Successive values are not guaranteed to be distinct.
     * This supplier is useful for generating random characters for testing, simulation, or data generation purposes.
     * Values come from the calling thread's {@link ThreadLocalRandom#current()} and are <b>not</b>
     * cryptographically secure; use {@link java.security.SecureRandom} directly when unpredictable values are
     * required.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char randomChar1 = CharSupplier.RANDOM.getAsChar();  // Returns a random char, e.g., 'k'
     * char randomChar2 = CharSupplier.RANDOM.getAsChar();  // Returns another random char, e.g., '&'
     * }</pre>
     *
     */
    CharSupplier RANDOM = () -> {
        final ThreadLocalRandom random = ThreadLocalRandom.current();
        char ch;

        do {
            ch = (char) random.nextInt(Character.MAX_VALUE + 1);
        } while (!Character.isDefined(ch));

        return ch;
    };

    /**
     * Gets a char result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharSupplier letterA = () -> 'A';
     * char value = letterA.getAsChar();   // Returns 'A'
     * }</pre>
     *
     * @return a {@code char} value
     */
    @Override
    char getAsChar();

    /**
     * Returns this object as a {@link Throwables.CharSupplier} view.
     *
     * <p>The returned object has the same behavior as this one. This method does not translate
     * exceptions or make the original implementation capable of throwing new checked exceptions; the
     * exception type parameter is for target-type compatibility with APIs that accept {@code Throwables.CharSupplier}.
     *
     * @param <E> the target exception type for compatibility with {@code Throwables.CharSupplier}
     * @return a {@link Throwables.CharSupplier} view of this object
     */
    default <E extends Throwable> Throwables.CharSupplier<E> toThrowable() {
        return (Throwables.CharSupplier<E>) this;
    }
}
