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
import java.util.Objects;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;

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
     * @param x the {@code Byte[]} to convert; may be {@code null}
     * @return {@code "[1, 2, null]"} style string, {@code "[]"} for an empty array,
     *         or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Byte[] x) {
        return boxedArrayText(x, 6);
    }

    /**
     * Parses comma-separated {@code Byte} values with optional square brackets.
     * The unquoted literal {@code null} produces a null element. An empty pair of
     * brackets, with or without whitespace inside, produces an empty array.
     *
     * <p>Numbers may be enclosed in single or double quotes. Escapes in quoted text are
     * decoded once. Both {@code ""} and {@code "null"} are invalid numbers.</p>
     *
     * @param str the string to parse, possibly {@code null}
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
        return parseBoxedNumbers(str, N.EMPTY_BYTE_OBJ_ARRAY);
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
        Objects.requireNonNull(statement).setBytes(columnIndex, Array.unbox(x));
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
        Objects.requireNonNull(statement).setBytes(parameterName, Array.unbox(x));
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
        set(statement, columnIndex, x);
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
        set(statement, parameterName, x);
    }

    /**
     * Appends a {@code Byte[]} array to an {@link Appendable} in bracket-enclosed format.
     * Appends the literal {@code "null"} string if {@code x} is {@code null}.
     * Each {@code null} element is written as {@code "null"};
     * {@code non-null} elements are written as their decimal string values.
     *
     * @param appendable the target {@code Appendable}
     * @param x the {@code Byte[]} array to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Byte[] x) throws NullPointerException, IOException {
        if (x != null && appendable instanceof CharacterWriter writer) {
            serializeTo(writer, x, null);
        } else {
            appendBoxedElements(appendable, x);
        }
    }

    /**
     * Writes a {@code Byte[]} array to a {@link CharacterWriter} in bracket-enclosed format.
     * Each element is written by the {@code Byte} element type handler, so {@code null} elements
     * are written as {@code "null"} unless {@code writeNullNumberAsZero} is enabled, which writes {@code 0}.
     * With default element settings, the format is identical to {@link #appendTo(Appendable, Byte[])}.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Byte[]} array to write; may be {@code null}
     * @param config the serialization configuration forwarded to each element; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Byte[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        writeElements(writer, x, config);
    }
}
