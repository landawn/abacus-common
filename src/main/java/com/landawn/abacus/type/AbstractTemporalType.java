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
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.Temporal;

import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Throwables;

/**
 * The abstract base class for temporal type handling in the type system.
 * <p>
 * This class provides the foundation for date/time types that implement the {@link Temporal} interface,
 * including shared formatters and configuration for temporal serialization/deserialization.
 * </p>
 *
 * @param <T> the specific temporal type that extends {@link java.time.temporal.Temporal}
 */
public abstract class AbstractTemporalType<T extends Temporal> extends AbstractType<T> {

    /**
     * The system default zone captured when this class was initialized.
     * Subclasses that use it for epoch conversions keep that zone even after
     * {@link java.util.TimeZone#setDefault(java.util.TimeZone)} changes the JVM default.
     */
    protected static final ZoneId DEFAULT_ZONE_ID = ZoneId.systemDefault();

    // Preserve the driver's original diagnostic if both the JDBC 4.2 call and its legacy fallback fail.
    static <R> R jdbcFallback(final SQLException original, final Throwables.Supplier<R, SQLException> fallback) throws SQLException {
        try {
            return fallback.get();
        } catch (final SQLException | RuntimeException failure) {
            if (failure != original) {
                failure.addSuppressed(original);
            }
            throw failure;
        }
    }

    static void bindFallback(final SQLException original, final Throwables.Runnable<SQLException> fallback) throws SQLException {
        jdbcFallback(original, () -> {
            fallback.run();
            return null;
        });
    }

    /**
     * {@link DateTimeFormatter} for the ISO 8601 date-time format with UTC offset.
     * <p>
     * Emits whole-second precision and an offset, such as
     * {@code 2011-12-03T10:15:30+01:00}; UTC is emitted as {@code Z}.
     * Matches the {@link DateTimeFormat#ISO_8601_DATE_TIME} layout, including offset seconds when present.
     * Its {@link ResolverStyle#STRICT} rejects impossible calendar values such as
     * {@code 2023-02-30}, {@code 2023-04-31}, {@code 2023-02-29} and {@code 24:00}.
     * </p>
     *
     * @see #iso8601TimestampDTF
     */
    protected static final DateTimeFormatter iso8601DateTimeDTF = new DateTimeFormatterBuilder().append(DateTimeFormatter.ISO_LOCAL_DATE)
            .appendLiteral('T')
            .appendPattern("HH:mm:ss")
            .appendOffsetId()
            .toFormatter()
            .withResolverStyle(ResolverStyle.STRICT);

    /**
     * {@link DateTimeFormatter} for the ISO 8601 timestamp format with UTC offset.
     * <p>
     * Emits exactly millisecond precision and an offset, such as
     * {@code 2011-12-03T10:15:30.123+01:00}; UTC is emitted as {@code Z}.
     * Matches the {@link DateTimeFormat#ISO_8601_TIMESTAMP} layout, including offset seconds when present.
     * Uses the same strict resolution as {@link #iso8601DateTimeDTF}.
     * </p>
     *
     * @see #iso8601DateTimeDTF
     */
    protected static final DateTimeFormatter iso8601TimestampDTF = new DateTimeFormatterBuilder().append(DateTimeFormatter.ISO_LOCAL_DATE)
            .appendLiteral('T')
            .appendPattern("HH:mm:ss")
            .appendFraction(ChronoField.NANO_OF_SECOND, 3, 3, true)
            .appendOffsetId()
            .toFormatter()
            .withResolverStyle(ResolverStyle.STRICT);

