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
import com.landawn.abacus.util.Strings;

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
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the {@code Long[]} to convert; may be {@code null}
     * @return the string representation, or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Long[] x) {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    /**
     * Parses a string representation back into a {@code Long[]} array.
     * The expected format is a bracket-enclosed, comma-separated list as produced by {@link #stringOf}.
     * The literal {@code null} (4 characters) is converted to a {@code null} array element.
     *
     * <p>A non-{@code null} element may also be enclosed in a matching pair of double or single quotes (for example
     * {@code ["1", null]}), which is the form {@link #serializeTo(CharacterWriter, Long[], JsonXmlSerConfig)} writes
     * when {@link JsonXmlSerConfig#isWriteLongAsString()} is set; the quotes are removed and the JSON escapes in the
     * content are decoded once before the element is parsed. An empty quoted element is rejected as a malformed
     * number rather than read as {@code null}. A quoted {@code "null"} is not a {@code null} element.</p>
     *
     * <p>Special cases:
     * <ul>
     *   <li>{@code null}, blank, or empty string returns {@code null}</li>
     *   <li>{@code "[]"} returns an empty array</li>
     * </ul>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to parse; may be {@code null}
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
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_LONG_OBJ_ARRAY;
        }

        final Long[] decimalArray = (Long[]) parseNumericArray(str, elementType, Long.class);

        if (decimalArray != null) {
            return decimalArray;
        }

        final String[] elements = split(str);
        final int len = elements.length;

        if (len == 0) {
            return N.EMPTY_LONG_OBJ_ARRAY;
        }

        final Long[] array = new Long[len];

        for (int i = 0; i < len; i++) {
            if (elements[i].length() == 4 && elements[i].equals(NULL_STRING)) {
                array[i] = null;
            } else {
                // Quoted long values can contain JSON escapes, just like primitive long[] elements.
                // The helper leaves empty quoted tokens intact so they still fail instead of becoming null.
                array[i] = elementType.valueOf(jsonElementContent(elements[i]));
            }
        }

        return array;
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
     * <p>
     * <b>appendTo vs. serializeTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code Long[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the {@code Long[]} to append; may be {@code null}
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
    public void appendTo(final Appendable appendable, final Long[] x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else if (appendable instanceof StringBuilder sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                if (x[i] == null) {
                    sb.append(NULL_STRING);
                } else {
                    sb.append(x[i].longValue());
                }
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof StringBuffer sb) {
            sb.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    sb.append(ELEMENT_SEPARATOR);
                }

                if (x[i] == null) {
                    sb.append(NULL_STRING);
                } else {
                    sb.append(x[i].longValue());
                }
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof CharacterWriter writer) {
            writer.write(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                if (x[i] == null) {
                    writer.write(NULL_CHAR_ARRAY);
                } else {
                    writer.write(x[i].longValue());
                }
            }

            writer.write(SK._BRACKET_R);
        } else {
            appendable.append(SK._BRACKET_L);

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    appendable.append(ELEMENT_SEPARATOR);
                }

                if (x[i] == null) {
                    appendable.append(NULL_STRING);
                } else {
                    appendable.append(x[i].toString());
                }
            }

            appendable.append(SK._BRACKET_R);
        }
    }

    /**
     * Writes a {@code Long[]} to a {@link CharacterWriter}.
     * The output format is a bracket-enclosed, comma-separated list.
     * Null elements are written as {@code null}, or {@code 0} when {@code writeNullNumberAsZero} is enabled; non-null values use the writer's optimized
     * long-write method. If {@code x} is {@code null}, the literal {@code null} is written.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes numeric literals and {@code null}
     * elements directly to the {@code CharacterWriter}. The supplied serialization config is forwarded to the
     * long element type, including {@code writeNullNumberAsZero} and {@code writeLongAsString}.
     * When {@code writeLongAsString} is enabled with a non-zero string quotation, numeric elements are quoted.
     * <p>
     * <b>serializeTo vs. appendTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code Long[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the {@code Long[]} to write; may be {@code null}
     * @param config serialization configuration forwarded to each element; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Long[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(SK._BRACKET_L);
            // AbstractLongType.serializeTo writes raw quotation characters via writer.write(ch), which
            // must be escaped via writer.writeCharacter(quotation) on non-JSON writers (e.g., XML/CSV)
            // when a non-zero stringQuotation is configured.
            final boolean escapeQuotation = !(writer instanceof BufferedJsonWriter) && config != null && config.isWriteLongAsString()
                    && config.getStringQuotation() != 0;

            for (int i = 0, len = x.length; i < len; i++) {
                if (i > 0) {
                    writer.write(ELEMENT_SEPARATOR);
                }

                if (escapeQuotation) {
                    // Use Long.valueOf(0L) to avoid ternary unboxing of x[i] when x[i] is null.
                    final Long elem = x[i] == null && config.isWriteNullNumberAsZero() ? Long.valueOf(0L) : x[i];

                    if (elem == null) {
                        writer.write(NULL_CHAR_ARRAY);
                    } else {
                        final char quotation = config.getStringQuotation();
                        writer.writeCharacter(quotation);
                        writer.write(elem.longValue());
                        writer.writeCharacter(quotation);
                    }
                } else {
                    elementType.serializeTo(writer, x[i], config);
                }
            }

            writer.write(SK._BRACKET_R);
        }
    }
}
