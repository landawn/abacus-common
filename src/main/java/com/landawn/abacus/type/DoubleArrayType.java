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
 * Type handler for boxed-double array ({@code Double[]}) values.
 * This class provides serialization, deserialization, and output operations for {@code Double[]} arrays.
 *
 * <p>The canonical string format is a bracket-enclosed, comma-separated list where {@code null} elements
 * are written as the literal {@code null} (e.g., {@code [1.5, null, 3.14, -0.5]}).
 *
 * @see ObjectArrayType
 */
public final class DoubleArrayType extends ObjectArrayType<Double> {

    /**
     * Package-private constructor for {@code DoubleArrayType}.
     * Instances are created by the {@code TypeFactory}.
     */
    DoubleArrayType() {
        super(Double[].class);
    }

    /**
     * Converts a {@code Double[]} to its canonical string representation.
     * The output is a bracket-enclosed, comma-separated list; {@code null} elements appear as {@code null}.
     *
     * <p>Examples:
     * <ul>
     *   <li>{@code [1.5, null, 3.14, -0.5]} for {@code new Double[]{1.5, null, 3.14, -0.5}}</li>
     *   <li>{@code []} for an empty array</li>
     *   <li>{@code null} if the input is {@code null}</li>
     * </ul>
     *
     * @param x the {@code Double[]} to convert; may be {@code null}
     * @return the string representation, or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Double[] x) {
        return boxedArrayText(x, 14);
    }

    /**
     * Parses comma-separated {@code Double} values with optional square brackets.
     * The unquoted literal {@code null} produces a null element. An empty pair of
     * brackets, with or without whitespace inside, produces an empty array.
     *
     * <p>Numbers may be enclosed in single or double quotes. Escapes in quoted text are
     * decoded once. Both {@code ""} and {@code "null"} are invalid numbers.</p>
     *
     * @param str the string to parse, possibly {@code null}
     * @return the parsed {@code Double[]}, or {@code null} if {@code str} is {@code null}, empty, or blank
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape
     * @throws NumberFormatException if a quoted element is empty, or a non-{@code null} element (after removing
     *         enclosing quotes and decoding escapes once, if quoted) cannot be parsed as a {@code Double}
     * @see #valueOf(Object)
     * @see #stringOf(Double[])
     */
    @MayReturnNull
    @Override
    public Double[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException {
        return parseBoxedNumbers(str, N.EMPTY_DOUBLE_OBJ_ARRAY);
    }

    /**
     * Converts an object to a {@code Double[]}, cloning an existing {@code Double[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code Double[]} if {@code obj} is already a {@code Double[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public Double[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof Double[] array) {
            return array.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends a {@code Double[]} to an {@link Appendable}.
     * The output format is a bracket-enclosed, comma-separated list.
     * Null elements are written as {@code null}; {@code non-null} values use {@link Double#toString()}.
     * If {@code x} is {@code null}, the literal {@code null} is appended.
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the {@code Double[]} to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Double[] x) throws NullPointerException, IOException {
        if (x != null && appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, null);
        } else {
            appendBoxedElements(appendable, x);
        }
    }

    /**
     * Writes a {@code Double[]} to a {@link CharacterWriter}.
     * The output format is a bracket-enclosed, comma-separated list.
     * Null elements are written as {@code null}, or {@code 0.0} when {@code writeNullNumberAsZero} is enabled; non-null values use the writer's optimized numeric
     * double-write method. If {@code x} is {@code null}, the literal {@code null} is written.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the {@code Double[]} to write; may be {@code null}
     * @param config serialization configuration forwarded to each element; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Double[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        writeElements(writer, x, config);
    }
}
