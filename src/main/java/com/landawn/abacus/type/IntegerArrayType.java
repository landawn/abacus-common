/*
 * Copyright (C) 2015 HaiYang Li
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

package com.landawn.abacus.type;

import java.io.IOException;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;

/**
 * Type handler for boxed-integer array ({@code Integer[]}) values.
 * This class provides serialization, deserialization, and output operations for {@code Integer[]} arrays.
 *
 * <p>The canonical string format is a bracket-enclosed, comma-separated list where {@code null} elements
 * are written as the literal {@code null} (e.g., {@code [1, null, 3, 42]}).</p>
 *
 * @see ObjectArrayType
 */
public final class IntegerArrayType extends ObjectArrayType<Integer> {

    /**
     * Package-private constructor for {@code IntegerArrayType}.
     * Instances are created by the {@code TypeFactory}.
     */
    IntegerArrayType() {
        super(Integer[].class);
    }

    /**
     * Converts an {@code Integer[]} to its canonical string representation.
     * The output is a bracket-enclosed, comma-separated list; {@code null} elements appear as {@code null}.
     *
     * <p>Examples:</p>
     * <ul>
     *   <li>{@code [1, null, 3, 42]} for {@code new Integer[]{1, null, 3, 42}}</li>
     *   <li>{@code []} for an empty array</li>
     *   <li>{@code null} if the input is {@code null}</li>
     * </ul>
     *
     * @param x the {@code Integer[]} to convert; may be {@code null}
     * @return the string representation, or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Integer[] x) {
        return boxedArrayText(x, 9);
    }

    /**
     * Parses comma-separated {@code Integer} values with optional square brackets.
     * The unquoted literal {@code null} produces a null element. An empty pair of
     * brackets, with or without whitespace inside, produces an empty array.
     *
     * <p>Numbers may be enclosed in single or double quotes. Escapes in quoted text are
     * decoded once. Both {@code ""} and {@code "null"} are invalid numbers.</p>
     *
     * @param str the string to parse, possibly {@code null}
     * @return the parsed {@code Integer[]}, or {@code null} if {@code str} is {@code null}, empty, or blank
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape
     * @throws NumberFormatException if a quoted element is empty, or a non-{@code null} element (after removing
     *         enclosing quotes and decoding escapes once, if quoted) is not a valid integer literal
     * @throws ArithmeticException if an element is outside the {@code int} range
     * @see #valueOf(Object)
     * @see #stringOf(Integer[])
     */
    @MayReturnNull
    @Override
    public Integer[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        return parseBoxedNumbers(str, N.EMPTY_INT_OBJ_ARRAY);
    }

    /**
     * Converts an object to an {@code Integer[]}, cloning an existing {@code Integer[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code Integer[]} if {@code obj} is already an {@code Integer[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public Integer[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof Integer[] array) {
            return array.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends an {@code Integer[]} to an {@link Appendable}.
     * The output format is a bracket-enclosed, comma-separated list.
     * Null elements are written as {@code null}; {@code non-null} values use {@link Integer#toString()}.
     * If {@code x} is {@code null}, the literal {@code null} is appended.
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the {@code Integer[]} to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Integer[] x) throws NullPointerException, IOException {
        appendBoxedElements(appendable, x);
    }

    /**
     * Writes an {@code Integer[]} to a {@link CharacterWriter}.
     * The output format is a bracket-enclosed, comma-separated list.
     * Null elements are written as {@code null}, or {@code 0} when {@code writeNullNumberAsZero} is enabled; non-null values use the writer's optimized
     * integer-write method. If {@code x} is {@code null}, the literal {@code null} is written.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the {@code Integer[]} to write; may be {@code null}
     * @param config serialization configuration forwarded to each element; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Integer[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        writeElements(writer, x, config);
    }
}
