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
import com.landawn.abacus.util.MutableByte;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link com.landawn.abacus.util.MutableByte} objects.
 * <p>
 * This class provides serialization, deserialization, and database operations for
 * {@code MutableByte} instances, which are mutable wrappers around primitive
 * {@code byte} values. Values are serialized as the unwrapped numeric byte
 * (identical to {@link ByteType}).
 *
 * @see com.landawn.abacus.util.MutableByte
 * @see NumberType
 */
public class MutableByteType extends NumberType<MutableByte> {

    /** The type name constant for MutableByte type identification, equal to {@code "MutableByte"}. */
    public static final String MUTABLE_BYTE = MutableByte.class.getSimpleName();

    /**
     * Constructor for {@code MutableByteType}.
     * Instances are created by the {@code TypeFactory}.
     */
    protected MutableByteType() {
        super(MUTABLE_BYTE);
    }

    /**
     * Returns the {@link Class} object representing the {@link MutableByte} type.
     *
     * @return {@code MutableByte.class}
     */
    @Override
    public Class<MutableByte> javaType() {
        return MutableByte.class;
    }

    /**
     * Converts a {@link MutableByte} object to its decimal string representation.
     *
     * @param x the {@code MutableByte} object to convert, may be {@code null}
     * @return the decimal string representation of the byte value, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final MutableByte x) {
        return x == null ? null : N.stringOf(x.value());
    }

    /**
     * Parses a string to create a {@link MutableByte} object.
     *
     * @param str the string to parse, may be {@code null} or empty
     * @return a {@code MutableByte} containing the parsed byte value,
     *         or {@code null} if the input is {@code null} or empty
     * @throws NumberFormatException if the string is not a valid integer token
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code byte} range
     * @see #valueOf(Object)
     * @see #stringOf(MutableByte)
     */
    @Override
    public MutableByte valueOf(final String str) throws NumberFormatException, ArithmeticException {
        return Strings.isEmpty(str) ? null : MutableByte.of(Numbers.toByte(str));
    }

    /**
     * Parses a slice with the grammar and empty-value policy of {@link #valueOf(String)}.
     *
     * @throws NumberFormatException if the nonempty slice is malformed
     * @throws ArithmeticException if the integer is outside the target range
     */
    @Override
    public MutableByte valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, NumberFormatException, ArithmeticException {
        final long value = getClass() == MutableByteType.class ? plainInteger(cbuf, offset, length) : Long.MIN_VALUE;
        return value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE ? MutableByte.of((byte) value) : super.valueOf(cbuf, offset, length);
    }

    /**
     * Converts an object to a new {@link MutableByte}.
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a new {@code MutableByte} containing the converted value, or {@code null} if {@code obj} is {@code null},
     *         an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} is not a valid integer token
     * @throws ArithmeticException if the string representation of {@code obj} is outside the {@code byte} range
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public MutableByte valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return null;
        }

        if (unwrapped instanceof MutableByte mb) {
            return MutableByte.of(mb.value());
        } else if (unwrapped instanceof Byte b) {
            return MutableByte.of(b);
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a byte value from the specified column in the {@link ResultSet}
     * and wraps it in a {@link MutableByte}.
     * Returns {@code null} if the column value is SQL {@code NULL} (detected via {@link ResultSet#wasNull()}).
     *
     * @param rs the {@code ResultSet} containing the data
     * @param columnIndex the 1-based index of the column to retrieve
     * @return a {@code MutableByte} wrapping the retrieved value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableByte get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final byte value = rs.getByte(columnIndex);

        return rs.wasNull() ? null : MutableByte.of(value);
    }

    /**
     * Retrieves a byte value from the specified column in the {@link ResultSet}
     * and wraps it in a {@link MutableByte}.
     * Returns {@code null} if the column value is SQL {@code NULL} (detected via {@link ResultSet#wasNull()}).
     *
     * @param rs the {@code ResultSet} containing the data
     * @param columnName the label of the column to retrieve (as specified in the SQL AS clause)
     * @return a {@code MutableByte} wrapping the retrieved value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableByte get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final byte value = rs.getByte(columnName);

        return rs.wasNull() ? null : MutableByte.of(value);
    }

    /**
     * Sets a {@link MutableByte} parameter in a {@link PreparedStatement} at the specified index.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#TINYINT}) is set;
     * otherwise the wrapped byte value is stored.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code MutableByte} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final MutableByte x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.TINYINT);
        } else {
            statement.setByte(columnIndex, x.value());
        }
    }

    /**
     * Sets a {@link MutableByte} parameter in a {@link CallableStatement} by name.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#TINYINT}) is set;
     * otherwise the wrapped byte value is stored.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code MutableByte} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final MutableByte x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.TINYINT);
        } else {
            statement.setByte(parameterName, x.value());
        }
    }

    /**
     * Appends the decimal string representation of a {@link MutableByte} to an {@link Appendable}.
     * Writes {@code "null"} when {@code x} is {@code null}.
     *
     * @param appendable the target to write to
     * @param x the {@code MutableByte} to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final MutableByte x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            AbstractIntegerType.appendInt(appendable, x.value());
        }
    }

    /**
     * Writes the byte value of a {@link MutableByte} to a {@link CharacterWriter}.
     * Writes {@code null} when {@code x} is {@code null}, or zero when
     * {@link JsonXmlSerConfig#isWriteNullNumberAsZero()} is enabled.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code MutableByte} to write, may be {@code null}
     * @param config the serialization configuration controlling null-number output; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final MutableByte x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (!writeNullNumberIfNeeded(writer, x == null, config)) {
            writer.write(x == null ? (byte) 0 : x.value());
        }
    }
}
