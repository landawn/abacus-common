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
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.N;

/**
 * Type handler for {@link java.time.LocalDateTime} values.
 * Provides serialization, deserialization, and JDBC integration for Java's {@code LocalDateTime} type,
 * supporting conversions to and from strings, from milliseconds since the epoch, and to and from SQL timestamps.
 *
 * <p>String representations follow the ISO-8601 standard (e.g., {@code "2024-03-15T10:30:00"}).
 * Values produced by {@link #stringOf(LocalDateTime)} omit the seconds field when seconds and nanoseconds are zero (for example,
 * {@code 2024-03-15T10:30}).
 * Database columns are read and written using JDBC's native {@code LocalDateTime} support with a
 * {@link java.sql.Timestamp} fallback for older drivers.</p>
 *
 * <p>The serialization {@link com.landawn.abacus.util.DateTimeFormat} of a {@code JsonXmlSerConfig} does not apply
 * to this type: a {@code LocalDateTime} carries no instant, so {@code serializeTo} always writes the ISO-8601 text
 * (quoted per the config), whatever {@code LONG}/{@code ISO_8601_*} setting is in effect. A bean field can opt into
 * epoch milliseconds per field with {@code @JsonXmlField(dateFormat = "long", timeZone = ...)}, which resolves the
 * local value in the configured zone.</p>
 *
 * @see AbstractTemporalType
 * @see java.time.LocalDateTime
 */
public class LocalDateTimeType extends AbstractTemporalType<LocalDateTime> {

    /** The type name constant for LocalDateTime type identification, equal to {@code "LocalDateTime"}. */
    public static final String LOCAL_DATE_TIME = LocalDateTime.class.getSimpleName();

    /**
     * Package-private constructor for LocalDateTimeType.
     * This constructor is called by the TypeFactory to create LocalDateTime type instances.
     */
    LocalDateTimeType() {
        super(LOCAL_DATE_TIME);
    }

    /**
     * Returns the Class object representing the LocalDateTime type.
     * This method provides type identification for reflection and serialization operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LocalDateTime> type = TypeFactory.getType(LocalDateTime.class);
     * Class<LocalDateTime> clazz = type.javaType();
     * System.out.println(clazz.getName());   // Outputs: java.time.LocalDateTime
     * }</pre>
     *
     * @return The Class object for LocalDateTime
     */
    @Override
    public Class<LocalDateTime> javaType() {
        return LocalDateTime.class;
    }

