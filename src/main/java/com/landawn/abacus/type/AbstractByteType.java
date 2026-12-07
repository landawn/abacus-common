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
import java.sql.Types;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * The abstract base class for {@code byte} types in the type system.
 * <p>
 * This class provides common functionality for handling {@code byte} values,
 * including string/character-array parsing, JDBC read/write operations, and serialization.
 * This class uses {@code Number} as its generic type parameter so that both the primitive
 * {@code byte} type and the {@code Byte} wrapper type can share this implementation.
 * Concrete subclasses cover each of those two variants.
 * </p>
 *
 * @see ByteType
 * @see PrimitiveByteType
 */
public abstract class AbstractByteType extends NumberType<Number> {

    /**
     * Constructs an {@code AbstractByteType} with the specified type name.
     *
     * @param typeName the name of the byte type (e.g., "Byte", "byte")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractByteType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Converts the specified {@code Number} value to its string representation as a byte.
     * Returns {@code null} if the input is {@code null}, otherwise returns
     * the string representation of the byte value.
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the {@code Number} value to convert
     * @return the string representation of the byte value, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Number x) {
        if (x == null) {
            return null; // NOSONAR
        }

        return N.stringOf(x.byteValue());
    }

    /**
     * Converts the specified string to a {@code Byte} value.
     * <p>
     * Handles the following string formats:
     * </p>
     * <ul>
     *   <li>Empty or {@code null} strings — returns the default value.</li>
     *   <li>Parsing follows {@link Numbers#toByte(String)}: decimal first; a {@code 0x}/{@code 0X}/{@code #} prefix
     *       (optionally after a sign) selects hexadecimal.</li>
     *   <li>If parsing fails and the string ends with {@code 'l'}, {@code 'L'}, {@code 'f'},
     *       {@code 'F'}, {@code 'd'}, or {@code 'D'}, a single suffix is stripped and parsing is retried.
     *       Repeated or combined suffixes such as {@code "1LL"} and {@code "1fD"} are rejected.</li>
     *   <li>The string is not trimmed; surrounding whitespace is rejected (unlike the float/double types).</li>
     *   <li>All other strings — parsed as a {@code byte} value.</li>
     * </ul>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert, may be {@code null} or empty
     * @return the parsed {@code Byte} value, or the default value if {@code str} is empty or {@code null}
     * @throws NumberFormatException if the string cannot be parsed as a {@code byte}
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code byte} range
     * @see #valueOf(Object)
     * @see #stringOf(Number)
     */
    @Override
    public Byte valueOf(final String str) throws NumberFormatException, ArithmeticException {
        if (Strings.isEmpty(str)) {
            return (Byte) defaultValue();
        }

        // Numbers.toByte accepts exactly the text Numbers.parseIntOrElse accepts with a value in the byte range;
        // parseIntOrElse constructs no exception or other object for the rest. Rejected text (MIN_VALUE marks it, and
        // it is outside the byte range) goes to parseRejected, which keeps the suffix recovery and every failure
        // diagnostic off this common path.
        final int value = Numbers.parseIntOrElse(str, Integer.MIN_VALUE);

        return value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE ? (byte) value : parseRejected(str);
    }

    /**
     * Converts an object to a {@code Byte} value, returning an existing {@link Byte} directly.
     *
     * @param obj the object to convert, may be {@code null}
     * @return the {@code Byte} value, or the default value if {@code obj} is {@code null} or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} cannot be parsed as a valid {@code byte}
     * @throws ArithmeticException if the numeric value represented by {@code obj} is outside the {@code byte} range
     */
    @Override
    public Byte valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        if (obj instanceof Byte b) {
            return b;
        }

