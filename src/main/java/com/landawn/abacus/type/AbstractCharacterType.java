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
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.DoubleAccumulator;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.MutableByte;
import com.landawn.abacus.util.MutableDouble;
import com.landawn.abacus.util.MutableFloat;
import com.landawn.abacus.util.MutableInt;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.MutableShort;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;

/**
 * The abstract base class for {@code Character} types in the type system.
 * <p>
 * This class provides common functionality for handling {@code char}/{@code Character} values,
 * including string conversion (single-character strings or numeric char-code strings),
 * JDBC read/write operations (stored as {@code VARCHAR}), and JSON/XML serialization
 * with optional character quotation support.
 * </p>
 *
 * @see CharacterType
 * @see PrimitiveCharType
 */
public abstract class AbstractCharacterType extends AbstractPrimaryType<Character> {

    /**
     * Constructs a new {@code AbstractCharacterType} with the specified type name.
     *
     * @param typeName the name of the {@code Character} type (e.g., "Character", "char")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractCharacterType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Converts the specified {@code Character} value to its string representation.
     * Returns {@code null} if the input is {@code null}, otherwise returns
     * a single-character string.
     *
     * @param x the {@code Character} value to convert
     * @return the string representation of the character, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Character x) {
        return (x == null) ? null : N.stringOf(x.charValue());
    }

    /**
     * Converts the specified string to a {@code Character} value.
     * This method handles various string formats:
     * <ul>
     *   <li>Empty or {@code null} strings return the default value.</li>
     *   <li>Single character strings return that character.</li>
     *   <li>Multi-character strings are parsed as a numeric UTF-16 code-unit value: an optional sign followed by
     *       decimal digits, as accepted by {@link Integer#parseInt(String)} (so non-ASCII decimal digits are
     *       accepted; a radix prefix, a type suffix such as {@code "65L"}, or surrounding whitespace is not).</li>
     * </ul>
     * <p>{@link #valueOf(char[], int, int)} applies exactly the same grammar to a multi-character region.</p>
     *
     * @param str the string to convert, may be {@code null}
     * @return the {@code Character} value, or the default value if the input is empty or {@code null}
     * @throws NumberFormatException if a multi-character string cannot be parsed as a numeric character code
     * @throws IllegalArgumentException if a multi-character string parses to a numeric value outside the {@code char} range.
     * @see #valueOf(Object)
     * @see #stringOf(Character)
     */
    @Override
    public Character valueOf(final String str) throws NumberFormatException, IllegalArgumentException {
        if (Strings.isEmpty(str)) {
            return defaultValue();
        }

        return parseChar(str);
    }

    /**
     * Converts an object to a {@code Character} value.
     * Returns a {@code Character} directly and range-checks integral numbers as UTF-16 code units
     * ({@code 0..65535}). Fractional decimals and non-integral or non-finite floating-point
     * values are rejected. Other non-null inputs use their text.
     *
     * <p>An integral {@code Number} (including a {@code Float}, {@code Double} or {@code BigDecimal} holding a whole
     * value) is therefore read as a character <i>code</i>, never as text: {@code Integer.valueOf(5)} yields
     * the control character {@code U+0005} and {@code 65} (or {@code 65.0}) yields {@code 'A'}, the same rule
     * {@code N.convert(Number, char.class)} applies. Only the {@code String} {@code "5"} yields the digit character
     * {@code '5'}.</p>
     *
     * @param obj the object to convert, may be {@code null}
     * @return the {@code Character} value, or the default value if {@code obj} is {@code null}
     * @throws NumberFormatException if a decimal or floating-point value is fractional or non-finite,
     *         an integral number exceeds the {@code long} range, or a multi-character string cannot be parsed as an integer
     * @throws IllegalArgumentException if an integral number in the {@code long} range or a parsed integer
     *         is outside the {@code char} range ({@code 0..65535})
     */
    @Override
    public Character valueOf(final Object obj) throws NumberFormatException, IllegalArgumentException {
        if (obj == null) {
            return defaultValue();
        }

        if (obj instanceof Character c) {
            return c;
        }

        if (obj instanceof String str) {
            return valueOf(str);
        }

        if (!(obj instanceof Number number)) {
            return super.valueOf(obj);
        }

        // Integral Number values are UTF-16 code units even when they have one digit.
        if (isFixedIntegral64(number)) {
            return checkedChar(number.longValue());
        } else if (number instanceof BigInteger integer) {
            if (integer.bitLength() <= 63) {
                return checkedChar(integer.longValue());
            }
        } else if (number instanceof BigDecimal decimal) {
            // longValueExact checks both integrality and range. Rendering a rejected
            // fractional decimal as text can otherwise copy millions of digits.
            try {
                return checkedChar(decimal.longValueExact());
            } catch (final ArithmeticException e) {
                throw new NumberFormatException("Cannot convert decimal to char: " + describeForMessage(decimal));
            }
        } else {
            final double sample = number.doubleValue();
            if (!Double.isFinite(sample) || sample != Math.rint(sample)) {
                // A mutable floating-point value may change before a second read by toString().
                if (isFloatingPoint(number)) {
                    throw new NumberFormatException("Cannot convert floating-point value to char: " + sample);
                }
                return super.valueOf(obj);
            }

            // Custom integral numbers near Long.MAX_VALUE can round to 2^63.
            // At either boundary use the exact long only when it rounds to this sample.
            if ((sample == 0x1p63 || sample == -0x1p63) && !isFloatingPoint(number)) {
                final long exact = number.longValue();
                if (exact == sample) {
                    return checkedChar(exact);
                }
            } else if (sample >= -0x1p63 && sample < 0x1p63) {
                return checkedChar((long) sample);
            }
        }

        throw new NumberFormatException("Cannot convert integral value outside long range to char: " + describeForMessage(number));
    }