    /**
     * Converts a LocalDateTime object to its string representation.
     * Uses {@code LocalDateTime.toString()}, which produces an ISO-8601 compatible string. The
     * seconds field is omitted when both seconds and nanoseconds are zero (e.g., {@code "2021-01-01T10:30"}), and a fractional
     * part is appended when sub-second precision is present (e.g., {@code "2021-01-01T10:30:00.123456789"}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LocalDateTime> type = TypeFactory.getType(LocalDateTime.class);
     * LocalDateTime dateTime = LocalDateTime.of(2021, 1, 1, 10, 30, 30);
     * String str = type.stringOf(dateTime);
     * System.out.println(str);   // Outputs: 2021-01-01T10:30:30
     * }</pre>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the LocalDateTime object to convert; may be {@code null}
     * @return the ISO-8601 string representation of the LocalDateTime, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final LocalDateTime x) {
        return (x == null) ? null : x.toString();
    }

    /**
     * Converts an Object to a LocalDateTime.
     * Supported conversions:
     * <ul>
     *   <li>{@link LocalDateTime}: returned unchanged</li>
     *   <li>{@link Number}: treated as milliseconds since the epoch and read in the default zone</li>
     *   <li>{@link java.sql.Timestamp}: its instant, read in the default zone with nanosecond precision</li>
     *   <li>other {@link java.util.Date} values: their epoch-millisecond value, read in the default zone</li>
     *   <li>{@link java.util.Calendar}: read in the zone attached to the calendar, so the result carries the calendar's
     *       own displayed fields (a calendar with no zone falls back to the default zone)</li>
     *   <li>{@link Instant}: read in the default zone with nanosecond precision, like a {@code Number} or {@code Date}</li>
     *   <li>{@link OffsetDateTime} and {@link ZonedDateTime}: their own local date-time ({@code toLocalDateTime()}), that is
     *       the fields displayed in the value's own offset or zone, like a {@code Calendar}; the instant is not re-read in
     *       the default zone</li>
     *   <li>{@code null}: returns {@code null}</li>
     *   <li>any other type: converted to its string representation with {@link N#stringOf(Object)}, then parsed via
     *       {@link #valueOf(String)} (the text of a {@code LocalDate} or {@code LocalTime} is rejected)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LocalDateTime> type = TypeFactory.getType(LocalDateTime.class);
     *
     * // From Number (milliseconds since epoch)
     * LocalDateTime dt1 = type.valueOf(1609459200000L);
     *
     * // From java.util.Date
     * LocalDateTime dt2 = type.valueOf(new java.util.Date());
     *
     * // From String
     * LocalDateTime dt3 = type.valueOf("2021-01-01T10:30:00");
     *
     * // From ZonedDateTime: the fields it displays in its own zone
     * LocalDateTime dt4 = type.valueOf(ZonedDateTime.of(2021, 1, 1, 10, 30, 0, 0, ZoneId.of("Europe/Paris")));   // 2021-01-01T10:30
     * }</pre>
     *
     * @param obj The object to convert to LocalDateTime
     * @return The LocalDateTime representation of the object, or {@code null} if the input is null
     * @throws IllegalArgumentException if the input is a non-lenient calendar containing invalid field values.
     * @throws java.time.DateTimeException if the input is an {@code Instant} outside the {@code LocalDateTime} range
     *         (for example {@link Instant#MAX}), or a {@code Calendar} whose {@code TimeZone} has an unrepresentable zone ID.
     * @throws DateTimeParseException if the text representation is neither a supported millisecond value nor a valid ISO-8601
     *         LocalDateTime.
     */
    @Override
    public LocalDateTime valueOf(final Object obj) throws IllegalArgumentException, DateTimeParseException {
        if (obj == null) {
            return null;
        } else if (obj instanceof LocalDateTime localDateTime) {
            return localDateTime;
        } else if (obj instanceof Number) {
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(((Number) obj).longValue()), DEFAULT_ZONE_ID);
        } else if (obj instanceof java.sql.Timestamp timestamp) {
            return LocalDateTime.ofInstant(timestamp.toInstant(), DEFAULT_ZONE_ID);
        } else if (obj instanceof java.util.Date) {
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(((java.util.Date) obj).getTime()), DEFAULT_ZONE_ID);
        } else if (obj instanceof java.util.Calendar cal) {
            // Keep the zone the caller attached to the Calendar: a Calendar's displayed fields are stated in its own
            // zone, and a LocalDateTime is nothing but displayed fields, so rebuilding in the JVM default zone would
            // silently shift them. Matches GregorianCalendar.toZonedDateTime().toLocalDateTime() and the Calendar branch of
            // ZonedDateTimeType/OffsetDateTimeType.
            final java.util.TimeZone tz = cal.getTimeZone();

            return LocalDateTime.ofInstant(Instant.ofEpochMilli(cal.getTimeInMillis()), tz == null ? DEFAULT_ZONE_ID : tz.toZoneId());
        } else if (obj instanceof Instant instant) {
            return LocalDateTime.ofInstant(instant, DEFAULT_ZONE_ID);
        } else if (obj instanceof OffsetDateTime offsetDateTime) {
            // Same rule as the Calendar branch: keep the fields the value displays in its own offset/zone. The text
            // route below cannot read these values (their toString() carries an offset and maybe a "[Region]" zone id).
            return offsetDateTime.toLocalDateTime();
        } else if (obj instanceof ZonedDateTime zonedDateTime) {
            return zonedDateTime.toLocalDateTime();
        }

        return valueOf(N.stringOf(obj));
    }

    /**
     * Parses a string to create a LocalDateTime object.
     * This method supports multiple string formats with intelligent format detection:
     * <ul>
     *   <li>{@code null}, empty string, or the literal {@code "null"} (case-insensitive) returns {@code null}</li>
     *   <li>{@code "sysTime"} or {@code "SYS_TIME"} (case-insensitive) returns the current {@code LocalDateTime}</li>
     *   <li>Numeric strings of more than four characters (an optional sign followed by ASCII decimal digits only; no {@code 0x} hex, no {@code L} suffix) are treated as
     *       milliseconds since the epoch, interpreted in the system default zone (shorter numeric strings such as
     *       {@code "1234"} are handed to the ISO parser and rejected)</li>
     *   <li>ISO-8601 formatted strings are parsed directly via {@link LocalDateTime#parse(CharSequence)}</li>
     * </ul>
     *
     * <p>Every string produced by {@link LocalDateTime#toString()} can be parsed back into an equivalent value,
     * including the seconds-omitted form (e.g. {@code "2021-01-01T10:30"}), the seconds form
     * (e.g. {@code "2021-01-01T10:30:45"}), and fractional seconds of any precision
     * (e.g. {@code "2021-01-01T10:30:45.123456789"}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LocalDateTime> type = TypeFactory.getType(LocalDateTime.class);
     *
     * // Parse ISO-8601 format
     * LocalDateTime dt1 = type.valueOf("2021-01-01T10:30:00");
     *
     * // Parse milliseconds
     * LocalDateTime dt2 = type.valueOf("1609459200000");
     *
     * // Get current time
     * LocalDateTime dt3 = type.valueOf("SYS_TIME");
     * }</pre>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form produced by
     * {@code stringOf} back into a value of this type. Because {@code stringOf} delegates to
     * {@link LocalDateTime#toString()}, the value returned by {@code toString()} round-trips as well.</p>
     *
     * @param str the string to parse
     * @return the parsed {@code LocalDateTime} object, or {@code null} if the input is {@code null}, empty, or the literal {@code "null"}
     * @throws DateTimeParseException if the string is neither a millisecond number of more than
     *         four characters (within the {@code long} range) nor an ISO-8601 {@code LocalDateTime} representation
     * @see #valueOf(Object)
     * @see #stringOf(LocalDateTime)
     */
    @MayReturnNull
    @Override
    public LocalDateTime valueOf(final String str) throws DateTimeParseException {
        if (isNullDateTime(str)) {
            return null; // NOSONAR
        }

        if (isSysTime(str)) {
            return LocalDateTime.now();
        }

        if (isPossibleMillis(str)) {
            try {
                // Long.parseLong, not Numbers.toLong: epoch text is decimal digits only, like the java.util.Date /
                // Calendar handlers ("0x1F4A0" must not become 128160 ms). Overflow is reported as NFE here; the
                // ArithmeticException arm keeps the shape of the sibling handlers, whose char[] fast path reports it
                // that way. Either exception falls through to the ISO parser's documented DateTimeParseException.
                return LocalDateTime.ofInstant(Instant.ofEpochMilli(Long.parseLong(str)), DEFAULT_ZONE_ID);
            } catch (final NumberFormatException | ArithmeticException e) {
                // ignore;
            }
        }

        // The yyyy-MM-dd'T'HH:mm[:ss[.fraction]] text stringOf writes is read directly (same value, a fraction of the
        // cost); any other text (a lower-case 't', a year beyond 9999, ...), and every failure, is left to LocalDateTime.parse.
        final int len = str.length();

        if (len >= 16 && str.charAt(10) == 'T') {
            final LocalDate date = LocalDateType.parseIsoLocalDate(str);
            final LocalTime time = date == null ? null : LocalTimeType.parseIsoLocalTime(str, 11, len, false);

            if (time != null) {
                return LocalDateTime.of(date, time);
            }
        }

        return LocalDateTime.parse(str);
    }

    /**
     * Converts a character array to a LocalDateTime object.
     *
     * A region of more than four characters holding only ASCII decimal digits, optionally preceded by a sign, is read
     * as milliseconds since the epoch straight from the buffer (no intermediate string) and interpreted in the system
     * default zone. A valid {@code yyyy-MM-dd'T'HH:mm[:ss[.fraction]]} region, the form {@link #stringOf(LocalDateTime)}
     * writes, is also read straight from the buffer, with the value {@link #valueOf(String)} gives. If that number does
     * not fit in a {@code long}, or the region is anything else, the region is converted to a string and parsed by
     * {@link #valueOf(String)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LocalDateTime> type = TypeFactory.getType(LocalDateTime.class);
     *
     * char[] chars = "2021-01-01T10:30:00".toCharArray();
     * LocalDateTime dt = type.valueOf(chars, 0, chars.length);
     * }</pre>
     *
     * @param cbuf The character array containing the LocalDateTime representation
     * @param offset The starting position in the character array
     * @param length The number of characters to use
     * @return The parsed LocalDateTime object, or {@code null} if the input is {@code null} or empty
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns the default value without reading.
     * @throws DateTimeParseException if the text representation is neither a supported millisecond value nor a valid ISO-8601 LocalDateTime.
     */
    @MayReturnNull
    @Override
    public LocalDateTime valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, DateTimeParseException {
        if ((cbuf == null) || (length == 0)) {
            return null; // NOSONAR
        }

        // review 2026-11-26 nit I3c: the ISO fast path of valueOf(String), read from the buffer without building a
        // String, as LocalDateType/LocalTimeType do. It runs only on a region inside cbuf, so a bad region still fails
        // below with the IndexOutOfBoundsException subclass it threw before. Text it accepts is neither a null/sysTime
        // keyword nor millis (it has '-' at index 4 and 'T' at 10), and the char[] helpers mirror the String ones, so
        // the value is the one valueOf(String.valueOf(cbuf, offset, length)) returns; anything else falls through.
        if (length >= 16 && offset >= 0 && offset <= cbuf.length - length && cbuf[offset + 10] == 'T') {
            final LocalDate date = LocalDateType.parseIsoLocalDate(cbuf, offset);
            final LocalTime time = date == null ? null : LocalTimeType.parseIsoLocalTime(cbuf, offset + 11, offset + length, false);

            if (time != null) {
                return LocalDateTime.of(date, time);
            }
        }

        if (isPossibleMillis(cbuf, offset, length)) {
            try {
                return LocalDateTime.ofInstant(Instant.ofEpochMilli(parseLong(cbuf, offset, length)), DEFAULT_ZONE_ID);
            } catch (final NumberFormatException | ArithmeticException e) {
                // ignore;
            }
        }

        return valueOf(String.valueOf(cbuf, offset, length));
    }

    /**
     * Retrieves a LocalDateTime value from a ResultSet at the specified column index.
     * This method provides robust database-to-Java type conversion with fallback support
     * for databases that don't natively support Java 8 time types.
     *
     * First attempts to get the value as a LocalDateTime object directly. If that fails,
     * falls back to retrieving it as a Timestamp and converting it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LocalDateTime> type = TypeFactory.getType(LocalDateTime.class);
     * try (ResultSet rs = stmt.executeQuery()) {
     *     if (rs.next()) {
     *         LocalDateTime dt = type.get(rs, 1);
     *     }
     * }
     * }</pre>
     *
     * @param rs The ResultSet containing the data
     * @param columnIndex The column index (1-based) to retrieve the value from
     * @return The LocalDateTime value from the ResultSet, or {@code null} if the database value is NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fallback fails.
     */
    @Override
    public LocalDateTime get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        try {
            return rs.getObject(columnIndex, LocalDateTime.class);
        } catch (final SQLException e) {
            final Timestamp ts = rs.getTimestamp(columnIndex);

            return ts == null ? null : ts.toLocalDateTime();
        }
    }

    /**
     * Retrieves a LocalDateTime value from a ResultSet using the specified column name.
     * This method provides robust database-to-Java type conversion by column name with fallback support.
     *
     * First attempts to get the value as a LocalDateTime object directly. If that fails,
     * falls back to retrieving it as a Timestamp and converting it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LocalDateTime> type = TypeFactory.getType(LocalDateTime.class);
     * try (ResultSet rs = stmt.executeQuery()) {
     *     if (rs.next()) {
     *         LocalDateTime dt = type.get(rs, "created_at");
     *     }
     * }
     * }</pre>
     *
     * @param rs The ResultSet containing the data
     * @param columnName the column label (or name if no label was specified) to retrieve the value from
     * @return The LocalDateTime value from the ResultSet, or {@code null} if the database value is NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fallback fails.
     */
    @Override
    public LocalDateTime get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        try {
            return rs.getObject(columnName, LocalDateTime.class);
        } catch (final SQLException e) {
            final Timestamp ts = rs.getTimestamp(columnName);

            return ts == null ? null : ts.toLocalDateTime();
        }
    }

    /**
     * Sets a LocalDateTime parameter in a PreparedStatement at the specified position.
     * This method provides robust Java-to-database type conversion with fallback support
     * for databases that don't natively support Java 8 time types.
     *
     * First attempts to set the value as a LocalDateTime object directly. If that fails,
     * falls back to setting it as a Timestamp.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LocalDateTime> type = TypeFactory.getType(LocalDateTime.class);
     * LocalDateTime dt = LocalDateTime.now();
     * try (PreparedStatement stmt = conn.prepareStatement("INSERT INTO events (timestamp) VALUES (?)")) {
     *     type.set(stmt, 1, dt);
     *     stmt.executeUpdate();
     * }
     * }</pre>
     *
     * @param statement The PreparedStatement to set the parameter on
     * @param columnIndex The parameter index (1-based) to set
     * @param x The LocalDateTime value to set, or {@code null} to set SQL NULL
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fallback fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final LocalDateTime x) throws NullPointerException, SQLException {
        try {
            statement.setObject(columnIndex, x);
        } catch (final SQLException e) {
            statement.setTimestamp(columnIndex, x == null ? null : Timestamp.valueOf(x));
        }
    }

    /**
     * Sets a LocalDateTime parameter in a CallableStatement using the specified parameter name.
     * This method provides robust Java-to-database type conversion for stored procedures
     * with fallback support for databases that don't natively support Java 8 time types.
     *
     * First attempts to set the value as a LocalDateTime object directly. If that fails,
     * falls back to setting it as a Timestamp.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<LocalDateTime> type = TypeFactory.getType(LocalDateTime.class);
     * LocalDateTime dt = LocalDateTime.now();
     * try (CallableStatement stmt = conn.prepareCall("{call log_event(?)}")) {
     *     type.set(stmt, "event_time", dt);
     *     stmt.execute();
     * }
     * }</pre>
     *
     * @param statement The CallableStatement to set the parameter on
     * @param parameterName The name of the parameter to set
     * @param x The LocalDateTime value to set, or {@code null} to set SQL NULL
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fallback fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final LocalDateTime x) throws NullPointerException, SQLException {
        try {
            statement.setObject(parameterName, x);
        } catch (final SQLException e) {
            statement.setTimestamp(parameterName, x == null ? null : Timestamp.valueOf(x));
        }
    }
}
