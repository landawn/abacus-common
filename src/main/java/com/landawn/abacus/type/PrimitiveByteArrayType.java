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
import java.io.InputStream;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for primitive {@code byte[]} arrays, providing serialization, deserialization,
 * database operations, and conversion between byte arrays and various representations,
 * including {@link java.sql.Blob} objects.
 * String representations use the format {@code [1, 2, 3]} with comma-separated numeric byte values
 * enclosed in square brackets.
 */
@SuppressWarnings("java:S2160")
public final class PrimitiveByteArrayType extends AbstractPrimitiveArrayType<byte[]> {

    /** The type name constant for the byte array type, equal to {@code "byte[]"}. */
    public static final String BYTE_ARRAY = byte[].class.getSimpleName();

    private final Type<Byte> elementType;
    private final List<Type<?>> parameterTypes;

    /**
     * Constructs a new PrimitiveByteArrayType instance.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     */
    PrimitiveByteArrayType() {
        super(BYTE_ARRAY);

        elementType = TypeFactory.getType(byte.class);
        parameterTypes = List.of(elementType);
    }

    /**
     * Returns the Class object representing the byte array type.
     *
     * @return the Class object for byte[]
     */
    @Override
    public Class<byte[]> javaType() {
        return byte[].class;
    }

    /**
     * Returns the Type object for the byte element type.
     *
     * @return the Type object representing primitive {@code byte} elements
     */
    @Override
    public Type<Byte> elementType() {
        return elementType;
    }

    /**
     * Returns the parameter types associated with this array type.
     *
     * @return an immutable list containing the primitive {@code byte} Type that describes the elements of this array type
     * @see #elementType()
     */
    @Override
    public List<Type<?>> parameterTypes() {
        return parameterTypes;
    }

    /**
     * Indicates whether this type represents a primitive byte array.
     * Always returns {@code true} for PrimitiveByteArrayType.
     *
     * @return {@code true}, as this type handler is specifically for byte arrays
     */
    @Override
    public boolean isPrimitiveByteArray() {
        return true;
    }

    /**
     * Converts a byte array to its string representation.
     * Elements are comma-separated and enclosed in brackets, for example {@code [1, 2, 3]}.
     * Returns {@code null} if the input array is {@code null}, or "[]" if the array is empty.
     *
     * @param x the byte array to convert
     * @return the string representation of the array, or {@code null} if input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final byte[] x) {
        return AbstractPrimitiveListType.stringOf(x, N.len(x));
    }

    /**
     * Parses comma-separated {@code byte} values with optional square brackets.
     * Whitespace around the array and its elements is ignored.
     *
     * <p>Numbers can be enclosed in single or double quotes. Escapes inside the quotes are decoded once.
     * An empty quoted value is invalid. The bare literal {@code null} becomes zero, so
     * {@code ["1", 2, null]} produces {@code [1, 2, 0]}.</p>
     *
     * @param str the string to parse
     * @return the parsed byte array; {@code null} if input is {@code null}, empty, or blank;
     *         or an empty array if input is {@code "[]"}
     * @throws IllegalArgumentException if an unquoted element is empty or whitespace-only, or a quoted element
     *         contains a malformed Unicode escape.
     * @throws NumberFormatException if an element, read by its content when quoted, is not a valid integer literal (an
     *         empty quoted element included)
     * @throws ArithmeticException if an element is outside the {@code byte} range
     * @see #valueOf(Object)
     * @see #stringOf(byte[])
     */
    @MayReturnNull
    @Override
    public byte[] valueOf(final String str) throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        if (Strings.isBlank(str)) {
            return null; // NOSONAR
        } else if (STR_FOR_EMPTY_ARRAY.equals(str)) {
            return N.EMPTY_BYTE_ARRAY;
        }

        final byte[] decimalArray = (byte[]) parseNumericArray(str, elementType, byte.class);

        if (decimalArray != null) {
            return decimalArray;
        }

        final ArrayElements elements = new ArrayElements(str);
        if (elements.size == 0) {
            return N.EMPTY_BYTE_ARRAY;
        }

        final byte[] array = new byte[elements.size];
        for (int i = 0; i < array.length; i++) {
            array[i] = elementType.valueOf(elements.nextNumber());
        }

