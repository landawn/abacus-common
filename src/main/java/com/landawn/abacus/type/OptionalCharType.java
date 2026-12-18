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
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.u.OptionalChar;

/**
 * Reads and writes {@link OptionalChar} values. JDBC stores a present character
 * as a single-character {@code VARCHAR} and an absent value as SQL null.
 */
public class OptionalCharType extends AbstractOptionalType<OptionalChar> {

    /** The type name constant for OptionalChar type identification, equal to {@code "OptionalChar"}. */
    public static final String OPTIONAL_CHAR = OptionalChar.class.getSimpleName();

    /**
     * Constructs a new OptionalCharType instance.
     * Instances are normally obtained via the TypeFactory rather than constructed directly.
     */
    protected OptionalCharType() {
        super(OPTIONAL_CHAR);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalChar> type = TypeFactory.getType(OptionalChar.class);
     * Class<OptionalChar> clazz = type.javaType();
     * // Returns: OptionalChar.class
     * }</pre>
     *
     * @return the {@link OptionalChar} class object
     */
    @Override
    public Class<OptionalChar> javaType() {
        return OptionalChar.class;
    }

    /**
     * Indicates whether values of this type can be compared.
     * OptionalChar values support comparison operations.
     *
     * @return {@code true}, as OptionalChar values are comparable
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Requests CSV quotation because a character can itself be the delimiter or quote.
     *
     * @return {@code true}, always, because a character value may collide with CSV delimiters/quotes
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return true;
    }

    /**
     * Returns the default value for OptionalChar type, which is an empty OptionalChar.
     *
     * @return OptionalChar.empty()
     */
    @Override
    public OptionalChar defaultValue() {
        return OptionalChar.empty();
    }

    /**
     * Converts an {@link OptionalChar} object to its string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalChar> type = TypeFactory.getType(OptionalChar.class);
     *
     * OptionalChar opt = OptionalChar.of('A');
     * String result = type.stringOf(opt);
     * // Returns: "A"
     *
     * opt = OptionalChar.of('z');
     * result = type.stringOf(opt);
     * // Returns: "z"
     *
     * opt = OptionalChar.empty();
     * result = type.stringOf(opt);
     * // Returns: null
     * }</pre>
     *
     * @param x the OptionalChar object to convert
     * @return a single-character string, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalChar x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.get());
    }

    /**
     * Reads a single UTF-16 code unit directly. Longer text uses the integer code-unit
     * syntax described in {@link AbstractCharacterType#valueOf(String)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalChar> type = TypeFactory.getType(OptionalChar.class);
     *
     * OptionalChar result = type.valueOf("A");
     * // Returns: OptionalChar.of('A')
     *
     * result = type.valueOf("x");
     * // Returns: OptionalChar.of('x')
     *
     * result = type.valueOf(null);
     * // Returns: OptionalChar.empty()
     *
     * result = type.valueOf("");
     * // Returns: OptionalChar.empty()
     * }</pre>
     *
     * @param str the string to convert
     * @return an OptionalChar containing the parsed character value, or empty if the input is empty or null
     * @throws NumberFormatException if the string has more than one character and cannot be parsed as an integer
     * @throws IllegalArgumentException if the string represents an integer outside the valid {@code char} range [0, 65535].
     * @see #valueOf(Object)
     * @see #stringOf(OptionalChar)
     */
    @Override
    public OptionalChar valueOf(final String str) throws NumberFormatException, IllegalArgumentException {
        return Strings.isEmpty(str) ? OptionalChar.empty() : OptionalChar.of(parseChar(str));
    }

    /**
     * Parses a region using the same rules as {@link #valueOf(String)}.
     *
     * @param cbuf the source characters, possibly {@code null}
     * @param offset the starting index
     * @param length the number of characters
     * @return the parsed value, or {@code OptionalChar.empty()} for null or empty input
     * @throws IndexOutOfBoundsException if the requested region lies outside a non-null array
     * @throws NumberFormatException if a longer token cannot be parsed as an integer
     * @throws IllegalArgumentException if the integer is outside the {@code char} range
     */
    @Override
    public OptionalChar valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, NumberFormatException, IllegalArgumentException {
        if (getClass() != OptionalCharType.class || cbuf == null || length == 0) {
            // Preserve custom text conversions and the inherited zero-length bounds check.
            return super.valueOf(cbuf, offset, length);
        }
        return OptionalChar.of(parseCharSlice(cbuf, offset, length));
    }

