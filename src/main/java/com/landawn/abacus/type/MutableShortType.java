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
import com.landawn.abacus.util.MutableShort;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link com.landawn.abacus.util.MutableShort} objects.
 * <p>
 * This class provides serialization, deserialization, and database operations for
 * {@code MutableShort} instances, which are mutable wrappers around primitive
 * {@code short} values. Values are serialized as the unwrapped numeric short
 * (identical to {@link ShortType}).
 *
 * @see com.landawn.abacus.util.MutableShort
 * @see NumberType
 */
public class MutableShortType extends NumberType<MutableShort> {

    /** The type name constant for MutableShort type identification, equal to {@code "MutableShort"}. */
    public static final String MUTABLE_SHORT = MutableShort.class.getSimpleName();

    /**
     * Constructor for {@code MutableShortType}.
     * Instances are created by the {@code TypeFactory}.
     */
    protected MutableShortType() {
        super(MUTABLE_SHORT);
    }

    /**
     * Returns the {@link Class} object representing the {@link MutableShort} type.
     *
     * @return {@code MutableShort.class}
     */
    @Override
    public Class<MutableShort> javaType() {
        return MutableShort.class;
    }

    /**
     * Converts a {@link MutableShort} object to its decimal string representation.
     *
     * @param x the {@code MutableShort} object to convert, may be {@code null}
     * @return the decimal string representation of the short value, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final MutableShort x) {
        return x == null ? null : N.stringOf(x.value());
    }

    /**
     * Parses a string to create a {@link MutableShort} object.
     *
     * @param str the string to parse, may be {@code null} or empty
     * @return a {@code MutableShort} containing the parsed short value,
     *         or {@code null} if the input is {@code null} or empty
     * @throws NumberFormatException if the string is not a valid integer token
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code short} range
     * @see #valueOf(Object)
     * @see #stringOf(MutableShort)
     */
    @Override
    public MutableShort valueOf(final String str) throws NumberFormatException, ArithmeticException {
        return Strings.isEmpty(str) ? null : MutableShort.of(Numbers.toShort(str));
    }

    /**
     * Parses a slice with the grammar and empty-value policy of {@link #valueOf(String)}.
     *
     * @throws NumberFormatException if the nonempty slice is malformed
     * @throws ArithmeticException if the integer is outside the target range
     */
    @Override
    public MutableShort valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, NumberFormatException, ArithmeticException {
        final long value = getClass() == MutableShortType.class ? plainInteger(cbuf, offset, length) : Long.MIN_VALUE;
        return value >= Short.MIN_VALUE && value <= Short.MAX_VALUE ? MutableShort.of((short) value) : super.valueOf(cbuf, offset, length);
    }

    /**
     * Converts an object to a new {@link MutableShort}.
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a new {@code MutableShort} containing the converted value, or {@code null} if {@code obj} is {@code null},
     *         an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} is not a valid integer token
     * @throws ArithmeticException if the string representation of {@code obj} is outside the {@code short} range
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public MutableShort valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return null;
        }

        if (unwrapped instanceof MutableShort ms) {
            return MutableShort.of(ms.value());
        } else if (unwrapped instanceof Short || unwrapped instanceof Byte) {
            return MutableShort.of(((Number) unwrapped).shortValue());
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a short value from the specified column in the {@link ResultSet}
     * and wraps it in a {@link MutableShort}.
     * Returns {@code null} if the column value is SQL {@code NULL} (detected via {@link ResultSet#wasNull()}).
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the 1-based index of the column to retrieve
     * @return a {@code MutableShort} wrapping the retrieved value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableShort get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final short value = rs.getShort(columnIndex);

        return rs.wasNull() ? null : MutableShort.of(value);
    }

    /**
     * Retrieves a short value from the specified column in the {@link ResultSet}
     * and wraps it in a {@link MutableShort}.
     * Returns {@code null} if the column value is SQL {@code NULL} (detected via {@link ResultSet#wasNull()}).
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the label of the column to retrieve (as specified in the SQL AS clause)
     * @return a {@code MutableShort} wrapping the retrieved value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableShort get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final short value = rs.getShort(columnName);

        return rs.wasNull() ? null : MutableShort.of(value);
    }

    /**
     * Sets a {@link MutableShort} parameter in a {@link PreparedStatement} at the specified index.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#SMALLINT}) is set;
     * otherwise the wrapped short value is stored.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code MutableShort} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final MutableShort x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.SMALLINT);
        } else {
            statement.setShort(columnIndex, x.value());
        }
    }

    /**
     * Sets a {@link MutableShort} parameter in a {@link CallableStatement} by name.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#SMALLINT}) is set;
     * otherwise the wrapped short value is stored.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code MutableShort} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final MutableShort x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.SMALLINT);
        } else {
            statement.setShort(parameterName, x.value());
        }
    }

    /**
     * Appends the decimal string representation of a {@link MutableShort} to an {@link Appendable}.
     * Writes {@code "null"} when {@code x} is {@code null}.
     *
     * @param appendable the target to write to
     * @param x the {@code MutableShort} to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final MutableShort x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            AbstractIntegerType.appendInt(appendable, x.value());
        }
    }

    /**
     * Writes the short value of a {@link MutableShort} to a {@link CharacterWriter}.
     * Writes {@code null} when {@code x} is {@code null}, or zero when
     * {@link JsonXmlSerConfig#isWriteNullNumberAsZero()} is enabled.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code MutableShort} to write, may be {@code null}
     * @param config the serialization configuration controlling null-number output; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final MutableShort x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (!writeNullNumberIfNeeded(writer, x == null, config)) {
            writer.write(x == null ? (short) 0 : x.value());
        }
    }
}