    /**
     * Constructs an {@code AbstractTemporalType} with the specified type name.
     *
     * @param typeName the name of the temporal type (e.g., "LocalDate", "LocalDateTime", "Instant")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractTemporalType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    // Epoch text is decimal only. Leave malformed or out-of-range numbers to the
    // type's ISO parser so both entry points report the same DateTimeParseException.
    static Instant tryEpochMillis(final String text) {
        if (isPossibleMillis(text)) {
            try {
                return Instant.ofEpochMilli(Long.parseLong(text));
            } catch (final NumberFormatException e) {
                return null;
            }
        }

        return null;
    }

    static Instant tryEpochMillis(final char[] cbuf, final int offset, final int length) {
        if (isPossibleMillis(cbuf, offset, length)) {
            try {
                return Instant.ofEpochMilli(parseLong(cbuf, offset, length));
            } catch (final NumberFormatException | ArithmeticException e) {
                return null;
            }
        }

        return null;
    }

    static int parseTwoDigits(final String text, final int index) {
        return parseTwoDigits(text.charAt(index), text.charAt(index + 1));
    }

    static int parseTwoDigits(final char[] cbuf, final int index) {
        return parseTwoDigits(cbuf[index], cbuf[index + 1]);
    }

    private static int parseTwoDigits(final char first, final char second) {
        final int high = first - '0';
        final int low = second - '0';

        return high < 0 || high > 9 || low < 0 || low > 9 ? -1 : high * 10 + low;
    }

    // Only the common four-digit year and local or UTC suffix are shared. Let the
    // specific JDK parser handle regional offsets, leap seconds and other spellings.
    static LocalDateTime tryIsoDateTime(final String text, final boolean utc) {
        final int length = text.length();
        if (length < 16 || text.charAt(10) != 'T' || utc && text.charAt(length - 1) != 'Z') {
            return null;
        }

        final LocalDate date = LocalDateType.parseIsoLocalDate(text);
        final LocalTime time = date == null ? null : LocalTimeType.parseIsoLocalTime(text, 11, utc ? length - 1 : length, utc);

        return time == null ? null : LocalDateTime.of(date, time);
    }

    static LocalDateTime tryIsoDateTime(final char[] cbuf, final int offset, final int length, final boolean utc) {
        // An invalid slice must still take the caller's normal bounds-checking path.
        if (length < 16 || offset < 0 || offset > cbuf.length - length || cbuf[offset + 10] != 'T' || utc && cbuf[offset + length - 1] != 'Z') {
            return null;
        }

        final LocalDate date = LocalDateType.parseIsoLocalDate(cbuf, offset);
        final int end = offset + length;
        final LocalTime time = date == null ? null : LocalTimeType.parseIsoLocalTime(cbuf, offset + 11, utc ? end - 1 : end, utc);

        return time == null ? null : LocalDateTime.of(date, time);
    }

    // Write the two fixed-precision layouts directly. A ZoneOffset ID includes
    // nonzero offset seconds and uses Z for UTC, exactly like appendOffsetId().
    static void writeIsoOffset(final CharacterWriter writer, final LocalDateTime value, final ZoneOffset offset, final DateTimeFormat format,
            final char quotation) throws IOException {
        if (quotation != 0) {
            writer.write(quotation);
        }

        final int year = value.getYear();
        if (year >= 0 && year <= 9999) {
            writeTwoDigits(writer, year / 100);
            writeTwoDigits(writer, year % 100);
            writer.write('-');
            writeTwoDigits(writer, value.getMonthValue());
            writer.write('-');
            writeTwoDigits(writer, value.getDayOfMonth());
        } else {
            writer.write(value.toLocalDate().toString());
        }

        writer.write('T');
        writeTwoDigits(writer, value.getHour());
        writer.write(':');
        writeTwoDigits(writer, value.getMinute());
        writer.write(':');
        writeTwoDigits(writer, value.getSecond());

        if (format == DateTimeFormat.ISO_8601_TIMESTAMP) {
            final int millis = value.getNano() / 1_000_000;
            writer.write('.');
            writer.write((char) ('0' + millis / 100));
            writeTwoDigits(writer, millis % 100);
        }

        writer.write(offset.getId());

        if (quotation != 0) {
            writer.write(quotation);
        }
    }

    private static void writeTwoDigits(final CharacterWriter writer, final int value) throws IOException {
        writer.write((char) ('0' + value / 10));
        writer.write((char) ('0' + value % 10));
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * <p>
     * Temporal types represent structured date/time values that do not contain CSV delimiters.
     * </p>
     *
     * @return {@code false}, as temporal values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Indicates whether values of this type are comparable.
     * <p>
     * The temporal implementations supported by this hierarchy (e.g., {@code Instant}, {@code LocalDate},
     * {@code LocalDateTime}, {@code OffsetDateTime}, {@code ZonedDateTime}) implement {@link Comparable},
     * so values of this type are naturally orderable.
     * </p>
     *
     * @return {@code true}, as temporal values implement {@link Comparable}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Indicates whether this type is a {@link java.time.temporal.Temporal} type.
     * <p>
     * Every type in this hierarchy represents a {@code Temporal} value (e.g., {@code Instant},
     * {@code LocalDate}, {@code LocalDateTime}, {@code LocalTime}, {@code OffsetDateTime}, {@code ZonedDateTime}).
     * </p>
     *
     * @return {@code true}, as all types in this hierarchy implement {@link Temporal}
     */
    @Override
    public boolean isTemporal() {
        return true;
    }
}
