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
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.u.OptionalFloat;

/**
 * Type handler for {@link OptionalFloat} objects from the {@code com.landawn.abacus.util.u} package,
 * providing serialization, deserialization, and database interaction capabilities for optional
 * single-precision floating-point values.
 * Note: this handles the abacus-specific {@code OptionalFloat}, which has no direct JDK equivalent.
 * This handler manages the conversion between database numeric values and {@link OptionalFloat} wrapper objects.
 */
public class OptionalFloatType extends AbstractOptionalType<OptionalFloat> {

    /** The type name constant for OptionalFloat type identification, equal to {@code "OptionalFloat"}. */
    public static final String OPTIONAL_FLOAT = OptionalFloat.class.getSimpleName();

    /**
     * Constructs a new OptionalFloatType instance.
     * Instances are normally obtained via the TypeFactory rather than constructed directly.
     */
    protected OptionalFloatType() {
        super(OPTIONAL_FLOAT);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalFloat> type = TypeFactory.getType(OptionalFloat.class);
     * Class<OptionalFloat> clazz = type.javaType();
     * // Returns: OptionalFloat.class
     * }</pre>
     *
     * @return the {@link OptionalFloat} class object
     */
    @Override
    public Class<OptionalFloat> javaType() {
        return OptionalFloat.class;
    }

    /**
     * Indicates whether values of this type can be compared.
     * OptionalFloat values support comparison operations.
     *
     * @return {@code true}, as OptionalFloat values are comparable
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalFloat values are numeric and do not require quotes in CSV.
     *
     * @return {@code false}, as OptionalFloat values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Returns the default value for OptionalFloat type, which is an empty OptionalFloat.
     *
     * @return OptionalFloat.empty()
     */
    @Override
    public OptionalFloat defaultValue() {
        return OptionalFloat.empty();
    }

    /**
     * Converts an {@link OptionalFloat} object to its string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalFloat> type = TypeFactory.getType(OptionalFloat.class);
     *
     * OptionalFloat opt = OptionalFloat.of(3.14f);
     * String result = type.stringOf(opt);
     * // Returns: "3.14"
     *
     * opt = OptionalFloat.of(0.0f);
     * result = type.stringOf(opt);
     * // Returns: "0.0"
     *
     * opt = OptionalFloat.empty();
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
     * @param x the OptionalFloat object to convert
     * @return the string representation of the float value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalFloat x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.get());
    }

    /**
     * Converts a string representation to an {@link OptionalFloat} object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalFloat> type = TypeFactory.getType(OptionalFloat.class);
     *
     * OptionalFloat result = type.valueOf("3.14");
     * // Returns: OptionalFloat.of(3.14f)
     *
     * result = type.valueOf("0.0");
     * // Returns: OptionalFloat.of(0.0f)
     *
     * result = type.valueOf(null);
     * // Returns: OptionalFloat.empty()
     *
     * result = type.valueOf("");
     * // Returns: OptionalFloat.empty()
     * }</pre>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert
     * @return an OptionalFloat containing the parsed float value, or empty if the input is empty or null
     * @throws NumberFormatException if the string cannot be parsed as a float
     * @see #valueOf(Object)
     * @see #stringOf(OptionalFloat)
     */
    @Override
    public OptionalFloat valueOf(final String str) throws NumberFormatException {
        return Strings.isEmpty(str) ? OptionalFloat.empty() : OptionalFloat.of(Numbers.toFloat(str));
    }

