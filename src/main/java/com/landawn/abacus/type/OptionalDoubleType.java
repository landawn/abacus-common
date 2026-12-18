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
import com.landawn.abacus.util.u.OptionalDouble;

/**
 * Type handler for {@link OptionalDouble} objects from the {@code com.landawn.abacus.util.u} package,
 * providing serialization, deserialization, and database interaction capabilities for optional
 * double-precision floating-point values.
 * Note: this handles the abacus-specific {@code OptionalDouble}, not {@code java.util.OptionalDouble}.
 * This handler manages the conversion between database numeric values and {@link OptionalDouble} wrapper objects.
 */
public class OptionalDoubleType extends AbstractOptionalType<OptionalDouble> {

    /** The type name constant for OptionalDouble type identification, equal to {@code "OptionalDouble"}. */
    public static final String OPTIONAL_DOUBLE = OptionalDouble.class.getSimpleName();

    /**
     * Constructs a new OptionalDoubleType instance.
     * Instances are normally obtained via the TypeFactory rather than constructed directly.
     */
    protected OptionalDoubleType() {
        super(OPTIONAL_DOUBLE);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     * Class<OptionalDouble> clazz = type.javaType();
     * // Returns: OptionalDouble.class
     * }</pre>
     *
     * @return the {@link OptionalDouble} class object
     */
    @Override
    public Class<OptionalDouble> javaType() {
        return OptionalDouble.class;
    }

    /**
     * Indicates whether values of this type can be compared.
     * OptionalDouble values support comparison operations.
     *
     * @return {@code true}, as OptionalDouble values are comparable
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalDouble values are numeric and do not require quotes in CSV.
     *
     * @return {@code false}, as OptionalDouble values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Returns the default value for OptionalDouble type, which is an empty OptionalDouble.
     *
     * @return OptionalDouble.empty()
     */
    @Override
    public OptionalDouble defaultValue() {
        return OptionalDouble.empty();
    }

    /**
     * Converts an {@link OptionalDouble} object to its string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     *
     * OptionalDouble opt = OptionalDouble.of(3.14159);
     * String result = type.stringOf(opt);
     * // Returns: "3.14159"
     *
     * opt = OptionalDouble.of(0.0);
     * result = type.stringOf(opt);
     * // Returns: "0.0"
     *
     * opt = OptionalDouble.empty();
     * result = type.stringOf(opt);
     * // Returns: null
     * }</pre>
     *
     * @param x the OptionalDouble object to convert
     * @return the string representation of the double value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalDouble x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.get());
    }

    /**
     * Converts a string representation to an {@link OptionalDouble} object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     *
     * OptionalDouble result = type.valueOf("3.14159");
     * // Returns: OptionalDouble.of(3.14159)
     *
     * result = type.valueOf("0.0");
     * // Returns: OptionalDouble.of(0.0)
     *
     * result = type.valueOf(null);
     * // Returns: OptionalDouble.empty()
     *
     * result = type.valueOf("");
     * // Returns: OptionalDouble.empty()
     * }</pre>
     *
     * @param str the string to convert
     * @return an OptionalDouble containing the parsed double value, or empty if the input is empty or null
     * @throws NumberFormatException if the string cannot be parsed as a double
     * @see #valueOf(Object)
     * @see #stringOf(OptionalDouble)
     */
    @Override
    public OptionalDouble valueOf(final String str) throws NumberFormatException {
        if (Strings.isEmpty(str)) {
            return OptionalDouble.empty();
        }

        final double value = NumberType.shortFloatingPoint(str, false);
        return OptionalDouble.of(Double.isNaN(value) ? Numbers.toDouble(str) : value);
    }

    /**
     * Parses a slice with the grammar and empty-value policy of {@link #valueOf(String)}.
     *
     * @throws NumberFormatException if the nonempty slice is malformed
     */
    @Override
    public OptionalDouble valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, NumberFormatException {
        final double value = getClass() == OptionalDoubleType.class ? NumberType.shortFloatingPoint(cbuf, offset, length, false) : Double.NaN;
        return Double.isNaN(value) ? super.valueOf(cbuf, offset, length) : OptionalDouble.of(value);
    }

