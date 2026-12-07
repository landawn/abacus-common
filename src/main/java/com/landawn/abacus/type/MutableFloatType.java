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
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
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
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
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
        return Strings.isEmpty(str) ? null : MutableFloat.of(Numbers.toFloat(str));
    }

    /**
     * Converts an object to a new {@link MutableFloat}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return a new {@code MutableFloat} containing the converted value, or {@code null} if {@code obj} is {@code null},
     *         an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} cannot be parsed as a {@code float}
     */
    @Override
    public MutableFloat valueOf(final Object obj) throws NumberFormatException {
        if (obj == null) {
            return null;
        } else if (obj instanceof MutableFloat mf) {
            return MutableFloat.of(mf.value());
        }

        final Object val = Utils.unwrapValue(obj);

        if (val == Utils.EMPTY_WRAPPER || val == null) {
            return null;
        }

        final Object unwrapped = val == Utils.NOT_A_WRAPPER ? obj : val;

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
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form and ignores string quotation/escaping config.
     *
     * @param appendable the target to write to
     * @param x the {@code MutableFloat} to append, may be {@code null}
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
    public void appendTo(final Appendable appendable, final MutableFloat x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(N.stringOf(x.value()));
        }
    }

    /**
     * Writes the float value of a {@link MutableFloat} to a {@link CharacterWriter}.
     * Writes {@code null} when {@code x} is {@code null}, or zero when
     * {@link JsonXmlSerConfig#isWriteNullNumberAsZero()} is enabled.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes this type's literal form to the
     * {@code CharacterWriter}. String quotation/escaping config is ignored.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML literal output,
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code MutableFloat} to write, may be {@code null}
     * @param config the serialization configuration controlling null-number output; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final MutableFloat x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            if (config != null && config.isWriteNullNumberAsZero()) {
                writer.write(0.0f);
            } else {
                writer.write(NULL_CHAR_ARRAY);
            }
        } else {
            writer.write(x.value());
        }
    }
}
