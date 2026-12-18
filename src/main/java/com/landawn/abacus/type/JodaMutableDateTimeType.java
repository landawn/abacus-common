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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;

import org.joda.time.MutableDateTime;
import org.joda.time.ReadableDateTime;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.Dates;
import com.landawn.abacus.util.N;

/**
 * Type handler for Joda-Time {@link org.joda.time.MutableDateTime} objects.
 * <p>
 * This class provides serialization, deserialization, and database access for
 * {@code MutableDateTime} instances (a mutable counterpart of {@code DateTime}).
 * It supports multiple string formats including ISO-8601 and maps to the database
 * via {@link java.sql.Timestamp}.
 *
 * @see org.joda.time.MutableDateTime
 * @see AbstractJodaDateTimeType
 */
public class JodaMutableDateTimeType extends AbstractJodaDateTimeType<MutableDateTime> {

    /** The type name constant for Joda-Time {@link MutableDateTime} type identification. */
    public static final String JODA_MUTABLE_DATE_TIME = "JodaMutableDateTime";

    /**
     * Package-private constructor for {@code JodaMutableDateTimeType}.
     * Instances are created by the {@code TypeFactory}.
     */
    JodaMutableDateTimeType() {
        super(JODA_MUTABLE_DATE_TIME);
    }

    /**
     * Package-private constructor for JodaMutableDateTimeType with a custom type name.
     * Used by subclasses or factory methods that register this handler under a different name.
     *
     * @param typeName the type name to use for registration
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    JodaMutableDateTimeType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code org.joda.time.MutableDateTime.class}
     */
    @Override
    public Class<MutableDateTime> javaType() {
        return MutableDateTime.class;
    }

    /**
     * Converts an arbitrary object to a Joda {@link MutableDateTime} instance.
     * Supported conversions:
     * <ul>
     *   <li>{@link Number} supplies epoch milliseconds. Fractions truncate toward zero.</li>
     *   <li>{@link java.util.Date}: converted using the date's time in milliseconds</li>
     *   <li>{@link ReadableDateTime} ({@code DateTime}, {@code MutableDateTime}): copied into a new
     *       {@code MutableDateTime} at the same instant with the argument's own time zone and chronology preserved,
     *       so the result is {@code equals} to a {@code MutableDateTime} argument but never the same instance</li>
     *   <li>Other {@link org.joda.time.ReadableInstant} (such as Joda {@code Instant}) and {@link java.util.Calendar}:
     *       converted from their epoch-millisecond value in the default time zone</li>
     *   <li>{@link java.time.Instant}, {@link java.time.OffsetDateTime} and {@link java.time.ZonedDateTime}
     *       supply the epoch millisecond containing the instant, read in the default time zone.</li>
     *   <li>{@code null}: returns {@code null}</li>
     *   <li>Any other type: converted to string via {@link N#stringOf(Object) N.stringOf} and then parsed via {@link #valueOf(String)}</li>
     * </ul>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a Joda {@link MutableDateTime} representing the input value, or {@code null} if {@code obj} is {@code null}
     * @throws IllegalArgumentException if the number is non-finite, the epoch milliseconds overflow a {@code long}, the date/time representation
     *         is unsupported, or a non-lenient calendar contains invalid fields.
     */
    @Override
    public MutableDateTime valueOf(final Object obj) throws IllegalArgumentException {
        if (obj instanceof Number num) {
            return new MutableDateTime(epochMillis(num));
        } else if (obj instanceof java.util.Date) {
            return new MutableDateTime(((java.util.Date) obj).getTime());
        } else if (obj instanceof ReadableDateTime) {
            // Copy zone + chronology instead of round-tripping through ISO text, which re-zones to the default
            // zone; always a fresh instance so a MutableDateTime argument is never aliased.
            return new MutableDateTime(obj);
        } else if (obj instanceof org.joda.time.ReadableInstant readableInstant) {
            // A bare Joda Instant carries no zone: construct in the default zone from epoch millis (the copy constructor
            // would answer in UTC, whereas string round-tripping fails outside years 0000..9999).
            return new MutableDateTime(readableInstant.getMillis());
        } else if (obj instanceof java.util.Calendar cal) {
            return new MutableDateTime(cal.getTimeInMillis());
        } else if (obj instanceof java.time.Instant instant) {
            return new MutableDateTime(Utils.toEpochMilli(instant, obj));
        } else if (obj instanceof java.time.OffsetDateTime odt) {
            return new MutableDateTime(Utils.toEpochMilli(odt.toInstant(), obj));
        } else if (obj instanceof java.time.ZonedDateTime zdt) {
            return new MutableDateTime(Utils.toEpochMilli(zdt.toInstant(), obj));
        }

        return obj == null ? null : valueOf(N.stringOf(obj));
    }

