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
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.u.OptionalBoolean;

/**
 * Reads, writes and binds {@link OptionalBoolean} values. The empty optional
 * represents an absent boolean and maps to SQL null.
 */
public class OptionalBooleanType extends AbstractOptionalType<OptionalBoolean> {

    /** The type name constant for OptionalBoolean type identification, equal to {@code "OptionalBoolean"}. */
    public static final String OPTIONAL_BOOLEAN = OptionalBoolean.class.getSimpleName();

    /**
     * Constructs a new OptionalBooleanType instance.
     * Instances are normally obtained via the TypeFactory rather than constructed directly.
     */
    protected OptionalBooleanType() {
        super(OPTIONAL_BOOLEAN);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalBoolean> type = TypeFactory.getType(OptionalBoolean.class);
     * Class<OptionalBoolean> clazz = type.javaType();
     * // Returns: OptionalBoolean.class
     * }</pre>
     *
     * @return the {@link OptionalBoolean} class object
     */
    @Override
    public Class<OptionalBoolean> javaType() {
        return OptionalBoolean.class;
    }

    /**
     * Indicates whether values of this type can be compared.
     * OptionalBoolean values support comparison operations.
     *
     * @return {@code true}, as OptionalBoolean values are comparable
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalBoolean values do not require quotes in CSV.
     *
     * @return {@code false}, as OptionalBoolean values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Returns the default value for OptionalBoolean type, which is an empty OptionalBoolean.
     *
     * @return OptionalBoolean.empty()
     */
    @Override
    public OptionalBoolean defaultValue() {
        return OptionalBoolean.empty();
    }

    /**
     * Converts an {@link OptionalBoolean} object to its string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalBoolean> type = TypeFactory.getType(OptionalBoolean.class);
     *
     * OptionalBoolean opt = OptionalBoolean.of(true);
     * String result = type.stringOf(opt);
     * // Returns: "true"
     *
     * opt = OptionalBoolean.of(false);
     * result = type.stringOf(opt);
     * // Returns: "false"
     *
     * opt = OptionalBoolean.empty();
     * result = type.stringOf(opt);
     * // Returns: null
     * }</pre>
     *
     * @param x the OptionalBoolean object to convert
     * @return "true" or "false" if the Optional contains a value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalBoolean x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.get());
    }

    /**
     * Converts a string representation to an {@link OptionalBoolean} object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalBoolean> type = TypeFactory.getType(OptionalBoolean.class);
     *
     * OptionalBoolean result = type.valueOf("true");
     * // Returns: OptionalBoolean.of(true)
     *
     * result = type.valueOf("false");
     * // Returns: OptionalBoolean.of(false)
     *
     * result = type.valueOf(null);
     * // Returns: OptionalBoolean.empty()
     *
     * result = type.valueOf("");
     * // Returns: OptionalBoolean.empty()
     *
     * result = type.valueOf("  ");
     * // Returns: OptionalBoolean.empty()
     *
     * result = type.valueOf("Y");
     * // Returns: OptionalBoolean.of(true)
     *
     * type.valueOf("yes");
     * // Throws IllegalArgumentException
     * }</pre>
     *
     * @param str the input text, following the tokens and padding rules in {@link AbstractBooleanType#valueOf(String)}
     * @return the parsed value, or an empty optional if the input is null or blank
     * @throws IllegalArgumentException if {@code str} is not blank and, without its padding, is none of the accepted texts
     * @see #valueOf(Object)
     * @see #stringOf(OptionalBoolean)
     */
    @Override
    public OptionalBoolean valueOf(final String str) throws IllegalArgumentException {
        return Strings.isBlank(str) ? OptionalBoolean.empty() : OptionalBoolean.of(parseBoolean(str));
    }

    /**
     * Parses a region using the same token and padding rules as {@link #valueOf(String)}.
     *
     * @param cbuf the source characters, possibly {@code null}
     * @param offset the start of the region
     * @param length the number of characters
     * @return the parsed value, or {@code OptionalBoolean.empty()} for null or blank input
     * @throws IndexOutOfBoundsException if the region lies outside a non-null array
     * @throws IllegalArgumentException if the nonblank text is not a boolean token
     */
    @Override
    public OptionalBoolean valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, IllegalArgumentException {
        if (getClass() != OptionalBooleanType.class || length == 0) {
            // Preserve custom text conversions and the inherited zero-length bounds check.
            return super.valueOf(cbuf, offset, length);
        }

        final Boolean value = parseBooleanSlice(cbuf, offset, length);
        return value == null ? OptionalBoolean.empty() : OptionalBoolean.of(value);
    }

