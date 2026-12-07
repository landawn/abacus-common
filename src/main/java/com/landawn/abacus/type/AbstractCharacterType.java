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
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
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
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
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
     * {@code Character} values are returned directly, integral {@code Number} values are range-checked
     * as UTF-16 code units ({@code 0..65535}), and all other non-null inputs use their string form.
     *
     * <p>An integral {@code Number} (including a {@code Float}, {@code Double} or {@code BigDecimal} holding a whole
     * value) is therefore read as a character <i>code</i>, never as text: {@code Integer.valueOf(5)} yields
     * the control character {@code U+0005} and {@code 65} (or {@code 65.0}) yields {@code 'A'}, the same rule
     * {@code N.convert(Number, char.class)} applies. Only the {@code String} {@code "5"} yields the digit character
     * {@code '5'}.</p>
     *
     * @param obj the object to convert, may be {@code null}
     * @return the {@code Character} value, or the default value if {@code obj} is {@code null}
     * @throws NumberFormatException if a non-integral number or multi-character string cannot be parsed as a numeric character code
     * @throws IllegalArgumentException if an integral number or numeric string is outside the {@code char} range ({@code 0..65535})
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

        // Behaviour change (kept by owner decision): an integral Number that fits in a long is treated as a
        // UTF-16 code unit (range-checked with IllegalArgumentException), matching N.convert(Number, char.class).
        // Integral values outside the long range fail directly with NumberFormatException using a bounded diagnostic
        // message so arbitrarily wide BigInteger/BigDecimal inputs do not allocate huge decimal strings.
        if (obj instanceof Number num && isIntegralNumber(num)) {
            final long value;
            boolean fitsInLong = true;

            if (isFixedIntegral64(num)) {
                value = num.longValue();
            } else if (num instanceof BigInteger bi) {
                if (bi.bitLength() > 63) {
                    fitsInLong = false;
                    value = 0;
                } else {
                    value = bi.longValue();
                }
            } else if (num instanceof BigDecimal bd) {
                long parsed = 0;
                try {
                    parsed = bd.longValueExact();
                } catch (final ArithmeticException e) {
                    fitsInLong = false;
                }
                value = parsed;
            } else {
                // Float, Double, and all other Number subtypes (MutableDouble/Float, DoubleAdder, custom wide Numbers):
                // check double range before narrowing to long to prevent silent 64-bit wraparound or saturation.
                final double d = num.doubleValue();

                // -0x1p63 is Long.MIN_VALUE (exact); 0x1p63 is Long.MAX_VALUE + 1 (outside long range).
                if (d < -0x1p63 || d > 0x1p63) {
                    fitsInLong = false;
                    value = 0;
                } else if ((d == 0x1p63 || d == -0x1p63) && !isFloatingPoint(num)) {
                    // Fix (review 2026-11-26): doubleValue() of a custom integral Number rounds 64-bit values, so every long
                    // in [Long.MAX_VALUE - 511, Long.MAX_VALUE] reads as 0x1p63 and was misreported as outside the long range
                    // (NumberFormatException instead of the char-range IllegalArgumentException). At the two boundaries
                    // where rounding is ambiguous, the exact longValue() decides when it rounds to the same double.
                    final long exact = num.longValue();

                    fitsInLong = exact == d; // exact is promoted to double, as the rounding check needs
                    value = fitsInLong ? exact : 0;
                } else if (d == 0x1p63) {
                    fitsInLong = false;
                    value = 0;
                } else {
                    value = (long) d;
                }
            }

            if (fitsInLong) {
                if (value < Character.MIN_VALUE || value > Character.MAX_VALUE) {
                    throw new IllegalArgumentException("Integer value out of char range: " + value);
                }

                return Character.valueOf((char) value);
            }

            throw new NumberFormatException("Cannot convert integral value outside long range to char: " + describeForMessage(num));
        }

        return super.valueOf(obj);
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

    private static boolean isIntegralNumber(final Number num) {
        if (isFixedIntegral64(num) || num instanceof BigInteger) {
            return true;
        } else if (num instanceof BigDecimal bd) {
            return bd.signum() == 0 || bd.scale() <= 0 || bd.stripTrailingZeros().scale() <= 0;
        }

        final double d = num.doubleValue();
        return Double.isFinite(d) && d == Math.rint(d);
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
        if ((cbuf == null) || (length == 0)) {
            return defaultValue();
        }

        if (length == 1) {
            return cbuf[offset];
        }

        // One grammar for both overloads: parseInt(char[]) tolerates a type suffix ("1L" -> U+0001, a silent wrong
        // value) and rejects non-ASCII digits, so a JSON (char[]) and an XML (String) document parsed differently.
        // parseChar also applies the char-range check (IllegalArgumentException).
        return parseChar(new String(cbuf, offset, length));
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
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} produces the JSON/XML
     * serialized form (applying string quotation and character escaping per the serialization config) and is used by the
     * JSON/XML serializers.
     *
     * @param appendable the {@code Appendable} to write to
     * @param x the {@code Character} value to append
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
    public void appendTo(final Appendable appendable, final Character x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(x);
        }
    }

    /**
     * Writes the specified character value to the given {@code CharacterWriter} with optional configuration.
     * <p>If quotation is specified in the configuration, the character is wrapped in quotes.
     * Special handling is provided for single quotes when they are used as the quotation character.</p>
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes the serialized form of {@code x} to the
     * {@code CharacterWriter}, applying character quotation ({@code config.getCharQuotation()}) and character escaping
     * according to the supplied serialization config (a {@code null} config means no surrounding quotation). It is the
     * streaming counterpart of {@code stringOf} and is invoked by the JSON/XML serializers.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML (quoted and escaped),
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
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
            final char ch = config == null ? 0 : config.getCharQuotation();

            if (ch == 0) {
                writer.writeCharacter(x);
            } else {
                writer.write(ch);

                if (x == '\'' && ch == '\'' && writer instanceof BufferedJsonWriter) {
                    writer.write('\\');
                }

                writer.writeCharacter(x);
                writer.write(ch);
            }
        }
    }
}
