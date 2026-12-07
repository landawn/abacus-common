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
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.Date;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * The abstract base class for {@code long} types in the type system.
 * <p>
 * This class provides common functionality for handling {@code long} values,
 * including string/character-array parsing, conversion from date/time types
 * ({@link java.util.Date}, {@link java.util.Calendar}, {@link java.time.Instant},
 * {@link java.time.ZonedDateTime}, {@link java.time.OffsetDateTime}, {@link java.time.LocalDateTime}),
 * JDBC read/write operations, and serialization.
 * This class uses {@code Number} as its generic type parameter so that both the primitive
 * {@code long} type and the {@code Long} wrapper type can share this implementation.
 * Concrete subclasses cover each of those two variants.
 * </p>
 *
 * @see LongType
 * @see PrimitiveLongType
 */
public abstract class AbstractLongType extends NumberType<Number> {

    /**
     * Constructs an {@code AbstractLongType} with the specified type name.
     *
     * @param typeName the name of the long type (e.g., "Long", "long")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractLongType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Converts a {@code Number} value to its string representation as a {@code long}.
     * <p>
     * Returns {@code null} if the input is {@code null}, otherwise returns
     * the string representation of the {@code long} value.
     * </p>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the {@code Number} value to convert
     * @return the string representation of the {@code long} value, or {@code null} if input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @MayReturnNull
    @Override
    public String stringOf(final Number x) {
        if (x == null) {
            return null; // NOSONAR
        }

        return N.stringOf(x.longValue());
    }

    /**
     * Converts an object to a {@code Long} value.
     * <p>
     * This method handles various input types:
     * </p>
     * <ul>
     *   <li>{@code null} — returns the default value</li>
     *   <li>{@link java.util.Date} — returns the time in milliseconds</li>
     *   <li>{@link java.util.Calendar} — returns the time in milliseconds</li>
     *   <li>{@link java.time.Instant} — returns the epoch milliseconds</li>
     *   <li>{@link java.time.ZonedDateTime} — returns the epoch milliseconds</li>
     *   <li>{@link java.time.OffsetDateTime} — returns the epoch milliseconds</li>
     *   <li>{@link java.time.LocalDateTime} — converted to {@link java.sql.Timestamp} then to milliseconds</li>
     *   <li>Other objects — converted to string and parsed as a {@code long}</li>
     * </ul>
     *
     * @param obj the object to convert, may be {@code null}
     * @return the {@code Long} value representing milliseconds for date/time types, or parsed value for others,
     *         or the default value if {@code obj} is {@code null}
     * @throws ArithmeticException if an instant/date-time epoch-millisecond value or a parsed integer is outside the {@code long} range.
     * @throws IllegalArgumentException if the value is a non-lenient calendar with invalid fields.
     * @throws NumberFormatException if a non-date/time object's string representation cannot be parsed as a {@code long}
     */
    @Override
    public Long valueOf(final Object obj) throws ArithmeticException, IllegalArgumentException, NumberFormatException {
        if (obj == null) {
            return (Long) defaultValue();
        }

        if (obj instanceof Long l) {
            return l;
        } else if (obj instanceof Integer || obj instanceof Short || obj instanceof Byte) {
            return ((Number) obj).longValue();
        } else if (obj instanceof String str) {
            return valueOf(str);
        } else if (obj instanceof Date) {
            return ((Date) obj).getTime();
        } else if (obj instanceof Calendar) {
            return ((Calendar) obj).getTimeInMillis();
        } else if (obj instanceof Instant) {
            return ((Instant) obj).toEpochMilli();
        } else if (obj instanceof ZonedDateTime) {
            return ((ZonedDateTime) obj).toInstant().toEpochMilli();
        } else if (obj instanceof OffsetDateTime) {
            return ((OffsetDateTime) obj).toInstant().toEpochMilli();
        } else if (obj instanceof LocalDateTime) {
            return Timestamp.valueOf((LocalDateTime) obj).getTime();
        }

        return valueOf(Type.<Object> of(obj.getClass()).stringOf(obj));
    }

