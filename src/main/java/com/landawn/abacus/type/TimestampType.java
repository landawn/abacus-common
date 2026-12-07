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

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.Dates;
import com.landawn.abacus.util.N;

/**
 * Type handler for {@link java.sql.Timestamp} objects.
 * This class provides methods to convert between Timestamp objects and their string representations,
 * as well as methods to interact with JDBC result sets and statements.
 */
public class TimestampType extends AbstractDateType<Timestamp> {

    /**
     * The type name identifier for Timestamp type, equal to the simple class name {@code "Timestamp"}.
     */
    public static final String TIMESTAMP = Timestamp.class.getSimpleName();

    /**
     * Constructs a TimestampType instance with the default type name.
     * This constructor is package-private and should only be called by TypeFactory.
     */
    TimestampType() {
        super(TIMESTAMP);
    }

    /**
     * Constructs a TimestampType instance with the specified type name.
     * This constructor is package-private and should only be called by TypeFactory or subclasses.
     *
     * @param typeName the name to use for this type
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    TimestampType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Returns the Java class that this type handler manages.
     *
     * @return {@code Timestamp.class}
     */
    @Override
    public Class<Timestamp> javaType() {
        return Timestamp.class;
    }

    /**
     * Converts the given object to a Timestamp.
     * <p>
     * Conversion rules:
     * <ul>
     *   <li>If obj is a Number, creates a Timestamp using the long value as milliseconds since epoch</li>
     *   <li>If obj is already a Timestamp, returns a copy preserving its nanosecond precision</li>
     *   <li>If obj is another java.util.Date, creates a Timestamp from the date's time value</li>
     *   <li>If obj is a java.util.Calendar, creates a Timestamp from {@link java.util.Calendar#getTimeInMillis()}</li>
     *   <li>If obj is {@code null}, returns null</li>
     *   <li>Otherwise, converts obj to string and parses it as a Timestamp</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Timestamp> type = TypeFactory.getType(Timestamp.class);
     * Timestamp ts1 = type.valueOf(1609459200000L);         // From milliseconds
     * Timestamp ts2 = type.valueOf(new java.util.Date());   // From Date
     * Timestamp ts3 = type.valueOf("2021-01-01 00:00:00");  // From String
     * }</pre>
     *
     * @param obj the object to convert to Timestamp
     * @return a Timestamp representation of the object, or {@code null} if {@code obj} is {@code null}
     *         or is a value whose string form {@link #valueOf(String)} maps to {@code null}
     * @throws IllegalArgumentException if the non-null value is not a supported date/time representation, or a non-lenient calendar contains invalid fields.
     */
    @Override
    public Timestamp valueOf(final Object obj) throws IllegalArgumentException {
        if (obj instanceof Number) {
            return new Timestamp(((Number) obj).longValue());
        } else if (obj instanceof Timestamp ts) {
            final Timestamp result = new Timestamp(ts.getTime());
            result.setNanos(ts.getNanos());
            return result;
        } else if (obj instanceof java.util.Date) {
            return new Timestamp(((java.util.Date) obj).getTime());
        } else if (obj instanceof java.util.Calendar cal) {
            // Fix (review 2026-11-26): use the calendar's instant directly, as JUDateType does. The string round trip
            // failed with IllegalArgumentException for a calendar outside the years 0001-9999.
            return new Timestamp(cal.getTimeInMillis());
        } else if (obj instanceof java.time.Instant instant) {
            final Timestamp result = new Timestamp(Utils.toEpochMilli(instant, obj));
            result.setNanos(instant.getNano());
            return result;
        } else if (obj instanceof java.time.OffsetDateTime odt) {
            final java.time.Instant instant = odt.toInstant();
            final Timestamp result = new Timestamp(Utils.toEpochMilli(instant, obj));
            result.setNanos(instant.getNano());
            return result;
        } else if (obj instanceof java.time.ZonedDateTime zdt) {
            final java.time.Instant instant = zdt.toInstant();
            final Timestamp result = new Timestamp(Utils.toEpochMilli(instant, obj));
            result.setNanos(instant.getNano());
            return result;
        }

        return obj == null ? null : valueOf(N.stringOf(obj));
    }

