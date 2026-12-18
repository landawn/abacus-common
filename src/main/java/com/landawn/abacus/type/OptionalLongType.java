/*
 * Copyright (c) 2016, Haiyang Li. All rights reserved.
 */

package com.landawn.abacus.type;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.u.OptionalLong;

/**
 * Type handler for {@link OptionalLong} objects from the {@code com.landawn.abacus.util.u} package,
 * providing serialization, deserialization, and database interaction capabilities for optional long integer values.
 * Note: this handles the abacus-specific {@code OptionalLong}, not {@code java.util.OptionalLong}.
 * This handler manages the conversion between database long values and {@link OptionalLong} wrapper objects.
 *
 * <p>JDBC numeric coercion truncates finite fractional values toward zero, then checks the target range.
 * NaN, infinities and out-of-range integer parts throw {@link ArithmeticException}; no wraparound occurs.</p>
 *
 */
public class OptionalLongType extends AbstractOptionalType<OptionalLong> {

    /** The type name constant for OptionalLong type identification, equal to {@code "OptionalLong"}. */
    public static final String OPTIONAL_LONG = OptionalLong.class.getSimpleName();

    /**
     * Constructs a new OptionalLongType instance.
     * Instances are normally obtained via the TypeFactory rather than constructed directly.
     */
    protected OptionalLongType() {
        super(OPTIONAL_LONG);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     * Class<OptionalLong> clazz = type.javaType();
     * // Returns: OptionalLong.class
     * }</pre>
     *
     * @return the {@link OptionalLong} class object
     */
    @Override
    public Class<OptionalLong> javaType() {
        return OptionalLong.class;
    }

    /**
     * Indicates whether values of this type can be compared.
     * OptionalLong values support comparison operations.
     *
     * @return {@code true}, as OptionalLong values are comparable
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalLong values are numeric and do not require quotes in CSV.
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
     * Converts an {@link OptionalLong} object to its string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     *
     * OptionalLong opt = OptionalLong.of(123456789L);
     * String result = type.stringOf(opt);
     * // Returns: "123456789"
     *
     * opt = OptionalLong.of(0L);
     * result = type.stringOf(opt);
     * // Returns: "0"
     *
     * opt = OptionalLong.empty();
     * result = type.stringOf(opt);
     * // Returns: null
     * }</pre>
     *
     * @param x the OptionalLong object to convert
     * @return the string representation of the long value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalLong x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.get());
    }

    /**
     * Converts a string representation to an {@link OptionalLong} object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     *
     * OptionalLong result = type.valueOf("123456789");
     * // Returns: OptionalLong.of(123456789L)
     *
     * result = type.valueOf("0");
     * // Returns: OptionalLong.of(0L)
     *
     * result = type.valueOf(null);
     * // Returns: OptionalLong.empty()
     *
     * result = type.valueOf("");
     * // Returns: OptionalLong.empty()
     * }</pre>
     *
     * @param str the string to convert
     * @return an OptionalLong containing the parsed long value, or empty if the input is empty or null
     * @throws NumberFormatException if the string is not a valid integer token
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
        final long value = getClass() == OptionalLongType.class ? plainInteger(cbuf, offset, length) : Long.MIN_VALUE;
        return value != Long.MIN_VALUE ? OptionalLong.of(value) : super.valueOf(cbuf, offset, length);
    }

    /**
     * Converts an object to an {@link OptionalLong}.
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code OptionalLong} containing the converted value, or {@link OptionalLong#empty()} if {@code obj} is
     *         {@code null}, an empty optional, or converts to an empty string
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
     * Retrieves a long value from a ResultSet at the specified column index and wraps it in an {@link OptionalLong}.
     * Handles type conversion if the database column is not a long type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject(1)).thenReturn(123456789L);
     * Mockito.when(rs.getObject(2)).thenReturn(null);
     *
     * // Column contains long value 123456789
     * OptionalLong opt = type.get(rs, 1);
     * // Returns: OptionalLong.of(123456789L)
     *
     * // Column contains SQL NULL
     * opt = type.get(rs, 2);
     * // Returns: OptionalLong.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an OptionalLong containing the long value, or empty if the column value is SQL NULL. A non-{@code Number}
     *         column value is coerced with {@link Numbers#toLong(Object)}, so an empty string yields a <i>present</i>
     *         zero (the same answer {@code LongType.get} gives), unlike {@link #valueOf(String)} which answers empty for
     *         {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalLong get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnIndex);

        return result == null ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(result));
    }

    /**
     * Retrieves a long value from a ResultSet using the specified column label and wraps it in an {@link OptionalLong}.
     * Handles type conversion if the database column is not a long type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject("user_id")).thenReturn(987654321L);
     * Mockito.when(rs.getObject("last_login")).thenReturn(null);
     *
     * // Column "user_id" contains long value 987654321
     * OptionalLong opt = type.get(rs, "user_id");
     * // Returns: OptionalLong.of(987654321L)
     *
     * // Column "last_login" contains SQL NULL
     * opt = type.get(rs, "last_login");
     * // Returns: OptionalLong.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an OptionalLong containing the long value, or empty if the column value is SQL NULL. A non-{@code Number}
     *         column value is coerced with {@link Numbers#toLong(Object)}, so an empty string yields a <i>present</i>
     *         zero (the same answer {@code LongType.get} gives), unlike {@link #valueOf(String)} which answers empty for
     *         {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalLong get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnName);

        return result == null ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(result));
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link OptionalLong}.
     * If the OptionalLong is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     * PreparedStatement stmt = Mockito.mock(PreparedStatement.class);
     *
     * OptionalLong opt = OptionalLong.of(123456789L);
     * type.set(stmt, 2, opt);
     * // Sets parameter to 123456789
     *
     * opt = OptionalLong.empty();
     * type.set(stmt, 2, opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the OptionalLong value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalLong x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.BIGINT);
        } else {
            statement.setLong(columnIndex, x.get());
        }
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link OptionalLong}.
     * If the OptionalLong is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     * CallableStatement stmt = Mockito.mock(CallableStatement.class);
     *
     * OptionalLong opt = OptionalLong.of(987654321L);
     * type.set(stmt, "p_user_id", opt);
     * // Sets parameter to 987654321
     *
     * opt = OptionalLong.empty();
     * type.set(stmt, "p_last_login", opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalLong value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalLong x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.BIGINT);
        } else {
            statement.setLong(parameterName, x.get());
        }
    }

    /**
     * Appends the contained decimal value, or {@code null} for a null or empty optional.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalLong value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final OptionalLong x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            AbstractLongType.appendLong(appendable, x.get());
        }
    }

    /**
     * Writes the contained decimal value. A null or empty optional produces {@code null} by default.
     * With {@code writeNullNumberAsZero}, it produces zero, which reads back as a present optional.
     * {@code writeLongAsString} with a nonzero string quotation also quotes a substituted zero.
     * XML serializers mark an empty optional property with the {@code isNull="true"} attribute.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalLong value to write
     * @param config the serialization configuration (honors {@code writeNullNumberAsZero} and
     *        {@code writeLongAsString}/{@code stringQuotation}); may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalLong x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        final boolean absent = x == null || x.isEmpty();
        AbstractLongType.writeLong(writer, absent, absent ? 0L : x.get(), config);
    }
}
