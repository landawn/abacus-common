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
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Objects;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.N;

/**
 * Type handler for {@link OffsetDateTime} objects, providing serialization, deserialization,
 * and database interaction capabilities for date-time values with timezone offset information.
 * This handler supports multiple date-time formats including ISO-8601 and epoch milliseconds.
 *
 * <p>Epoch milliseconds and JDBC timestamps use the system default zone captured when
 * {@link AbstractTemporalType} was initialized. {@link Instant} inputs use UTC, and
 * {@link java.util.Calendar} inputs supply their own zone when available.</p>
 */
public class OffsetDateTimeType extends AbstractTemporalType<OffsetDateTime> {

    /** The type name constant for OffsetDateTime type identification, equal to {@code "OffsetDateTime"}. */
    public static final String OFFSET_DATE_TIME = OffsetDateTime.class.getSimpleName();

    /**
     * Package-private constructor for OffsetDateTimeType.
     * This constructor is called by the TypeFactory to create OffsetDateTime type instances.
     */
    OffsetDateTimeType() {
        super(OFFSET_DATE_TIME);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * @return the {@link OffsetDateTime} class object
     */
    @Override
    public Class<OffsetDateTime> javaType() {
        return OffsetDateTime.class;
    }

    /**
     * Converts an {@link OffsetDateTime} object to its ISO-8601 timestamp string representation.
     * Uses {@link OffsetDateTime#toString()}, preserving nanoseconds and the full UTC offset,
     * including an offset expressed in seconds.
     *
     * <p>The result round-trips through {@link #valueOf(String)}, including the full UTC offset.</p>
     *
     * @param x the OffsetDateTime object to convert
     * @return the full-precision ISO-8601 formatted string, or {@code null} if the input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OffsetDateTime x) {
        return (x == null) ? null : x.toString();
    }

    /**
     * Converts an object to an {@link OffsetDateTime}.
     * An {@code OffsetDateTime} is returned unchanged, and a {@link ZonedDateTime} is converted via
     * {@link ZonedDateTime#toOffsetDateTime()}. An {@link Instant} is converted directly with offset {@code Z} (UTC), and a
     * {@link Number} or {@link java.util.Date} is converted from epoch milliseconds in the default zone. Fractional milliseconds truncate toward zero. A
     * {@link java.util.Calendar} is converted
     * from epoch milliseconds in the calendar's own {@linkplain java.util.Calendar#getTimeZone() time zone}
     * (the default zone if it has none), so the offset the caller supplied survives the conversion. Any
     * other non-null object is converted to a string and parsed by {@link #valueOf(String)}.
     * {@link Timestamp} inputs preserve nanoseconds when converted in the default zone.
     *
     * @param obj the object to convert
     * @return the OffsetDateTime value, or {@code null} for null, empty text or the case-insensitive literal {@code "null"}
     * @throws IllegalArgumentException if the number is non-finite or outside the {@code long} range,
     *         or the input is a non-lenient calendar containing invalid field values.
     * @throws java.time.DateTimeException if the input is a {@code Calendar} whose {@code TimeZone} has an unrepresentable zone ID,
     *         or a temporal value outside the {@code OffsetDateTime} range.
     * @throws DateTimeParseException if the text representation is neither a supported millisecond value nor a valid
     *         ISO-8601 {@code OffsetDateTime} (see {@link #valueOf(String)}).
     */
    @MayReturnNull
    @Override
    public OffsetDateTime valueOf(final Object obj) throws IllegalArgumentException, DateTimeParseException {
        if (obj == null) {
            return null;
        } else if (obj instanceof OffsetDateTime offsetDateTime) {
            return offsetDateTime;
        } else if (obj instanceof ZonedDateTime zonedDateTime) {
            return zonedDateTime.toOffsetDateTime();
        } else if (obj instanceof Instant instant) {
            // Owner decision 2026-11-28 (do not change): UTC, so the result equals r162's (which parsed instant.toString(),
            // offset Z); the default zone, as for the epoch-millisecond Number/Date inputs below, was tried and rolled back.
            return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
        } else if (obj instanceof Number num) {
            return OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMillis(num)), DEFAULT_ZONE_ID);
        } else if (obj instanceof Timestamp timestamp) {
            return OffsetDateTime.ofInstant(timestamp.toInstant(), DEFAULT_ZONE_ID);
        } else if (obj instanceof java.util.Date date) {
            return OffsetDateTime.ofInstant(Instant.ofEpochMilli(date.getTime()), DEFAULT_ZONE_ID);
        } else if (obj instanceof java.util.Calendar cal) {
            // Keep the zone the caller attached to the Calendar - this type exists to carry its offset. Matches
            // GregorianCalendar.toZonedDateTime().toOffsetDateTime() for every Calendar subclass, not just Gregorian.
            final java.util.TimeZone tz = cal.getTimeZone();

            return OffsetDateTime.ofInstant(Instant.ofEpochMilli(cal.getTimeInMillis()), tz == null ? DEFAULT_ZONE_ID : tz.toZoneId());
        }