    /**
     * Converts an object to an {@link OptionalChar}, following the same rules as {@link CharacterType#valueOf(Object)}
     * and {@link MutableCharType#valueOf(Object)}: an integral {@link Number} is read as a UTF-16 code unit
     * ({@code 0..65535}), {@code String} inputs use {@link #valueOf(String)}, and {@code null} yields
     * {@link OptionalChar#empty()}. An {@code OptionalChar} is returned as is, a {@code Character} is wrapped, and any
     * other input is converted from its string form.
     *
     * <p>A number is therefore read as a character <i>code</i>, never as its digits: {@code Integer.valueOf(5)} yields
     * an {@code OptionalChar} holding the control character {@code U+0005}, and a {@code Float}, {@code Double} or {@code BigDecimal} holding a whole value
     * is integral too, so {@code 66.0} yields {@code OptionalChar.of('B')}. Only the {@code String} {@code "5"} yields the
     * digit {@code '5'}. A non-integral number such as {@code 66.5} is rejected with {@code NumberFormatException}.</p>
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@link OptionalChar} containing the converted character, or {@link OptionalChar#empty()} if
     *         {@code obj} is {@code null} or converts to {@code null}
     * @throws NumberFormatException if {@code obj} cannot be converted to a character
     * @throws IllegalArgumentException if {@code obj} is an integral number outside the {@code char} range
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public OptionalChar valueOf(final Object obj) throws NumberFormatException, IllegalArgumentException {
        if (obj == null) {
            return OptionalChar.empty();
        } else if (obj instanceof OptionalChar optionalChar) {
            return optionalChar;
        }

        // Unwrap optional/holder wrappers before Character conversion so wrapped Numbers (e.g. Optional.of(5),
        // OptionalInt.of(5), OptionalDouble.of(66.0)) follow the UTF-16 code-unit rule instead of stringifying.
        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return OptionalChar.empty();
        }

        if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        final Character ch = Type.of(Character.class).valueOf(unwrapped);

        return ch == null ? OptionalChar.empty() : OptionalChar.of(ch);
    }

    /**
     * Retrieves a string value from a ResultSet at the specified column index and wraps its first character in an
     * {@link OptionalChar}; any further characters (including the low half of a surrogate pair) are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalChar> type = TypeFactory.getType(OptionalChar.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getString(1)).thenReturn("A");
     * Mockito.when(rs.getString(2)).thenReturn(null);
     *
     * // Column contains character 'A'
     * OptionalChar opt = type.get(rs, 1);
     * // Returns: OptionalChar.of('A')
     *
     * // Column contains SQL NULL
     * opt = type.get(rs, 2);
     * // Returns: OptionalChar.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an OptionalChar containing the first character of the column value ({@code "AB"} yields {@code 'A'}),
     *         or empty if the column value is SQL NULL or an empty string
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public OptionalChar get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final String result = rs.getString(columnIndex);

        return Strings.isEmpty(result) ? OptionalChar.empty() : OptionalChar.of(result.charAt(0));
    }

    /**
     * Retrieves a string value from a ResultSet using the specified column label and wraps its first character in an
     * {@link OptionalChar}; any further characters (including the low half of a surrogate pair) are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalChar> type = TypeFactory.getType(OptionalChar.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getString("grade")).thenReturn("A");
     * Mockito.when(rs.getString("middle_initial")).thenReturn(null);
     *
     * // Column "grade" contains character 'A'
     * OptionalChar opt = type.get(rs, "grade");
     * // Returns: OptionalChar.of('A')
     *
     * // Column "middle_initial" contains SQL NULL
     * opt = type.get(rs, "middle_initial");
     * // Returns: OptionalChar.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an OptionalChar containing the first character of the column value ({@code "AB"} yields {@code 'A'}),
     *         or empty if the column value is SQL NULL or an empty string
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public OptionalChar get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final String result = rs.getString(columnName);

        return Strings.isEmpty(result) ? OptionalChar.empty() : OptionalChar.of(result.charAt(0));
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link OptionalChar}.
     * If the OptionalChar is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalChar> type = TypeFactory.getType(OptionalChar.class);
     * PreparedStatement stmt = Mockito.mock(PreparedStatement.class);
     *
     * OptionalChar opt = OptionalChar.of('A');
     * type.set(stmt, 2, opt);
     * // Sets parameter to 'A' (stored as VARCHAR string)
     *
     * opt = OptionalChar.empty();
     * type.set(stmt, 2, opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the OptionalChar value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalChar x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, Types.VARCHAR);
        } else {
            statement.setString(columnIndex, N.stringOf(x.get()));
        }
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link OptionalChar}.
     * If the OptionalChar is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalChar> type = TypeFactory.getType(OptionalChar.class);
     * CallableStatement stmt = Mockito.mock(CallableStatement.class);
     *
     * OptionalChar opt = OptionalChar.of('B');
     * type.set(stmt, "p_grade", opt);
     * // Sets parameter to 'B' (stored as VARCHAR string)
     *
     * opt = OptionalChar.empty();
     * type.set(stmt, "p_middle_initial", opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalChar value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalChar x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, Types.VARCHAR);
        } else {
            statement.setString(parameterName, N.stringOf(x.get()));
        }
    }

    /**
     * Appends the string representation of an {@link OptionalChar} to an Appendable.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalChar value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final OptionalChar x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(x.get());
        }
    }

    /**
     * Writes the character representation of an {@link OptionalChar} to a CharacterWriter.
     * Writes {@code "null"} if {@code x} is {@code null} or empty. Otherwise, if the
     * serialization configuration specifies a non-zero character quotation, the contained
     * character is wrapped in that quotation; when the wrapped character is a single quote,
     * the configured quotation is also a single quote, and the target is a JSON writer,
     * an escaping backslash is emitted before it. This method is typically used for JSON/XML serialization.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalChar value to write
     * @param config the serialization configuration specifying character quotation; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalChar x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            AbstractCharacterType.writeCharacter(writer, x.get(), config);
        }
    }
}