    /**
     * Parses the given string into a Timestamp.
     * <p>
     * Special handling:
     * <ul>
     *   <li>If str is {@code null}, empty, or the literal {@code "null"}, returns {@code null}</li>
     *   <li>If str represents the system-time marker {@code "SYS_TIME"} (case-insensitive, also accepted as {@code "sysTime"}), returns the current timestamp</li>
     *   <li>If str is purely numeric (more than 4 characters, optional sign and ASCII digits), parses it as epoch milliseconds via {@link Dates#createTimestamp(long)}</li>
     *   <li>Otherwise, parses the string via {@link Dates#parseToTimestamp(String)} using auto-detected date/time formats</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Timestamp> type = TypeFactory.getType(Timestamp.class);
     * Timestamp ts1 = type.valueOf("2021-01-01 12:30:45");
     * Timestamp ts2 = type.valueOf("SYS_TIME");  // Returns current timestamp
     * Timestamp ts3 = type.valueOf(null);        // Returns null
     * }</pre>
     *
     * <p>This method parses the millisecond-precision representation produced by {@code stringOf}. Consequently,
     * timestamps whose nanoseconds are not millisecond-aligned are truncated when converted through
     * {@code stringOf}; a {@link Timestamp#toString()} representation with up to nine fractional digits is also
     * accepted and preserves the supplied nanosecond precision. Purely numeric input (possible epoch
     * milliseconds) is converted via {@code Dates.createTimestamp(long)}.</p>
     *
     * @param str the string to parse
     * @return a Timestamp parsed from the string, or {@code null} if {@code str} is {@code null}, empty, or the literal {@code "null"}
     * @throws IllegalArgumentException if a nonempty value other than a recognized null or system-time token cannot be parsed as a supported
     *         date/time or epoch-millisecond representation.
     * @see #valueOf(Object)
     * @see #stringOf(java.util.Date)
     */
    @MayReturnNull
    @Override
    public Timestamp valueOf(final String str) throws IllegalArgumentException {
        if (isNullDateTime(str)) {
            return null; // NOSONAR
        }

        if (isSysTime(str)) {
            return Dates.currentTimestamp();
        }

        if (isPossibleMillis(str)) {
            try {
                return Dates.createTimestamp(Long.parseLong(str));
            } catch (final NumberFormatException e) {
                // not a pure long after all; fall through to formatted parsing
            }
        }

        return Dates.parseToTimestamp(str);
    }

    /**
     * Parses a character array into a Timestamp.
     * <p>
     * This method parses epoch milliseconds when the text has more than four characters and consists of an optional
     * sign followed only by ASCII decimal digits (no hexadecimal prefix or type suffix).
     * Otherwise, it converts the character array to a string and parses it with
     * {@link #valueOf(String)}, so both overloads give the same answer for the same text.
     *
     * @param cbuf the character array containing the timestamp representation
     * @param offset the starting position in the character array
     * @param length the number of characters to parse
     * @return a Timestamp parsed from the character array, or {@code null} if the array is {@code null} or length is 0
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero {@code length} returns {@code null} without reading.
     * @throws IllegalArgumentException if the text is not a recognized date-time or numeric form (see
     *         {@link #valueOf(String)}), including numeric text outside the {@code long} range.
     */
    @MayReturnNull
    @Override
    public Timestamp valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, IllegalArgumentException {
        if ((cbuf == null) || (length == 0)) {
            return null; // NOSONAR
        }

        // Check the entire token for decimal digits and an optional leading sign: parseLong(char[]) also
        // accepts suffixes and some hexadecimal forms. Rejected syntax and numeric overflow fall through
        // to valueOf(String), preserving the String overload's parsing and exception behavior.
        if (isPossibleMillis(cbuf, offset, length)) {
            try {
                return Dates.createTimestamp(parseLong(cbuf, offset, length));
            } catch (final NumberFormatException | ArithmeticException e) {
                // ignore;
            }
        }

        return valueOf(String.valueOf(cbuf, offset, length));
    }

    /**
     * Retrieves a Timestamp value from the specified column in the ResultSet.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Timestamp> type = TypeFactory.getType(Timestamp.class);
     * try (ResultSet rs = stmt.executeQuery()) {
     *     if (rs.next()) {
     *         Timestamp createdAt = type.get(rs, 1);
     *         System.out.println("Created at: " + createdAt);
     *     }
     * }
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based)
     * @return the Timestamp value at the specified column, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Timestamp get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getTimestamp(columnIndex);
    }

    /**
     * Retrieves a Timestamp value from the specified column in the ResultSet using the column label.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Timestamp> type = TypeFactory.getType(Timestamp.class);
     * try (ResultSet rs = stmt.executeQuery()) {
     *     if (rs.next()) {
     *         Timestamp updatedAt = type.get(rs, "updated_at");
     *         System.out.println("Updated at: " + updatedAt);
     *     }
     * }
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the column label/name
     * @return the Timestamp value at the specified column, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Timestamp get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getTimestamp(columnName);
    }

    /**
     * Sets a Timestamp parameter in the PreparedStatement.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Timestamp> type = TypeFactory.getType(Timestamp.class);
     * Timestamp now = new Timestamp(System.currentTimeMillis());
     * try (PreparedStatement stmt = conn.prepareStatement("INSERT INTO events (created_at) VALUES (?)")) {
     *     type.set(stmt, 1, now);
     *     stmt.executeUpdate();
     * }
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based)
     * @param x the Timestamp value to set, may be null
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Timestamp x) throws NullPointerException, SQLException {
        statement.setTimestamp(columnIndex, x);
    }

    /**
     * Sets a named Timestamp parameter in the CallableStatement.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Timestamp> type = TypeFactory.getType(Timestamp.class);
     * Timestamp now = new Timestamp(System.currentTimeMillis());
     * try (CallableStatement stmt = conn.prepareCall("{call logEvent(?)}")) {
     *     type.set(stmt, "eventTime", now);
     *     stmt.execute();
     * }
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter
     * @param x the Timestamp value to set, may be null
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Timestamp x) throws NullPointerException, SQLException {
        statement.setTimestamp(parameterName, x);
    }
}