    /**
     * Converts a string to a {@code Long} value.
     * <p>
     * This method handles various string formats:
     * </p>
     * <ul>
     *   <li>Empty or {@code null} strings return the default value.</li>
     *   <li>Parsing follows {@link Numbers#toLong(String)}: decimal first; a {@code 0x}/{@code 0X}/{@code #} prefix
     *       (optionally after a sign) selects hexadecimal.</li>
     *   <li>If parsing fails and the string ends with {@code 'l'}, {@code 'L'}, {@code 'f'},
     *       {@code 'F'}, {@code 'd'}, or {@code 'D'}, a single suffix is stripped and parsing is retried.
     *       Repeated or combined suffixes such as {@code "1LL"} and {@code "1fD"} are rejected.</li>
     *   <li>The string is not trimmed; surrounding whitespace is rejected (unlike the float/double types).</li>
     *   <li>Valid numeric strings are parsed to {@code Long} values.</li>
     * </ul>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert, may be {@code null}
     * @return the {@code Long} value, or the default value if {@code str} is empty or {@code null}
     * @throws NumberFormatException if the string cannot be parsed as a {@code long}
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code long} range
     * @see #valueOf(Object)
     * @see #stringOf(Number)
     */
    @Override
    public Long valueOf(final String str) throws NumberFormatException, ArithmeticException {
        if (Strings.isEmpty(str)) {
            return (Long) defaultValue();
        }

        // Numbers.parseLongOrElse accepts exactly the text Numbers.toLong accepts, without constructing an exception
        // or any other object for the rest. MIN_VALUE also marks rejected text, which parseRejected parses the
        // original way, so the suffix recovery and every failure diagnostic stay off this common path.
        final long value = Numbers.parseLongOrElse(str, Long.MIN_VALUE);

        return value != Long.MIN_VALUE ? value : parseRejected(str);
    }

    /**
     * Parses text that {@link Numbers#parseLongOrElse(String, long)} did not accept as a {@code long} (or that is the text of {@code Long.MIN_VALUE}, the rejection marker), with the
     * single-suffix recovery and the failures documented on {@link #valueOf(String)}.
     *
     * @param str the non-empty text to parse
     * @return the parsed value
     * @throws NumberFormatException if the text is not a valid integer literal, with or without its single suffix
     * @throws ArithmeticException if the text is a well-formed integer outside the {@code long} range
     */
    private static long parseRejected(final String str) throws NumberFormatException, ArithmeticException {
        // Decimal text with an F/f/D/d suffix is accepted below only once the suffix is removed. Parse that form
        // directly instead of first constructing the exception Numbers.toLong reports for it.
        if (hasDecimalFloatingSuffix(str)) {
            final long value = Numbers.parseLongOrElse(str.substring(0, str.length() - 1), Long.MIN_VALUE);

            if (value != Long.MIN_VALUE) {
                return value;
            }
        }

        try {
            return Numbers.toLong(str);
        } catch (final NumberFormatException e) {
            if (str.length() > 1) {
                final char ch = str.charAt(str.length() - 1);

                if (isNumericTypeSuffix(ch) && !isNumericTypeSuffix(str.charAt(str.length() - 2))) {
                    return Numbers.toLong(str.substring(0, str.length() - 1));
                }
            }

            throw e;
        }
    }

    /**
     * Converts a character array to a {@code Long} value.
     * Delegates to the {@link #parseLong(char[], int, int)} method for parsing; a region that carries a radix prefix
     * ({@code 0x}/{@code 0X}/{@code #}, optionally after a sign) is handed to {@link Numbers#toLong(String)} instead,
     * so the region is accepted exactly as {@link #valueOf(String)} accepts the same text.
     *
     * @param cbuf the character array to convert, may be {@code null}
     * @param offset the starting position in the array (0-based)
     * @param length the number of characters to read
     * @return the {@code Long} value, or the default value if {@code cbuf} is {@code null} or {@code length} is {@code 0}
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns the default value without reading.
     * @throws IllegalArgumentException if {@code cbuf} is non-null, {@code length} is nonzero, and the decimal parsing path receives a negative offset or length.
     * @throws NumberFormatException if the character sequence cannot be parsed as a {@code long}
     * @throws ArithmeticException if the region is a well-formed integer outside the {@code long} range
     */
    @Override
    public Long valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, IllegalArgumentException, NumberFormatException, ArithmeticException {
        if ((cbuf == null) || (length == 0)) {
            return (Long) defaultValue();
        }

        // See AbstractIntegerType.valueOf(char[]): a radix-prefixed (hex) token goes to Numbers.toLong. The date/time
        // types only send digit-only text (isPossibleMillis) to AbstractType.parseLong, which defers hex tokens too.
        if (AbstractIntegerType.hasRadixPrefix(cbuf, offset, length)) {
            return Numbers.toLong(new String(cbuf, offset, length));
        }

        return parseLong(cbuf, offset, length);
    }

