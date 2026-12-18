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

import org.joda.time.Instant;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Dates;

/**
 * Type handler for Joda-Time {@link org.joda.time.Instant} objects.
 * <p>
 * This class provides serialization, deserialization, and database access for
 * {@code Instant} instances. It supports multiple string formats including ISO-8601,
 * numeric milliseconds, and maps to the database via {@link java.sql.Timestamp}.
 *
 * @see org.joda.time.Instant
 * @see AbstractJodaDateTimeType
 */
public class JodaInstantType extends AbstractJodaDateTimeType<Instant> {

    /**
     * The type name constant for Joda-Time {@link Instant} type identification, equal to
     * {@code "JodaInstant"} &mdash; deliberately <i>not</i> the simple class name, so that this type
     * does not collide with the registered name of {@code java.time.Instant}.
     */
    public static final String INSTANT = "JodaInstant";

    /**
     * Package-private constructor for JodaInstantType.
     * This constructor is called by the TypeFactory to create Joda Instant type instances.
     */
    JodaInstantType() {
        super(INSTANT);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code org.joda.time.Instant.class}
     */
    @Override
    public Class<Instant> javaType() {
        return Instant.class;
    }

    /**
     * Serializes a Joda {@link Instant} to its ISO-8601 timestamp string representation.
     * Uses millisecond precision in the format {@code "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"}
     * (e.g., {@code "2021-01-01T10:30:00.123Z"}).
     *
     * <p>Unlike the {@code java.util.Date}/{@code Calendar} handlers, no year-range check is applied here: an instant
     * outside Common Era years 0001 through 9999 is printed as is, for example {@code "10000-01-01T00:00:00.000Z"} or
     * {@code "-0001-01-01T00:00:00.000Z"}. Text whose year has more than four digits or a leading {@code '-'} is
     * rejected by this handler's inverse parser ({@link #valueOf(String)}), so it does not round-trip through this handler. Year {@code 0000} is the one out-of-range value that does:
     * {@code "0000-12-31T23:59:59.999Z"} is read back at the same instant here (Joda accepts year zero), although the
     * {@code Date}/{@code Calendar} handlers reject it.</p>
     *
     * @param x the {@link Instant} to serialize; may be {@code null}
     * @return the ISO-8601 timestamp string, or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Instant x) {
        return super.stringOf(x);
    }

    /**
     * Converts an arbitrary object to a Joda {@link Instant} instance.
     * Supported conversions:
     * <ul>
     *   <li>{@link Number} supplies epoch milliseconds. Fractions truncate toward zero.</li>
     *   <li>{@link java.util.Date} (including its SQL subclasses): converted from its epoch-millisecond value, so
     *       the milliseconds are kept</li>
     *   <li>{@link Instant}: returned unchanged</li>
     *   <li>Other {@link org.joda.time.ReadableInstant} (such as {@code DateTime} and {@code MutableDateTime}) and
     *       {@link java.util.Calendar}: converted from their epoch-millisecond value</li>
     *   <li>{@link java.time.Instant}, {@link java.time.OffsetDateTime} and {@link java.time.ZonedDateTime}
     *       supply the epoch millisecond containing the instant.</li>
     *   <li>{@code null}: returns {@code null}</li>
     *   <li>Any other type: converted to its string form by its own type handler, then parsed via {@link #valueOf(String)}</li>
     * </ul>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a Joda {@link Instant} representing the input value, or {@code null} if {@code obj} is {@code null}
     * @throws IllegalArgumentException if the number is non-finite, the epoch milliseconds overflow a {@code long}, the date/time representation
     *         is unsupported, or a non-lenient calendar contains invalid fields.
     */
    @MayReturnNull
    @Override
    public Instant valueOf(final Object obj) throws IllegalArgumentException {
        if (obj instanceof Number num) {
            return Instant.ofEpochMilli(epochMillis(num));
        } else if (obj instanceof java.util.Date) {
            // Not through the text form: a plain java.util.Date is formatted at second precision, which would drop
            // the milliseconds (and a short Number such as 1234 would be rejected as ambiguous date text).
            return Instant.ofEpochMilli(((java.util.Date) obj).getTime());
        } else if (obj instanceof Instant instant) {
            return instant;
        } else if (obj instanceof org.joda.time.ReadableInstant readableInstant) {
            return Instant.ofEpochMilli(readableInstant.getMillis());
        } else if (obj instanceof java.util.Calendar cal) {
            return Instant.ofEpochMilli(cal.getTimeInMillis());
        } else if (obj instanceof java.time.Instant ji) {
            return Instant.ofEpochMilli(Utils.toEpochMilli(ji, obj));
        } else if (obj instanceof java.time.OffsetDateTime odt) {
            return Instant.ofEpochMilli(Utils.toEpochMilli(odt.toInstant(), obj));
        } else if (obj instanceof java.time.ZonedDateTime zdt) {
            return Instant.ofEpochMilli(Utils.toEpochMilli(zdt.toInstant(), obj));
        }

        return obj == null ? null : super.valueOf(obj);
    }

