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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.function.LongFunction;

import org.joda.time.base.AbstractInstant;
import org.joda.time.chrono.ISOChronology;
import org.joda.time.format.DateTimeFormatter;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Dates;

/**
 * The abstract base class for Joda-Time instant types in the type system.
 * <p>
 * This class provides common functionality for handling Joda-Time instant-based types
 * (such as {@code org.joda.time.DateTime} and {@code org.joda.time.Instant}),
 * including serialization, deserialization, and output formatting operations.
 * It uses pre-configured {@link org.joda.time.format.DateTimeFormatter}s for
 * ISO 8601 date-time and timestamp formats.
 * </p>
 *
 * @param <T> the specific Joda-Time instant subtype (e.g., {@link org.joda.time.DateTime},
 *            {@link org.joda.time.Instant})
 */
public abstract class AbstractJodaDateTimeType<T extends AbstractInstant> extends AbstractType<T> {

    /**
     * Parses and prints UTC wall time with the ISO chronology. The pattern contains a literal
     * {@code Z}. Pinning the chronology prevents a Buddhist calendar year from appearing in
     * text that readers interpret as an ISO year.
     */
    protected static final DateTimeFormatter jodaISO8601DateTimeFT = org.joda.time.format.DateTimeFormat.forPattern(Dates.ISO_8601_DATE_TIME_FORMAT)
            .withChronology(ISOChronology.getInstanceUTC());

    /** Pre-configured Joda {@code DateTimeFormatter} for ISO 8601 timestamp format */
    protected static final DateTimeFormatter jodaISO8601TimestampFT = org.joda.time.format.DateTimeFormat.forPattern(Dates.ISO_8601_TIMESTAMP_FORMAT)
            .withChronology(ISOChronology.getInstanceUTC());