    /**
     * Converts a scalar or a nested optional, nullable or holder value.
     * Numeric inputs follow the rules in {@link AbstractBooleanType#valueOf(Object)}
     * after unwrapping. Other values use their string representation.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the converted value, or {@code OptionalBoolean.empty()} if {@code obj} is {@code null}, an empty
     *         optional/nullable, a wrapper holding {@code null}, or converts to an empty or blank string
     * @throws IllegalArgumentException if {@code obj} (or its unwrapped value) is an {@code Integer}, {@code Short} or
     *         {@code Byte} other than {@code -1}, {@code 0} or {@code 1}, a {@code Number} of any other class, or an
     *         object whose string form is not blank and is none of the texts {@link #valueOf(String)} accepts
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public OptionalBoolean valueOf(final Object obj) throws IllegalArgumentException {
        if (obj == null) {
            return OptionalBoolean.empty();
        } else if (obj instanceof OptionalBoolean opt) {
            return opt;
        }

        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return OptionalBoolean.empty();
        }

        if (unwrapped instanceof Boolean b) {
            return OptionalBoolean.of(b);
        } else if (unwrapped instanceof Number number) {
            // Read the Number itself, as Boolean does: through its string form a Long 1 would pass as the text "1",
            // though Boolean rejects a Long, and every rejection would be reported as text.
            return OptionalBoolean.of(booleanOf(number));
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a boolean value from a ResultSet at the specified column index and wraps it in an {@link OptionalBoolean}.
     * Non-boolean values follow {@link BooleanType} column conversion rules.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalBoolean> type = TypeFactory.getType(OptionalBoolean.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject(1)).thenReturn(Boolean.TRUE);
     * Mockito.when(rs.getObject(2)).thenReturn(null);
     *
     * // Column contains boolean value true
     * OptionalBoolean opt = type.get(rs, 1);
     * // Returns: OptionalBoolean.of(true)
     *
     * // Column contains SQL NULL
     * opt = type.get(rs, 2);
     * // Returns: OptionalBoolean.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an OptionalBoolean containing the boolean value, or empty for SQL NULL or a converter result of {@code null}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the column holds any other value, a number of any class other than
     *         {@code Integer}, {@code Short} or {@code Byte} included (blank text reads as {@code false})
     */
    @Override
    public OptionalBoolean get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, IllegalArgumentException {
        return fromColumn(rs.getObject(columnIndex));
    }

    /**
     * Retrieves a boolean value from a ResultSet using the specified column label and wraps it in an {@link OptionalBoolean}.
     * Non-boolean values follow {@link BooleanType} column conversion rules.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalBoolean> type = TypeFactory.getType(OptionalBoolean.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject("is_active")).thenReturn(Boolean.TRUE);
     * Mockito.when(rs.getObject("is_deleted")).thenReturn(null);
     *
     * // Column "is_active" contains boolean value true
     * OptionalBoolean opt = type.get(rs, "is_active");
     * // Returns: OptionalBoolean.of(true)
     *
     * // Column "is_deleted" contains SQL NULL
     * opt = type.get(rs, "is_deleted");
     * // Returns: OptionalBoolean.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an OptionalBoolean containing the boolean value, or empty for SQL NULL or a converter result of {@code null}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the column holds any other value, a number of any class other than
     *         {@code Integer}, {@code Short} or {@code Byte} included (blank text reads as {@code false})
     */
    @Override
    public OptionalBoolean get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, IllegalArgumentException {
        return fromColumn(rs.getObject(columnName));
    }

    private static OptionalBoolean fromColumn(final Object result) {
        // A registered converter may return null for a non-null driver value.
        final Boolean value = BooleanType.fromColumn(result);
        return value == null ? OptionalBoolean.empty() : OptionalBoolean.of(value);
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link OptionalBoolean}.
     * If the OptionalBoolean is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalBoolean> type = TypeFactory.getType(OptionalBoolean.class);
     * PreparedStatement stmt = Mockito.mock(PreparedStatement.class);
     *
     * OptionalBoolean opt = OptionalBoolean.of(true);
     * type.set(stmt, 2, opt);
     * // Sets parameter to true
     *
     * opt = OptionalBoolean.empty();
     * type.set(stmt, 2, opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the OptionalBoolean value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalBoolean x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.BOOLEAN);
        } else {
            statement.setBoolean(columnIndex, x.get());
        }
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link OptionalBoolean}.
     * If the OptionalBoolean is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalBoolean> type = TypeFactory.getType(OptionalBoolean.class);
     * CallableStatement stmt = Mockito.mock(CallableStatement.class);
     *
     * OptionalBoolean opt = OptionalBoolean.of(true);
     * type.set(stmt, "p_is_active", opt);
     * // Sets parameter to true
     *
     * opt = OptionalBoolean.empty();
     * type.set(stmt, "p_is_deleted", opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalBoolean value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalBoolean x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.BOOLEAN);
        } else {
            statement.setBoolean(parameterName, x.get());
        }
    }

    /**
     * Appends the string representation of an {@link OptionalBoolean} to an Appendable.
     * Writes "true" or "false" for a present value, or the literal "null" if {@code x} is
     * {@code null} or empty.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalBoolean value to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final OptionalBoolean x) throws NullPointerException, IOException {
        appendable.append((x == null || x.isEmpty()) ? NULL_STRING : (x.get() ? TRUE_STRING : FALSE_STRING));
    }

    /**
     * Writes the contained boolean or {@code null} when absent.
     * If {@link JsonXmlSerConfig#isWriteNullBooleanAsFalse()} is enabled, an absent value
     * writes {@code false}, which reads back as a present {@code OptionalBoolean.of(false)}.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalBoolean value to write
     * @param config the serialization configuration; only {@code writeNullBooleanAsFalse} is consulted, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalBoolean x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        AbstractBooleanType.writeBoolean(writer, x == null || x.isEmpty() ? null : x.get(), config);
    }
}
