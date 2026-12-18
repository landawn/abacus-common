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
 * Type handler for boxed-float array ({@code Float[]}) values.
 * This class provides serialization, deserialization, and output operations for {@code Float[]} arrays.
 *
 * <p>The canonical string format is a bracket-enclosed, comma-separated list where {@code null} elements
 * are written as the literal {@code null} (e.g., {@code [1.5, null, 3.14, -0.5]}).
 *
 * @see ObjectArrayType
 */
public final class FloatArrayType extends ObjectArrayType<Float> {

    /**
     * Package-private constructor for {@code FloatArrayType}.
     * Instances are created by the {@code TypeFactory}.
     */
    FloatArrayType() {
        super(Float[].class);
    }

    /**
     * Converts a {@code Float[]} to its canonical string representation.
     * The output is a bracket-enclosed, comma-separated list; {@code null} elements appear as {@code null}.
     *
     * <p>Examples:
     * <ul>
     *   <li>{@code [1.5, null, 3.14, -0.5]} for {@code new Float[]{1.5f, null, 3.14f, -0.5f}}</li>
     *   <li>{@code []} for an empty array</li>
     *   <li>{@code null} if the input is {@code null}</li>
     * </ul>
     *
     * @param x the {@code Float[]} to convert; may be {@code null}
     * @return the string representation, or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Float[] x) {
        return boxedArrayText(x, 11);
    }

    /**
     * Parses comma-separated {@code Float} values with optional square brackets.
     * The unquoted literal {@code null} produces a null element. An empty pair of
     * brackets, with or without whitespace inside, produces an empty array.
     *
     * <p>Numbers may be enclosed in single or double quotes. Escapes in quoted text are
     * decoded once. Both {@code ""} and {@code "null"} are invalid numbers.</p>
     *
     * @param str the string to parse, possibly {@code null}
     * @return the parsed {@code Float[]}, or {@code null} if {@code str} is {@code null}, empty, or blank
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape
     * @throws NumberFormatException if a quoted element is empty, or a non-{@code null} element (after removing
     *         enclosing quotes and decoding escapes once, if quoted) cannot be parsed as a {@code Float}
     * @see #valueOf(Object)
     * @see #stringOf(Float[])
     */
    @MayReturnNull
    @Override
    public Float[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException {
        return parseBoxedNumbers(str, N.EMPTY_FLOAT_OBJ_ARRAY);
    }

    /**
     * Converts an object to a {@code Float[]}, cloning an existing {@code Float[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code Float[]} if {@code obj} is already a {@code Float[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public Float[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof Float[] array) {
            return array.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends a {@code Float[]} to an {@link Appendable}.
     * The output format is a bracket-enclosed, comma-separated list.
     * Null elements are written as {@code null}; {@code non-null} values use {@link Float#toString()}.
     * If {@code x} is {@code null}, the literal {@code null} is appended.
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the {@code Float[]} to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Float[] x) throws NullPointerException, IOException {
        if (x != null && appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, null);
        } else {
            appendBoxedElements(appendable, x);
        }
    }

    /**
     * Writes a {@code Float[]} to a {@link CharacterWriter}.
     * The output format is a bracket-enclosed, comma-separated list.
     * Null elements are written as {@code null}, or {@code 0.0} when {@code writeNullNumberAsZero} is enabled; non-null values use the writer's optimized
     * float-write method. If {@code x} is {@code null}, the literal {@code null} is written.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the {@code Float[]} to write; may be {@code null}
     * @param config serialization configuration forwarded to each element; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Float[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        writeElements(writer, x, config);
    }
}
