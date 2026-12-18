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
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@code Boolean[]} (boxed Boolean array) values.
 * Provides serialization, deserialization, and I/O operations for {@code Boolean[]} arrays,
 * including proper handling of {@code null} array elements.
 *
 * <p>String representation: a bracket-enclosed, comma-separated list of boolean values,
 * e.g. {@code "[true, false, null, true]"}. The empty array is represented as {@code "[]"}.
 * Individual {@code null} elements are represented as the literal string {@code "null"}.</p>
 *
 * @see ObjectArrayType
 */
public final class BooleanArrayType extends ObjectArrayType<Boolean> {

    /**
     * Package-private constructor for {@code BooleanArrayType}.
     * Instances are created by {@link TypeFactory}; do not instantiate directly.
     */
    BooleanArrayType() {
        super(Boolean[].class);
    }

    /**
     * Converts a {@code Boolean[]} array to its string representation.
     * The result is a bracket-enclosed, comma-separated list of element values.
     * {@code null} elements are rendered as the literal string {@code "null"}.
     *
     * @param x the {@code Boolean[]} to convert; may be {@code null}
     * @return {@code "[true, false, null]"} style string, {@code "[]"} for an empty array,
     *         or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Boolean[] x) {
        return boxedArrayText(x, 7);
    }

    /**
     * Parses comma-separated boolean values with optional square brackets.
     * The accepted spellings and padding rules follow {@link AbstractBooleanType#valueOf(String)}.
     * Quoted elements are unescaped before conversion. The unquoted literal {@code null}
     * and empty or blank quoted elements produce a null element.
     *
     * <p>For example, {@code ["true", '1', -1, null]} yields {@code [true, true, false, null]}.
     * Empty brackets produce an empty array. The token {@code 2} is rejected.</p>
     *
     * @param str the string to parse; may be {@code null}, empty, or blank
     * @return the parsed {@code Boolean[]}, or {@code null} if {@code str} is {@code null}, empty, or blank
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, a quoted element holds a
     *         malformed escape sequence, or an element is none of the accepted texts.
     * @see #valueOf(Object)
     * @see #stringOf(Boolean[])
     */
    @MayReturnNull
    @Override
    public Boolean[] valueOf(final String str) throws IllegalArgumentException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_BOOLEAN_OBJ_ARRAY;
        }

        final ArrayElements elements = new ArrayElements(str);
        if (elements.size == 0) {
            return N.EMPTY_BOOLEAN_OBJ_ARRAY;
        }

        final Boolean[] array = new Boolean[elements.size];
        for (int i = 0; i < array.length; i++) {
            array[i] = elements.nextBoolean(elementType);
        }

        return array;
    }

    /**
     * Converts an object to a {@code Boolean[]}, cloning an existing {@code Boolean[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code Boolean[]} if {@code obj} is already a {@code Boolean[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public Boolean[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof Boolean[] array) {
            return array.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends a {@code Boolean[]} array to an {@link Appendable} in bracket-enclosed format.
     * Appends the literal {@code "null"} string if {@code x} is {@code null}.
     * Each {@code null} element is written as {@code "null"};
     * {@code non-null} elements are written as {@code "true"} or {@code "false"}.
     *
     * @param appendable the target {@code Appendable}
     * @param x the {@code Boolean[]} array to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Boolean[] x) throws NullPointerException, IOException {
        appendBoxedElements(appendable, x);
    }

    /**
     * Writes a {@code Boolean[]} array to a {@link CharacterWriter} in bracket-enclosed format.
     * Uses pre-allocated character arrays for {@code true}/{@code false}/{@code null} literals
     * for efficient output. The format is identical to {@link #appendTo(Appendable, Boolean[])}
     * except that {@code config} is forwarded to the element type.
     * A null element is written as {@code false} when {@code writeNullBooleanAsFalse} is enabled.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Boolean[]} array to write; may be {@code null}
     * @param config the serialization configuration forwarded to each element; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Boolean[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        writeElements(writer, x, config);
    }
}
