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
import java.sql.Types;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link Duration} values.
 * This class provides serialization, deserialization, and database operations for
 * {@link Duration} objects.
 *
 * <p>Durations are represented as their millisecond count ({@code long}) in both string form
 * and database storage. In the database, the corresponding SQL type is {@link Types#BIGINT}.
 *
 * @see AbstractType
 * @see Duration
 * @see Types#BIGINT
 */
public class DurationType extends AbstractType<Duration> {

    /** The type name constant for Duration type identification, equal to {@code "Duration"}. */
    public static final String DURATION = Duration.class.getSimpleName();

    /**
     * Package-private constructor for {@code DurationType}.
     * Instances are created by the {@code TypeFactory}.
     */
    DurationType() {
        super(DURATION);
    }

    /**
     * Indicates whether {@link Duration} values are comparable.
     * {@link Duration} implements {@link Comparable}, so this returns {@code true}.
     *
     * @return {@code true}, always, because {@link Duration} is {@link Comparable}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code Duration.class}
     */
    @Override
    public Class<Duration> javaType() {
        return Duration.class;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * Duration values are stored as plain numeric strings (millisecond counts) and do not need quotes.
     *
     * @return {@code false}, always, because duration values are plain numbers in CSV
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Converts a {@link Duration} to its string representation.
     * The duration is serialized as its millisecond count (e.g., {@code "5000"} for 5 seconds).
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the {@link Duration} to convert; may be {@code null}
     * @return a string containing the millisecond count, or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Duration x) {
        return (x == null) ? null : N.stringOf(x.toMillis());
    }

    /**
     * Converts an arbitrary object to a {@link Duration} instance.
     * <ul>
     *   <li>{@code null}: returns {@code null}</li>
     *   <li>{@link Duration}: returned unchanged</li>
     *   <li>{@link Number}: treated as milliseconds; a fractional value is truncated toward zero</li>
     *   <li>{@link java.time.Duration}: converted via {@link java.time.Duration#toMillis()} if exact to milliseconds</li>
     *   <li>Any other non-null object: delegated to {@link AbstractType#valueOf(Object)}</li>
     * </ul>
     *
     * @param obj the object to convert; may be {@code null}
     * @return the corresponding {@link Duration}, or {@code null} if {@code obj} is {@code null}
     * @throws NumberFormatException if the string representation of {@code obj} is not a parsable {@code long}
     * @throws ArithmeticException if a {@link java.time.Duration} has sub-millisecond precision or overflows {@code long} milliseconds,
     *         if a {@link Number} is outside the {@code long} range or not finite, or if numeric text overflows {@code long}
     */
    @MayReturnNull
    @Override
    public Duration valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        if (obj == null) {
            return null;
        } else if (obj instanceof Duration d) {
            return d;
        } else if (obj instanceof Number num) {
            return Duration.ofMillis(toMillis(num));
        } else if (obj instanceof java.time.Duration jdkDuration) {
            if (jdkDuration.getNano() % 1_000_000 != 0) {
                throw new ArithmeticException("Duration cannot be represented exactly in milliseconds: " + jdkDuration);
            }

            return Duration.ofMillis(jdkDuration.toMillis());
        }

        return super.valueOf(obj);
    }

    /**
     * Converts a millisecond count to a {@code long}, truncating a fractional value toward zero.
     *
     * <p>Behavior change: a {@code Number} used to be converted through its text, so a fractional value such as
     * {@code 1500.9} threw {@link NumberFormatException}; it is now truncated toward zero ({@code 1500} ms). A value outside
     * the {@code long} range or a non-finite value throws {@link ArithmeticException}: this method does not use
     * {@link Number#longValue()} for such values because it would silently wrap or truncate them ({@code 2^63} would become
     * a large negative duration and {@code 2^70} zero). Shared with {@link JdkDurationType}.</p>
     *
     * <p>Integral types, including the JDK's {@code AtomicInteger}, {@code AtomicLong}, {@code LongAdder} and
     * {@code LongAccumulator} and the abacus {@code MutableLong}/{@code MutableInt}/{@code MutableShort}/{@code MutableByte},
     * convert exactly through {@code longValue()}. {@code Double}, {@code Float}, {@code DoubleAdder},
     * {@code DoubleAccumulator}, {@code MutableDouble} and {@code MutableFloat} are read once through {@code doubleValue()}, range-checked,
     * and truncated toward zero, so every finite in-range value keeps its exact value
     * ({@code Math.nextUp(1e18)} stays {@code 1000000000000000128}, and {@code -2^63} is accepted). {@code BigInteger},
     * {@code BigDecimal} and any other {@code Number} go through {@link Numbers#toLong(Object)}, which range-checks a
     * {@code BigDecimal} by comparison (so a tiny value such as {@code 1E-2147483647} truncates to {@code 0} instead of
     * failing while its scale is evaluated) and range-checks an unrecognized implementation instead of trusting
     * {@code longValue()}.</p>
     *
     * @param num the millisecond count
     * @return the millisecond count as a {@code long}
     * @throws ArithmeticException if {@code num} is outside the {@code long} range or is not finite
     */
    static long toMillis(final Number num) throws ArithmeticException {
        if (num instanceof Long || num instanceof Integer || num instanceof Short || num instanceof Byte
                || num instanceof java.util.concurrent.atomic.AtomicLong || num instanceof java.util.concurrent.atomic.AtomicInteger
                || num instanceof java.util.concurrent.atomic.LongAdder || num instanceof java.util.concurrent.atomic.LongAccumulator
                || num instanceof com.landawn.abacus.util.MutableLong || num instanceof com.landawn.abacus.util.MutableInt
                || num instanceof com.landawn.abacus.util.MutableShort || num instanceof com.landawn.abacus.util.MutableByte) {
            return num.longValue();
        } else if (num instanceof Double || num instanceof Float || num instanceof java.util.concurrent.atomic.DoubleAdder
                || num instanceof java.util.concurrent.atomic.DoubleAccumulator || num instanceof com.landawn.abacus.util.MutableDouble
                || num instanceof com.landawn.abacus.util.MutableFloat) {
            // Bug fix: Numbers.toLong reads an unrecognized Number from its toString() text, which for a DoubleAdder or a
            // MutableDouble/MutableFloat is a rounded decimal ("1.0000000000000001E18" lost 28 ms; -2^63 was rejected, or
            // became -9223372000000000000 from a float). Use the exact double.
            final double value = num.doubleValue();

            // [-2^63, 2^63) is exactly the range a double truncates into a long without clamping.
            if (!(value >= -0x1p63 && value < 0x1p63)) {
                throw new ArithmeticException("Millisecond value out of long range: " + value);
            }

            return (long) value;
        }

        return Numbers.toLong(num);
    }

    /**
     * Parses a millisecond-count string back into a {@link Duration}.
     * The string must contain a valid {@code long} value (e.g., {@code "5000"} for 5 seconds), parsed with the
     * {@link Numbers#toLong(String)} grammar: an optional sign, an optional trailing {@code L}/{@code l} suffix and
     * {@code 0x}/{@code #} hexadecimal are accepted ({@code "1000L"} and {@code "0x3E8"} both yield one second);
     * surrounding whitespace is not.
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the millisecond count as a string; may be {@code null} or empty
     * @return the corresponding {@link Duration}, or {@code null} if {@code str} is {@code null} or empty
     * @throws NumberFormatException if {@code str} is non-empty but does not contain a parsable {@code long}
     * @throws ArithmeticException if the millisecond text is an integer outside the {@code long} range
     * @see #valueOf(Object)
     * @see #stringOf(Duration)
     */
    @Override
    public Duration valueOf(final String str) throws NumberFormatException, ArithmeticException {
        return Strings.isEmpty(str) ? null : Duration.ofMillis(Numbers.toLong(str));
    }

    /**
     * Retrieves a {@link Duration} value from a {@link java.sql.ResultSet} at the specified column index.
     * The column is read as a {@code long} (millisecond count) via {@link java.sql.ResultSet#getLong(int)};
     * SQL {@code NULL} is detected with {@link java.sql.ResultSet#wasNull()} and returns {@code null}.
     *
     * @param rs          the {@link java.sql.ResultSet} to read from
     * @param columnIndex the 1-based column index
     * @return a {@link Duration} created from the stored millisecond count,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Duration get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final long millis = rs.getLong(columnIndex);

        return rs.wasNull() ? null : Duration.ofMillis(millis);
    }

    /**
     * Retrieves a {@link Duration} value from a {@link java.sql.ResultSet} using the specified column label.
     * The column is read as a {@code long} (millisecond count) via {@link java.sql.ResultSet#getLong(String)};
     * SQL {@code NULL} is detected with {@link java.sql.ResultSet#wasNull()} and returns {@code null}.
     *
     * @param rs         the {@link java.sql.ResultSet} to read from
     * @param columnName the label of the column to retrieve
     * @return a {@link Duration} created from the stored millisecond count,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Duration get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final long millis = rs.getLong(columnName);

        return rs.wasNull() ? null : Duration.ofMillis(millis);
    }

    /**
     * Sets a {@link Duration} value as a parameter in a {@link java.sql.PreparedStatement}.
     * The duration is stored as its millisecond count ({@code long}).
     * A {@code null} duration is stored as SQL {@code NULL} with JDBC type {@link Types#BIGINT}.
     *
     * @param statement        the {@link java.sql.PreparedStatement} in which to set the parameter
     * @param columnIndex the 1-based parameter index
     * @param x           the {@link Duration} to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Duration x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.BIGINT);
        } else {
            statement.setLong(columnIndex, x.toMillis());
        }
    }

    /**
     * Sets a {@link Duration} value as a named parameter in a {@link java.sql.CallableStatement}.
     * The duration is stored as its millisecond count ({@code long}).
     * A {@code null} duration is stored as SQL {@code NULL} with JDBC type {@link Types#BIGINT}.
     *
     * @param statement          the {@link java.sql.CallableStatement} in which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x             the {@link Duration} to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Duration x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.BIGINT);
        } else {
            statement.setLong(parameterName, x.toMillis());
        }
    }

    /**
     * Appends a {@link Duration} value to an {@link Appendable} as its millisecond count.
     * If {@code x} is {@code null}, the literal {@code null} is appended.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form and ignores string quotation/escaping config.
     *
     * @param appendable the {@link Appendable} to write to
     * @param x          the {@link Duration} to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     * @implNote
     * This method appends a string representation of {@code x} to {@code appendable} (the literal {@code "null"} for a
     * {@code null} value). Conceptually this is the human-readable form produced by {@code toString()}, <i>not</i> the
     * value returned by {@code stringOf}, which is a formatted, serializable representation (typically a JSON string)
     * that {@link #valueOf(String)} can convert back into an equivalent value. For values whose nested structure makes
     * the two forms differ (collections, maps, arrays), {@code appendTo} emits the unquoted, {@code toString()}-style
     * form; it is therefore not, in the general contract, a plain
     * {@code appendable.append(x == null ? NULL_STRING : stringOf(x))}. (For value types whose human-readable and
     * serialized forms coincide, the appended text is naturally identical to {@code stringOf(x)}.)
     */
    @Override
    public void appendTo(final Appendable appendable, final Duration x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else if (appendable instanceof StringBuilder sb) {
            sb.append(x.toMillis());
        } else {
            appendable.append(N.stringOf(x.toMillis()));
        }
    }

    /**
     * Writes a {@link Duration} value to a {@link CharacterWriter} as its millisecond count,
     * using the writer's optimized {@code long}-write method.
     * If {@code x} is {@code null}, the literal {@code null} is written.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes this type's literal form to the
     * {@code CharacterWriter}. String quotation/escaping config is ignored.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML literal output,
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the {@link Duration} to write; may be {@code null}
     * @param config serialization configuration (not used for {@link Duration}); may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Duration x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            writer.write(x.toMillis());
        }
    }
}
