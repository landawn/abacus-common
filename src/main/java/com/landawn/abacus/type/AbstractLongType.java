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
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.Date;
import java.util.Objects;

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
     *   <li>{@code Byte}, {@code Short}, {@code Integer} and {@code Long} — converted directly</li>
     *   <li>{@link java.util.Date} — returns the time in milliseconds</li>
     *   <li>{@link java.util.Calendar} — returns the time in milliseconds</li>
     *   <li>{@link java.time.Instant} — returns the epoch milliseconds</li>
     *   <li>{@link java.time.ZonedDateTime} — returns the epoch milliseconds</li>
     *   <li>{@link java.time.OffsetDateTime} — returns the epoch milliseconds</li>
     *   <li>{@link java.time.LocalDateTime} — interpreted in the default time zone using {@link java.sql.Timestamp#valueOf(LocalDateTime)}</li>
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

        if (obj instanceof String str) {
            return valueOf(str);
        }

        final Long converted = tryConvertToLong(obj);
        return converted != null ? converted : valueOf(N.stringOf(obj));
    }

    /**
     * Converts lossless integral {@link Number}s and standard date/time instances to {@code Long}
     * following the same rules as {@link AbstractLongType#valueOf(Object)}, or returns {@code null}
     * if {@code unwrapped} must be converted through its text representation.
     */
    static Long tryConvertToLong(final Object unwrapped) {
        if (unwrapped instanceof Long l) {
            return l;
        } else if (unwrapped instanceof Integer || unwrapped instanceof Short || unwrapped instanceof Byte) {
            return ((Number) unwrapped).longValue();
        } else if (unwrapped instanceof Date date) {
            return date.getTime();
        } else if (unwrapped instanceof Calendar cal) {
            return cal.getTimeInMillis();
        } else if (unwrapped instanceof Instant instant) {
            return instant.toEpochMilli();
        } else if (unwrapped instanceof ZonedDateTime zdt) {
            return zdt.toInstant().toEpochMilli();
        } else if (unwrapped instanceof OffsetDateTime odt) {
            return odt.toInstant().toEpochMilli();
        } else if (unwrapped instanceof LocalDateTime ldt) {
            return Utils.toEpochMilli(ldt);
        }

        return null;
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

        final long value = Numbers.parseLongOrElse(str, Long.MIN_VALUE);
        return value != Long.MIN_VALUE ? value : parseIntegralFallback(str, Numbers::toLong);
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
     *
     * @param appendable the {@code Appendable} to write to
     * @param x the {@code Number} value to append as {@code long}, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Number x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendLong(Objects.requireNonNull(appendable), x.longValue());
        }
    }

    static void appendLong(final Appendable appendable, final long value) throws IOException {
        if (appendable instanceof StringBuilder sb) {
            sb.append(value);
        } else if (appendable instanceof StringBuffer sb) {
            sb.append(value);
        } else if (appendable instanceof CharacterWriter writer) {
            writer.write(value);
        } else {
            appendable.append(N.stringOf(value));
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
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Number} value to write as {@code long}, may be {@code null}
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Number x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        // A destination or configuration callback can mutate the Number, even on the opening quotation.
        Objects.requireNonNull(writer);
        writeLong(writer, x == null, x == null ? 0L : x.longValue(), config);
    }

    static void writeLong(final CharacterWriter writer, final boolean absent, final long value, final JsonXmlSerConfig<?> config) throws IOException {
        if (!writeNullNumberIfNeeded(writer, absent, config)) {
            writeLong(writer, value, longQuotation(config), false);
        }
    }

    static char longQuotation(final JsonXmlSerConfig<?> config) {
        // Read the quotation once. A custom getter can return a different character on the next call.
        return config != null && config.isWriteLongAsString() ? config.getStringQuotation() : 0;
    }

    static void writeLong(final CharacterWriter writer, final long value, final char quotation, final boolean escapeQuotation) throws IOException {
        if (quotation == 0) {
            writer.write(value);
        } else if (escapeQuotation) {
            writer.writeCharacter(quotation);
            writer.write(value);
            writer.writeCharacter(quotation);
        } else {
            writer.write(quotation);
            writer.write(value);
            writer.write(quotation);
        }
    }
}
