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
 * Type handler for {@link java.time.ZonedDateTime} instances.
 * Supports ISO 8601 text and epoch milliseconds. JDBC writes store the instant as a
 * {@link Timestamp}, which discards the region ID.
 *
 * <p>Epoch milliseconds and JDBC timestamps use the system default zone captured when
 * {@link AbstractTemporalType} was initialized. {@link Instant} inputs use UTC, and
 * {@link java.util.Calendar} inputs supply their own zone when available.</p>
 *
 * <p><b>Supported Input Formats:</b></p>
 * <ul>
 *   <li>ISO 8601 date-time with 'Z' suffix (e.g., "2023-10-15T10:30:00Z")</li>
 *   <li>ISO 8601 timestamp with milliseconds (e.g., "2023-10-15T10:30:00.123Z")</li>
 *   <li>Standard ZonedDateTime string format</li>
 *   <li>Epoch milliseconds as numeric string</li>
 *   <li>{@code "sysTime"} or {@code "SYS_TIME"} keyword (case-insensitive) for current time</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Get the ZonedDateTime type handler
 * Type<ZonedDateTime> type = TypeFactory.getType(ZonedDateTime.class);
 *
 * // Convert string to ZonedDateTime
 * ZonedDateTime zdt = type.valueOf("2023-10-15T10:30:00Z");
 *
 * // Convert from epoch milliseconds
 * ZonedDateTime fromEpoch = type.valueOf(1697364600000L);
 *
 * // Get current time
 * ZonedDateTime now = type.valueOf("SYS_TIME");
 *
 * // Convert to ZonedDateTime's standard text form (including a region zone when present)
 * String str = type.stringOf(zdt);
 *
 * // Use with PreparedStatement
 * type.set(preparedStatement, 1, zdt);
 *
 * // Retrieve from ResultSet
 * ZonedDateTime result = type.get(resultSet, "event_time");
 * }</pre>
 *
 * @see java.time.ZonedDateTime
 * @see AbstractTemporalType
 */
public class ZonedDateTimeType extends AbstractTemporalType<ZonedDateTime> {

    /**
     * The type name identifier for {@link ZonedDateTime} type, equal to the simple class name
     * {@code "ZonedDateTime"}.
     */
    public static final String ZONED_DATE_TIME = ZonedDateTime.class.getSimpleName();

    /**
     * Constructs a ZonedDateTimeType instance.
     * This constructor is package-private and should only be called by TypeFactory.
     */
    ZonedDateTimeType() {
        super(ZONED_DATE_TIME);
    }

    /**
     * Returns the Class object representing the ZonedDateTime class.
     * <p>
     * This method returns {@code ZonedDateTime.class}, which is the Class object for the
     * {@link java.time.ZonedDateTime} class that this type handles.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<ZonedDateTime> type = TypeFactory.getType(ZonedDateTime.class);
     * Class<ZonedDateTime> clazz = type.javaType();   // Returns ZonedDateTime.class
     * }</pre>
     *
     * @return the Class object for ZonedDateTime.class
     */
    @Override
    public Class<ZonedDateTime> javaType() {
        return ZonedDateTime.class;
    }

