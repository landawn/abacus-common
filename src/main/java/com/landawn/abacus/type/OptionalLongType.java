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
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.u.OptionalLong;

/**
 * Type handler for {@link OptionalLong} objects from the {@code com.landawn.abacus.util.u} package,
 * providing serialization, deserialization, and database interaction capabilities for optional long integer values.
 * Note: this handles the abacus-specific {@code OptionalLong}, not {@code java.util.OptionalLong}.
 * This handler manages the conversion between database long values and {@link OptionalLong} wrapper objects.
 *
 * <p>JDBC numeric coercion truncates finite fractional values toward zero, then checks the target range.
 * NaN, infinities and out-of-range integer parts throw {@link ArithmeticException}; no wraparound occurs.</p>
 *
 */
public class OptionalLongType extends AbstractOptionalType<OptionalLong> {

    /** The type name constant for OptionalLong type identification, equal to {@code "OptionalLong"}. */
    public static final String OPTIONAL_LONG = OptionalLong.class.getSimpleName();

    /**
     * Constructs a new OptionalLongType instance.
     * Instances are normally obtained via the TypeFactory rather than constructed directly.
     */
    protected OptionalLongType() {
        super(OPTIONAL_LONG);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     * Class<OptionalLong> clazz = type.javaType();
     * // Returns: OptionalLong.class
     * }</pre>
     *
     * @return the {@link OptionalLong} class object
     */
    @Override
    public Class<OptionalLong> javaType() {
        return OptionalLong.class;
    }

    /**
     * Indicates whether values of this type can be compared.
     * OptionalLong values support comparison operations.
     *
     * @return {@code true}, as OptionalLong values are comparable
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalLong values are numeric and do not require quotes in CSV.
     *
     * @return {@code false}, as OptionalLong values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Returns the default value for OptionalLong type, which is an empty OptionalLong.
     *
     * @return OptionalLong.empty()
     */
    @Override
    public OptionalLong defaultValue() {
        return OptionalLong.empty();
    }

