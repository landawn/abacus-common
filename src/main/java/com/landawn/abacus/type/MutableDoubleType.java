/*
 * Copyright (c) 2016, Haiyang Li. All rights reserved.
 */

package com.landawn.abacus.type;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.MutableDouble;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link com.landawn.abacus.util.MutableDouble} objects.
 * <p>
 * This class provides serialization, deserialization, and database operations for
 * {@code MutableDouble} instances, which are mutable wrappers around primitive
 * {@code double} values. Values are serialized as the unwrapped numeric double
 * (identical to {@link DoubleType}).
 *
 * @see com.landawn.abacus.util.MutableDouble
 * @see NumberType
 */
public class MutableDoubleType extends NumberType<MutableDouble> {

    /** The type name constant for MutableDouble type identification, equal to {@code "MutableDouble"}. */
    public static final String MUTABLE_DOUBLE = MutableDouble.class.getSimpleName();

    /**
     * Constructor for {@code MutableDoubleType}.
     * Instances are created by the {@code TypeFactory}.
     */
    protected MutableDoubleType() {
        super(MUTABLE_DOUBLE);
    }

    /**
     * Returns the {@link Class} object representing the {@link MutableDouble} type.
     *
     * @return {@code MutableDouble.class}
     */
    @Override
    public Class<MutableDouble> javaType() {
        return MutableDouble.class;
    }

    /**
     * Converts a {@link MutableDouble} object to its decimal string representation.
     *
     * @param x the {@code MutableDouble} object to convert, may be {@code null}
     * @return the decimal string representation of the double value, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final MutableDouble x) {
        return x == null ? null : N.stringOf(x.value());
    }

    /**
     * Parses a string to create a {@link MutableDouble} object.
     *
     * @param str the string to parse, may be {@code null} or empty
     * @return a {@code MutableDouble} containing the parsed double value,
     *         or {@code null} if the input is {@code null} or empty
     * @throws NumberFormatException if the string cannot be parsed as a double
     * @see #valueOf(Object)
     * @see #stringOf(MutableDouble)
     */
    @Override
    public MutableDouble valueOf(final String str) throws NumberFormatException {
        if (Strings.isEmpty(str)) {
            return null;
        }

        final double value = shortFloatingPoint(str, false);
        return MutableDouble.of(Double.isNaN(value) ? Numbers.toDouble(str) : value);
    }

    /**
     * Parses a slice with the grammar and empty-value policy of {@link #valueOf(String)}.
     *
     * @throws NumberFormatException if the nonempty slice is malformed
     */
    @Override
    public MutableDouble valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, NumberFormatException {
        final double value = getClass() == MutableDoubleType.class ? shortFloatingPoint(cbuf, offset, length, false) : Double.NaN;
        return Double.isNaN(value) ? super.valueOf(cbuf, offset, length) : MutableDouble.of(value);
    }

    /**
     * Converts an object to a new {@link MutableDouble}.
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a new {@code MutableDouble} containing the converted value, or {@code null} if {@code obj} is {@code null},
     *         an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} cannot be parsed as a {@code double}
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public MutableDouble valueOf(final Object obj) throws NumberFormatException {
        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return null;
        }

        if (unwrapped instanceof MutableDouble md) {
            return MutableDouble.of(md.value());
        } else if (unwrapped instanceof Double || unwrapped instanceof Integer || unwrapped instanceof Short || unwrapped instanceof Byte) {
            return MutableDouble.of(((Number) unwrapped).doubleValue());
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a double value from the specified column in the {@link ResultSet}
     * and wraps it in a {@link MutableDouble}.
     * Returns {@code null} if the column value is SQL {@code NULL} (detected via {@link ResultSet#wasNull()}).
     *
     * @param rs the {@code ResultSet} containing the data
     * @param columnIndex the 1-based index of the column to retrieve
     * @return a {@code MutableDouble} wrapping the retrieved value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableDouble get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final double value = rs.getDouble(columnIndex);

        return rs.wasNull() ? null : MutableDouble.of(value);
    }

    /**
     * Retrieves a double value from the specified column in the {@link ResultSet}
     * and wraps it in a {@link MutableDouble}.
     * Returns {@code null} if the column value is SQL {@code NULL} (detected via {@link ResultSet#wasNull()}).
     *
     * @param rs the {@code ResultSet} containing the data
     * @param columnName the label of the column to retrieve (as specified in the SQL AS clause)
     * @return a {@code MutableDouble} wrapping the retrieved value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableDouble get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final double value = rs.getDouble(columnName);

        return rs.wasNull() ? null : MutableDouble.of(value);
    }

    /**
     * Sets a {@link MutableDouble} parameter in a {@link PreparedStatement} at the specified index.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#DOUBLE}) is set;
     * otherwise the wrapped double value is stored.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code MutableDouble} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final MutableDouble x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.DOUBLE);
        } else {
            statement.setDouble(columnIndex, x.value());
        }
    }

    /**
     * Sets a {@link MutableDouble} parameter in a {@link CallableStatement} by name.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#DOUBLE}) is set;
     * otherwise the wrapped double value is stored.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code MutableDouble} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final MutableDouble x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.DOUBLE);
        } else {
            statement.setDouble(parameterName, x.value());
        }
    }

    /**
     * Appends the decimal string representation of a {@link MutableDouble} to an {@link Appendable}.
     * Writes {@code "null"} when {@code x} is {@code null}.
     *
     * @param appendable the target to write to
     * @param x the {@code MutableDouble} to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final MutableDouble x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            AbstractDoubleType.appendDouble(appendable, x.value());
        }
    }

    /**
     * Writes the double value of a {@link MutableDouble} to a {@link CharacterWriter}.
     * Writes {@code null} when {@code x} is {@code null}, or zero when
     * {@link JsonXmlSerConfig#isWriteNullNumberAsZero()} is enabled.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code MutableDouble} to write, may be {@code null}
     * @param config the serialization configuration controlling null-number output; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final MutableDouble x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (!writeNullNumberIfNeeded(writer, x == null, config)) {
            writer.write(x == null ? 0.0d : x.value());
        }
    }
}
