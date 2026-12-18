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

import java.sql.CallableStatement;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.Dates;
import com.landawn.abacus.util.N;

/**
 * Type handler for {@link java.sql.Date} values.
 * This class provides serialization, deserialization, and database operations for SQL Date objects.
 * SQL {@link java.sql.Date} conceptually models a calendar date (year, month, and day); note that instances created from
 * epoch milliseconds or {@code "sysTime"} retain their underlying millisecond value, and {@link #stringOf(java.util.Date)}
 * (via {@link Dates#format(java.util.Date)}) formats them as UTC ISO-8601 timestamps ({@code "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"})
 * preserving millisecond precision (unlike {@link java.sql.Date#toString()}, which formats only {@code "yyyy-MM-dd"} in the
 * default time zone).
 *
 * <p>Supported conversions include:
 * <ul>
 *   <li>{@link Number}: interpreted as milliseconds since the Unix epoch</li>
 *   <li>{@link java.util.Date}: the time instant is used to construct a new SQL Date</li>
 *   <li>{@link String}: parsed as a date string, or the special value {@code "sysTime"} (or {@code "SYS_TIME"}) for today's date</li>
 *   <li>{@code char[]}: parsed as a timestamp (milliseconds) or date string</li>
 * </ul>
 *
 * @see AbstractDateType
 * @see java.sql.Date
 */
public class DateType extends AbstractDateType<Date> {

    /**
     * The type name constant for Date type identification, equal to {@code "Date"}.
     */
    public static final String DATE = Date.class.getSimpleName();

    /**
     * Package-private constructor for {@code DateType}.
     * Instances are created by the {@code TypeFactory}.
     */
    DateType() {
        super(DATE);
    }

    /**
     * Package-private constructor for {@code DateType} with a custom type name.
     * Used by subclasses that extend this type with a specialized name.
     *
     * @param typeName the custom type name to register
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    DateType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code java.sql.Date.class}
     */
    @Override
    public Class<Date> javaType() {
        return Date.class;
    }

    /**
     * Converts an arbitrary object to a {@link java.sql.Date} instance.
     * The conversion rules are:
     * <ul>
     *   <li>{@link Number} supplies epoch milliseconds. Fractions truncate toward zero.</li>
     *   <li>{@link java.util.Date}: the time instant is used to construct a new {@link java.sql.Date}</li>
     *   <li>{@link java.util.Calendar}: creates a new {@link java.sql.Date} from {@link java.util.Calendar#getTimeInMillis()}</li>
     *   <li>{@link java.time.Instant}, {@link java.time.OffsetDateTime} and {@link java.time.ZonedDateTime}
     *       supply the instant, truncated to milliseconds.</li>
     *   <li>{@link java.time.LocalDate} and {@link java.time.LocalDateTime} use JDBC local calendar rules
     *       in the default time zone. A date alone represents local midnight.</li>
     *   <li>{@code null}: returns {@code null}</li>
     *   <li>Any other type: converted to its string representation, then parsed via {@link #valueOf(String)}</li>
     * </ul>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a {@link java.sql.Date} representing the input value, or {@code null} if {@code obj} is {@code null}
     * @throws IllegalArgumentException if the number is non-finite or outside the {@code long} range, the epoch milliseconds overflow
     *         a {@code long}, the {@link java.time.LocalDate} or {@link java.time.LocalDateTime} is outside the JDBC date range,
     *         the date/time representation is unsupported, or a non-lenient calendar contains invalid fields.
     */
    @Override
    public Date valueOf(final Object obj) throws IllegalArgumentException {
        if (obj instanceof Number num) {
            return new Date(epochMillis(num));
        } else if (obj instanceof java.util.Date) {
            return new Date(((java.util.Date) obj).getTime());
        } else if (obj instanceof java.util.Calendar cal) {
            // Fix (review 2026-11-26): use the calendar's instant directly, as JUDateType does. The string round trip
            // failed with IllegalArgumentException for a calendar outside the years 0001-9999.
            return new Date(cal.getTimeInMillis());
        } else if (obj instanceof java.time.Instant instant) {
            return new Date(Utils.toEpochMilli(instant, obj));
        } else if (obj instanceof java.time.OffsetDateTime odt) {
            return new Date(Utils.toEpochMilli(odt.toInstant(), obj));
        } else if (obj instanceof java.time.ZonedDateTime zdt) {
            return new Date(Utils.toEpochMilli(zdt.toInstant(), obj));
        } else if (obj instanceof java.time.LocalDate || obj instanceof java.time.LocalDateTime) {
            // The ISO text parser uses a proleptic Gregorian calendar. JDBC uses a hybrid
            // calendar, so going through a String can shift dates before October 1582.
            try {
                return obj instanceof java.time.LocalDate date ? Utils.toSqlDate(date) : new Date(Utils.toEpochMilli((java.time.LocalDateTime) obj));
            } catch (final ArithmeticException e) {
                throw new IllegalArgumentException("Local value is outside the JDBC date range: " + obj, e);
            }
        }

        return obj == null ? null : valueOf(N.stringOf(obj));
    }