    /**
     * Converts a string representation to a Joda {@link MutableDateTime} instance.
     * <ul>
     *   <li>{@code null} or null-datetime strings: returns {@code null}</li>
     *   <li>{@code "sysTime"} or {@code "SYS_TIME"} (case-insensitive): returns the current system time</li>
     *   <li>Numeric strings of more than four characters (an optional sign followed by ASCII decimal digits only;
     *       no {@code 0x} hex, no {@code L} suffix): parsed as milliseconds since the
     *       epoch</li>
     *   <li>20-character strings ending in {@code 'Z'}/{@code 'z'}: parsed as ISO-8601 date-time
     *       ({@code "yyyy-MM-dd'T'HH:mm:ss'Z'"})</li>
     *   <li>24-character strings ending in {@code 'Z'}/{@code 'z'}: parsed as ISO-8601 timestamp
     *       ({@code "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"})</li>
     *   <li>All other values (including 20/24-character text of any other shape, such as a compact {@code +HHmm}
     *       offset or a 4-digit fraction, and {@code 'Z'}-suffixed text the fixed formats reject): parsed as a
     *       timestamp via the default timestamp parser, {@link Dates#parseToTimestamp(String)}</li>
     * </ul>
     * The result is always in the default time zone.
     *
     * @param str the string to parse; may be {@code null} or empty
     * @return the parsed Joda {@link MutableDateTime}, or {@code null} if {@code str} is {@code null} or a null-datetime string
     * @throws IllegalArgumentException if the string format is not recognized, including numeric text outside the
     *         {@code long} range
     * @see #valueOf(Object)
     * @see AbstractJodaDateTimeType#stringOf(org.joda.time.base.AbstractInstant)
     */
    @MayReturnNull
    @Override
    public MutableDateTime valueOf(final String str) throws IllegalArgumentException {
        if (isNullDateTime(str)) {
            return null; // NOSONAR
        }

        if (isSysTime(str)) {
            return new MutableDateTime(System.currentTimeMillis());
        }

        return new MutableDateTime(parseDateTimeMillis(str));
    }

    /**
     * Converts a region of a character array to a Joda {@link MutableDateTime} instance.
     * The handler reads decimal epoch values longer than four characters and the two
     * canonical UTC formats directly from the array. Other text uses {@link #valueOf(String)}.
     *
     * @param cbuf   the character array containing the value; may be {@code null}
     * @param offset the index of the first character to use
     * @param length    the number of characters to use
     * @return the parsed mutable Joda date-time value, or {@code null} if {@code cbuf} is {@code null} or {@code length} is {@code 0}
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns the default value without reading.
     * @throws IllegalArgumentException if the text is not a recognized date-time or numeric form (see {@link #valueOf(String)}), including numeric text outside the {@code long} range
     */
    @MayReturnNull
    @Override
    public MutableDateTime valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, IllegalArgumentException {
        return parseJodaDateTime(cbuf, offset, length, MutableDateTime::new);
    }

    /**
     * Retrieves a Joda {@link MutableDateTime} value from the specified column in a {@link ResultSet}.
     * The column is read as a {@link java.sql.Timestamp} and converted via {@code new MutableDateTime(ts.getTime())}.
     *
     * @param rs the {@link ResultSet} to read from
     * @param columnIndex the 1-based column index
     * @return a Joda {@link MutableDateTime} from the column, or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableDateTime get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final Timestamp ts = rs.getTimestamp(columnIndex);

        return ts == null ? null : new MutableDateTime(ts.getTime());
    }

    /**
     * Retrieves a Joda {@link MutableDateTime} value from the specified column in a {@link ResultSet} using the column label.
     * The column is read as a {@link java.sql.Timestamp} and converted via {@code new MutableDateTime(ts.getTime())}.
     *
     * @param rs the {@link ResultSet} to read from
     * @param columnName the label of the column to retrieve
     * @return a Joda {@link MutableDateTime} from the column, or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableDateTime get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final Timestamp ts = rs.getTimestamp(columnName);

        return ts == null ? null : new MutableDateTime(ts.getTime());
    }

    /**
     * Sets a Joda {@link MutableDateTime} value as a parameter in a {@link PreparedStatement}.
     * The {@link MutableDateTime} is converted to a {@link java.sql.Timestamp}.
     * A {@code null} value sets SQL {@code NULL}.
     *
     * @param statement the {@link PreparedStatement} in which to set the parameter
     * @param columnIndex the 1-based parameter index
     * @param x the Joda {@link MutableDateTime} to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws IllegalArgumentException if the instant is outside the JDBC timestamp range
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final MutableDateTime x) throws NullPointerException, SQLException {
        statement.setTimestamp(columnIndex, x == null ? null : Utils.toTimestamp(x.getMillis()));
    }

    /**
     * Sets a Joda {@link MutableDateTime} value as a named parameter in a {@link CallableStatement}.
     * The {@link MutableDateTime} is converted to a {@link java.sql.Timestamp}.
     * A {@code null} value sets SQL {@code NULL}.
     *
     * @param statement the {@link CallableStatement} in which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x the Joda {@link MutableDateTime} to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     * @throws IllegalArgumentException if the instant is outside the JDBC timestamp range
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final MutableDateTime x) throws NullPointerException, SQLException {
        statement.setTimestamp(parameterName, x == null ? null : Utils.toTimestamp(x.getMillis()));
    }
}
