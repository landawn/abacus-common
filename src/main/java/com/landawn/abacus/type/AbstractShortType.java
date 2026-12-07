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
 * The abstract base class for {@code short} types in the type system.
 * <p>
 * This class provides common functionality for handling {@code short} values,
 * including string/character-array parsing, JDBC read/write operations, and serialization.
 * This class uses {@code Number} as its generic type parameter so that both the primitive
 * {@code short} type and the {@code Short} wrapper type can share this implementation.
 * Concrete subclasses cover each of those two variants.
 * </p>
 *
 * @see ShortType
 * @see PrimitiveShortType
 */
public abstract class AbstractShortType extends NumberType<Number> {

    /**
     * Constructs an {@code AbstractShortType} with the specified type name.
     *
     * @param typeName the name of the short type (e.g., "Short", "short")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractShortType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Converts a {@code Number} value to its string representation as a {@code short}.
     * <p>
     * Returns {@code null} if the input is {@code null}, otherwise returns
     * the string representation of the {@code short} value.
     * </p>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the {@code Number} value to convert
     * @return the string representation of the {@code short} value, or {@code null} if input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Number x) {
        if (x == null) {
            return null; // NOSONAR
        }

        return N.stringOf(x.shortValue());
    }

    /**
     * Converts a string to a {@code Short} value.
     * <p>
     * This method handles various string formats:
     * </p>
     * <ul>
     *   <li>Empty or {@code null} strings return the default value.</li>
     *   <li>Parsing follows {@link Numbers#toShort(String)}: decimal first; a {@code 0x}/{@code 0X}/{@code #} prefix
     *       (optionally after a sign) selects hexadecimal.</li>
     *   <li>If parsing fails and the string ends with {@code 'l'}, {@code 'L'}, {@code 'f'},
     *       {@code 'F'}, {@code 'd'}, or {@code 'D'}, a single suffix is stripped and parsing is retried.
     *       Repeated or combined suffixes such as {@code "1LL"} and {@code "1fD"} are rejected.</li>
     *   <li>The string is not trimmed; surrounding whitespace is rejected (unlike the float/double types).</li>
     *   <li>Valid numeric strings are parsed to {@code Short} values.</li>
     * </ul>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert, may be {@code null} or empty
     * @return the {@code Short} value, or the default value if {@code str} is empty or {@code null}
     * @throws NumberFormatException if the string cannot be parsed as a {@code short}
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code short} range
     * @see #valueOf(Object)
     * @see #stringOf(Number)
     */
    @Override
    public Short valueOf(final String str) throws NumberFormatException, ArithmeticException {
        if (Strings.isEmpty(str)) {
            return (Short) defaultValue();
        }

        // Numbers.toShort accepts exactly the text Numbers.parseIntOrElse accepts with a value in the short range;
        // parseIntOrElse constructs no exception or other object for the rest. Rejected text (MIN_VALUE marks it, and
        // it is outside the short range) goes to parseRejected, which keeps the suffix recovery and every failure
        // diagnostic off this common path.
        final int value = Numbers.parseIntOrElse(str, Integer.MIN_VALUE);

        return value >= Short.MIN_VALUE && value <= Short.MAX_VALUE ? (short) value : parseRejected(str);
    }

    /**
     * Converts an object to a {@code Short} value, returning an existing {@link Short} or widened {@link Byte} directly.
     *
     * @param obj the object to convert, may be {@code null}
     * @return the {@code Short} value, or the default value if {@code obj} is {@code null} or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} cannot be parsed as a valid {@code short}
     * @throws ArithmeticException if the numeric value represented by {@code obj} is outside the {@code short} range
     */
    @Override
    public Short valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        if (obj instanceof Short s) {
            return s;
        }

        if (obj instanceof Byte b) {
            return b.shortValue();
        }