    /**
     * Converts an object to an {@link OptionalDouble}.
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code OptionalDouble} containing the converted value, or {@link OptionalDouble#empty()} if {@code obj} is
     *         {@code null}, an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} cannot be parsed as a {@code double}
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public OptionalDouble valueOf(final Object obj) throws NumberFormatException {
        if (obj == null) {
            return OptionalDouble.empty();
        } else if (obj instanceof OptionalDouble opt) {
            return opt;
        }

        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return OptionalDouble.empty();
        }

        if (unwrapped instanceof Double || unwrapped instanceof Integer || unwrapped instanceof Short || unwrapped instanceof Byte) {
            return OptionalDouble.of(((Number) unwrapped).doubleValue());
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a double value from a ResultSet at the specified column index and wraps it in an {@link OptionalDouble}.
     * Handles type conversion if the database column is not a double type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject(1)).thenReturn(3.14159d);
     * Mockito.when(rs.getObject(2)).thenReturn(null);
     *
     * // Column contains double value 3.14159
     * OptionalDouble opt = type.get(rs, 1);
     * // Returns: OptionalDouble.of(3.14159)
     *
     * // Column contains SQL NULL
     * opt = type.get(rs, 2);
     * // Returns: OptionalDouble.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an OptionalDouble containing the double value, or empty if the column value is SQL NULL. A non-double
     *         column value is converted with {@link Numbers#toDouble(Object)}, exactly as {@code DoubleType.get} does:
     *         a {@code Float} (a {@code REAL} column) is widened through its decimal spelling ({@code 0.1f} yields
     *         {@code 0.1}, not {@code 0.10000000149011612}), and a non-{@code Number} value is parsed with
     *         {@link Numbers#toDouble(String)}, so an empty string yields a <i>present</i> zero, unlike
     *         {@link #valueOf(String)} which answers empty for {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     */
    @Override
    public OptionalDouble get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException {
        final Object result = rs.getObject(columnIndex);
        return result == null ? OptionalDouble.empty() : OptionalDouble.of(Numbers.toDouble(result));
    }

    /**
     * Retrieves a double value from a ResultSet using the specified column label and wraps it in an {@link OptionalDouble}.
     * Handles type conversion if the database column is not a double type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject("price")).thenReturn(99.99d);
     * Mockito.when(rs.getObject("discount")).thenReturn(null);
     *
     * // Column "price" contains double value 99.99
     * OptionalDouble opt = type.get(rs, "price");
     * // Returns: OptionalDouble.of(99.99)
     *
     * // Column "discount" contains SQL NULL
     * opt = type.get(rs, "discount");
     * // Returns: OptionalDouble.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an OptionalDouble containing the double value, or empty if the column value is SQL NULL. A non-double
     *         column value is converted with {@link Numbers#toDouble(Object)}, exactly as {@code DoubleType.get} does:
     *         a {@code Float} (a {@code REAL} column) is widened through its decimal spelling ({@code 0.1f} yields
     *         {@code 0.1}, not {@code 0.10000000149011612}), and a non-{@code Number} value is parsed with
     *         {@link Numbers#toDouble(String)}, so an empty string yields a <i>present</i> zero, unlike
     *         {@link #valueOf(String)} which answers empty for {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     */
    @Override
    public OptionalDouble get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, NumberFormatException {
        final Object result = rs.getObject(columnName);
        return result == null ? OptionalDouble.empty() : OptionalDouble.of(Numbers.toDouble(result));
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link OptionalDouble}.
     * If the OptionalDouble is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     * PreparedStatement stmt = Mockito.mock(PreparedStatement.class);
     *
     * OptionalDouble opt = OptionalDouble.of(99.99);
     * type.set(stmt, 2, opt);
     * // Sets parameter to 99.99
     *
     * opt = OptionalDouble.empty();
     * type.set(stmt, 2, opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the OptionalDouble value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalDouble x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.DOUBLE);
        } else {
            statement.setDouble(columnIndex, x.get());
        }
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link OptionalDouble}.
     * If the OptionalDouble is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     * CallableStatement stmt = Mockito.mock(CallableStatement.class);
     *
     * OptionalDouble opt = OptionalDouble.of(149.99);
     * type.set(stmt, "p_price", opt);
     * // Sets parameter to 149.99
     *
     * opt = OptionalDouble.empty();
     * type.set(stmt, "p_discount", opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalDouble value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalDouble x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.DOUBLE);
        } else {
            statement.setDouble(parameterName, x.get());
        }
    }

    /**
     * Appends the contained decimal value, or {@code null} for a null or empty optional.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalDouble value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final OptionalDouble x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            AbstractDoubleType.appendDouble(appendable, x.get());
        }
    }

    /**
     * Writes the numeric value of a present optional. A null or empty optional produces {@code null} by default.
     * With {@code writeNullNumberAsZero}, it produces {@code 0.0}, which reads back as a present optional.
     * XML serializers mark an empty optional property with the {@code isNull="true"} attribute.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalDouble value to write
     * @param config the serialization configuration; only {@code writeNullNumberAsZero} is consulted, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalDouble x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        final boolean absent = x == null || x.isEmpty();
        if (!NumberType.writeNullNumberIfNeeded(writer, absent, config)) {
            writer.write(absent ? 0.0d : x.get());
        }
    }
}
