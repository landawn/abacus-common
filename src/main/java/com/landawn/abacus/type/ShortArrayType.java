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
 * Type handler for {@code Short[]} arrays, providing serialization and deserialization support.
 * Arrays are formatted as comma-separated values enclosed in square brackets, with {@code null}
 * elements rendered as the literal {@code "null"}.
 */
public final class ShortArrayType extends ObjectArrayType<Short> {

    /**
     * Constructs a new ShortArrayType instance for handling Short object arrays.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     */
    ShortArrayType() {
        super(Short[].class);
    }

    /**
     * Converts a Short object array to its string representation.
     * The array is formatted as comma-separated values enclosed in square brackets.
     * Null elements are represented as "null" in the output.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Short[]> type = TypeFactory.getType(Short[].class);
     * Short[] array = {1, null, 3};
     * String str = type.stringOf(array);   // Returns "[1, null, 3]"
     * }</pre>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the Short array to convert to string
     * @return the string representation of the array, or {@code null} if the input array is {@code null}.
     *         Returns "[]" for empty arrays.
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Short[] x) {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    /**
     * Parses a string representation of a Short array and returns the corresponding Short array.
     * The string should contain comma-separated values enclosed in square brackets.
     * The string "null" (case-sensitive, exactly 4 characters) is parsed as a {@code null} element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Short[]> type = TypeFactory.getType(Short[].class);
     * Short[] array = type.valueOf("[1, null, 3]");   // Returns {1, null, 3}
     * }</pre>
     *
     * <p>A non-{@code null} element may also be enclosed in a matching pair of double or single quotes (for example
     * {@code ["1", 2]}), as {@code Long[]}, the primitive array types and the JSON parser accept; the quotes are
     * removed and the JSON escapes in the content are decoded once before the element is parsed. An empty quoted
     * element is rejected as a malformed number rather than read as {@code null}. A quoted {@code "null"} is not a
     * {@code null} element.</p>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to parse, expected format is "[value1, value2, ...]"
     * @return the parsed Short array, or {@code null} if the input string is {@code null}, empty, or blank.
     *         Returns an empty array for "[]".
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape
     * @throws NumberFormatException if a quoted element is empty, or a non-{@code null} element (after removing
     *         enclosing quotes and decoding escapes once, if quoted) is not a valid integer literal
     * @throws ArithmeticException if an element is outside the {@code short} range
     * @see #valueOf(Object)
     * @see #stringOf(Short[])
     */
    @MayReturnNull
    @Override
    public Short[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_SHORT_OBJ_ARRAY;
        }

        final Short[] decimalArray = (Short[]) parseNumericArray(str, elementType, Short.class);

        if (decimalArray != null) {
            return decimalArray;
        }

        final String[] elements = split(str);
        final int len = elements.length;

        if (len == 0) {
            return N.EMPTY_SHORT_OBJ_ARRAY;
        }

        final Short[] array = new Short[len];

        for (int i = 0; i < len; i++) {
            if (elements[i].length() == 4 && elements[i].equals(NULL_STRING)) {
                array[i] = null;
            } else {
                // A quoted element (["1", 2]) is read like an unquoted one, as Long[], the primitive arrays and
                // N.fromJson do; it can contain JSON escapes. The helper leaves empty quoted tokens intact so they
                // still fail instead of becoming null.
                array[i] = elementType.valueOf(jsonElementContent(elements[i]));
            }
        }

        return array;
    }

    /**
     * Converts an object to a {@code Short[]}, cloning an existing {@code Short[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code Short[]} if {@code obj} is already a {@code Short[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public Short[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof Short[] array) {
            return array.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Appends the string representation of a Short array to the given Appendable.
     * The array is formatted as comma-separated values enclosed in square brackets.
     * Null elements are appended as "null". If the array itself is {@code null}, appends "null".
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Short[]> type = TypeFactory.getType(Short[].class);
     * StringBuilder sb = new StringBuilder();
     * type.appendTo(sb, new Short[] {1, 2, 3});   // Appends "[1, 2, 3]"
     * }</pre>
     *
     * <p>
     * <b>appendTo vs. serializeTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code Short[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param appendable the Appendable to write to (e.g., StringBuilder, Writer)
     * @param x the Short array to append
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
    public void appendTo(final Appendable appendable, final Short[] x) throws NullPointerException, IOException {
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
                    sb.append(x[i].intValue());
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
                    sb.append(x[i].intValue());
                }
            }

            sb.append(SK._BRACKET_R);
        } else if (appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, null);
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
     * Writes the character representation of a Short array to the given CharacterWriter.
     * This method is optimized for performance when writing to character-based outputs.
     * The array is formatted as comma-separated values enclosed in square brackets.
     * Null elements are written as "null", or {@code 0} when {@code writeNullNumberAsZero} is enabled in {@code config}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Short[]> type = TypeFactory.getType(Short[].class);
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
     * try {
     *     type.serializeTo(writer, new Short[] {1, 2, 3}, null);   // Writes "[1, 2, 3]"
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes numeric literals and {@code null}
     * elements directly to the {@code CharacterWriter}, forwarding {@code config} to the {@code Short} element handler.
     * <p>
     * <b>serializeTo vs. appendTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code Short[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param writer the CharacterWriter to write to
     * @param x the Short array to write
     * @param config the serialization configuration forwarded to each element; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Short[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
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