    /**
     * Returns {@code true} because this type represents a {@code long}/{@code Long} type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isLong() {
        return true;
    }

    /**
     * Retrieves a {@code long} value from a {@code ResultSet} at the specified column index.
     * Uses {@link java.sql.ResultSet#getLong(int)} which returns {@code 0L} for SQL {@code NULL} values.
     * Subclasses may override this to return {@code null} for SQL {@code NULL} values.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the column index (1-based)
     * @return the {@code long} value at the specified column, or {@code 0L} if SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Long get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getLong(columnIndex);
    }

    /**
     * Retrieves a {@code long} value from a {@code ResultSet} using the specified column label.
     * Uses {@link java.sql.ResultSet#getLong(String)} which returns {@code 0L} for SQL {@code NULL} values.
     * Subclasses may override this to return {@code null} for SQL {@code NULL} values.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the column label
     * @return the {@code long} value at the specified column, or {@code 0L} if SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Long get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getLong(columnName);
    }

    /**
     * Sets a {@code long} parameter in a {@code PreparedStatement} at the specified position.
     * <p>
     * If the value is {@code null}, sets the parameter to SQL {@code NULL}.
     * Otherwise, converts the {@code Number} to a {@code long} value.
     * </p>
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the parameter index (1-based)
     * @param x the {@code Number} value to set as {@code long}, or {@code null} for SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Number x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.BIGINT);
        } else {
            statement.setLong(columnIndex, x.longValue());
        }
    }

    /**
     * Sets a {@code long} parameter in a {@code CallableStatement} using the specified parameter name.
     * <p>
     * If the value is {@code null}, sets the parameter to SQL {@code NULL}.
     * Otherwise, converts the {@code Number} to a {@code long} value.
     * </p>
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the parameter name
     * @param x the {@code Number} value to set as {@code long}, or {@code null} for SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Number x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.BIGINT);
        } else {
            statement.setLong(parameterName, x.longValue());
        }
    }

    /**
     * Appends the string representation of a {@code long} value to an {@code Appendable}.
     * Writes {@code "null"} if the value is {@code null}, otherwise writes the numeric value.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes the configured JSON/XML
     * numeric form. Only {@code writeLongAsString} with a non-zero quotation character writes quoted output.
     *
     * @param appendable the {@code Appendable} to write to
     * @param x the {@code Number} value to append as {@code long}, may be {@code null}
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
    public void appendTo(final Appendable appendable, final Number x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(N.stringOf(x.longValue()));
        }
    }

    /**
     * Writes a {@code long} value to a {@code CharacterWriter} with optional configuration.
     * <p>
     * If the configuration specifies {@code writeNullNumberAsZero} and the value is {@code null},
     * writes {@code 0} instead of {@code null}. If the configuration specifies {@code writeLongAsString}
     * <strong>and</strong> {@code getStringQuotation()} is non-zero, the long value is wrapped in the
     * configured quotation character; otherwise the long is written unquoted.
     * </p>
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes the numeric literal form to the
     * {@code CharacterWriter}, except that {@code writeLongAsString} with a non-zero quotation character writes the
     * long value as a quoted JSON/XML string.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML using the configured
     * long-number representation, whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style
     * rendering.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Number} value to write as {@code long}, may be {@code null}
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, Number x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        x = x == null && config != null && config.isWriteNullNumberAsZero() ? Numbers.LONG_ZERO : x;

        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            if (config != null && config.isWriteLongAsString() && config.getStringQuotation() != 0) {
                final char ch = config.getStringQuotation();

                writer.write(ch);
                writer.write(x.longValue());
                writer.write(ch);
            } else {
                writer.write(x.longValue());
            }
        }
    }
}
