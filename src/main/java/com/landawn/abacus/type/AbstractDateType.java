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
import java.util.Date;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Dates;

/**
 * The abstract base class for {@code Date} types in the type system.
 * <p>
 * This class provides common functionality for handling {@code Date} objects and their subclasses,
 * including serialization, formatting, and type checking operations.
 * </p>
 *
 * @param <T> the specific {@code Date} subtype (e.g., {@link java.util.Date}, {@link java.sql.Date}, {@link java.sql.Timestamp})
 */
public abstract class AbstractDateType<T extends Date> extends AbstractType<T> {

    /**
     * Constructs an {@code AbstractDateType} with the specified type name.
     *
     * @param typeName the name of the date type (e.g., "Date", "Time", "Timestamp")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractDateType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Returns {@code true} because this type represents a {@code Date} type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isDate() {
        return true;
    }

    /**
     * Returns {@code true} because {@code Date} types are comparable based on their time values.
     *
     * @return {@code true}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Returns {@code false} because date values do not require quoting in CSV format.
     *
     * @return {@code false}
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Converts a {@code Date} value to its string representation.
     * <p>
     * Uses the default date format provided by {@link Dates#format(Date)}.
     * </p>
     *
     * @param x the {@code Date} value to convert
     * @return the formatted string representation of the date, or {@code null} if input is {@code null}
     * @throws IllegalArgumentException if the instant lies outside Common Era years 0001 through 9999, the range the
     *         default ISO 8601 format supports (see {@link Dates#format(Date)})
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final T x) throws IllegalArgumentException {
        return (x == null) ? null : Dates.format(x);
    }

    /**
     * Appends the string representation of a {@code Date} value to an {@code Appendable}.
     * <p>
     * Writes "null" if the value is {@code null}, otherwise writes the formatted date string.
     * </p>
     *
     * @param appendable the {@code Appendable} to write to
     * @param x the {@code Date} value to append
     * @throws NullPointerException if {@code x} and {@code appendable} are both null
     * @throws IOException if appending the null literal fails
     * @throws IllegalArgumentException if {@code x} is non-null and {@code appendable} is null, or the instant lies outside Common Era years
     *         0001 through 9999, the range the default ISO 8601 format
     *         supports (see {@link Dates#format(Date)})
     * @throws UncheckedIOException if appending a non-null value through {@link Dates#formatTo(Date, Appendable)} fails
     */
    @Override
    public void appendTo(final Appendable appendable, final T x) throws NullPointerException, IOException, IllegalArgumentException, UncheckedIOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            Dates.formatTo(x, appendable);
        }
    }

    /**
     * Writes a {@code Date} value to a {@code CharacterWriter} with optional configuration.
     * <p>
     * The output format depends on the configuration:
     * </p>
     * <ul>
     *   <li>{@link DateTimeFormat#LONG} - writes the time in milliseconds since epoch</li>
     *   <li>{@link DateTimeFormat#ISO_8601_DATE_TIME} - writes ISO 8601 date-time format</li>
     *   <li>{@link DateTimeFormat#ISO_8601_TIMESTAMP} - writes ISO 8601 timestamp format</li>
     *   <li>Default - uses the standard date format</li>
     * </ul>
     * <p>
     * String quotation is applied based on configuration unless using {@code LONG} format. A quoted value is formatted
     * before anything is written, so a value the format cannot represent throws without leaving a quotation mark behind.
     * </p>
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Date} value to write
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is null when writing the null literal, a quotation mark or the LONG representation
     * @throws IOException if directly writing the null literal, a quotation mark, the quoted text or the LONG representation fails
     * @throws IllegalArgumentException if {@code writer} is null when formatting a non-null value without quotation, or the instant lies outside
     *         Common Era years 0001 through 9999 and a text format is in effect (the default
     *         or an {@code ISO_8601_*} format); {@link DateTimeFormat#LONG} writes any instant
     * @throws UncheckedIOException if writing an unquoted non-null value through {@code Dates.formatTo} fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final T x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, IllegalArgumentException, UncheckedIOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
            return;
        }

        final DateTimeFormat format = config == null ? null : config.getDateTimeFormat();
        if (format == DateTimeFormat.LONG) {
            writer.write(x.getTime());
            return;
        }

        final String pattern = Utils.datePattern(format);
        final char quote = config == null ? 0 : config.getStringQuotation();
        if (quote == 0) {
            Dates.formatTo(x, pattern, null, writer);
        } else {
            // Format first so an invalid value leaves no unmatched opening quotation.
            final String text = Dates.format(x, pattern, null);
            writer.write(quote);
            writer.write(text);
            writer.write(quote);
        }
    }
}