    /**
     * Converts an {@link OptionalLong} object to its string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     *
     * OptionalLong opt = OptionalLong.of(123456789L);
     * String result = type.stringOf(opt);
     * // Returns: "123456789"
     *
     * opt = OptionalLong.of(0L);
     * result = type.stringOf(opt);
     * // Returns: "0"
     *
     * opt = OptionalLong.empty();
     * result = type.stringOf(opt);
     * // Returns: null
     * }</pre>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the OptionalLong object to convert
     * @return the string representation of the long value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalLong x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.get());
    }

    /**
     * Converts a string representation to an {@link OptionalLong} object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     *
     * OptionalLong result = type.valueOf("123456789");
     * // Returns: OptionalLong.of(123456789L)
     *
     * result = type.valueOf("0");
     * // Returns: OptionalLong.of(0L)
     *
     * result = type.valueOf(null);
     * // Returns: OptionalLong.empty()
     *
     * result = type.valueOf("");
     * // Returns: OptionalLong.empty()
     * }</pre>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert
     * @return an OptionalLong containing the parsed long value, or empty if the input is empty or null
     * @throws NumberFormatException if the string is not a valid integer token
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code long} range
     * @see #valueOf(Object)
     * @see #stringOf(OptionalLong)
     */
    @Override
    public OptionalLong valueOf(final String str) throws NumberFormatException, ArithmeticException {
        return Strings.isEmpty(str) ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(str));
    }

    /**
     * Converts an object to an {@link OptionalLong}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code OptionalLong} containing the converted value, or {@link OptionalLong#empty()} if {@code obj} is
     *         {@code null}, an empty optional, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} is not a valid integer token
     * @throws ArithmeticException if the string representation of {@code obj} is outside the {@code long} range
     */
    @Override
    public OptionalLong valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        if (obj == null) {
            return OptionalLong.empty();
        } else if (obj instanceof OptionalLong opt) {
            return opt;
        }

        final Object val = Utils.unwrapValue(obj);

        if (val == Utils.EMPTY_WRAPPER || val == null) {
            return OptionalLong.empty();
        }

        final Object unwrapped = val == Utils.NOT_A_WRAPPER ? obj : val;
        final Long converted = Utils.tryConvertToLong(unwrapped);

        if (converted != null) {
            return OptionalLong.of(converted);
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a long value from a ResultSet at the specified column index and wraps it in an {@link OptionalLong}.
     * Handles type conversion if the database column is not a long type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject(1)).thenReturn(123456789L);
     * Mockito.when(rs.getObject(2)).thenReturn(null);
     *
     * // Column contains long value 123456789
     * OptionalLong opt = type.get(rs, 1);
     * // Returns: OptionalLong.of(123456789L)
     *
     * // Column contains SQL NULL
     * opt = type.get(rs, 2);
     * // Returns: OptionalLong.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an OptionalLong containing the long value, or empty if the column value is SQL NULL. A non-{@code Number}
     *         column value is coerced with {@link Numbers#toLong(Object)}, so an empty string yields a <i>present</i>
     *         zero (the same answer {@code LongType.get} gives), unlike {@link #valueOf(String)} which answers empty for
     *         {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalLong get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnIndex);

        return result == null ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(result));
    }

    /**
     * Retrieves a long value from a ResultSet using the specified column label and wraps it in an {@link OptionalLong}.
     * Handles type conversion if the database column is not a long type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject("user_id")).thenReturn(987654321L);
     * Mockito.when(rs.getObject("last_login")).thenReturn(null);
     *
     * // Column "user_id" contains long value 987654321
     * OptionalLong opt = type.get(rs, "user_id");
     * // Returns: OptionalLong.of(987654321L)
     *
     * // Column "last_login" contains SQL NULL
     * opt = type.get(rs, "last_login");
     * // Returns: OptionalLong.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an OptionalLong containing the long value, or empty if the column value is SQL NULL. A non-{@code Number}
     *         column value is coerced with {@link Numbers#toLong(Object)}, so an empty string yields a <i>present</i>
     *         zero (the same answer {@code LongType.get} gives), unlike {@link #valueOf(String)} which answers empty for
     *         {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalLong get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnName);

        return result == null ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(result));
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link OptionalLong}.
     * If the OptionalLong is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     * PreparedStatement stmt = Mockito.mock(PreparedStatement.class);
     *
     * OptionalLong opt = OptionalLong.of(123456789L);
     * type.set(stmt, 2, opt);
     * // Sets parameter to 123456789
     *
     * opt = OptionalLong.empty();
     * type.set(stmt, 2, opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the OptionalLong value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalLong x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.BIGINT);
        } else {
            statement.setLong(columnIndex, x.get());
        }
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link OptionalLong}.
     * If the OptionalLong is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalLong> type = TypeFactory.getType(OptionalLong.class);
     * CallableStatement stmt = Mockito.mock(CallableStatement.class);
     *
     * OptionalLong opt = OptionalLong.of(987654321L);
     * type.set(stmt, "p_user_id", opt);
     * // Sets parameter to 987654321
     *
     * opt = OptionalLong.empty();
     * type.set(stmt, "p_last_login", opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalLong value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalLong x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.BIGINT);
        } else {
            statement.setLong(parameterName, x.get());
        }
    }

    /**
     * Appends the string representation of an {@link OptionalLong} to an Appendable.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form, honoring {@code writeLongAsString}/{@code stringQuotation} in the serialization config when set.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalLong value to append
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
    public void appendTo(final Appendable appendable, final OptionalLong x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(N.stringOf(x.get()));
        }
    }

    /**
     * Writes the character representation of an {@link OptionalLong} to a CharacterWriter.
     * This method is typically used for JSON/XML serialization. Writes the contained long value via the writer's
     * optimized {@code write(long)} method; when {@code config.isWriteLongAsString()} is set with a non-zero
     * {@code stringQuotation}, the value is wrapped in that quotation character.
     * <p>
     * A {@code null} or empty optional is written as {@code null} unless {@code config.isWriteNullNumberAsZero()} is
     * set, in which case {@code 0} is written (quoted as {@code "0"} when {@code writeLongAsString} also applies) - the
     * same substitution {@code LongType}, {@code MutableLongType} and {@code AtomicLongType} apply to a {@code null}
     * value. A substituted zero reads back as a <i>present</i> {@code OptionalLong.of(0L)}, which is what the flag asks
     * for. The XML serializers represent an empty optional property with the {@code isNull="true"} attribute form
     * rather than with the text written here.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes this type's literal form to the
     * {@code CharacterWriter}, honoring {@code writeLongAsString}/{@code stringQuotation} when configured.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML literal output,
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalLong value to write
     * @param config the serialization configuration (honors {@code writeNullNumberAsZero} and
     *        {@code writeLongAsString}/{@code stringQuotation}); may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalLong x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        final boolean absent = x == null || x.isEmpty();

        if (absent && !(config != null && config.isWriteNullNumberAsZero())) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            final long value = absent ? 0L : x.get();

            if (config != null && config.isWriteLongAsString() && config.getStringQuotation() != 0) {
                final char quotation = config.getStringQuotation();
                writer.write(quotation);
                writer.write(value);
                writer.write(quotation);
            } else {
                writer.write(value);
            }
        }
    }
}
