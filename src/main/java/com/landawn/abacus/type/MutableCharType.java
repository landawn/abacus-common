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
import com.landawn.abacus.util.MutableChar;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link com.landawn.abacus.util.MutableChar} objects.
 * <p>
 * This class provides serialization, deserialization, and database operations for
 * {@code MutableChar} instances, which are mutable wrappers around primitive
 * {@code char} values. Values are serialized as the unwrapped character
 * (identical to {@link CharacterType}); database storage uses SQL {@code VARCHAR}
 * for the single-character string value.
 *
 * @see com.landawn.abacus.util.MutableChar
 * @see AbstractType
 */
public class MutableCharType extends AbstractType<MutableChar> {

    /** The type name constant for MutableChar type identification, equal to {@code "MutableChar"}. */
    public static final String MUTABLE_CHAR = MutableChar.class.getSimpleName();

    /**
     * Constructor for {@code MutableCharType}.
     * Instances are created by the {@code TypeFactory}.
     */
    protected MutableCharType() {
        super(MUTABLE_CHAR);
    }

    /**
     * Returns the {@link Class} object representing the {@link MutableChar} type.
     *
     * @return {@code MutableChar.class}
     */
    @Override
    public Class<MutableChar> javaType() {
        return MutableChar.class;
    }

    /**
     * Indicates whether values of this type are comparable.
     * {@link MutableChar} implements {@link Comparable}, so this returns {@code true}.
     *
     * @return {@code true}, indicating that MutableChar values can be compared
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Converts a {@link MutableChar} object to its single-character string representation.
     *
     * @param x the {@code MutableChar} object to convert, may be {@code null}
     * @return the single-character string representation, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final MutableChar x) {
        return x == null ? null : N.stringOf(x.value());
    }

    /**
     * Parses a string to create a {@link MutableChar} object.
     * A single-character string yields that character; a longer string is parsed as an
     * integer and cast to the corresponding {@code char} (e.g. {@code "65"} yields {@code 'A'}).
     *
     * @param str the string to parse, may be {@code null} or empty
     * @return a {@code MutableChar} containing the parsed character,
     *         or {@code null} if the input is {@code null} or empty
     * @throws NumberFormatException if the string has more than one character and cannot be parsed as an integer
     * @throws IllegalArgumentException if the string represents an integer outside the valid char range [0, 65535].
     * @see #valueOf(Object)
     * @see #stringOf(MutableChar)
     */
    @Override
    public MutableChar valueOf(final String str) throws NumberFormatException, IllegalArgumentException {
        return Strings.isEmpty(str) ? null : MutableChar.of(parseChar(str));
    }

    /**
     * Parses a region using the same rules as {@link #valueOf(String)}.
     *
     * @param cbuf the source characters, possibly {@code null}
     * @param offset the starting index
     * @param length the number of characters
     * @return the parsed value, or {@code null} for null or empty input
     * @throws IndexOutOfBoundsException if the requested region lies outside a non-null array
     * @throws NumberFormatException if a longer token cannot be parsed as an integer
     * @throws IllegalArgumentException if the integer is outside the {@code char} range
     */
    @Override
    public MutableChar valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, NumberFormatException, IllegalArgumentException {
        if (getClass() != MutableCharType.class || cbuf == null || length == 0) {
            // Preserve custom text conversions and the inherited zero-length bounds check.
            return super.valueOf(cbuf, offset, length);
        }
        return MutableChar.of(parseCharSlice(cbuf, offset, length));
    }

