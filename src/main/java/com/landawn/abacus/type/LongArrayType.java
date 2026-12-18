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
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;

/**
 * Type handler for boxed-long array ({@code Long[]}) values.
 * This class provides serialization, deserialization, and output operations for {@code Long[]} arrays.
 *
 * <p>The canonical string format is a bracket-enclosed, comma-separated list where {@code null} elements
 * are written as the literal {@code null} (e.g., {@code [1, null, 3, 42]}).
 *
 * @see ObjectArrayType
 */
public final class LongArrayType extends ObjectArrayType<Long> {

    /**
     * Package-private constructor for {@code LongArrayType}.
     * Instances are created by the {@code TypeFactory}.
     */
    LongArrayType() {
        super(Long[].class);
    }

    /**
     * Converts a {@code Long[]} to its canonical string representation.
     * The output is a bracket-enclosed, comma-separated list; {@code null} elements appear as {@code null}.
     *
     * <p>Examples:
     * <ul>
     *   <li>{@code [1, null, 3, 42]} for {@code new Long[]{1L, null, 3L, 42L}}</li>
     *   <li>{@code []} for an empty array</li>
     *   <li>{@code null} if the input is {@code null}</li>
     * </ul>
     *
     * @param x the {@code Long[]} to convert; may be {@code null}
     * @return the string representation, or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Long[] x) {
        return boxedArrayText(x, 12);
    }

    /**
     * Parses comma-separated {@code Long} values with optional square brackets.
     * The unquoted literal {@code null} produces a null element. An empty pair of
     * brackets, with or without whitespace inside, produces an empty array.
     *
     * <p>Numbers may be enclosed in single or double quotes. Escapes in quoted text are
     * decoded once. Both {@code ""} and {@code "null"} are invalid numbers.
     * This accepts output from {@link #serializeTo(CharacterWriter, Long[], JsonXmlSerConfig)}
     * with {@link JsonXmlSerConfig#isWriteLongAsString()} enabled.</p>
     *
     * @param str the string to parse, possibly {@code null}
     * @return the parsed {@code Long[]}, or {@code null} if {@code str} is {@code null}, empty, or blank
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape
     * @throws NumberFormatException if a quoted element is empty, or a non-{@code null} element (after removing
     *         enclosing quotes and decoding escapes once, if quoted) is not a valid integer literal
     * @throws ArithmeticException if an element is outside the {@code long} range
     * @see #valueOf(Object)
     * @see #stringOf(Long[])
     */
    @MayReturnNull
    @Override
    public Long[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        return parseBoxedNumbers(str, N.EMPTY_LONG_OBJ_ARRAY);
    }

    /**
     * Converts an object to a {@code Long[]}, cloning an existing {@code Long[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code Long[]} if {@code obj} is already a {@code Long[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public Long[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof Long[] array) {
            return array.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends a {@code Long[]} to an {@link Appendable}.
     * The output format is a bracket-enclosed, comma-separated list.
     * Null elements are written as {@code null}; {@code non-null} values use {@link Long#toString()}.
     * If {@code x} is {@code null}, the literal {@code null} is appended.
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the {@code Long[]} to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Long[] x) throws NullPointerException, IOException {
        appendBoxedElements(appendable, x);
    }

    /**
     * Writes a {@code Long[]} to a {@link CharacterWriter}.
     * The output format is a bracket-enclosed, comma-separated list.
     * A null array produces {@code null}. A null element produces {@code null} by default
     * or zero when {@code writeNullNumberAsZero} is enabled. With {@code writeLongAsString}
     * and a nonzero string quotation, numeric values including substituted zeros are quoted.
     * The XML and CSV writers escape these delimiters.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the {@code Long[]} to write; may be {@code null}
     * @param config serialization configuration, or {@code null} for unquoted numbers and literal nulls
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Long[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);
            final boolean builtIn = LongType.class.isInstance(elementType);
            final char quotation = builtIn && x.length > 0 ? AbstractLongType.longQuotation(config) : 0;
            // Quotes delimit array elements in JSON, but are data inside XML and CSV text.
            final boolean escapeQuotation = !(writer instanceof BufferedJsonWriter);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                final Long element = x[i];
                if (!builtIn) {
                    elementType.serializeTo(writer, element, config);
                } else if (element == null && (config == null || !config.isWriteNullNumberAsZero())) {
                    writer.write(NULL_CHAR_ARRAY);
                } else {
                    AbstractLongType.writeLong(writer, element == null ? 0L : element, quotation, escapeQuotation);
                }
            }

            writer.write(SK._BRACKET_R);
        }
    }
}
