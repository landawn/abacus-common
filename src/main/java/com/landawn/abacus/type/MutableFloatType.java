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
import com.landawn.abacus.util.MutableFloat;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link com.landawn.abacus.util.MutableFloat} objects.
 * <p>
 * This class provides serialization, deserialization, and database operations for
 * {@code MutableFloat} instances, which are mutable wrappers around primitive
 * {@code float} values. Values are serialized as the unwrapped numeric float
 * (identical to {@link FloatType}).
 *
 * @see com.landawn.abacus.util.MutableFloat
 * @see NumberType
 */
public class MutableFloatType extends NumberType<MutableFloat> {

    /** The type name constant for MutableFloat type identification, equal to {@code "MutableFloat"}. */
    public static final String MUTABLE_FLOAT = MutableFloat.class.getSimpleName();

    /**
     * Constructor for {@code MutableFloatType}.
     * Instances are created by the {@code TypeFactory}.
     */
    protected MutableFloatType() {
        super(MUTABLE_FLOAT);
    }

    /**
     * Returns the {@link Class} object representing the {@link MutableFloat} type.
     *
     * @return {@code MutableFloat.class}
     */
    @Override
    public Class<MutableFloat> javaType() {
        return MutableFloat.class;
    }

    /**
     * Converts a {@link MutableFloat} object to its decimal string representation.
     *
     * @param x the {@code MutableFloat} object to convert, may be {@code null}
     * @return the decimal string representation of the float value, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final MutableFloat x) {
        return x == null ? null : N.stringOf(x.value());
    }

    /**
     * Parses a string to create a {@link MutableFloat} object.
     *
     * @param str the string to parse, may be {@code null} or empty
     * @return a {@code MutableFloat} containing the parsed float value,
     *         or {@code null} if the input is {@code null} or empty
     * @throws NumberFormatException if the string cannot be parsed as a float
     * @see #valueOf(Object)
     * @see #stringOf(MutableFloat)
     */
    @Override
    public MutableFloat valueOf(final String str) throws NumberFormatException {
        if (Strings.isEmpty(str)) {
            return null;
        }

        final double value = shortFloatingPoint(str, true);
        return MutableFloat.of(Double.isNaN(value) ? Numbers.toFloat(str) : (float) value);
    }

    /**
     * Parses a slice with the grammar and empty-value policy of {@link #valueOf(String)}.
     *
     * @throws NumberFormatException if the nonempty slice is malformed
     */
    @Override
    public MutableFloat valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, NumberFormatException {
        final double value = getClass() == MutableFloatType.class ? shortFloatingPoint(cbuf, offset, length, true) : Double.NaN;
        return Double.isNaN(value) ? super.valueOf(cbuf, offset, length) : MutableFloat.of((float) value);
    }

    /**
     * Converts an object to a new {@link MutableFloat}.
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a new {@code MutableFloat} containing the converted value, or {@code null} if {@code obj} is {@code null},
     *         an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} cannot be parsed as a {@code float}
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public MutableFloat valueOf(final Object obj) throws NumberFormatException {
        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return null;
        }

        if (unwrapped instanceof MutableFloat mf) {
            return MutableFloat.of(mf.value());
        } else if (unwrapped instanceof Float || unwrapped instanceof Short || unwrapped instanceof Byte) {
            return MutableFloat.of(((Number) unwrapped).floatValue());
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a float value from the specified column in the {@link ResultSet}
     * and wraps it in a {@link MutableFloat}.
     * Returns {@code null} if the column value is SQL {@code NULL} (detected via {@link ResultSet#wasNull()}).
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the 1-based index of the column to retrieve
     * @return a {@code MutableFloat} wrapping the retrieved value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableFloat get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final float value = rs.getFloat(columnIndex);

        return rs.wasNull() ? null : MutableFloat.of(value);
    }

    /**
     * Retrieves a float value from the specified column in the {@link ResultSet}
     * and wraps it in a {@link MutableFloat}.
     * Returns {@code null} if the column value is SQL {@code NULL} (detected via {@link ResultSet#wasNull()}).
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the label of the column to retrieve (as specified in the SQL AS clause)
     * @return a {@code MutableFloat} wrapping the retrieved value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableFloat get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final float value = rs.getFloat(columnName);

        return rs.wasNull() ? null : MutableFloat.of(value);
    }

    /**
     * Sets a {@link MutableFloat} parameter in a {@link PreparedStatement} at the specified index.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#REAL}) is set;
     * otherwise the wrapped float value is stored.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code MutableFloat} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final MutableFloat x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.REAL);
        } else {
            statement.setFloat(columnIndex, x.value());
        }
    }

    /**
     * Sets a {@link MutableFloat} parameter in a {@link CallableStatement} by name.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#REAL}) is set;
     * otherwise the wrapped float value is stored.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code MutableFloat} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final MutableFloat x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.REAL);
        } else {
            statement.setFloat(parameterName, x.value());
        }
    }

    /**
     * Appends the decimal string representation of a {@link MutableFloat} to an {@link Appendable}.
     * Writes {@code "null"} when {@code x} is {@code null}.
     *
     * @param appendable the target to write to
     * @param x the {@code MutableFloat} to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final MutableFloat x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            AbstractFloatType.appendFloat(appendable, x.value());
        }
    }

    /**
     * Writes the float value of a {@link MutableFloat} to a {@link CharacterWriter}.
     * Writes {@code null} when {@code x} is {@code null}, or zero when
     * {@link JsonXmlSerConfig#isWriteNullNumberAsZero()} is enabled.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code MutableFloat} to write, may be {@code null}
     * @param config the serialization configuration controlling null-number output; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final MutableFloat x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (!writeNullNumberIfNeeded(writer, x == null, config)) {
            writer.write(x == null ? 0.0f : x.value());
        }
    }
}