    /**
     * Converts a string representation to a {@link java.sql.Date} instance.
     * <ul>
     *   <li>{@code null}, empty string, or the literal {@code "null"} (case-insensitive): returns {@code null}</li>
     *   <li>{@code "sysTime"} or {@code "SYS_TIME"} (case-insensitive): returns today's date (via {@link com.landawn.abacus.util.Dates#currentDate()})</li>
     *   <li>More than four characters consisting of an optional {@code +} or {@code -} followed only by ASCII digits
     *       (the sign counts toward the length: {@code "-2024"} is {@code -2024} ms): epoch milliseconds,
     *       converted via the {@code Dates.create*} epoch factory. Shorter numeric text such as {@code "0"} or {@code "2024"}
     *       is not read as epoch milliseconds; it goes to the formatted parser, which rejects it as ambiguous
     *       ({@link IllegalArgumentException})</li>
     *   <li>All other values: parsed by {@link com.landawn.abacus.util.Dates#parseToDate(String)}</li>
     * </ul>
     *
     * @param str the string to parse; may be {@code null} or empty
     * @return a {@link java.sql.Date} parsed from {@code str}, or {@code null} if {@code str} is {@code null}, empty, or the literal {@code "null"}
     * @throws IllegalArgumentException if a nonempty value other than a recognized null or system-time token cannot be parsed as a supported
     *         date/time or epoch-millisecond representation.
     * @see #valueOf(Object)
     * @see #stringOf(java.util.Date)
     */
    @MayReturnNull
    @Override
    public Date valueOf(final String str) throws IllegalArgumentException {
        if (isNullDateTime(str)) {
            return null; // NOSONAR
        }

        if (isSysTime(str)) {
            return Dates.currentDate();
        }

        if (isPossibleMillis(str)) {
            try {
                return Dates.createDate(Long.parseLong(str));
            } catch (final NumberFormatException e) {
                // not a pure long after all; fall through to formatted parsing
            }
        }

        return Dates.parseToDate(str);
    }

    /**
     * Converts a region of a character array to a {@link java.sql.Date} instance.
     * If the character sequence has more than four characters and consists of an optional sign followed only by
     * ASCII decimal digits, it is parsed as epoch milliseconds (no hexadecimal prefix or type suffix); otherwise
     * the characters are converted to a {@link String} and delegated to {@link #valueOf(String)}, so both overloads
     * give the same answer for the same text.
     *
     * @param cbuf   the character array containing the value; may be {@code null}
     * @param offset the index of the first character to use
     * @param length    the number of characters to use
     * @return the parsed SQL date value, or {@code null} if {@code cbuf} is {@code null} or {@code length} is {@code 0}
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns the default value without reading.
     * @throws IllegalArgumentException if the text is not a recognized date-time or numeric form (see {@link #valueOf(String)}), including numeric text outside the {@code long} range
     */
    @MayReturnNull
    @Override
    public Date valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, IllegalArgumentException {
        return parseDateTime(cbuf, offset, length, Dates::createDate);
    }

    /**
     * Retrieves a {@link java.sql.Date} value from a {@link ResultSet} at the specified column index.
     *
     * @param rs          the {@link ResultSet} to read from
     * @param columnIndex the 1-based column index
     * @return the {@link java.sql.Date} at the specified column,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Date get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getDate(columnIndex);
    }

    /**
     * Retrieves a {@link java.sql.Date} value from a {@link ResultSet} using the specified column label.
     *
     * @param rs         the {@link ResultSet} to read from
     * @param columnName the label of the column to retrieve
     * @return the {@link java.sql.Date} in the specified column,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Date get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getDate(columnName);
    }

    /**
     * Sets a {@link java.sql.Date} value as a parameter in a {@link PreparedStatement}.
     *
     * @param statement        the {@link PreparedStatement} in which to set the parameter
     * @param columnIndex the 1-based parameter index
     * @param x           the {@link java.sql.Date} to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Date x) throws NullPointerException, SQLException {
        statement.setDate(columnIndex, x);
    }

    /**
     * Sets a {@link java.sql.Date} value as a named parameter in a {@link CallableStatement}.
     *
     * @param statement          the {@link CallableStatement} in which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x             the {@link java.sql.Date} to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Date x) throws NullPointerException, SQLException {
        statement.setDate(parameterName, x);
    }
}
