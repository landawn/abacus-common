/*
 * Copyright (c) 2016, Haiyang Li. All rights reserved.
 */

package com.landawn.abacus.type;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.OptionalLong;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link java.util.OptionalLong}, the JDK primitive-long optional wrapper.
 * This class provides serialization, deserialization, and database access capabilities for
 * {@link OptionalLong} instances. {@link OptionalLong} is a container that may or may not contain
 * a {@code long} value; this handler unboxes the underlying primitive on read/write.
 * Empty optionals (and {@code null} references) are represented as {@code null} in serialized form
 * and as SQL {@code NULL} in database form.
 *
 * <p>JDBC numeric coercion truncates finite fractional values toward zero, then checks the target range.
 * NaN, infinities and out-of-range integer parts throw {@link ArithmeticException}; no wraparound occurs.</p>
 *
 */
public class JdkOptionalLongType extends AbstractOptionalType<OptionalLong> {

    /** The type name constant for {@link OptionalLong} (JDK) type identification. */
    public static final String OPTIONAL_LONG = "JdkOptionalLong";

    /**
     * Constructor for JdkOptionalLongType.
     * This constructor is called by the TypeFactory to create OptionalLong type instances.
     */
    protected JdkOptionalLongType() {
        super(OPTIONAL_LONG);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code OptionalLong.class}
     */
    @Override
    public Class<OptionalLong> javaType() {
        return OptionalLong.class;
    }

    /**
     * Indicates that this handler defines an ordering for {@link OptionalLong} values.
     * The ordering is {@code null < empty < present}; present values are compared numerically.
     *
     * @return {@code true}, because this handler implements comparison even though
     *         {@code OptionalLong} itself does not implement {@link Comparable}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Compares two {@link OptionalLong} values using the ordering
     * {@code null < empty < present}, with present values compared numerically.
     *
     * @param x the first value; may be {@code null}
     * @param y the second value; may be {@code null}
     * @return a negative integer, zero, or a positive integer as {@code x} is less than, equal to,
     *         or greater than {@code y}
     */
    @Override
    public int compare(final OptionalLong x, final OptionalLong y) {
        if (x == null) {
            return y == null ? 0 : -1;
        } else if (y == null) {
            return 1;
        } else if (x.isEmpty()) {
            return y.isEmpty() ? 0 : -1;
        } else if (y.isEmpty()) {
            return 1;
        }

        return Long.compare(x.getAsLong(), y.getAsLong());
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalLong values are numeric and do not require quotes.
     *
     * @return {@code false}, as OptionalLong values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Returns the default value for OptionalLong type, which is an empty OptionalLong.
     *
     * @return OptionalLong.empty()
     */
    @Override
    public OptionalLong defaultValue() {
        return OptionalLong.empty();
    }

    /**
     * Converts an OptionalLong to its string representation.
     * If the optional is empty or {@code null}, returns {@code null}.
     * Otherwise, returns the string representation of the contained long value.
     *
     * @param x the OptionalLong to convert to string
     * @return the string representation of the long value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalLong x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.getAsLong());
    }

    /**
     * Parses a string representation into an OptionalLong.
     * Empty or {@code null} strings result in an empty OptionalLong.
     * Non-empty strings are parsed as long values and wrapped in OptionalLong.
     *
     * @param str the string to parse
     * @return OptionalLong.empty() if the string is {@code null} or empty, otherwise OptionalLong containing the parsed value
     * @throws NumberFormatException if a non-empty string is not a valid integer token
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code long} range
     * @see #valueOf(Object)
     * @see #stringOf(OptionalLong)
     */
    @Override
    public OptionalLong valueOf(final String str) throws NumberFormatException, ArithmeticException {
        return Strings.isEmpty(str) ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(str));
    }

    /**
     * Parses a slice with the grammar and empty-value policy of {@link #valueOf(String)}.
     *
     * @throws NumberFormatException if the nonempty slice is malformed
     * @throws ArithmeticException if the integer is outside the target range
     */
    @Override
    public OptionalLong valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, NumberFormatException, ArithmeticException {
        final long value = getClass() == JdkOptionalLongType.class ? plainInteger(cbuf, offset, length) : Long.MIN_VALUE;
        return value != Long.MIN_VALUE ? OptionalLong.of(value) : super.valueOf(cbuf, offset, length);
    }