        return valueOf(N.stringOf(obj));
    }

    /**
     * Converts a string representation to an {@link OffsetDateTime} object.
     * Supports multiple formats:
     * <ul>
     *   <li>{@code null}, empty string, or the literal {@code "null"} (case-insensitive) returns {@code null}</li>
     *   <li>{@code "sysTime"} or {@code "SYS_TIME"} (case-insensitive) returns the current {@code OffsetDateTime}</li>
     *   <li>A decimal {@code long} with more than four characters, counting an optional leading sign,
     *       represents epoch milliseconds in the captured {@link #DEFAULT_ZONE_ID}. Only ASCII digits are accepted.
     *       For example, {@code "-2024"} is a millisecond count and {@code "2024"} is rejected.</li>
     *   <li>Canonical {@code yyyy-MM-dd'T'HH:mm:ss[.fraction]Z} strings (years {@code 0000..9999}): parsed directly</li>
     *   <li>Any other value is parsed with the default {@link OffsetDateTime#parse(CharSequence)} parser</li>
     * </ul>
     * Invalid calendar values ({@code 2023-02-30}, {@code 2023-04-31}, {@code 2023-02-29}, {@code 24:00}) are
     * rejected on every path, the direct canonical {@code 'Z'} form included.
     *
     * <p>Every string produced by {@link OffsetDateTime#toString()} can be parsed back into an equivalent value,
     * including:</p>
     * <ul>
     *   <li>the seconds-omitted form (e.g. {@code "2023-10-15T10:30Z"})</li>
     *   <li>fractional seconds with up to nine digits (e.g. {@code "2023-10-15T10:30:45.123456789Z"})</li>
     *   <li>numeric UTC offsets, with optional offset-seconds (e.g. {@code "2023-10-15T10:30:45+05:30:15"})</li>
     * </ul>
     *
     * @param str the string to parse
     * @return the parsed OffsetDateTime, or {@code null} if the input is {@code null} or represents a {@code null} date-time
     * @throws DateTimeParseException if a nonempty value other than a null or system-time token
     *         cannot be parsed as epoch milliseconds or an ISO-8601 {@code OffsetDateTime}
     * @see #valueOf(Object)
     * @see #stringOf(OffsetDateTime)
     */
    @MayReturnNull
    @Override
    public OffsetDateTime valueOf(final String str) throws DateTimeParseException {
        if (isNullDateTime(str)) {
            return null; // NOSONAR
        }

        if (isSysTime(str)) {
            return OffsetDateTime.now();
        }

        final Instant epoch = tryEpochMillis(str);
        if (epoch != null) {
            return OffsetDateTime.ofInstant(epoch, DEFAULT_ZONE_ID);
        }

        final LocalDateTime utc = tryIsoDateTime(str, true);

        return utc == null ? OffsetDateTime.parse(str) : OffsetDateTime.of(utc, ZoneOffset.UTC);
    }

    /**
     * Converts a character array to an {@link OffsetDateTime} object.
     * This method first checks for more than four characters consisting of an optional sign followed only by
     * ASCII decimal digits. If found, it creates an OffsetDateTime from that epoch-millisecond value;
     * hexadecimal prefixes and type suffixes are not accepted. Canonical {@code yyyy-MM-dd'T'HH:mm:ss[.fraction]Z}
     * regions are parsed directly from {@code cbuf}; otherwise, it converts the character array to a string and delegates to
     * {@link #valueOf(String)}, so both overloads give the same answer for the same text.
     *
     * @param cbuf the character array containing the date-time string
     * @param offset the offset in the array where the date-time string starts
     * @param length the length of the date-time string
     * @return the parsed OffsetDateTime, or {@code null} if the input is {@code null} or empty
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns {@code null} without reading.
     * @throws DateTimeParseException if the text is neither a millisecond number nor a valid ISO-8601 representation
     *         (see {@link #valueOf(String)}), including numeric text outside the {@code long} range
     */
    @MayReturnNull
    @Override
    public OffsetDateTime valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, DateTimeParseException {
        if ((cbuf == null) || (length == 0)) {
            return null; // NOSONAR
        }

        final Instant epoch = tryEpochMillis(cbuf, offset, length);
        if (epoch != null) {
            return OffsetDateTime.ofInstant(epoch, DEFAULT_ZONE_ID);
        }

        final LocalDateTime utc = tryIsoDateTime(cbuf, offset, length, true);

        return utc == null ? valueOf(String.valueOf(cbuf, offset, length)) : OffsetDateTime.of(utc, ZoneOffset.UTC);
    }

    /**
     * Retrieves an {@link OffsetDateTime} value from a ResultSet at the specified column index.
     * The timestamp from the database is converted to OffsetDateTime using the default zone ID.
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an OffsetDateTime representing the timestamp, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the columnIndex is invalid
     */
    @Override
    public OffsetDateTime get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final Timestamp ts = rs.getTimestamp(columnIndex);

        return ts == null ? null : OffsetDateTime.ofInstant(ts.toInstant(), DEFAULT_ZONE_ID);
    }

    /**
     * Retrieves an {@link OffsetDateTime} value from a ResultSet using the specified column label.
     * The timestamp from the database is converted to OffsetDateTime using the default zone ID.
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an OffsetDateTime representing the timestamp, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the columnName is invalid
     */
    @Override
    public OffsetDateTime get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final Timestamp ts = rs.getTimestamp(columnName);

        return ts == null ? null : OffsetDateTime.ofInstant(ts.toInstant(), DEFAULT_ZONE_ID);
    }

    /**
     * Sets a parameter in a PreparedStatement to an {@link OffsetDateTime} value.
     * The OffsetDateTime is converted to a Timestamp for database storage.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the OffsetDateTime value to set, or {@code null} to set SQL NULL
     * @throws IllegalArgumentException if the whole-second base or final epoch-millisecond value overflows
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the columnIndex is invalid
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OffsetDateTime x)
            throws IllegalArgumentException, NullPointerException, SQLException {
        statement.setTimestamp(columnIndex, x == null ? null : Utils.toTimestamp(x.toInstant()));
    }

    /**
     * Sets a named parameter in a CallableStatement to an {@link OffsetDateTime} value.
     * The OffsetDateTime is converted to a Timestamp for database storage.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OffsetDateTime value to set, or {@code null} to set SQL NULL
     * @throws IllegalArgumentException if the whole-second base or final epoch-millisecond value overflows
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the parameterName is invalid
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OffsetDateTime x)
            throws IllegalArgumentException, NullPointerException, SQLException {
        statement.setTimestamp(parameterName, x == null ? null : Utils.toTimestamp(x.toInstant()));
    }

    /**
     * Appends {@link #stringOf(OffsetDateTime)} at full precision without quotation marks.
     * A null reference appends the literal {@code null}.
     *
     * @param appendable the Appendable to write to
     * @param x the OffsetDateTime value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if appending the formatted date/time text or null literal to {@code appendable} fails
     */
    @Override
    public void appendTo(final Appendable appendable, final OffsetDateTime x) throws NullPointerException, IOException {
        super.appendTo(appendable, x);
    }

    /**
     * Writes the character representation of an {@link OffsetDateTime} to a CharacterWriter.
     * The format depends on the serialization configuration:
     * <ul>
     *   <li>{@code LONG}: epoch milliseconds written as a numeric value</li>
     *   <li>{@code ISO_8601_DATE_TIME}: ISO offset date-time at whole-second precision</li>
     *   <li>{@code ISO_8601_TIMESTAMP}: ISO offset date-time at exactly millisecond precision</li>
     *   <li>Default ({@code null} config or {@code null} format): same as {@link #stringOf(OffsetDateTime)}</li>
     * </ul>
     * When the format is not {@code LONG} and the config specifies a string quotation character,
     * the formatted value is wrapped in that quotation character.
     * The parser configuration defaults to {@code LONG}. Set its date-time format to {@code null}
     * to preserve nanoseconds. Both fixed-precision ISO formats retain the full UTC offset,
     * including seconds.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OffsetDateTime value to write; if {@code null}, writes the literal {@code "null"}
     * @param config the serialization configuration specifying format and quoting; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the selected date/time representation, quotation marks or null literal to {@code writer} fails
     * @throws ArithmeticException if the LONG format is selected and the epoch-millisecond value overflows a long
     */
    @SuppressWarnings("null")
    @Override
    public void serializeTo(final CharacterWriter writer, final OffsetDateTime x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, ArithmeticException {
        Objects.requireNonNull(writer);

        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            final DateTimeFormat format = config == null ? null : config.getDateTimeFormat();
            if (format == null) {
                super.serializeTo(writer, x, config);
            } else if (format == DateTimeFormat.LONG) {
                writer.write(x.toInstant().toEpochMilli());
            } else {
                writeIsoOffset(writer, x.toLocalDateTime(), x.getOffset(), format, config.getStringQuotation());
            }
        }
    }
}
