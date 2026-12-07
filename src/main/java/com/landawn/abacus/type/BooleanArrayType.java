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
import com.landawn.abacus.util.SK;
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
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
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
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    /**
     * Parses a string in the format {@code "[true, false, null]"} and returns a {@code Boolean[]} array.
     * The exact 4-character string {@code "null"} (case-sensitive) is parsed as a {@code null} element.
     * Returns {@code null} for a {@code null}, empty, or blank input string.
     * Returns an empty array for the string {@code "[]"}.
     *
     * <p>Every other element is read by the {@code Boolean} element type: {@code 1}, {@code y}, {@code Y} and
     * {@code true} (any case) are {@code true}; {@code 0}, {@code -1}, {@code n}, {@code N} and {@code false} (any case)
     * are {@code false}; any other element ({@code 2}, {@code 1.0}, {@code yes}) is rejected. An element enclosed in a
     * matching pair of double or single quotes is read by its content, with its escape sequences decoded, as the JSON
     * parser reads a string token, so {@code "[\"true\", '1', -1, null]"} yields {@code {true, true, false, null}}; an
     * empty or blank quoted element is a {@code null} element, the default.</p>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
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

        final String[] elements = split(str);
        final int len = elements.length;

        if (len == 0) {
            return N.EMPTY_BOOLEAN_OBJ_ARRAY;
        }

        final Boolean[] array = new Boolean[len];

        for (int i = 0; i < len; i++) {
            // split preserves an element's surrounding quotes: a JSON string token is read by its unescaped content, as
            // boolean[] (PrimitiveBooleanArrayType) and the JSON parser read it. The shared jsonElementContent does the
            // decoding (code review 2026-10-05): the unquoted literal null becomes null and an empty quoted element its
            // empty content, both of which the element type reads as its default, a null element.
            array[i] = elementType.valueOf(jsonElementContent(elements[i], true));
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
     * <p>
     * <b>appendTo vs. serializeTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code Boolean[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param appendable the target {@code Appendable}
     * @param x the {@code Boolean[]} array to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @implNote
     * This method appends a string representation of {@code x} to {@code appendable} (the literal {@code "null"} for a
     * {@code null} value). Conceptually this is the human-readable form produced by {@code toString()}, <i>not</i> the
     * value returned by {@code stringOf}, which is a formatted, serializable representation (typically a JSON string)
     * that {@link #valueOf(String)} can convert back into an equivalent value. For values whose nested structure makes
     * the two forms differ (collections, maps, arrays), {@code appendTo} emits the unquoted, {@code toString()}-style
     * form; it is therefore not, in the general contract, a plain
     * {@code appendable.append(x == null ? NULL_STRING : stringOf(x))}. (For value types whose human-readable and
     * serialized forms coincide, the appended text is naturally identical to {@code stringOf(x)}.)
     */
    @Override
    public void appendTo(final Appendable appendable, final Boolean[] x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                if (x[i] == null) {
                    appendable.append(NULL_STRING);
                } else {
                    appendable.append(x[i] ? TRUE_STRING : FALSE_STRING); //NOSONAR
                }
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    /**
     * Writes a {@code Boolean[]} array to a {@link CharacterWriter} in bracket-enclosed format.
     * Uses pre-allocated character arrays for {@code true}/{@code false}/{@code null} literals
     * for efficient output. The format is identical to {@link #appendTo(Appendable, Boolean[])}
     * except that {@code config} is forwarded to the element type.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes boolean literals ({@code true}/
     * {@code false}) and {@code null} elements directly to the {@code CharacterWriter}. The supplied serialization
     * config is forwarded to each element, so a {@code null} element is written as {@code false} when
     * {@code config.isWriteNullBooleanAsFalse()} is set.
     * <p>
     * <b>serializeTo vs. appendTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code Boolean[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Boolean[]} array to write; may be {@code null}
     * @param config the serialization configuration forwarded to each element; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Boolean[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                elementType.serializeTo(writer, x[i], config);
            }

            writer.write(SK._BRACKET_R);
        }
    }
}
