/*
 * Copyright (c) 2016, Haiyang Li. All rights reserved.
 */

package com.landawn.abacus.type;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.OptionalDouble;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link java.util.OptionalDouble}, the JDK primitive-double optional wrapper.
 * This class provides serialization, deserialization, and database access capabilities for
 * {@link OptionalDouble} instances. {@link OptionalDouble} is a container that may or may not
 * contain a {@code double} value; this handler unboxes the underlying primitive on read/write.
 * Empty optionals (and {@code null} references) are represented as {@code null} in serialized form
 * and as SQL {@code NULL} in database form.
 */
public class JdkOptionalDoubleType extends AbstractOptionalType<OptionalDouble> {

    /** The type name constant for {@link OptionalDouble} (JDK) type identification. */
    public static final String OPTIONAL_DOUBLE = "JdkOptionalDouble";

    /**
     * Constructor for JdkOptionalDoubleType.
     * This constructor is called by the TypeFactory to create OptionalDouble type instances.
     */
    protected JdkOptionalDoubleType() {
        super(OPTIONAL_DOUBLE);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code OptionalDouble.class}
     */
    @Override
    public Class<OptionalDouble> javaType() {
        return OptionalDouble.class;
    }

    /**
     * Indicates that this handler defines an ordering for {@link OptionalDouble} values.
     * The ordering is {@code null < empty < present}; present values are compared numerically.
     *
     * @return {@code true}, because this handler implements comparison even though
     *         {@code OptionalDouble} itself does not implement {@link Comparable}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Compares two {@link OptionalDouble} values using the ordering
     * {@code null < empty < present}, with present values compared numerically.
     *
     * @param x the first value; may be {@code null}
     * @param y the second value; may be {@code null}
     * @return a negative integer, zero, or a positive integer as {@code x} is less than, equal to,
     *         or greater than {@code y}
     */
    @Override
    public int compare(final OptionalDouble x, final OptionalDouble y) {
        if (x == null) {
            return y == null ? 0 : -1;
        } else if (y == null) {
            return 1;
        } else if (x.isEmpty()) {
            return y.isEmpty() ? 0 : -1;
        } else if (y.isEmpty()) {
            return 1;
        }

        return Double.compare(x.getAsDouble(), y.getAsDouble());
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalDouble values are numeric and do not require quotes.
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
     * Converts an OptionalDouble to its string representation.
     * If the optional is empty or {@code null}, returns {@code null}.
     * Otherwise, returns the string representation of the contained double value.
     *
     * @param x the OptionalDouble to convert to string
     * @return the string representation of the double value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalDouble x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.getAsDouble());
    }

    /**
     * Parses a string representation into an OptionalDouble.
     * Empty or {@code null} strings result in an empty OptionalDouble.
     * Non-empty strings are parsed as double values and wrapped in OptionalDouble.
     *
     * @param str the string to parse
     * @return OptionalDouble.empty() if the string is {@code null} or empty, otherwise OptionalDouble containing the parsed value
     * @throws NumberFormatException if a non-empty string cannot be parsed as a {@code double}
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
        final double value = getClass() == JdkOptionalDoubleType.class ? NumberType.shortFloatingPoint(cbuf, offset, length, false) : Double.NaN;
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
     * Retrieves an OptionalDouble value from the specified column in a ResultSet.
     * If the column value is {@code null}, returns an empty OptionalDouble.
     * Otherwise, converts the value to double and wraps it in OptionalDouble.
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the index of the column to read (1-based)
     * @return OptionalDouble.empty() if the column is {@code null}, otherwise OptionalDouble containing the value. A
     *         non-{@code Double} column value is converted with {@link Numbers#toDouble(Object)}, exactly as
     *         {@code DoubleType.get} does: a {@code Float} is widened through its decimal spelling ({@code 0.1f} yields
     *         {@code 0.1}), and a non-{@code Number} value is parsed as text, so an empty string yields a <i>present</i>
     *         zero, unlike {@link #valueOf(String)} which answers empty for {@code ""}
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
     * Retrieves an OptionalDouble value from the specified column in a ResultSet using the column label.
     * If the column value is {@code null}, returns an empty OptionalDouble.
     * Otherwise, converts the value to double and wraps it in OptionalDouble.
     *
     * @param rs the ResultSet to read from
     * @param columnName the label of the column to read
     * @return OptionalDouble.empty() if the column is {@code null}, otherwise OptionalDouble containing the value. A
     *         non-{@code Double} column value is converted with {@link Numbers#toDouble(Object)}, exactly as
     *         {@code DoubleType.get} does: a {@code Float} is widened through its decimal spelling ({@code 0.1f} yields
     *         {@code 0.1}), and a non-{@code Number} value is parsed as text, so an empty string yields a <i>present</i>
     *         zero, unlike {@link #valueOf(String)} which answers empty for {@code ""}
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
     * Sets an OptionalDouble parameter in a PreparedStatement.
     * If the OptionalDouble is {@code null} or empty, sets the parameter to SQL NULL.
     * Otherwise, sets the double value.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the index of the parameter to set (1-based)
     * @param x the OptionalDouble to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalDouble x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.DOUBLE);
        } else {
            statement.setDouble(columnIndex, x.getAsDouble());
        }
    }

    /**
     * Sets an OptionalDouble parameter in a CallableStatement using a parameter name.
     * If the OptionalDouble is {@code null} or empty, sets the parameter to SQL NULL.
     * Otherwise, sets the double value.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalDouble to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalDouble x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.DOUBLE);
        } else {
            statement.setDouble(parameterName, x.getAsDouble());
        }
    }

    /**
     * Appends the contained decimal value, or {@code null} for a null or empty optional.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalDouble to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final OptionalDouble x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            AbstractDoubleType.appendDouble(appendable, x.getAsDouble());
        }
    }

    /**
     * Writes the numeric value of a present optional. A null or empty optional produces {@code null} by default.
     * With {@code writeNullNumberAsZero}, it produces {@code 0.0}, which reads back as a present optional.
     * XML serializers mark an empty optional property with the {@code isNull="true"} attribute.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalDouble to write
     * @param config the serialization configuration; only {@code writeNullNumberAsZero} is consulted, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalDouble x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        final boolean absent = x == null || x.isEmpty();
        if (!NumberType.writeNullNumberIfNeeded(writer, absent, config)) {
            writer.write(absent ? 0.0d : x.getAsDouble());
        }
    }
}