        return (Byte) super.valueOf(obj);
    }

    /**
     * Parses text that {@link Numbers#parseIntOrElse(String, int)} did not accept as a {@code byte}, with the
     * single-suffix recovery and the failures documented on {@link #valueOf(String)}.
     *
     * @param str the non-empty text to parse
     * @return the parsed value
     * @throws NumberFormatException if the text is not a valid integer literal, with or without its single suffix
     * @throws ArithmeticException if the text is a well-formed integer outside the {@code byte} range
     */
    private static byte parseRejected(final String str) throws NumberFormatException, ArithmeticException {
        // Decimal text with an F/f/D/d suffix is accepted below only once the suffix is removed. Parse that form
        // directly instead of first constructing the exception Numbers.toByte reports for it.
        if (hasDecimalFloatingSuffix(str)) {
            final int value = Numbers.parseIntOrElse(str.substring(0, str.length() - 1), Integer.MIN_VALUE);

            if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
                return (byte) value;
            }
        }

        try {
            return Numbers.toByte(str);
        } catch (final NumberFormatException e) {
            if (str.length() > 1) {
                final char ch = str.charAt(str.length() - 1);

                if (isNumericTypeSuffix(ch) && !isNumericTypeSuffix(str.charAt(str.length() - 2))) {
                    return Numbers.toByte(str.substring(0, str.length() - 1));
                }
            }

            throw e;
        }
    }

    /**
     * Converts a region of the specified character array to a {@code Byte} value.
     * Parses the region as an integer with the grammar of {@link #valueOf(String)} (decimal, or hexadecimal after a
     * {@code 0x}/{@code 0X}/{@code #} prefix) and checks that the result is within {@code byte} range
     * ({@code Byte.MIN_VALUE} to {@code Byte.MAX_VALUE}).
     *
     * @param cbuf the character array to convert, may be {@code null}
     * @param offset the starting position in the array (0-based)
     * @param length the number of characters to read
     * @return the {@code Byte} value, or the default value if {@code cbuf} is {@code null} or {@code length} is {@code 0}
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns the default value without reading.
     * @throws IllegalArgumentException if {@code cbuf} is non-null, {@code length} is nonzero, and the decimal parsing path receives a negative offset or length.
     * @throws NumberFormatException if the region is not a valid integer
     * @throws ArithmeticException if the region is a well-formed integer outside the {@code byte} range
     */
    @Override
    public Byte valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, IllegalArgumentException, NumberFormatException, ArithmeticException {
        if ((cbuf == null) || (length == 0)) {
            return (Byte) defaultValue();
        }

        // See AbstractIntegerType.valueOf(char[]): a radix-prefixed (hex) token goes to Numbers.toByte, which also reports
        // a value outside this type's range.
        if (AbstractIntegerType.hasRadixPrefix(cbuf, offset, length)) {
            return Numbers.toByte(new String(cbuf, offset, length));
        }

        final int i = parseInt(cbuf, offset, length);

        if ((i < Byte.MIN_VALUE) || (i > Byte.MAX_VALUE)) {
            // Unified overflow policy: a well-formed but out-of-range value is an ArithmeticException, as
            // Numbers.toByte throws on the String path; NumberFormatException is reserved for malformed text.
            throw new ArithmeticException("byte overflow: " + i);
        }

        return (byte) i;
    }

    /**
     * Returns {@code true} because this type represents a {@code byte}/{@code Byte} type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isByte() {
        return true;
    }

    /**
     * Retrieves a byte value from the specified {@code ResultSet} at the given column index.
     * Uses {@link java.sql.ResultSet#getByte(int)} which returns {@code 0} for SQL {@code NULL} values.
     * Subclasses may override this to return {@code null} for SQL {@code NULL} values.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the column index (1-based)
     * @return the byte value at the specified column, or {@code 0} if SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the {@code columnIndex} is invalid
     */
    @Override
    public Byte get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getByte(columnIndex);
    }

    /**
     * Retrieves a byte value from the specified {@code ResultSet} using the given column label.
     * Uses {@link java.sql.ResultSet#getByte(String)} which returns {@code 0} for SQL {@code NULL} values.
     * Subclasses may override this to return {@code null} for SQL {@code NULL} values.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the column label
     * @return the byte value at the specified column, or {@code 0} if SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the {@code columnName} is not found
     */
    @Override
    public Byte get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getByte(columnName);
    }

    /**
     * Sets the specified byte parameter in a {@code PreparedStatement} at the given position.
     * If the value is {@code null}, sets the parameter to SQL {@code NULL}.
     * Otherwise, converts the {@code Number} to a byte value.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the parameter index (1-based)
     * @param x the {@code Number} value to set as byte, or {@code null} for SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Number x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.TINYINT);
        } else {
            statement.setByte(columnIndex, x.byteValue());
        }
    }

    /**
     * Sets the specified byte parameter in a {@code CallableStatement} using the given parameter name.
     * If the value is {@code null}, sets the parameter to SQL {@code NULL}.
     * Otherwise, converts the {@code Number} to a byte value.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the parameter name
     * @param x the {@code Number} value to set as byte, or {@code null} for SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Number x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.TINYINT);
        } else {
            statement.setByte(parameterName, x.byteValue());
        }
    }

    /**
     * Appends the string representation of the specified byte value to the given {@code Appendable}.
     * Writes "null" if the value is {@code null}, otherwise writes the numeric value.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form and ignores string quotation/escaping config.
     *
     * @param appendable the {@code Appendable} to write to
     * @param x the {@code Number} value to append as byte
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if appending the value to {@code appendable} fails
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
    public void appendTo(final Appendable appendable, final Number x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(N.stringOf(x.byteValue()));
        }
    }

    /**
     * Writes the specified byte value to the given {@code CharacterWriter} with optional configuration.
     * If the configuration specifies {@code writeNullNumberAsZero} and the value is {@code null},
     * writes 0 instead of {@code null}.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes this type's literal form to the
     * {@code CharacterWriter}. String quotation/escaping config is ignored.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML literal output,
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Number} value to write as byte
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the serialized value to {@code writer} fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, Number x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        x = x == null && config != null && config.isWriteNullNumberAsZero() ? Numbers.BYTE_ZERO : x;

        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(x.byteValue());
        }
    }
}