    /**
     * Converts an object to an {@link OptionalLong}, converting date/time objects ({@code Date}, {@code Calendar},
     * {@code Instant}, {@code ZonedDateTime}, {@code OffsetDateTime}, {@code LocalDateTime}) to epoch milliseconds
     * consistently with {@link LongType#valueOf(Object)}.
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code OptionalLong} containing the converted value, or {@link OptionalLong#empty()} if {@code obj} is
     *         {@code null}, an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} is not a valid integer token
     * @throws ArithmeticException if a date/time epoch-millisecond value or integer token is outside the {@code long} range
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public OptionalLong valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        if (obj == null) {
            return OptionalLong.empty();
        } else if (obj instanceof OptionalLong opt) {
            return opt;
        }

        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return OptionalLong.empty();
        }

        final Long converted = AbstractLongType.tryConvertToLong(unwrapped);

        if (converted != null) {
            return OptionalLong.of(converted);
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves an OptionalLong value from the specified column in a ResultSet.
     * If the column value is {@code null}, returns an empty OptionalLong.
     * Otherwise, converts the value to long and wraps it in OptionalLong.
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the index of the column to read (1-based)
     * @return OptionalLong.empty() if the column is {@code null}, otherwise OptionalLong containing the value. A
     *         non-{@code Number} column value is coerced with {@link Numbers#toLong(Object)}, so an empty string yields a
     *         <i>present</i> zero (the same answer {@code LongType.get} gives), unlike {@link #valueOf(String)} which
     *         answers empty for {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string
     *         included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalLong get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnIndex);

        return result == null ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(result));
    }

    /**
     * Retrieves an OptionalLong value from the specified column in a ResultSet using the column label.
     * If the column value is {@code null}, returns an empty OptionalLong.
     * Otherwise, converts the value to long and wraps it in OptionalLong.
     *
     * @param rs the ResultSet to read from
     * @param columnName the label of the column to read
     * @return OptionalLong.empty() if the column is {@code null}, otherwise OptionalLong containing the value. A
     *         non-{@code Number} column value is coerced with {@link Numbers#toLong(Object)}, so an empty string yields a
     *         <i>present</i> zero (the same answer {@code LongType.get} gives), unlike {@link #valueOf(String)} which
     *         answers empty for {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string
     *         included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalLong get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnName);

        return result == null ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(result));
    }

    /**
     * Sets an OptionalLong parameter in a PreparedStatement.
     * If the OptionalLong is {@code null} or empty, sets the parameter to SQL NULL.
     * Otherwise, sets the long value.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the index of the parameter to set (1-based)
     * @param x the OptionalLong to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalLong x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.BIGINT);
        } else {
            statement.setLong(columnIndex, x.getAsLong());
        }
    }

    /**
     * Sets an OptionalLong parameter in a CallableStatement using a parameter name.
     * If the OptionalLong is {@code null} or empty, sets the parameter to SQL NULL.
     * Otherwise, sets the long value.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalLong to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalLong x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.BIGINT);
        } else {
            statement.setLong(parameterName, x.getAsLong());
        }
    }

    /**
     * Appends the contained decimal value, or {@code null} for a null or empty optional.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalLong to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final OptionalLong x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            AbstractLongType.appendLong(appendable, x.getAsLong());
        }
    }

    /**
     * Writes the contained decimal value. A null or empty optional produces {@code null} by default.
     * With {@code writeNullNumberAsZero}, it produces zero, which reads back as a present optional.
     * {@code writeLongAsString} with a nonzero string quotation also quotes a substituted zero.
     * XML serializers mark an empty optional property with the {@code isNull="true"} attribute.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalLong to write
     * @param config the serialization configuration (honors {@code writeNullNumberAsZero} and
     *        {@code writeLongAsString}/{@code stringQuotation}); may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalLong x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        final boolean absent = x == null || x.isEmpty();
        AbstractLongType.writeLong(writer, absent, absent ? 0L : x.getAsLong(), config);
    }
}