    /**
     * Converts a ZonedDateTime instance to its string representation.
     * <p>
     * This method uses the standard {@link ZonedDateTime#toString()} representation, including both
     * the UTC offset and the region zone ID when one is present (for example,
     * {@code "2023-10-15T10:30:45+02:00[Europe/Paris]"}). If the input is {@code null}, this method
     * returns {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ZonedDateTime zdt = ZonedDateTime.now();
     * String str = type.stringOf(zdt);   // e.g. "2023-10-15T10:30:45+02:00[Europe/Paris]"
     * }</pre>
     *
     * <p>The text includes the local date-time, offset and any region ID. When zone rules
     * are unchanged, {@link #valueOf(String)} restores the same local time and instant.</p>
     *
     * @param x the ZonedDateTime instance to convert to string
     * @return the ISO 8601 string representation, or {@code null} if the input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final ZonedDateTime x) {
        return (x == null) ? null : x.toString();
    }

    /**
     * Converts an object to a ZonedDateTime instance.
     * <p>
     * This method handles conversion from:
     * </p>
     * <ul>
     *   <li>{@link ZonedDateTime} - returned unchanged</li>
     *   <li>{@link OffsetDateTime} - converted via {@link OffsetDateTime#toZonedDateTime()}</li>
     *   <li>{@link Instant} - converted via {@link ZonedDateTime#ofInstant(Instant, java.time.ZoneId)} with {@link ZoneOffset#UTC}</li>
     *   <li>{@link Number} or {@link java.util.Date} supplies epoch milliseconds in the default zone. Fractions truncate toward zero.</li>
     *   <li>{@link java.util.Calendar} - interpreted as epoch milliseconds in the calendar's own
     *       {@linkplain java.util.Calendar#getTimeZone() time zone} (the default zone if it has none), so the zone the
     *       caller supplied survives the conversion</li>
     *   <li>Other non-null objects - converted to a string and parsed according to supported date/time formats</li>
     *   <li>{@code null} - returns {@code null}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ZonedDateTime zdt1 = type.valueOf(1697364600000L);          // From epoch milliseconds
     * ZonedDateTime zdt2 = type.valueOf("2023-10-15T10:30:00Z");  // From string
     * }</pre>
     *
     * <p>SQL Timestamp inputs preserve nanoseconds in the default zone.</p>
     *
     * @param obj the object to convert to ZonedDateTime
     * @return a ZonedDateTime instance, or {@code null} if the input is {@code null} or converts to an empty or
     *         literal {@code "null"} (case-insensitive) string
     * @throws IllegalArgumentException if the number is non-finite or outside the {@code long} range,
     *         or the input is a non-lenient calendar containing invalid field values.
     * @throws java.time.DateTimeException if the input is a {@code Calendar} whose {@code TimeZone} has an unrepresentable zone ID,
     *         or a temporal value outside the {@code ZonedDateTime} range.
     * @throws DateTimeParseException if the text representation is neither a supported millisecond value nor a valid
     *         ISO-8601 {@code ZonedDateTime} (see {@link #valueOf(String)}).
     */
    @MayReturnNull
    @Override
    public ZonedDateTime valueOf(final Object obj) throws IllegalArgumentException, DateTimeParseException {
        if (obj == null) {
            return null;
        } else if (obj instanceof ZonedDateTime zonedDateTime) {
            return zonedDateTime;
        } else if (obj instanceof OffsetDateTime offsetDateTime) {
            // An OffsetDateTime used to take the text route below (toString() -> valueOf(String)). Convert it directly:
            // the same local date-time and offset (the offset becomes the zone) without formatting and re-parsing, and
            // without depending on the parser accepting every toString() form (a whole-minute value drops ":00").
            return offsetDateTime.toZonedDateTime();
        } else if (obj instanceof Instant instant) {
            return ZonedDateTime.ofInstant(instant, ZoneOffset.UTC);
        } else if (obj instanceof Number num) {
            return ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMillis(num)), DEFAULT_ZONE_ID);
        } else if (obj instanceof Timestamp timestamp) {
            return ZonedDateTime.ofInstant(timestamp.toInstant(), DEFAULT_ZONE_ID);
        } else if (obj instanceof java.util.Date date) {
            return ZonedDateTime.ofInstant(Instant.ofEpochMilli(date.getTime()), DEFAULT_ZONE_ID);
        } else if (obj instanceof java.util.Calendar cal) {
            // Keep the zone the caller attached to the Calendar - this type exists to carry one. Matches
            // GregorianCalendar.toZonedDateTime() for every Calendar subclass, not just Gregorian.
            final java.util.TimeZone tz = cal.getTimeZone();

            return ZonedDateTime.ofInstant(Instant.ofEpochMilli(cal.getTimeInMillis()), tz == null ? DEFAULT_ZONE_ID : tz.toZoneId());
        }

        return valueOf(N.stringOf(obj));
    }

    /**
     * Converts a string to a ZonedDateTime instance.
     * <p>
     * This method handles several input formats:
     * </p>
     * <ul>
     *   <li>{@code null}, empty string, or the literal "null" returns {@code null}</li>
     *   <li>{@code "sysTime"} or {@code "SYS_TIME"} (case-insensitive) returns the current ZonedDateTime</li>
     *   <li>A decimal {@code long} with more than four characters, counting an optional leading sign,
     *       represents epoch milliseconds in the captured {@link #DEFAULT_ZONE_ID}. Only ASCII digits are accepted.
     *       For example, {@code "-2024"} is a millisecond count and {@code "2024"} is rejected.</li>
     *   <li>Canonical {@code yyyy-MM-dd'T'HH:mm:ss[.fraction]Z} strings (years {@code 0000..9999}) are parsed directly</li>
     *   <li>Any other value is parsed with the default {@link ZonedDateTime#parse(CharSequence)} parser</li>
     * </ul>
     * Invalid calendar values ({@code 2023-02-30}, {@code 2023-04-31}, {@code 2023-02-29}, {@code 24:00}) are
     * rejected on every path, the direct canonical {@code 'Z'} form included.
     *
     * <p>Every string produced by {@link ZonedDateTime#toString()} can be parsed back into an equivalent value,
     * including:</p>
     * <ul>
     *   <li>the seconds-omitted form (e.g. {@code "2023-10-15T10:30Z"})</li>
     *   <li>fractional seconds with up to nine digits (e.g. {@code "2023-10-15T10:30:45.123456789Z"})</li>
     *   <li>numeric UTC offsets, with optional offset-seconds (e.g. {@code "2023-10-15T10:30:45+05:30:15"})</li>
     *   <li>the region-zone suffix (e.g. {@code "2023-10-15T10:30:45-07:00[America/Los_Angeles]"}), whose
     *       {@link java.time.ZoneId} is preserved</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ZonedDateTime zdt1 = type.valueOf("2023-10-15T10:30:00Z");  // ISO 8601 format
     * ZonedDateTime zdt2 = type.valueOf("SYS_TIME");              // Current time
     *
     * // Round-trips the output of ZonedDateTime.toString(), region zone included
     * ZonedDateTime src = ZonedDateTime.now(ZoneId.of("America/Los_Angeles"));
     * ZonedDateTime copy = type.valueOf(src.toString());          // equal to src
     * }</pre>
     *
     * @param str the string to convert to ZonedDateTime
     * @return a ZonedDateTime instance, or {@code null} if the string is {@code null}, empty, or the literal "null"
     * @throws DateTimeParseException if a nonempty value other than a null or system-time token
     *         cannot be parsed as epoch milliseconds or an ISO-8601 {@code ZonedDateTime}
     * @see #valueOf(Object)
     * @see #stringOf(ZonedDateTime)
     */
    @MayReturnNull
    @Override
    public ZonedDateTime valueOf(final String str) throws DateTimeParseException {
        if (isNullDateTime(str)) {
            return null; // NOSONAR
        }

        if (isSysTime(str)) {
            return ZonedDateTime.now();
        }

        final Instant epoch = tryEpochMillis(str);
        if (epoch != null) {
            return ZonedDateTime.ofInstant(epoch, DEFAULT_ZONE_ID);
        }

        final LocalDateTime utc = tryIsoDateTime(str, true);

        return utc == null ? ZonedDateTime.parse(str) : ZonedDateTime.of(utc, ZoneOffset.UTC);
    }

    /**
     * Converts a character array to a ZonedDateTime instance.
     * <p>
     * This method first checks for more than four characters consisting of an optional sign followed only by
     * ASCII decimal digits. If found, it creates a ZonedDateTime from that epoch-millisecond value; hexadecimal
     * prefixes and type suffixes are not accepted. Canonical {@code yyyy-MM-dd'T'HH:mm:ss[.fraction]Z} regions are
     * parsed directly from {@code cbuf}; otherwise, it converts the character array to a string and
     * delegates to {@link #valueOf(String)}, so both overloads give the same answer for the same text.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = "1697364600000".toCharArray();
     * ZonedDateTime zdt = type.valueOf(chars, 0, chars.length);   // From epoch millis
     * }</pre>
     *
     * @param cbuf the character array containing the date/time representation
     * @param offset the starting position in the character array
     * @param length the number of characters to process
     * @return a ZonedDateTime instance, or {@code null} if the input is {@code null}, empty, or the literal {@code "null"} (case-insensitive)
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns {@code null} without reading.
     * @throws DateTimeParseException if the text is neither a millisecond number nor a valid ISO-8601 representation
     *         (see {@link #valueOf(String)}), including numeric text outside the {@code long} range
     */
    @MayReturnNull
    @Override
    public ZonedDateTime valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, DateTimeParseException {
        if ((cbuf == null) || (length == 0)) {
            return null; // NOSONAR
        }

        final Instant epoch = tryEpochMillis(cbuf, offset, length);
        if (epoch != null) {
            return ZonedDateTime.ofInstant(epoch, DEFAULT_ZONE_ID);
        }

        final LocalDateTime utc = tryIsoDateTime(cbuf, offset, length, true);

        return utc == null ? valueOf(String.valueOf(cbuf, offset, length)) : ZonedDateTime.of(utc, ZoneOffset.UTC);
    }

    /**
     * Retrieves a ZonedDateTime value from a ResultSet at the specified column index.
     * <p>
     * This method reads a Timestamp value from the ResultSet and converts it to a
     * ZonedDateTime in the zone captured by {@link #DEFAULT_ZONE_ID}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ZonedDateTime zdt = type.get(resultSet, 1);
     * // Retrieves timestamp from first column as ZonedDateTime
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) of the timestamp value
     * @return the ZonedDateTime value, or {@code null} if the database value is NULL
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the column index is invalid
     */
    @Override
    public ZonedDateTime get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final Timestamp ts = rs.getTimestamp(columnIndex);

        return ts == null ? null : ZonedDateTime.ofInstant(ts.toInstant(), DEFAULT_ZONE_ID);
    }

    /**
     * Retrieves a ZonedDateTime value from a ResultSet using the specified column label.
     * <p>
     * This method reads a Timestamp value from the ResultSet and converts it to a
     * ZonedDateTime in the zone captured by {@link #DEFAULT_ZONE_ID}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ZonedDateTime zdt = type.get(resultSet, "created_date");
     * // Retrieves timestamp from the "created_date" column
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label of the column containing the timestamp value
     * @return the ZonedDateTime value, or {@code null} if the database value is NULL
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the column label is invalid
     */
    @Override
    public ZonedDateTime get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final Timestamp ts = rs.getTimestamp(columnName);

        return ts == null ? null : ZonedDateTime.ofInstant(ts.toInstant(), DEFAULT_ZONE_ID);
    }

    /**
     * Sets a ZonedDateTime value in a PreparedStatement at the specified parameter index.
     * <p>
     * This method converts the ZonedDateTime to a Timestamp and sets it in the
     * PreparedStatement. If the ZonedDateTime is {@code null}, a NULL value is set.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ZonedDateTime zdt = ZonedDateTime.now();
     * type.set(preparedStatement, 1, zdt);   // Sets timestamp at first parameter
     * }</pre>
     *
     * @param statement the PreparedStatement to set the value in
     * @param columnIndex the parameter index (1-based) where to set the value
     * @param x the ZonedDateTime value to set, or {@code null} for SQL NULL
     * @throws IllegalArgumentException if the whole-second base or final epoch-millisecond value overflows
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the parameter index is invalid
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final ZonedDateTime x)
            throws IllegalArgumentException, NullPointerException, SQLException {
        statement.setTimestamp(columnIndex, x == null ? null : Utils.toTimestamp(x.toInstant()));
    }

    /**
     * Sets a ZonedDateTime value in a CallableStatement using the specified parameter name.
     * <p>
     * This method converts the ZonedDateTime to a Timestamp and sets it in the
     * CallableStatement. If the ZonedDateTime is {@code null}, a NULL value is set.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ZonedDateTime zdt = ZonedDateTime.now();
     * type.set(callableStatement, "created_date", zdt);   // Sets timestamp parameter
     * }</pre>
     *
     * @param statement the CallableStatement to set the value in
     * @param parameterName the name of the parameter where to set the value
     * @param x the ZonedDateTime value to set, or {@code null} for SQL NULL
     * @throws IllegalArgumentException if the whole-second base or final epoch-millisecond value overflows
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the parameter name is invalid
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final ZonedDateTime x)
            throws IllegalArgumentException, NullPointerException, SQLException {
        statement.setTimestamp(parameterName, x == null ? null : Utils.toTimestamp(x.toInstant()));
    }

    /**
     * Appends the string representation of a ZonedDateTime to an Appendable.
     * <p>
     * This method appends the value returned by {@link ZonedDateTime#toString()} to the provided
     * Appendable. If the ZonedDateTime is {@code null}, it appends the string {@code "null"}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringBuilder sb = new StringBuilder();
     * type.appendTo(sb, ZonedDateTime.now());   // Appends formatted date/time
     * }</pre>
     *
     * @param appendable the Appendable to write to
     * @param x the ZonedDateTime value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if appending the formatted date/time text or null literal to {@code appendable} fails
     */
    @Override
    public void appendTo(final Appendable appendable, final ZonedDateTime x) throws NullPointerException, IOException {
        super.appendTo(appendable, x);
    }

    /**
     * Writes the date-time in the configured format.
     * <ul>
     *   <li>{@code LONG} (the configuration default) writes unquoted epoch milliseconds.</li>
     *   <li>{@code ISO_8601_DATE_TIME} writes whole seconds. {@code ISO_8601_TIMESTAMP} writes
     *       exactly three fractional digits. Both retain the full offset and omit the region ID.</li>
     *   <li>A null configuration or format writes {@link #stringOf(ZonedDateTime)} at full precision,
     *       including the region ID when present.</li>
     * </ul>
     * Text uses the configured quotation character. A null value writes the unquoted literal {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
     * JsonSerConfig config = JsonSerConfig.create();
     * try {
     *     type.serializeTo(writer, ZonedDateTime.now(), config);   // Writes epoch milliseconds by default
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param writer the CharacterWriter to write to
     * @param x the ZonedDateTime value to write
     * @param config the serialization configuration controlling format and quoting; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the selected date/time representation, quotation marks or null literal to {@code writer} fails
     * @throws ArithmeticException if the LONG format is selected and the epoch-millisecond value overflows a long
     */
    @SuppressWarnings("null")
    @Override
    public void serializeTo(final CharacterWriter writer, final ZonedDateTime x, final JsonXmlSerConfig<?> config)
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
