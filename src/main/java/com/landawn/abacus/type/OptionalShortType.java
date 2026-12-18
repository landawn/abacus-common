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
import com.landawn.abacus.util.u.OptionalShort;

/**
 * Type handler for {@link OptionalShort} objects from the {@code com.landawn.abacus.util.u} package,
 * providing serialization, deserialization, and database interaction capabilities for optional short integer values.
 * Note: this handles the abacus-specific {@code OptionalShort}, which has no direct JDK equivalent.
 * This handler manages the conversion between database short values and {@link OptionalShort} wrapper objects,
 * mapping to the SQL {@code SMALLINT} type.
 *
 * <p>JDBC numeric coercion truncates finite fractional values toward zero, then checks the target range.
 * NaN, infinities and out-of-range integer parts throw {@link ArithmeticException}; no wraparound occurs.</p>
 *
 */
public class OptionalShortType extends AbstractOptionalType<OptionalShort> {

    /** The type name constant for OptionalShort type identification, equal to {@code "OptionalShort"}. */
    public static final String OPTIONAL_SHORT = OptionalShort.class.getSimpleName();

    /**
     * Constructs a new OptionalShortType instance.
     * Instances are normally obtained via the TypeFactory rather than constructed directly.
     */
    protected OptionalShortType() {
        super(OPTIONAL_SHORT);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalShort> type = TypeFactory.getType(OptionalShort.class);
     * Class<OptionalShort> clazz = type.javaType();
     * // Returns: OptionalShort.class
     * }</pre>
     *
     * @return the {@link OptionalShort} class object
     */
    @Override
    public Class<OptionalShort> javaType() {
        return OptionalShort.class;
    }

    /**
     * Indicates whether values of this type can be compared.
     * OptionalShort values support comparison operations.
     *
     * @return {@code true}, as OptionalShort values are comparable
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalShort values are numeric and do not require quotes in CSV.
     *
     * @return {@code false}, as OptionalShort values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Returns the default value for OptionalShort type, which is an empty OptionalShort.
     *
     * @return OptionalShort.empty()
     */
    @Override
    public OptionalShort defaultValue() {
        return OptionalShort.empty();
    }

    /**
     * Converts an {@link OptionalShort} object to its string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalShort> type = TypeFactory.getType(OptionalShort.class);
     *
     * OptionalShort opt = OptionalShort.of((short) 100);
     * String result = type.stringOf(opt);
     * // Returns: "100"
     *
     * opt = OptionalShort.of((short) 0);
     * result = type.stringOf(opt);
     * // Returns: "0"
     *
     * opt = OptionalShort.empty();
     * result = type.stringOf(opt);
     * // Returns: null
     * }</pre>
     *
     * @param x the OptionalShort object to convert
     * @return the string representation of the short value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalShort x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.get());
    }

    /**
     * Converts a string representation to an {@link OptionalShort} object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalShort> type = TypeFactory.getType(OptionalShort.class);
     *
     * OptionalShort result = type.valueOf("100");
     * // Returns: OptionalShort.of((short) 100)
     *
     * result = type.valueOf("0");
     * // Returns: OptionalShort.of((short) 0)
     *
     * result = type.valueOf(null);
     * // Returns: OptionalShort.empty()
     *
     * result = type.valueOf("");
     * // Returns: OptionalShort.empty()
     * }</pre>
     *
     * @param str the string to convert
     * @return an OptionalShort containing the parsed short value, or empty if the input is empty or null
     * @throws NumberFormatException if the string is not a valid integer token
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code short} range
     * @see #valueOf(Object)
     * @see #stringOf(OptionalShort)
     */
    @Override
    public OptionalShort valueOf(final String str) throws NumberFormatException, ArithmeticException {
        return Strings.isEmpty(str) ? OptionalShort.empty() : OptionalShort.of(Numbers.toShort(str));
    }

    /**
     * Parses a slice with the grammar and empty-value policy of {@link #valueOf(String)}.
     *
     * @throws NumberFormatException if the nonempty slice is malformed
     * @throws ArithmeticException if the integer is outside the target range
     */
    @Override
    public OptionalShort valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, NumberFormatException, ArithmeticException {
        final long value = getClass() == OptionalShortType.class ? plainInteger(cbuf, offset, length) : Long.MIN_VALUE;
        return value >= Short.MIN_VALUE && value <= Short.MAX_VALUE ? OptionalShort.of((short) value) : super.valueOf(cbuf, offset, length);
    }

