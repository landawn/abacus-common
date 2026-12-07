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
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;

import javax.xml.datatype.XMLGregorianCalendar;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Dates;
import com.landawn.abacus.util.N;

/**
 * Type handler for {@link javax.xml.datatype.XMLGregorianCalendar} instances.
 * <p>
 * This class provides conversion between XMLGregorianCalendar objects and their string representations,
 * supporting various date/time formats including ISO 8601 and epoch milliseconds. It also handles
 * database operations for storing and retrieving XMLGregorianCalendar values as JDBC Timestamps.
 * </p>
 *
 * <p><b>Supported Formats:</b></p>
 * <ul>
 *   <li>ISO 8601 date-time format</li>
 *   <li>ISO 8601 timestamp format</li>
 *   <li>Epoch milliseconds (LONG format)</li>
 *   <li>{@code "sysTime"} or {@code "SYS_TIME"} keyword (case-insensitive) for current time</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Get the XMLGregorianCalendar type handler
 * Type<XMLGregorianCalendar> type = TypeFactory.getType(XMLGregorianCalendar.class);
 *
 * // Convert string to XMLGregorianCalendar
 * XMLGregorianCalendar cal = type.valueOf("2023-10-15T10:30:00");
 *
 * // Get current time
 * XMLGregorianCalendar now = type.valueOf("SYS_TIME");
 *
 * // Convert to string
 * String str = type.stringOf(cal);
 *
 * // Use with PreparedStatement
 * type.set(preparedStatement, 1, cal);
 *
 * // Retrieve from ResultSet
 * XMLGregorianCalendar result = type.get(resultSet, "created_date");
 * }</pre>
 *
 * @see javax.xml.datatype.XMLGregorianCalendar
 * @see com.landawn.abacus.util.Dates
 * @see AbstractType
 */
public class XMLGregorianCalendarType extends AbstractType<XMLGregorianCalendar> {

    /**
     * The type name identifier for {@link XMLGregorianCalendar} type, equal to the simple class name
     * {@code "XMLGregorianCalendar"}.
     */
    public static final String XML_GREGORIAN_CALENDAR = XMLGregorianCalendar.class.getSimpleName();

    /**
     * Constructs an XMLGregorianCalendarType instance.
     * This constructor is package-private and should only be called by TypeFactory.
     */
    XMLGregorianCalendarType() {
        super(XML_GREGORIAN_CALENDAR);
    }