    /**
     * Converts an object to an {@link OptionalFloat}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code OptionalFloat} containing the converted value, or {@link OptionalFloat#empty()} if {@code obj} is
     *         {@code null}, an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} cannot be parsed as a {@code float}
     */
    @Override
    public OptionalFloat valueOf(final Object obj) throws NumberFormatException {
        if (obj == null) {
            return OptionalFloat.empty();
        } else if (obj instanceof OptionalFloat opt) {
            return opt;
        }

        final Object val = Utils.unwrapValue(obj);

        if (val == Utils.EMPTY_WRAPPER || val == null) {
            return OptionalFloat.empty();
        }

        final Object unwrapped = val == Utils.NOT_A_WRAPPER ? obj : val;

        if (unwrapped instanceof Float || unwrapped instanceof Short || unwrapped instanceof Byte) {
            return OptionalFloat.of(((Number) unwrapped).floatValue());
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a float value from a ResultSet at the specified column index and wraps it in an {@link OptionalFloat}.
     * Handles type conversion if the database column is not a float type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalFloat> type = TypeFactory.getType(OptionalFloat.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject(1)).thenReturn(3.14f);
     * Mockito.when(rs.getObject(2)).thenReturn(null);
     *
     * // Column contains float value 3.14
     * OptionalFloat opt = type.get(rs, 1);
     * // Returns: OptionalFloat.of(3.14f)
     *
     * // Column contains SQL NULL
     * opt = type.get(rs, 2);
     * // Returns: OptionalFloat.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an OptionalFloat containing the float value, or empty if the column value is SQL NULL. A non-{@code Number}
     *         column value is parsed with {@link Numbers#toFloat(String)}, so an empty string yields a <i>present</i>
     *         zero (the same answer {@code FloatType.get} gives), unlike {@link #valueOf(String)} which answers empty for
     *         {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     */
    @Override
    public OptionalFloat get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException {
        final Object result = rs.getObject(columnIndex);

        return result == null ? OptionalFloat.empty()
                : OptionalFloat.of(result instanceof Float num ? num : (result instanceof Number num ? num.floatValue() : Numbers.toFloat(result.toString())));
    }

    /**
     * Retrieves a float value from a ResultSet using the specified column label and wraps it in an {@link OptionalFloat}.
     * Handles type conversion if the database column is not a float type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalFloat> type = TypeFactory.getType(OptionalFloat.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject("temperature")).thenReturn(98.6f);
     * Mockito.when(rs.getObject("humidity")).thenReturn(null);
     *
     * // Column "temperature" contains float value 98.6
     * OptionalFloat opt = type.get(rs, "temperature");
     * // Returns: OptionalFloat.of(98.6f)
     *
     * // Column "humidity" contains SQL NULL
     * opt = type.get(rs, "humidity");
     * // Returns: OptionalFloat.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an OptionalFloat containing the float value, or empty if the column value is SQL NULL. A non-{@code Number}
     *         column value is parsed with {@link Numbers#toFloat(String)}, so an empty string yields a <i>present</i>
     *         zero (the same answer {@code FloatType.get} gives), unlike {@link #valueOf(String)} which answers empty for
     *         {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     */
    @Override
    public OptionalFloat get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, NumberFormatException {
        final Object result = rs.getObject(columnName);

        return result == null ? OptionalFloat.empty()
                : OptionalFloat.of(result instanceof Float num ? num : (result instanceof Number num ? num.floatValue() : Numbers.toFloat(result.toString())));
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link OptionalFloat}.
     * If the OptionalFloat is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalFloat> type = TypeFactory.getType(OptionalFloat.class);
     * PreparedStatement stmt = Mockito.mock(PreparedStatement.class);
     *
     * OptionalFloat opt = OptionalFloat.of(98.6f);
     * type.set(stmt, 2, opt);
     * // Sets parameter to 98.6
     *
     * opt = OptionalFloat.empty();
     * type.set(stmt, 2, opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the OptionalFloat value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalFloat x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, Types.REAL);
        } else {
            statement.setFloat(columnIndex, x.get());
        }
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link OptionalFloat}.
     * If the OptionalFloat is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalFloat> type = TypeFactory.getType(OptionalFloat.class);
     * CallableStatement stmt = Mockito.mock(CallableStatement.class);
     *
     * OptionalFloat opt = OptionalFloat.of(37.5f);
     * type.set(stmt, "p_temperature", opt);
     * // Sets parameter to 37.5
     *
     * opt = OptionalFloat.empty();
     * type.set(stmt, "p_humidity", opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalFloat value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalFloat x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, Types.REAL);
        } else {
            statement.setFloat(parameterName, x.get());
        }
    }

    /**
     * Appends the string representation of an {@link OptionalFloat} to an Appendable.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form and ignores string quotation/escaping config.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalFloat value to append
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
    public void appendTo(final Appendable appendable, final OptionalFloat x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(N.stringOf(x.get()));
        }
    }

    /**
     * Writes the character representation of an {@link OptionalFloat} to a CharacterWriter.
     * This method is typically used for JSON/XML serialization.
     * <p>
     * A {@code null} or empty optional is written as {@code null} unless {@code config.isWriteNullNumberAsZero()} is
     * set, in which case {@code 0.0} is written - the same substitution {@code FloatType} and {@code MutableFloatType}
     * apply to a {@code null} value. A substituted zero reads back as a <i>present</i> {@code OptionalFloat.of(0.0f)},
     * which is what the flag asks for. The XML serializers represent an empty optional property with the
     * {@code isNull="true"} attribute form rather than with the text written here.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes this type's literal form to the
     * {@code CharacterWriter}. String quotation/escaping config is ignored.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML literal output,
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalFloat value to write
     * @param config the serialization configuration; only {@code writeNullNumberAsZero} is consulted, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalFloat x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            if (config != null && config.isWriteNullNumberAsZero()) {
                writer.write(0.0f);
            } else {
                writer.write(NULL_CHAR_ARRAY);
            }
        } else {
            writer.write(x.get());
        }
    }
}