    /**
     * Converts an object to an {@link OptionalShort}.
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code OptionalShort} containing the converted value, or {@link OptionalShort#empty()} if {@code obj} is
     *         {@code null}, an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} is not a valid integer token
     * @throws ArithmeticException if the string representation of {@code obj} is outside the {@code short} range
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public OptionalShort valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        if (obj == null) {
            return OptionalShort.empty();
        } else if (obj instanceof OptionalShort opt) {
            return opt;
        }

        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return OptionalShort.empty();
        }

        if (unwrapped instanceof Short || unwrapped instanceof Byte) {
            return OptionalShort.of(((Number) unwrapped).shortValue());
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a short value from a ResultSet at the specified column index and wraps it in an {@link OptionalShort}.
     * Handles type conversion if the database column is not a short type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalShort> type = TypeFactory.getType(OptionalShort.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject(1)).thenReturn((short) 100);
     * Mockito.when(rs.getObject(2)).thenReturn(null);
     *
     * // Column contains short value 100
     * OptionalShort opt = type.get(rs, 1);
     * // Returns: OptionalShort.of((short) 100)
     *
     * // Column contains SQL NULL
     * opt = type.get(rs, 2);
     * // Returns: OptionalShort.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an OptionalShort containing the short value, or empty if the column value is SQL NULL. A non-{@code Number}
     *         column value is coerced with {@link Numbers#toShort(Object)}, so an empty string yields a <i>present</i>
     *         zero, as in {@link ShortType#get(ResultSet, int)}. In contrast, {@link #valueOf(String)} returns
     *         an empty optional for {@code ""}.
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalShort get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnIndex);

        return result == null ? OptionalShort.empty() : OptionalShort.of(Numbers.toShort(result));
    }

    /**
     * Retrieves a short value from a ResultSet using the specified column label and wraps it in an {@link OptionalShort}.
     * Handles type conversion if the database column is not a short type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalShort> type = TypeFactory.getType(OptionalShort.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject("quantity")).thenReturn((short) 50);
     * Mockito.when(rs.getObject("level")).thenReturn(null);
     *
     * // Column "quantity" contains short value 50
     * OptionalShort opt = type.get(rs, "quantity");
     * // Returns: OptionalShort.of((short) 50)
     *
     * // Column "level" contains SQL NULL
     * opt = type.get(rs, "level");
     * // Returns: OptionalShort.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an OptionalShort containing the short value, or empty if the column value is SQL NULL. A non-{@code Number}
     *         column value is coerced with {@link Numbers#toShort(Object)}, so an empty string yields a <i>present</i>
     *         zero, as in {@link ShortType#get(ResultSet, String)}. In contrast, {@link #valueOf(String)} returns
     *         an empty optional for {@code ""}.
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalShort get(final ResultSet rs, final String columnName)
            throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnName);

        return result == null ? OptionalShort.empty() : OptionalShort.of(Numbers.toShort(result));
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link OptionalShort}.
     * If the OptionalShort is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalShort> type = TypeFactory.getType(OptionalShort.class);
     * PreparedStatement stmt = Mockito.mock(PreparedStatement.class);
     *
     * OptionalShort opt = OptionalShort.of((short) 50);
     * type.set(stmt, 2, opt);
     * // Sets parameter to 50
     *
     * opt = OptionalShort.empty();
     * type.set(stmt, 2, opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the OptionalShort value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalShort x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.SMALLINT);
        } else {
            statement.setShort(columnIndex, x.get());
        }
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link OptionalShort}.
     * If the OptionalShort is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalShort> type = TypeFactory.getType(OptionalShort.class);
     * CallableStatement stmt = Mockito.mock(CallableStatement.class);
     *
     * OptionalShort opt = OptionalShort.of((short) 75);
     * type.set(stmt, "p_quantity", opt);
     * // Sets parameter to 75
     *
     * opt = OptionalShort.empty();
     * type.set(stmt, "p_level", opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalShort value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalShort x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.SMALLINT);
        } else {
            statement.setShort(parameterName, x.get());
        }
    }

    /**
     * Appends the contained decimal value, or {@code null} for a null or empty optional.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalShort value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final OptionalShort x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            AbstractIntegerType.appendInt(appendable, x.get());
        }
    }

    /**
     * Writes the numeric value of a present optional. A null or empty optional produces {@code null} by default.
     * With {@code writeNullNumberAsZero}, it produces {@code 0}, which reads back as a present optional.
     * XML serializers mark an empty optional property with the {@code isNull="true"} attribute.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalShort value to write
     * @param config the serialization configuration; only {@code writeNullNumberAsZero} is consulted, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalShort x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        final boolean absent = x == null || x.isEmpty();
        if (!NumberType.writeNullNumberIfNeeded(writer, absent, config)) {
            writer.write(absent ? (short) 0 : x.get());
        }
    }
}