    /**
     * Converts a string representation to a Joda {@link Instant} instance.
     * <ul>
     *   <li>{@code null} or null-datetime strings: returns {@code null}</li>
     *   <li>{@code "sysTime"} or {@code "SYS_TIME"} (case-insensitive): returns {@link Instant#now()}</li>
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
     *
     * @param str the string to parse; may be {@code null} or empty
     * @return the parsed {@link Instant}, or {@code null} if {@code str} is {@code null} or a null-datetime string
     * @throws IllegalArgumentException if the string format is not recognized, including numeric text outside the
     *         {@code long} range
     * @see #valueOf(Object)
     * @see #stringOf(Instant)
     */
    @MayReturnNull
    @Override
    public Instant valueOf(final String str) throws IllegalArgumentException {
        if (isNullDateTime(str)) {
            return null; // NOSONAR
        }

        if (isSysTime(str)) {
            return Instant.now();
        }

        return Instant.ofEpochMilli(parseDateTimeMillis(str));
    }

    /**
     * Converts a region of a character array to a Joda {@link Instant} instance.
     * The handler reads decimal epoch values longer than four characters and the two
     * canonical UTC formats directly from the array. Other text uses {@link #valueOf(String)}.
     *
     * @param cbuf   the character array containing the value; may be {@code null}
     * @param offset the index of the first character to use
     * @param length    the number of characters to use
     * @return the parsed Joda instant, or {@code null} if {@code cbuf} is {@code null} or {@code length} is {@code 0}
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns {@code null} without reading.
     * @throws IllegalArgumentException if the text is not a recognized date-time or numeric form (see
     *         {@link #valueOf(String)}), including numeric text outside the {@code long} range
     */
    @MayReturnNull
    @Override
    public Instant valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, IllegalArgumentException {
        return parseJodaDateTime(cbuf, offset, length, Instant::ofEpochMilli);
    }

    /**
     * Retrieves a Joda {@link Instant} value from a {@link ResultSet} at the specified column index.
     * The column is read as a {@link java.sql.Timestamp} and converted via
     * {@link Instant#ofEpochMilli(long)}.
     *
     * @param rs          the {@link ResultSet} to read from
     * @param columnIndex the 1-based column index
     * @return a Joda {@link Instant} from the column, or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the column index is invalid
     */
    @Override
    public Instant get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final Timestamp ts = rs.getTimestamp(columnIndex);

        return ts == null ? null : Instant.ofEpochMilli(ts.getTime());
    }

    /**
     * Retrieves a Joda {@link Instant} value from a {@link ResultSet} using the specified column label.
     * The column is read as a {@link java.sql.Timestamp} and converted via
     * {@link Instant#ofEpochMilli(long)}.
     *
     * @param rs         the {@link ResultSet} to read from
     * @param columnName the label of the column to retrieve
     * @return a Joda {@link Instant} from the column, or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the column label is not found
     */
    @Override
    public Instant get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final Timestamp ts = rs.getTimestamp(columnName);

        return ts == null ? null : Instant.ofEpochMilli(ts.getTime());
    }

    /**
     * Sets a Joda {@link Instant} value as a parameter in a {@link PreparedStatement}.
     * The {@link Instant} is converted to a {@link java.sql.Timestamp}.
     * A {@code null} value sets SQL {@code NULL}.
     *
     * @param statement        the {@link PreparedStatement} in which to set the parameter
     * @param columnIndex the 1-based parameter index
     * @param x           the Joda {@link Instant} to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the parameter index is invalid
     * @throws IllegalArgumentException if the instant is outside the JDBC timestamp range
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Instant x) throws NullPointerException, SQLException {
        statement.setTimestamp(columnIndex, x == null ? null : Utils.toTimestamp(x.getMillis()));
    }

    /**
     * Sets a Joda {@link Instant} value as a named parameter in a {@link CallableStatement}.
     * The {@link Instant} is converted to a {@link java.sql.Timestamp}.
     * A {@code null} value sets SQL {@code NULL}.
     *
     * @param statement          the {@link CallableStatement} in which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x             the Joda {@link Instant} to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the parameter name is not found
     * @throws IllegalArgumentException if the instant is outside the JDBC timestamp range
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Instant x) throws NullPointerException, SQLException {
        statement.setTimestamp(parameterName, x == null ? null : Utils.toTimestamp(x.getMillis()));
    }

    /**
     * Appends the string representation of a Joda {@link Instant} to an {@link Appendable}.
     * Uses the ISO-8601 timestamp format (e.g., {@code "2021-01-01T10:30:00.123Z"}).
     * If {@code x} is {@code null}, the literal {@code null} is appended.
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the Joda {@link Instant} to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if appending the formatted date/time text or null literal to {@code appendable} fails
     */
    @Override
    public void appendTo(final Appendable appendable, final Instant x) throws NullPointerException, IOException {
        super.appendTo(appendable, x);
    }

    /**
     * Writes a Joda {@link Instant} value to a {@link CharacterWriter}.
     * The output format depends on the serialization configuration:
     * <ul>
     *   <li>{@code LONG}: writes epoch milliseconds as an unquoted number</li>
     *   <li>{@code ISO_8601_DATE_TIME}: writes in {@code "yyyy-MM-dd'T'HH:mm:ss'Z'"} format</li>
     *   <li>{@code ISO_8601_TIMESTAMP}: writes in {@code "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"} format</li>
     *   <li>No config / {@code null} format: writes in {@code "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"} format</li>
     * </ul>
     * Non-{@code LONG} formats are quoted when {@code config} specifies a string quotation character.
     * If {@code x} is {@code null}, the literal {@code null} is written.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the Joda {@link Instant} to write; may be {@code null}
     * @param config the serialization configuration; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the selected date/time representation, quotation marks or null literal to {@code writer} fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Instant x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        super.serializeTo(writer, x, config);
    }
}