    /**
     * Returns the Class object representing the XMLGregorianCalendar class.
     * <p>
     * This method returns {@code XMLGregorianCalendar.class}, which is the Class object for the
     * {@link javax.xml.datatype.XMLGregorianCalendar} class that this type handles.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<XMLGregorianCalendar> type = TypeFactory.getType(XMLGregorianCalendar.class);
     * Class<XMLGregorianCalendar> clazz = type.javaType();   // Returns XMLGregorianCalendar.class
     * }</pre>
     *
     * @return the Class object for XMLGregorianCalendar.class
     */
    @Override
    public Class<XMLGregorianCalendar> javaType() {
        return XMLGregorianCalendar.class;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * XML Schema date/time lexical values contain no CSV delimiters, quotation characters, or line breaks.
     *
     * @return {@code false}
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Converts an arbitrary object to an {@link XMLGregorianCalendar} instance.
     * Supported conversions:
     * <ul>
     *   <li>{@code null}: returns {@code null}</li>
     *   <li>{@link XMLGregorianCalendar}: returns a defensive {@link XMLGregorianCalendar#clone() clone} preserving all fields, precision, and timezone</li>
     *   <li>{@link Number}: its {@link Number#longValue()} is taken as milliseconds since the Unix epoch in the default
     *       time zone, so a fractional value is truncated toward zero and a value outside the {@code long} range wraps</li>
     *   <li>{@link java.util.Date} (including {@link Timestamp}): converted via {@link Dates#createXMLGregorianCalendar(java.util.Date)}, preserving millisecond/nanosecond precision</li>
     *   <li>{@link java.util.Calendar}: converted via {@link Dates#createXMLGregorianCalendar(java.util.Calendar)}</li>
     *   <li>Any other type: converted to its string representation and parsed via {@link #valueOf(String)}</li>
     * </ul>
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@link XMLGregorianCalendar} representing the input value, or {@code null} if {@code obj} is {@code null}
     *         or converts to an empty or literal {@code "null"} (case-insensitive) string
     * @throws IllegalArgumentException if the input cannot be converted to a valid {@code XMLGregorianCalendar}
     */
    @MayReturnNull
    @Override
    public XMLGregorianCalendar valueOf(final Object obj) throws IllegalArgumentException {
        if (obj == null) {
            return null;
        } else if (obj instanceof XMLGregorianCalendar xgc) {
            return (XMLGregorianCalendar) xgc.clone();
        } else if (obj instanceof Number num) {
            return Dates.createXMLGregorianCalendar(num.longValue());
        } else if (obj instanceof java.util.Date date) {
            return Dates.createXMLGregorianCalendar(date);
        } else if (obj instanceof java.util.Calendar cal) {
            return Dates.createXMLGregorianCalendar(cal);
        }

        return valueOf(N.stringOf(obj));
    }

    /**
     * Converts a string to an XMLGregorianCalendar instance.
     * <p>
     * This method handles several input formats:
     * </p>
     * <ul>
     *   <li>null, empty, or the literal {@code "null"} string returns null</li>
     *   <li>{@code "sysTime"} or {@code "SYS_TIME"} (case-insensitive) returns the current time as XMLGregorianCalendar</li>
     *   <li>Standard date/time strings are parsed using the Dates utility</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XMLGregorianCalendar cal1 = type.valueOf("2023-10-15T10:30:00");
     * XMLGregorianCalendar cal2 = type.valueOf("SYS_TIME");   // Current time
     * }</pre>
     *
     * <p>This method accepts the complete XML Schema date-time representation produced by {@code stringOf},
     * including its fractional seconds (through nanosecond precision) and a defined numeric timezone, and
     * reconstructs an XML-equal value through {@link Dates#parseToXMLGregorianCalendar(String)}. A complete
     * value with an undefined timezone is instead resolved in the live default timezone, following the
     * instant-producing {@code Dates} parsing contract, so its parsed result has a defined numeric offset and is
     * not XML-equal to the zone-undefined source. Use
     * {@link javax.xml.datatype.DatatypeFactory#newXMLGregorianCalendar(String)} when exact XML lexical
     * reconstruction (including an undefined timezone), partial calendar values, leap seconds, or fractions finer
     * than nanoseconds is required. Purely numeric input (possible epoch milliseconds) is converted via
     * {@code Dates.createXMLGregorianCalendar(long)}.</p>
     *
     * @param str the string to convert to XMLGregorianCalendar
     * @return an XMLGregorianCalendar instance, or {@code null} if the string is {@code null}, empty, or the literal {@code "null"} (case-insensitive)
     * @throws IllegalArgumentException if the string cannot be parsed as a valid date/time, or if numeric input
     *         resolves, in the default time zone, to an offset that is not a whole number of minutes within
     *         {@code -14:00..+14:00} (an {@code XMLGregorianCalendar} cannot carry such an offset; this affects
     *         pre-1900 instants in zones whose historical local mean time offset has a seconds part)
     * @see #valueOf(Object)
     * @see #stringOf(XMLGregorianCalendar)
     */
    @MayReturnNull
    @Override
    public XMLGregorianCalendar valueOf(final String str) throws IllegalArgumentException {
        if (isNullDateTime(str)) {
            return null; // NOSONAR
        }

        if (isSysTime(str)) {
            return Dates.currentXMLGregorianCalendar();
        }

        if (isPossibleMillis(str)) {
            try {
                return Dates.createXMLGregorianCalendar(Long.parseLong(str));
            } catch (final NumberFormatException e) {
                // not a pure long after all; fall through to formatted parsing
            }
        }

        return Dates.parseToXMLGregorianCalendar(str);
    }

    /**
     * Converts a character array to an XMLGregorianCalendar instance.
     * <p>
     * This method first checks for more than four characters consisting of an optional sign followed only by
     * ASCII decimal digits. If found, it creates an XMLGregorianCalendar from that epoch-millisecond value;
     * hexadecimal prefixes and type suffixes are not accepted. Otherwise, it converts the character array to a string
     * and delegates to {@link #valueOf(String)}, so both overloads give the same answer for the same text.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = "1697364600000".toCharArray();
     * XMLGregorianCalendar cal = type.valueOf(chars, 0, chars.length);   // From epoch millis
     * }</pre>
     *
     * @param cbuf the character array containing the date/time representation
     * @param offset the starting position in the character array
     * @param length the number of characters to process
     * @return an XMLGregorianCalendar instance, or {@code null} if the input is {@code null}, empty, or the literal {@code "null"} (case-insensitive)
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns {@code null} without reading.
     * @throws IllegalArgumentException if the text is not a recognized date-time or numeric form (see
     *         {@link #valueOf(String)}, including its default-zone offset restriction on numeric input), or if
     *         numeric text lies outside the {@code long} range
     */
    @MayReturnNull
    @Override
    public XMLGregorianCalendar valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, IllegalArgumentException {
        if ((cbuf == null) || (length == 0)) {
            return null; // NOSONAR
        }

        // Check the entire token for decimal digits and an optional leading sign: parseLong(char[]) also
        // accepts suffixes and some hexadecimal forms. Rejected syntax and numeric overflow fall through
        // to valueOf(String), preserving the String overload's parsing and exception behavior.
        if (isPossibleMillis(cbuf, offset, length)) {
            try {
                return Dates.createXMLGregorianCalendar(parseLong(cbuf, offset, length));
            } catch (final NumberFormatException | ArithmeticException e) {
                // ignore;
            }
        }

        return valueOf(String.valueOf(cbuf, offset, length));
    }

    /**
     * Converts an XMLGregorianCalendar instance to its string representation.
     * <p>
     * This method uses the Dates utility to format the XMLGregorianCalendar to a string.
     * If the input is {@code null}, this method returns {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XMLGregorianCalendar cal = Dates.currentXMLGregorianCalendar();
     * String str = type.stringOf(cal);   // Returns formatted date/time string
     * }</pre>
     *
     * <p>The returned value is the XML Schema lexical representation supplied by
     * {@link Dates#format(XMLGregorianCalendar)}. It preserves the calendar's fields, fractional scale, and numeric
     * timezone, including for partial XML Schema values. For a complete ordinary date-time with a defined numeric
     * timezone and at most nanosecond precision, {@code valueOf(stringOf(value))} is XML-equal to {@code value}.
     * A complete value with an undefined timezone, partial values, leap seconds, and finer fractions remain
     * lossless in the returned text but require an XML lexical parser such as
     * {@link javax.xml.datatype.DatatypeFactory#newXMLGregorianCalendar(String)} for XML-equal reconstruction;
     * {@code valueOf} resolves a zone-undefined complete date-time in the live default timezone.</p>
     *
     * @param x the XMLGregorianCalendar instance to convert to string
     * @return the string representation of the XMLGregorianCalendar, or {@code null} if the input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final XMLGregorianCalendar x) {
        return (x == null) ? null : Dates.format(x);
    }

    /**
     * Retrieves an XMLGregorianCalendar value from a ResultSet at the specified column index.
     * <p>
     * This method reads a Timestamp value from the ResultSet and converts it to an
     * XMLGregorianCalendar using the Dates utility's default-zone conversion, preserving nanoseconds.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XMLGregorianCalendar cal = type.get(resultSet, 1);
     * // Retrieves timestamp from first column as XMLGregorianCalendar
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) of the timestamp value
     * @return the XMLGregorianCalendar value, or {@code null} if the database value is NULL
     * @throws IllegalArgumentException if the default time zone's offset at the retrieved timestamp cannot be represented by an {@code XMLGregorianCalendar}
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the column index is invalid
     */
    @Override
    public XMLGregorianCalendar get(final ResultSet rs, final int columnIndex) throws IllegalArgumentException, NullPointerException, SQLException {
        final Timestamp ts = rs.getTimestamp(columnIndex);
        return ts == null ? null : toXMLGregorianCalendar(ts);
    }

    /**
     * Retrieves an XMLGregorianCalendar value from a ResultSet using the specified column label.
     * <p>
     * This method reads a Timestamp value from the ResultSet and converts it to an
     * XMLGregorianCalendar using the Dates utility's default-zone conversion, preserving nanoseconds.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XMLGregorianCalendar cal = type.get(resultSet, "created_date");
     * // Retrieves timestamp from the "created_date" column
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label of the column containing the timestamp value
     * @return the XMLGregorianCalendar value, or {@code null} if the database value is NULL
     * @throws IllegalArgumentException if the default time zone's offset at the retrieved timestamp cannot be represented by an {@code XMLGregorianCalendar}
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the column label is invalid
     */
    @Override
    public XMLGregorianCalendar get(final ResultSet rs, final String columnName) throws IllegalArgumentException, NullPointerException, SQLException {
        final Timestamp ts = rs.getTimestamp(columnName);
        return ts == null ? null : toXMLGregorianCalendar(ts);
    }

    /**
     * Sets an XMLGregorianCalendar value in a PreparedStatement at the specified parameter index.
     * <p>
     * This method converts the XMLGregorianCalendar to a Timestamp and sets it in the
     * PreparedStatement, preserving nanoseconds. Fractions finer than nanoseconds are truncated.
     * Calendar fields are resolved by {@link XMLGregorianCalendar#toGregorianCalendar()}; an undefined
     * timezone uses the JVM default timezone at conversion time, so changing that default can change the stored instant.
     * If the XMLGregorianCalendar is {@code null}, a NULL value is set.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XMLGregorianCalendar cal = Dates.currentXMLGregorianCalendar();
     * type.set(preparedStatement, 1, cal);   // Sets timestamp at first parameter
     * }</pre>
     *
     * @param statement the PreparedStatement to set the value in
     * @param columnIndex the parameter index (1-based) where to set the value
     * @param x the XMLGregorianCalendar value to set, or {@code null} for SQL NULL
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the parameter index is invalid
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final XMLGregorianCalendar x) throws NullPointerException, SQLException {
        statement.setTimestamp(columnIndex, (x == null) ? null : toTimestamp(x));
    }

    /**
     * Sets an XMLGregorianCalendar value in a CallableStatement using the specified parameter name.
     * <p>
     * This method converts the XMLGregorianCalendar to a Timestamp and sets it in the
     * CallableStatement, preserving nanoseconds. Fractions finer than nanoseconds are truncated.
     * Calendar fields are resolved by {@link XMLGregorianCalendar#toGregorianCalendar()}; an undefined
     * timezone uses the JVM default timezone at conversion time, so changing that default can change the stored instant.
     * If the XMLGregorianCalendar is {@code null}, a NULL value is set.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XMLGregorianCalendar cal = Dates.currentXMLGregorianCalendar();
     * type.set(callableStatement, "created_date", cal);   // Sets timestamp parameter
     * }</pre>
     *
     * @param statement the CallableStatement to set the value in
     * @param parameterName the name of the parameter where to set the value
     * @param x the XMLGregorianCalendar value to set, or {@code null} for SQL NULL
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the parameter name is invalid
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final XMLGregorianCalendar x) throws NullPointerException, SQLException {
        statement.setTimestamp(parameterName, (x == null) ? null : toTimestamp(x));
    }

    /**
     * Converts a JDBC timestamp using the default-zone calendar fields, retaining nanosecond precision.
     *
     * @param timestamp the non-null JDBC value
     * @return a new XML calendar retaining nanosecond precision
     */
    private static XMLGregorianCalendar toXMLGregorianCalendar(final Timestamp timestamp) {
        return Dates.createXMLGregorianCalendar(timestamp);
    }

    /**
     * Resolves XML calendar fields and timezone through {@code GregorianCalendar}, then restores
     * sub-millisecond precision; fractions finer than nanoseconds are truncated.
     *
     * @param calendar the non-null XML value, which is left unchanged
     * @return a new JDBC timestamp for the resolved instant
     */
    private static Timestamp toTimestamp(final XMLGregorianCalendar calendar) {
        final Timestamp result = Dates.createTimestamp(calendar.toGregorianCalendar());
        final BigDecimal fraction = calendar.getFractionalSecond();

        if (fraction != null) {
            // Keep GregorianCalendar's field/default-zone resolution; add only the sub-millisecond part it discarded.
            result.setNanos(result.getNanos() + fraction.movePointRight(9).intValue() % 1_000_000);
        }

        return result;
    }

    /**
     * Appends the string representation of an XMLGregorianCalendar to an Appendable.
     * <p>
     * This method formats the XMLGregorianCalendar and appends it to the provided Appendable.
     * If the XMLGregorianCalendar is {@code null}, it appends the string "null".
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringBuilder sb = new StringBuilder();
     * type.appendTo(sb, xmlGregorianCalendar);   // Appends formatted date/time
     * }</pre>
     *
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} produces the JSON/XML
     * serialized form (applying string quotation and character escaping per the serialization config) and is used by the
     * JSON/XML serializers.
     *
     * @param appendable the Appendable to write to
     * @param x the XMLGregorianCalendar value to append
     * @throws NullPointerException if {@code x} and {@code appendable} are both null
     * @throws IOException if appending the null literal fails
     * @throws IllegalArgumentException if {@code x} is non-null and {@code appendable} is null
     * @throws IllegalStateException if the fields of {@code x} do not form a valid XML Schema date/time type
     * @throws UncheckedIOException if appending the XML lexical representation of a non-null value fails
     * @implNote
     * For a non-null value this method appends exactly the same XML lexical text as {@link #stringOf(XMLGregorianCalendar)}.
     * For {@code null}, it appends the literal {@code "null"}, whereas {@code stringOf(null)} returns {@code null}.
     * The inverse-parsing limitations for partial values, leap seconds, fine fractions, and undefined timezones are
     * described by {@link #stringOf(XMLGregorianCalendar)}.
     */
    @Override
    public void appendTo(final Appendable appendable, final XMLGregorianCalendar x)
            throws NullPointerException, IOException, IllegalArgumentException, IllegalStateException, UncheckedIOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            Dates.formatTo(x, null, null, appendable);
        }
    }

    /**
     * Writes the character representation of an XMLGregorianCalendar to a CharacterWriter.
     * <p>
     * This method handles different date/time formats based on the provided configuration:
     * </p>
     * <ul>
     *   <li>{@code config} is {@code null} or its date-time format is {@code null}: uses the default date format</li>
     *   <li>{@link DateTimeFormat#LONG LONG}: writes the epoch milliseconds</li>
     *   <li>{@link DateTimeFormat#ISO_8601_DATE_TIME ISO_8601_DATE_TIME}: writes in ISO 8601 date-time format</li>
     *   <li>{@link DateTimeFormat#ISO_8601_TIMESTAMP ISO_8601_TIMESTAMP}: writes in ISO 8601 timestamp format</li>
     * </ul>
     * <p>
     * The output may be quoted based on the configuration settings (quoting is suppressed for the
     * {@link DateTimeFormat#LONG LONG} format). A quoted value is formatted before anything is written, so a value
     * that cannot be formatted leaves the writer unchanged.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
     * JsonSerConfig config = JsonSerConfig.create();
     * try {
     *     type.serializeTo(writer, xmlGregorianCalendar, config);   // Writes formatted date/time
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes the serialized form of {@code x} to the
     * {@code CharacterWriter}, applying string quotation and character escaping according to the supplied serialization
     * config (a {@code null} config means no surrounding quotation). It is the streaming counterpart of {@code stringOf}
     * and is invoked by the JSON/XML serializers.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML (quoted and escaped),
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the CharacterWriter to write to
     * @param x the XMLGregorianCalendar value to write
     * @param config the serialization configuration controlling format and quoting
     * @throws NullPointerException if {@code writer} is null when writing the null literal, a quotation mark or the LONG representation
     * @throws IOException if directly writing the null literal, a quotation mark or the LONG representation fails
     * @throws IllegalArgumentException if {@code writer} is null when formatting a non-null value without quotation, or an explicit ISO format
     *         cannot represent the value's year
     * @throws IllegalStateException if the default format is selected and the fields of {@code x} do not form a valid XML Schema date/time type
     * @throws UncheckedIOException if writing the formatted text of a non-null value fails
     */
    @SuppressWarnings("null")
    @Override
    public void serializeTo(final CharacterWriter writer, final XMLGregorianCalendar x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, IllegalArgumentException, IllegalStateException, UncheckedIOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            final boolean isQuote = (config != null) && (config.getStringQuotation() != 0) && (config.getDateTimeFormat() != DateTimeFormat.LONG);

            if (isQuote) {
                // Fix (review 2026-11-26): format before writing the opening quotation, as InstantType.serializeTo does,
                // so an IllegalArgumentException (ISO year outside 0001-9999) or IllegalStateException (invalid field set)
                // no longer leaves a dangling quotation mark in the writer.
                final DateTimeFormat dateTimeFormat = config.getDateTimeFormat();
                final String text;

                if (dateTimeFormat == null) {
                    text = Dates.format(x, null, null);
                } else {
                    switch (dateTimeFormat) {
                        case ISO_8601_DATE_TIME:
                            text = Dates.format(x, Dates.ISO_8601_DATE_TIME_FORMAT, null);

                            break;

                        case ISO_8601_TIMESTAMP:
                            text = Dates.format(x, Dates.ISO_8601_TIMESTAMP_FORMAT, null);

                            break;

                        default:
                            throw new RuntimeException("Unsupported DateTimeFormat: " + dateTimeFormat);
                    }
                }

                writer.write(config.getStringQuotation());

                try {
                    writer.write(text);
                } catch (final IOException e) {
                    // the text used to be appended through Dates.formatTo, which reports write failures this way
                    throw new UncheckedIOException(e);
                }

                writer.write(config.getStringQuotation());

                return;
            }

            if ((config == null) || (config.getDateTimeFormat() == null)) {
                Dates.formatTo(x, null, null, writer);
            } else {
                switch (config.getDateTimeFormat()) {
                    case LONG:
                        writer.write(x.toGregorianCalendar().getTimeInMillis());

                        break;

                    case ISO_8601_DATE_TIME:
                        Dates.formatTo(x, Dates.ISO_8601_DATE_TIME_FORMAT, null, writer);

                        break;

                    case ISO_8601_TIMESTAMP:
                        Dates.formatTo(x, Dates.ISO_8601_TIMESTAMP_FORMAT, null, writer);

                        break;

                    default:
                        throw new RuntimeException("Unsupported DateTimeFormat: " + config.getDateTimeFormat());
                }
            }
        }
    }
}
