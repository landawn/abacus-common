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
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@code Byte[]} (boxed byte array) values.
 * Provides serialization, deserialization, and JDBC operations for {@code Byte[]} arrays.
 *
 * <p>String representation: a bracket-enclosed, comma-separated list of byte values,
 * e.g. {@code "[1, 2, null, 127]"}. The empty array is represented as {@code "[]"}.
 * Individual {@code null} elements are represented as the literal string {@code "null"}.</p>
 *
 * <p>JDBC mapping: the {@code Byte[]} is unboxed to a primitive {@code byte[]} before being
 * stored via {@link java.sql.PreparedStatement#setBytes} and retrieved via
 * {@link java.sql.ResultSet#getBytes}, then re-boxed to {@code Byte[]}. Because a primitive {@code byte[]} cannot hold
 * {@code null}, a {@code null} element is written as {@code (byte) 0} (a {@code null} array is still bound as SQL
 * {@code NULL}), so such an array does not round-trip through the database.</p>
 */
public final class ByteArrayType extends ObjectArrayType<Byte> {

    /**
     * Package-private constructor for {@code ByteArrayType}.
     * Instances are created by {@link TypeFactory}; do not instantiate directly.
     */
    ByteArrayType() {
        super(Byte[].class);
    }

    /**
     * Converts a {@code Byte[]} array to its string representation.
     * The result is a bracket-enclosed, comma-separated list of element values.
     * {@code null} elements are rendered as the literal string {@code "null"}.
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the {@code Byte[]} to convert; may be {@code null}
     * @return {@code "[1, 2, null]"} style string, {@code "[]"} for an empty array,
     *         or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Byte[] x) {
        if (x == null) {
            return null; // NOSONAR
        } else if (x.length == 0) {
            return STR_FOR_EMPTY_ARRAY;
        }

        return Strings.join(x, ELEMENT_SEPARATOR, SK.BRACKET_L, SK.BRACKET_R);
    }

    /**
     * Parses a string in the format {@code "[1, 2, null]"} and returns a {@code Byte[]} array.
     * The exact 4-character string {@code "null"} (case-sensitive) is parsed as a {@code null} element.
     * Returns {@code null} for a {@code null}, empty, or blank input string.
     * Returns an empty array for the string {@code "[]"}.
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
     * @param str the string to parse; may be {@code null}, empty, or blank
     * @return the parsed {@code Byte[]}, or {@code null} if {@code str} is {@code null}, empty, or blank
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape
     * @throws NumberFormatException if a quoted element is empty, or a non-{@code null} element (after removing
     *         enclosing quotes and decoding escapes once, if quoted) is not a valid integer literal
     * @throws ArithmeticException if an element is outside the {@code byte} range
     * @see #valueOf(Object)
     * @see #stringOf(Byte[])
     */
    @MayReturnNull
    @Override
    public Byte[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_BYTE_OBJ_ARRAY;
        }

        final Byte[] decimalArray = (Byte[]) parseNumericArray(str, elementType, Byte.class);

        if (decimalArray != null) {
            return decimalArray;
        }

        final String[] elements = split(str);
        final int len = elements.length;

        if (len == 0) {
            return N.EMPTY_BYTE_OBJ_ARRAY;
        }

        final Byte[] array = new Byte[len];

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
     * Converts an object to a {@code Byte[]}, cloning an existing {@code Byte[]} directly.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a cloned {@code Byte[]} if {@code obj} is already a {@code Byte[]}, the parsed array otherwise, or {@code null} if {@code obj} is {@code null}
     */
    @MayReturnNull
    @Override
    public Byte[] valueOf(final Object obj) {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof Byte[] array) {
            return array.clone();
        }

        return super.valueOf(obj);
    }

    /**
     * Retrieves a {@code Byte[]} from a {@link java.sql.ResultSet} at the specified column index.
     * The column value is read as a primitive {@code byte[]} and boxed to {@code Byte[]}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the 1-based index of the byte-array column
     * @return a boxed {@code Byte[]} array, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Byte[] get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return Array.box(rs.getBytes(columnIndex));
    }

    /**
     * Retrieves a {@code Byte[]} from a {@link java.sql.ResultSet} using the specified column label.
     * The column value is read as a primitive {@code byte[]} and boxed to {@code Byte[]}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the column label as specified in the SQL AS clause, or the column name if no AS clause was used
     * @return a boxed {@code Byte[]} array, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Byte[] get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return Array.box(rs.getBytes(columnName));
    }

    /**
     * Sets a {@code Byte[]} parameter on a {@link java.sql.PreparedStatement} at the specified position.
     * The boxed {@code Byte[]} is unboxed to a primitive {@code byte[]} before being stored.
     *
     * @param statement the {@code PreparedStatement} on which to set the parameter
     * @param columnIndex the 1-based parameter index to set
     * @param x the {@code Byte[]} value to set; may be {@code null}; a {@code null} element is written as {@code (byte) 0}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Byte[] x) throws NullPointerException, SQLException {
        statement.setBytes(columnIndex, Array.unbox(x));
    }

    /**
     * Sets a named {@code Byte[]} parameter on a {@link java.sql.CallableStatement}.
     * The boxed {@code Byte[]} is unboxed to a primitive {@code byte[]} before being stored.
     *
     * @param statement the {@code CallableStatement} on which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x the {@code Byte[]} value to set; may be {@code null}; a {@code null} element is written as {@code (byte) 0}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Byte[] x) throws NullPointerException, SQLException {
        statement.setBytes(parameterName, Array.unbox(x));
    }

    /**
     * Sets a {@code Byte[]} parameter on a {@link java.sql.PreparedStatement} at the specified position.
     * The boxed {@code Byte[]} is unboxed to a primitive {@code byte[]} before being stored.
     * The {@code sqlTypeOrLength} parameter is not used.
     *
     * @param statement the {@code PreparedStatement} on which to set the parameter
     * @param columnIndex the 1-based parameter index to set
     * @param x the {@code Byte[]} value to set; may be {@code null}; a {@code null} element is written as {@code (byte) 0}
     * @param sqlTypeOrLength ignored for byte arrays
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Byte[] x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException {
        statement.setBytes(columnIndex, Array.unbox(x));
    }

    /**
     * Sets a named {@code Byte[]} parameter on a {@link java.sql.CallableStatement}.
     * The boxed {@code Byte[]} is unboxed to a primitive {@code byte[]} before being stored.
     * The {@code sqlTypeOrLength} parameter is not used.
     *
     * @param statement the {@code CallableStatement} on which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x the {@code Byte[]} value to set; may be {@code null}; a {@code null} element is written as {@code (byte) 0}
     * @param sqlTypeOrLength ignored for byte arrays
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Byte[] x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException {
        statement.setBytes(parameterName, Array.unbox(x));
    }

    /**
     * Appends a {@code Byte[]} array to an {@link Appendable} in bracket-enclosed format.
     * Appends the literal {@code "null"} string if {@code x} is {@code null}.
     * Each {@code null} element is written as {@code "null"};
     * {@code non-null} elements are written as their decimal string values.
     * <p>
     * <b>appendTo vs. serializeTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code Byte[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param appendable the target {@code Appendable}
     * @param x the {@code Byte[]} array to append; may be {@code null}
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
    public void appendTo(final Appendable appendable, final Byte[] x) throws NullPointerException, IOException {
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
     * Writes a {@code Byte[]} array to a {@link CharacterWriter} in bracket-enclosed format.
     * Each element is written by the {@code Byte} element type handler, so {@code null} elements
     * are written as {@code "null"} unless {@code writeNullNumberAsZero} is enabled, which writes {@code 0}.
     * With default element settings, the format is identical to {@link #appendTo(Appendable, Byte[])}.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes numeric literals and {@code null}
     * elements directly to the {@code CharacterWriter}, forwarding {@code config} to the {@code Byte} element handler.
     * <p>
     * <b>serializeTo vs. appendTo:</b> both methods use the same bracket-enclosed scalar-element syntax for
     * {@code Byte[]} values; {@code serializeTo} writes to a {@code CharacterWriter} for serializer pipelines.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Byte[]} array to write; may be {@code null}
     * @param config the serialization configuration forwarded to each element; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Byte[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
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
