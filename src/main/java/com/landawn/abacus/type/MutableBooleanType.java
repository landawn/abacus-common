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
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link com.landawn.abacus.util.MutableBoolean} objects.
 * <p>
 * This class provides serialization, deserialization, and database operations for
 * {@code MutableBoolean} instances, which are mutable wrappers around primitive
 * {@code boolean} values. Values are serialized as the unwrapped {@code boolean}
 * (i.e., {@code "true"} or {@code "false"}, identical to {@link BooleanType}).
 *
 * @see com.landawn.abacus.util.MutableBoolean
 * @see AbstractType
 */
public class MutableBooleanType extends AbstractType<MutableBoolean> {

    /** The type name constant for MutableBoolean type identification, equal to {@code "MutableBoolean"}. */
    public static final String MUTABLE_BOOLEAN = MutableBoolean.class.getSimpleName();

    /**
     * Constructor for {@code MutableBooleanType}.
     * Instances are created by the {@code TypeFactory}.
     */
    protected MutableBooleanType() {
        super(MUTABLE_BOOLEAN);
    }

    /**
     * Returns the {@link Class} object representing the {@link MutableBoolean} type.
     *
     * @return {@code MutableBoolean.class}
     */
    @Override
    public Class<MutableBoolean> javaType() {
        return MutableBoolean.class;
    }

    /**
     * Indicates whether values of this type are comparable.
     * {@link MutableBoolean} implements {@link Comparable}, so this always returns {@code true}.
     *
     * @return {@code true}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * {@code MutableBoolean} values are written as the bare literals {@code true}/{@code false}, exactly like
     * {@link BooleanType}, {@code AtomicBooleanType} and {@code OptionalBooleanType}, so no quotes are required.
     *
     * @return {@code false}, as MutableBoolean values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Converts a {@link MutableBoolean} object to its string representation ({@code "true"} or {@code "false"}).
     *
     * @param x the {@code MutableBoolean} object to convert, may be {@code null}
     * @return {@code "true"} or {@code "false"}, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final MutableBoolean x) {
        return x == null ? null : N.stringOf(x.value());
    }

    /**
     * Parses a boolean using {@link AbstractBooleanType#valueOf(String)} token and padding rules.
     *
     * @param str the input text, possibly {@code null}
     * @return a new {@link MutableBoolean}, or {@code null} for null or blank text
     * @throws IllegalArgumentException if {@code str} is not blank and, without its padding, is none of the accepted texts
     * @see #valueOf(Object)
     * @see #stringOf(MutableBoolean)
     */
    @Override
    public MutableBoolean valueOf(final String str) throws IllegalArgumentException {
        return Strings.isBlank(str) ? null : MutableBoolean.of(parseBoolean(str));
    }

    /**
     * Parses a region using the same token and padding rules as {@link #valueOf(String)}.
     *
     * @param cbuf the source characters, possibly {@code null}
     * @param offset the start of the region
     * @param length the number of characters
     * @return the parsed value, or {@code null} for null or blank input
     * @throws IndexOutOfBoundsException if the region lies outside a non-null array
     * @throws IllegalArgumentException if the nonblank text is not a boolean token
     */
    @Override
    public MutableBoolean valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, IllegalArgumentException {
        if (getClass() != MutableBooleanType.class || length == 0) {
            // Preserve custom text conversions and the inherited zero-length bounds check.
            return super.valueOf(cbuf, offset, length);
        }

        final Boolean value = parseBooleanSlice(cbuf, offset, length);
        return value == null ? null : MutableBoolean.of(value);
    }