    private static boolean isFixedIntegral64(final Number num) {
        return num instanceof Byte || num instanceof Short || num instanceof Integer || num instanceof Long || num instanceof AtomicInteger
                || num instanceof AtomicLong || num instanceof LongAdder || num instanceof LongAccumulator || num instanceof MutableByte
                || num instanceof MutableShort || num instanceof MutableInt || num instanceof MutableLong;
    }

    // Numbers whose doubleValue() is their exact value (review 2026-11-26): only these can be range-classified by it alone.
    private static boolean isFloatingPoint(final Number num) {
        return num instanceof Double || num instanceof Float || num instanceof MutableDouble || num instanceof MutableFloat || num instanceof DoubleAdder
                || num instanceof DoubleAccumulator;
    }

    /**
     * Converts a region of the specified character array to a {@code Character} value.
     * <p>For a single character region, returns that character directly.
     * For longer regions, parses the content as a numeric UTF-16 code-unit value with exactly the grammar of
     * {@link #valueOf(String)}: an optional sign followed by decimal digits as accepted by
     * {@link Integer#parseInt(String)}; a radix prefix, a type suffix (for example {@code "65L"}) or surrounding
     * whitespace is rejected.</p>
     *
     * @param cbuf the character array to convert, may be {@code null}
     * @param offset the starting position in the array (0-based)
     * @param length the number of characters to read
     * @return the {@code Character} value, or the default value if {@code cbuf} is {@code null} or {@code length} is {@code 0}
     * @throws IndexOutOfBoundsException if {@code cbuf} is non-null, {@code length} is nonzero, and the requested region is outside the buffer.
     * @throws NumberFormatException if a multi-character region cannot be parsed as a numeric character code
     * @throws IllegalArgumentException if a multi-character region parses to a numeric value outside the {@code char} range.
     */
    @Override
    public Character valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, NumberFormatException, IllegalArgumentException {
        if (cbuf == null || length == 0) {
            return defaultValue();
        }
        return parseCharSlice(cbuf, offset, length);
    }

    /**
     * Returns {@code true} because this type represents a {@code Character} type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isCharacter() {
        return true;
    }

    /**
     * Retrieves a character value from the specified {@code ResultSet} at the given column index.
     * <p>Gets the value as a string and returns the first character.
     * Returns the default value if the database value is {@code NULL} or an empty string.</p>
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the column index (1-based)
     * @return the first character of the string value, or the default value if {@code NULL} or empty
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Character get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final String result = rs.getString(columnIndex);

        if (result == null || result.isEmpty()) {
            return defaultValue();
        } else {
            return result.charAt(0);
        }
    }

    /**
     * Retrieves a character value from the specified {@code ResultSet} using the given column label.
     * <p>Gets the value as a string and returns the first character.
     * Returns the default value if the database value is {@code NULL} or an empty string.</p>
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the column label
     * @return the first character of the string value, or the default value if {@code NULL} or empty
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Character get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final String result = rs.getString(columnName);

        if (result == null || result.isEmpty()) {
            return defaultValue();
        } else {
            return result.charAt(0);
        }
    }

    /**
     * Sets the specified character parameter in a {@code PreparedStatement} at the given position.
     * <p>The character is stored as a {@code VARCHAR} in the database.</p>
     * If the value is {@code null}, sets the parameter to SQL {@code NULL}.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the parameter index (1-based)
     * @param x the {@code Character} value to set, or {@code null} for SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Character x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.VARCHAR);
        } else {
            statement.setString(columnIndex, N.stringOf(x.charValue()));
        }
    }

    /**
     * Sets the specified character parameter in a {@code CallableStatement} using the given parameter name.
     * <p>The character is stored as a {@code VARCHAR} in the database.</p>
     * If the value is {@code null}, sets the parameter to SQL {@code NULL}.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the parameter name
     * @param x the {@code Character} value to set, or {@code null} for SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Character x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.VARCHAR);
        } else {
            statement.setString(parameterName, N.stringOf(x.charValue()));
        }
    }

    /**
     * Appends the specified character value to the given {@code Appendable}.
     * Writes "null" if the value is {@code null}, otherwise appends the character directly.
     *
     * @param appendable the {@code Appendable} to write to
     * @param x the {@code Character} value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Character x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(x);
        }
    }

    /**
     * Writes a character with the configured character quotation and the destination's
     * escaping rules. A single-quoted JSON character also escapes an apostrophe.
     * A null value writes the literal {@code null}.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Character} value to write
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Character x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writeCharacter(writer, x, config);
        }
    }

    static void writeCharacter(final CharacterWriter writer, final char value, final JsonXmlSerConfig<?> config) throws IOException {
        Objects.requireNonNull(writer);
        writeCharacter(writer, value, config == null ? 0 : config.getCharQuotation());
    }

    static void writeCharacter(final CharacterWriter writer, final char value, final char quotation) throws IOException {
        if (quotation == 0) {
            writer.writeCharacter(value);
            return;
        }

        writer.write(quotation);
        // Backslash-escaping an apostrophe belongs only in single-quoted JSON, never in XML or CSV text.
        if (value == '\'' && quotation == '\'' && writer instanceof BufferedJsonWriter) {
            writer.write('\\');
        }
        writer.writeCharacter(value);
        writer.write(quotation);
    }
}