    /**
     * Converts an object to a new {@link MutableChar}, reading it exactly as the {@link Character} type does.
     *
     * <ul>
     *   <li>{@code null}: returns {@code null}</li>
     *   <li>a {@code MutableChar}: returns a new {@code MutableChar} holding the same character</li>
     *   <li>a {@code String}: parsed by {@link #valueOf(String)}</li>
     *   <li>anything else: converted by the {@code Character} type's {@code valueOf(Object)}, so an integral
     *       {@link Number} is a UTF-16 code unit ({@code 5} becomes U+0005, {@code 65.0} becomes {@code 'A'}),
     *       range-checked with {@link IllegalArgumentException}, and a fractional number is rejected</li>
     * </ul>
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a new {@code MutableChar}, or {@code null} if {@code obj} is {@code null} or converts to {@code null}
     * @throws NumberFormatException if {@code obj} cannot be read as a character
     * @throws IllegalArgumentException if {@code obj} is a number outside the {@code char} range
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public MutableChar valueOf(final Object obj) throws NumberFormatException, IllegalArgumentException {
        // Bug fix: MutableChar went through the value's text, so valueOf((Object) 5) gave '5' while the Character type,
        // whose number rule was kept by owner decision, gives U+0005. Delegate to the Character type (after unwrapping
        // optional/holder wrappers) so bare and wrapped numbers agree.
        if (obj == null) {
            return null;
        } else if (obj instanceof MutableChar mutableChar) {
            return MutableChar.of(mutableChar.value());
        }

        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return null;
        }

        if (unwrapped instanceof MutableChar mutableChar) {
            return MutableChar.of(mutableChar.value());
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        final Character ch = Type.of(Character.class).valueOf(unwrapped);

        return ch == null ? null : MutableChar.of(ch);
    }

    /**
     * Retrieves a string value from the specified column in the {@link ResultSet}
     * and wraps its first character in a {@link MutableChar}.
     *
     * @param rs the {@code ResultSet} containing the data
     * @param columnIndex the 1-based index of the column to retrieve
     * @return a {@code MutableChar} wrapping the retrieved character value,
     *         or {@code null} if the column value is SQL {@code NULL} or an empty string
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableChar get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final String result = rs.getString(columnIndex);

        return Strings.isEmpty(result) ? null : MutableChar.of(result.charAt(0));
    }

    /**
     * Retrieves a string value from the specified column in the {@link ResultSet}
     * and wraps its first character in a {@link MutableChar}.
     *
     * @param rs the {@code ResultSet} containing the data
     * @param columnName the label of the column to retrieve (as specified in the SQL AS clause)
     * @return a {@code MutableChar} wrapping the retrieved character value,
     *         or {@code null} if the column value is SQL {@code NULL} or an empty string
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public MutableChar get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final String result = rs.getString(columnName);

        return Strings.isEmpty(result) ? null : MutableChar.of(result.charAt(0));
    }

    /**
     * Sets a {@link MutableChar} parameter in a {@link PreparedStatement} at the specified index.
     * The character is stored as a single-character string (SQL {@code VARCHAR}) value.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#VARCHAR}) is set.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code MutableChar} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final MutableChar x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.VARCHAR);
        } else {
            statement.setString(columnIndex, N.stringOf(x.value()));
        }
    }

    /**
     * Sets a {@link MutableChar} parameter in a {@link CallableStatement} by name.
     * The character is stored as a single-character string (SQL {@code VARCHAR}) value.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#VARCHAR}) is set.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code MutableChar} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final MutableChar x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.VARCHAR);
        } else {
            statement.setString(parameterName, N.stringOf(x.value()));
        }
    }

    /**
     * Appends the character value of a {@link MutableChar} directly to an {@link Appendable}
     * (unquoted, as a single character).
     * Writes the literal string {@code "null"} when {@code x} is {@code null}.
     *
     * @param appendable the target to write to
     * @param x the {@code MutableChar} to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final MutableChar x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(x.value());
        }
    }

    /**
     * Writes the character value of a {@link MutableChar} to a {@link CharacterWriter}.
     * If {@code config} specifies a character quotation character (via
     * {@link com.landawn.abacus.parser.JsonXmlSerConfig#getCharQuotation()}),
     * the character is wrapped in that quotation character; otherwise it is written unquoted.
     * When the wrapped character is a single quote, the configured quotation is also a single quote, and the
     * target is a JSON writer, an escaping backslash is emitted before it.
     * Writes {@code "null"} when {@code x} is {@code null}.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code MutableChar} to write, may be {@code null}
     * @param config the serialization configuration; may specify a character quotation character
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final MutableChar x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            // The writer can invoke callbacks. Escape and emit the same snapshot even if they mutate x.
            final char value = x.value();
            AbstractCharacterType.writeCharacter(writer, value, config);
        }
    }
}