    /**
     * Converts a scalar or a nested optional, nullable or holder value.
     * Numeric inputs follow the rules in {@link AbstractBooleanType#valueOf(Object)}
     * after unwrapping. Other values use their string representation.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the converted value, or {@code null} if {@code obj} is {@code null}, an empty optional/nullable, a wrapper
     *         holding {@code null}, or converts to an empty or blank string
     * @throws IllegalArgumentException if {@code obj} (or its unwrapped value) is an {@code Integer}, {@code Short} or
     *         {@code Byte} other than {@code -1}, {@code 0} or {@code 1}, a {@code Number} of any other class, or an
     *         object whose string form is not blank and is none of the texts {@link #valueOf(String)} accepts
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public MutableBoolean valueOf(final Object obj) throws IllegalArgumentException {
        if (obj == null) {
            return null;
        }

        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return null;
        }

        if (unwrapped instanceof Boolean b) {
            return MutableBoolean.of(b);
        } else if (unwrapped instanceof MutableBoolean mb) {
            return MutableBoolean.of(mb.value());
        } else if (unwrapped instanceof Number number) {
            // Read the Number itself, as Boolean does: through its string form a Long 1 would pass as the text "1",
            // though Boolean rejects a Long, and every rejection would be reported as text.
            return MutableBoolean.of(booleanOf(number));
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a boolean value from the specified column in the {@link ResultSet}
     * and wraps it in a {@link MutableBoolean}.
     * Returns {@code null} if the column value is SQL {@code NULL} (detected via {@link ResultSet#wasNull()}).
     *
     * @param rs the {@code ResultSet} containing the data
     * @param columnIndex the 1-based index of the column to retrieve
     * @return a {@code MutableBoolean} wrapping the retrieved value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableBoolean get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final boolean value = rs.getBoolean(columnIndex);

        return rs.wasNull() ? null : MutableBoolean.of(value);
    }

    /**
     * Retrieves a boolean value from the specified column in the {@link ResultSet}
     * and wraps it in a {@link MutableBoolean}.
     * Returns {@code null} if the column value is SQL {@code NULL} (detected via {@link ResultSet#wasNull()}).
     *
     * @param rs the {@code ResultSet} containing the data
     * @param columnName the label of the column to retrieve (as specified in the SQL AS clause)
     * @return a {@code MutableBoolean} wrapping the retrieved value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableBoolean get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final boolean value = rs.getBoolean(columnName);

        return rs.wasNull() ? null : MutableBoolean.of(value);
    }

    /**
     * Sets a {@link MutableBoolean} parameter in a {@link PreparedStatement} at the specified index.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#BOOLEAN}) is set;
     * otherwise the wrapped boolean value is stored.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code MutableBoolean} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final MutableBoolean x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.BOOLEAN);
        } else {
            statement.setBoolean(columnIndex, x.value());
        }
    }

    /**
     * Sets a {@link MutableBoolean} parameter in a {@link CallableStatement} by name.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#BOOLEAN}) is set;
     * otherwise the wrapped boolean value is stored.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code MutableBoolean} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final MutableBoolean x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.BOOLEAN);
        } else {
            statement.setBoolean(parameterName, x.value());
        }
    }

    /**
     * Appends the string representation of a {@link MutableBoolean} to an {@link Appendable}.
     * Writes {@code "true"}, {@code "false"}, or {@code "null"} (when {@code x} is {@code null}).
     *
     * @param appendable the target to write to
     * @param x the {@code MutableBoolean} to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final MutableBoolean x) throws NullPointerException, IOException {
        appendable.append((x == null) ? NULL_STRING : (x.value() ? TRUE_STRING : FALSE_STRING));
    }

    /**
     * Writes the character representation of a {@link MutableBoolean} to a {@link CharacterWriter}.
     * Writes {@code "true"}, {@code "false"}, or {@code "null"}.
     * When configured with {@link JsonXmlSerConfig#isWriteNullBooleanAsFalse()}, a {@code null}
     * wrapper is written as {@code false}; otherwise it is written as {@code null}.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code MutableBoolean} to write, may be {@code null}
     * @param config the serialization configuration controlling null-boolean output; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final MutableBoolean x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        AbstractBooleanType.writeBoolean(writer, x == null ? null : x.value(), config);
    }
}