    /**
     * Constructs an {@code AbstractJodaDateTimeType} with the specified type name.
     *
     * @param typeName the name of the Joda DateTime type (e.g., "DateTime", "Instant")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractJodaDateTimeType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    // Parse UTC wall time into milliseconds. The target constructor then applies its own
    // zone without creating an intermediate UTC DateTime.
    static long parseDateTimeMillis(final String text) {
        if (isPossibleMillis(text)) {
            try {
                return Long.parseLong(text);
            } catch (final NumberFormatException e) {
                // Report overflow through the same formatted-date fallback as the char[] path.
            }
        }

        final int len = text.length();
        if ((len == 20 || len == 24) && (text.charAt(len - 1) == 'Z' || text.charAt(len - 1) == 'z')) {
            final LocalDateTime utc = AbstractTemporalType.tryIsoDateTime(text, true);
            if (utc != null) {
                return utc.toInstant(ZoneOffset.UTC).toEpochMilli();
            }

            try {
                // Joda accepts lowercase t/z and year 0000. Other 20/24-character forms,
                // including compact numeric offsets, still need the general timestamp parser.
                return (len == 20 ? jodaISO8601DateTimeFT : jodaISO8601TimestampFT).parseMillis(text);
            } catch (final IllegalArgumentException e) {
                // The fixed format rejected this Z-suffixed text.
            }
        }

        return Dates.parseToTimestamp(text).getTime();
    }

    final T parseJodaDateTime(final char[] cbuf, final int offset, final int length, final LongFunction<T> fromMillis) {
        // Limit this path to the two fixed UTC formats. Longer fractions and other
        // offsets have different acceptance rules in the general timestamp parser.
        if (cbuf != null && (length == 20 || length == 24)) {
            final LocalDateTime utc = AbstractTemporalType.tryIsoDateTime(cbuf, offset, length, true);
            if (utc != null) {
                return fromMillis.apply(utc.toInstant(ZoneOffset.UTC).toEpochMilli());
            }
        }

        return parseDateTime(cbuf, offset, length, fromMillis);
    }

    /**
     * Returns {@code true} because this type represents a Joda {@code DateTime} type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isJodaDateTime() {
        return true;
    }

    /**
     * Returns {@code true} because Joda {@code DateTime} types are comparable based on
     * their millisecond instant values.
     *
     * @return {@code true}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Returns {@code false} because Joda {@code DateTime} values do not require quoting in CSV format.
     *
     * @return {@code false}
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Converts a Joda {@code DateTime} value to its string representation.
     * <p>
     * Uses the ISO 8601 timestamp format for consistent serialization. The text is always the UTC wall time of the
     * instant in the ISO chronology, whatever zone or chronology the value carries: a {@code DateTime} in a
     * {@code BuddhistChronology} prints its ISO (Gregorian) year, not its Buddhist year.
     * </p>
     *
     * <p>Unlike the {@code java.util.Date}/{@code Calendar} handlers, no year-range check is applied here: an instant
     * outside Common Era years 0001 through 9999 is printed as is, for example {@code "10000-01-01T00:00:00.000Z"},
     * {@code "292278994-08-17T07:12:55.807Z"} or {@code "-0001-01-01T00:00:00.000Z"}. Text whose year has more than
     * four digits or a leading {@code '-'} is rejected by this handler's inverse parser ({@link #valueOf(String)}),
     * so it does not round-trip through this handler. Year {@code 0000} is the one out-of-range
     * value that does: {@code "0000-12-31T23:59:59.999Z"} is read back at the same instant here (Joda accepts year
     * zero), although the {@code Date}/{@code Calendar} handlers reject it.</p>
     *
     * @param x the Joda {@code DateTime} instant value to convert
     * @return the ISO 8601 timestamp string representation, or {@code null} if input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final T x) {
        return x == null ? null : jodaISO8601TimestampFT.print(x.getMillis());
    }

    /**
     * Appends the string representation of a Joda {@code DateTime} value to an {@code Appendable}.
     * <p>
     * Writes {@code "null"} if the value is {@code null}, otherwise writes the ISO 8601 timestamp format.
     * </p>
     *
     * @param appendable the {@code Appendable} to write to
     * @param x the Joda {@code DateTime} instant value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if appending the value to {@code appendable} fails
     */
    @Override
    public void appendTo(final Appendable appendable, final T x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            jodaISO8601TimestampFT.printTo(appendable, x.getMillis());
        }
    }

    /**
     * Writes a Joda {@code DateTime} value to a {@code CharacterWriter} with optional configuration.
     * <p>
     * The output format depends on the configuration:
     * </p>
     * <ul>
     *   <li>{@link DateTimeFormat#LONG} - writes the time in milliseconds since epoch</li>
     *   <li>{@link DateTimeFormat#ISO_8601_DATE_TIME} - writes ISO 8601 date-time format</li>
     *   <li>{@link DateTimeFormat#ISO_8601_TIMESTAMP} - writes ISO 8601 timestamp format</li>
     *   <li>Default - uses ISO 8601 timestamp format</li>
     * </ul>
     * <p>
     * String quotation is applied based on configuration unless using {@code LONG} format.
     * Both ISO formats use UTC and the ISO chronology. A mutable value's instant is read once before writing.
     * </p>
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the Joda {@code DateTime} instant value to write
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the serialized value to {@code writer} fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        Objects.requireNonNull(writer);

        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
            return;
        }

        // Writing the opening quote can flush to user code that mutates a MutableDateTime.
        final long millis = x.getMillis();
        final DateTimeFormat format = config == null ? null : config.getDateTimeFormat();
        if (format == DateTimeFormat.LONG) {
            writer.write(millis);
            return;
        }

        final DateTimeFormatter formatter = format == DateTimeFormat.ISO_8601_DATE_TIME ? jodaISO8601DateTimeFT : jodaISO8601TimestampFT;
        final char quote = config == null ? 0 : config.getStringQuotation();
        if (quote != 0) {
            writer.write(quote);
        }

        formatter.printTo(writer, millis);

        if (quote != 0) {
            writer.write(quote);
        }
    }
}