        return array;
    }

    /**
     * Converts an object to a byte array.
     * Clones a {@code byte[]} input to produce an independent copy. Reads all bytes from an {@link InputStream},
     * or extracts bytes from a {@link Blob} and frees it. For all remaining object types, converts the object to
     * its string representation first and then parses that string as a byte array.
     * Returns {@code null} if input is {@code null}.
     *
     * @param obj the object to convert (can be a {@code byte[]}, {@link InputStream}, {@link Blob}, or any other type)
     * @return an independent copy of a {@code byte[]} input, the byte array representation of another object,
     *         an empty array for a zero-length Blob, or {@code null} if input is null
     * @throws UncheckedIOException if {@code obj} is an {@link InputStream} and reading its remaining bytes fails
     * @throws UncheckedSQLException if a database access error occurs while reading or freeing a Blob
     * @throws UnsupportedOperationException if the input is a {@link Blob} whose length exceeds {@link Integer#MAX_VALUE}
     * @throws IllegalArgumentException if {@code obj} is neither a {@code byte[]}, an {@link InputStream}, nor a
     *         {@link Blob}, and its string representation contains an unquoted element that is empty or whitespace-only,
     *         or a quoted element contains a malformed Unicode escape (see {@link #valueOf(String)})
     * @throws NumberFormatException if {@code obj} is neither a {@code byte[]}, an {@link InputStream}, nor a
     *         {@link Blob}, and an element of its string representation is not a valid integer literal
     * @throws ArithmeticException if {@code obj} is neither a {@code byte[]}, an {@link InputStream}, nor a
     *         {@link Blob}, and an element of its string representation is outside the {@code byte} range
     */
    @MayReturnNull
    @SuppressFBWarnings
    @Override
    public byte[] valueOf(final Object obj) throws UncheckedIOException, UncheckedSQLException, UnsupportedOperationException, IllegalArgumentException,
            NumberFormatException, ArithmeticException {
        if (obj == null) {
            return null; // NOSONAR
        } else if (obj instanceof byte[] bytes) {
            // Keep the independent-copy behavior without formatting and parsing every byte.
            return bytes.clone();
        } else if (obj instanceof InputStream is) {
            return IOUtil.readAllBytes(is);
        } else if (obj instanceof Blob blob) {
            Throwable primaryException = null;

            try {
                final long len = blob.length();

                if (len < 0) {
                    throw new SQLException("Negative Blob length: " + len);
                }

                if (len > Integer.MAX_VALUE) {
                    throw new UnsupportedOperationException("Blob too large to convert to byte[]: " + len + " bytes");
                }

                // getBytes(1, 0) is rejected by e.g. SerialBlob on a zero-length lob; stay inside the try so free() still runs
                return len == 0 ? N.EMPTY_BYTE_ARRAY : blob.getBytes(1, (int) len);
            } catch (final SQLException e) {
                final UncheckedSQLException uncheckedException = new UncheckedSQLException(e);
                primaryException = uncheckedException;
                throw uncheckedException;
            } catch (final RuntimeException | Error e) {
                primaryException = e;
                throw e;
            } finally {
                Utils.JdbcSource.freeAfterRead(blob, primaryException);
            }
        } else {
            return valueOf(Type.<Object> of(obj.getClass()).stringOf(obj));
        }
    }

    /**
     * Retrieves a byte array from a ResultSet at the specified column index.
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based)
     * @return the byte array from the database, or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public byte[] get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getBytes(columnIndex);
    }

    /**
     * Retrieves a byte array from a ResultSet using the specified column label.
     *
     * @param rs the ResultSet to read from
     * @param columnName the column label/name
     * @return the byte array from the database, or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public byte[] get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getBytes(columnName);
    }

    /**
     * Sets a byte array value in a PreparedStatement at the specified parameter index.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based)
     * @param x the byte array to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final byte[] x) throws NullPointerException, SQLException {
        statement.setBytes(columnIndex, x);
    }

    /**
     * Sets a byte array value in a CallableStatement using the specified parameter name.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter
     * @param x the byte array to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final byte[] x) throws NullPointerException, SQLException {
        statement.setBytes(parameterName, x);
    }

    /**
     * Sets a byte array value in a PreparedStatement with SQL type information.
     * The sqlTypeOrLength parameter is ignored as byte arrays have their own specific SQL type.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based)
     * @param x the byte array to set
     * @param sqlTypeOrLength the SQL type or length (ignored for byte arrays)
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final byte[] x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException {
        set(statement, columnIndex, x);
    }

    /**
     * Sets a byte array value in a CallableStatement with SQL type information.
     * The sqlTypeOrLength parameter is ignored as byte arrays have their own specific SQL type.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter
     * @param x the byte array to set
     * @param sqlTypeOrLength the SQL type or length (ignored for byte arrays)
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final byte[] x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException {
        set(statement, parameterName, x);
    }

    /**
     * Appends the string representation of a byte array to an Appendable.
     * Elements are comma-separated and enclosed in brackets, for example {@code [1, 2, 3]}.
     * Appends "null" if the array is {@code null}.
     *
     * @param appendable the Appendable to write to
     * @param x the byte array to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @implNote For non-null arrays, the appended text matches {@link #stringOf(byte[])}.
     */
    @Override
    public void appendTo(final Appendable appendable, final byte[] x) throws NullPointerException, IOException {
        AbstractPrimitiveListType.appendTo(appendable, x, N.len(x));
    }

    /**
     * Writes the character representation of a byte array to a CharacterWriter.
     * Writes "null" if the array is {@code null}.
     *
     * @param writer the CharacterWriter to write to
     * @param x the byte array to write
     * @param config the serialization configuration (ignored for byte arrays)
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final byte[] x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        AbstractPrimitiveListType.serializeTo(writer, x, N.len(x));
    }

    /**
     * Converts a Collection of Byte objects to a primitive byte array.
     * Each element in the collection is unboxed to its primitive byte value.
     * Returns {@code null} if the input collection is {@code null}.
     *
     * @param c the Collection of Byte objects to convert
     * @return a byte array containing the unboxed values, or {@code null} if input is null
     * @throws ClassCastException if an element is not a {@code Byte}.
     * @throws NullPointerException if an element is {@code null} and cannot be unboxed.
     */
    @MayReturnNull
    @Override
    public byte[] collectionToArray(final Collection<?> c) throws ClassCastException, NullPointerException {
        if (c == null) {
            return null; // NOSONAR
        }

        final int size = c.size();
        byte[] a = size == 0 ? N.EMPTY_BYTE_ARRAY : new byte[size];
        int i = 0;

        for (final Object e : c) {
            if (i == a.length) {
                a = Arrays.copyOf(a, expandedArrayLength(i));
            }
            a[i++] = (Byte) e;
        }

        return i == a.length ? a : Arrays.copyOf(a, i);
    }

    /**
     * Converts a byte array to a Collection.
     * Each primitive byte value is boxed to a Byte object and added to the output collection.
     * Does nothing if the input array is {@code null} or empty.
     *
     * @param x the byte array to convert
     * @param output the Collection to add the boxed Byte values to
     * @throws NullPointerException if the input array is nonempty and {@code output} is {@code null}.
     * @throws UnsupportedOperationException if the input array is nonempty and the output collection does not support adding elements.
     * @throws ClassCastException if the output collection cannot accept Byte objects
     * @throws IllegalArgumentException if the output collection rejects an element for a restriction other than its type or nullness.
     */
    @Override
    public void arrayToCollection(final byte[] x, final Collection<?> output)
            throws NullPointerException, UnsupportedOperationException, ClassCastException, IllegalArgumentException {
        if (N.notEmpty(x)) {
            final Collection<Object> c = (Collection<Object>) output;

            for (final byte element : x) {
                c.add(element);
            }
        }
    }

    /**
     * Calculates the hash code for a byte array.
     * Uses the standard Arrays.hashCode algorithm for consistency.
     *
     * @param x the byte array to hash
     * @return the hash code of the array, or 0 if the array is null
     */
    @Override
    public int hashCode(final byte[] x) {
        return N.hashCode(x);
    }

    /**
     * Compares two byte arrays for equality.
     * Arrays are considered equal if they have the same length and all corresponding elements are equal.
     * Two {@code null} arrays are considered equal.
     *
     * @param x the first byte array
     * @param y the second byte array
     * @return {@code true} if the arrays are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final byte[] x, final byte[] y) {
        return N.equals(x, y);
    }
}