        return (Short) super.valueOf(obj);
    }

    /**
     * Parses text that {@link Numbers#parseIntOrElse(String, int)} did not accept as a {@code short}, with the
     * single-suffix recovery and the failures documented on {@link #valueOf(String)}.
     *
     * @param str the non-empty text to parse
     * @return the parsed value
     * @throws NumberFormatException if the text is not a valid integer literal, with or without its single suffix
     * @throws ArithmeticException if the text is a well-formed integer outside the {@code short} range
     */
    private static short parseRejected(final String str) throws NumberFormatException, ArithmeticException {
        // Decimal text with an F/f/D/d suffix is accepted below only once the suffix is removed. Parse that form
        // directly instead of first constructing the exception Numbers.toShort reports for it.
        if (hasDecimalFloatingSuffix(str)) {
            final int value = Numbers.parseIntOrElse(str.substring(0, str.length() - 1), Integer.MIN_VALUE);

            if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
                return (short) value;
            }
        }

        try {
            return Numbers.toShort(str);
        } catch (final NumberFormatException e) {
            if (str.length() > 1) {
                final char ch = str.charAt(str.length() - 1);

                if (isNumericTypeSuffix(ch) && !isNumericTypeSuffix(str.charAt(str.length() - 2))) {
                    return Numbers.toShort(str.substring(0, str.length() - 1));
                }
            }

            throw e;
        }
    }

    /**
     * Converts a region of the specified character array to a {@code Short} value.
     * Parses the region as an integer with the grammar of {@link #valueOf(String)} (decimal, or hexadecimal after a
     * {@code 0x}/{@code 0X}/{@code #} prefix) and checks that the result is within {@code short} range
     * ({@code Short.MIN_VALUE} to {@code Short.MAX_VALUE}).
     *
     * @param cbuf the character array to convert, may be {@code null}
     * @param offset the starting position in the array (0-based)
     * @param length the number of characters to read
     * @return the {@code Short} value, or the default value if {@code cbuf} is {@code null} or {@code length} is {@code 0}
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns the default value without reading.
     * @throws IllegalArgumentException if {@code cbuf} is non-null, {@code length} is nonzero, and the decimal parsing path receives a negative offset or length.
     * @throws NumberFormatException if the region is not a valid integer
     * @throws ArithmeticException if the region is a well-formed integer outside the {@code short} range
     */
    @Override
    public Short valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, IllegalArgumentException, NumberFormatException, ArithmeticException {
        if ((cbuf == null) || (length == 0)) {
            return (Short) defaultValue();
        }

        // See AbstractIntegerType.valueOf(char[]): a radix-prefixed (hex) token goes to Numbers.toShort, which also reports
        // a value outside this type's range.
        if (AbstractIntegerType.hasRadixPrefix(cbuf, offset, length)) {
            return Numbers.toShort(new String(cbuf, offset, length));
        }

        final int i = parseInt(cbuf, offset, length);

        if ((i < Short.MIN_VALUE) || (i > Short.MAX_VALUE)) {
            // Unified overflow policy: a well-formed but out-of-range value is an ArithmeticException, as
            // Numbers.toShort throws on the String path; NumberFormatException is reserved for malformed text.
            throw new ArithmeticException("short overflow: " + i);
        }

        return (short) i;
    }

    /**
     * Returns {@code true} because this type represents a {@code short}/{@code Short} type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isShort() {
        return true;
    }

    /**
     * Retrieves a {@code short} value from a {@code ResultSet} at the specified column index.
     * Uses {@link java.sql.ResultSet#getShort(int)} which returns {@code 0} for SQL {@code NULL} values.
     * Subclasses may override this to return {@code null} for SQL {@code NULL} values.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the column index (1-based)
     * @return the {@code short} value at the specified column, or {@code 0} if SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the {@code columnIndex} is invalid
     */
    @Override
    public Short get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getShort(columnIndex);
    }

    /**
     * Retrieves a {@code short} value from a {@code ResultSet} using the specified column label.
     * Uses {@link java.sql.ResultSet#getShort(String)} which returns {@code 0} for SQL {@code NULL} values.
     * Subclasses may override this to return {@code null} for SQL {@code NULL} values.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the column label
     * @return the {@code short} value at the specified column, or {@code 0} if SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the {@code columnName} is not found
     */
    @Override
    public Short get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getShort(columnName);
    }

    /**
     * Sets a {@code short} parameter in a {@code PreparedStatement} at the specified position.
     * <p>
     * If the value is {@code null}, sets the parameter to SQL {@code NULL}.
     * Otherwise, converts the {@code Number} to a {@code short} value.
     * </p>
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the parameter index (1-based)
     * @param x the {@code Number} value to set as {@code short}, or {@code null} for SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Number x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.SMALLINT);
        } else {
            statement.setShort(columnIndex, x.shortValue());
        }
    }

    /**
     * Sets a {@code short} parameter in a {@code CallableStatement} using the specified parameter name.
     * <p>
     * If the value is {@code null}, sets the parameter to SQL {@code NULL}.
     * Otherwise, converts the {@code Number} to a {@code short} value.
     * </p>
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the parameter name
     * @param x the {@code Number} value to set as {@code short}, or {@code null} for SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Number x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.SMALLINT);
        } else {
            statement.setShort(parameterName, x.shortValue());
        }
    }

    /**
     * Appends the string representation of a {@code short} value to an {@code Appendable}.
     * Writes "null" if the value is {@code null}, otherwise writes the numeric value.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form and ignores string quotation/escaping config.
     *
     * @param appendable the {@code Appendable} to write to
     * @param x the {@code Number} value to append as {@code short}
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
            appendable.append(N.stringOf(x.shortValue()));
        }
    }

    /**
     * Writes a {@code short} value to a {@code CharacterWriter} with optional configuration.
     * <p>
     * If the configuration specifies {@code writeNullNumberAsZero} and the value is {@code null},
     * writes {@code 0} instead of {@code null}.
     * </p>
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes this type's literal form to the
     * {@code CharacterWriter}. String quotation/escaping config is ignored.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML literal output,
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Number} value to write as {@code short}
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the serialized value to {@code writer} fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, Number x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        x = x == null && config != null && config.isWriteNullNumberAsZero() ? Numbers.SHORT_ZERO : x;

        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(x.shortValue());
        }
    }
}
