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
import com.landawn.abacus.util.u.OptionalDouble;

/**
 * Type handler for {@link OptionalDouble} objects from the {@code com.landawn.abacus.util.u} package,
 * providing serialization, deserialization, and database interaction capabilities for optional
 * double-precision floating-point values.
 * Note: this handles the abacus-specific {@code OptionalDouble}, not {@code java.util.OptionalDouble}.
 * This handler manages the conversion between database numeric values and {@link OptionalDouble} wrapper objects.
 */
public class OptionalDoubleType extends AbstractOptionalType<OptionalDouble> {

    /** The type name constant for OptionalDouble type identification, equal to {@code "OptionalDouble"}. */
    public static final String OPTIONAL_DOUBLE = OptionalDouble.class.getSimpleName();

    /**
     * Constructs a new OptionalDoubleType instance.
     * Instances are normally obtained via the TypeFactory rather than constructed directly.
     */
    protected OptionalDoubleType() {
        super(OPTIONAL_DOUBLE);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     * Class<OptionalDouble> clazz = type.javaType();
     * // Returns: OptionalDouble.class
     * }</pre>
     *
     * @return the {@link OptionalDouble} class object
     */
    @Override
    public Class<OptionalDouble> javaType() {
        return OptionalDouble.class;
    }

    /**
     * Indicates whether values of this type can be compared.
     * OptionalDouble values support comparison operations.
     *
     * @return {@code true}, as OptionalDouble values are comparable
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalDouble values are numeric and do not require quotes in CSV.
     *
     * @return {@code false}, as OptionalDouble values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Returns the default value for OptionalDouble type, which is an empty OptionalDouble.
     *
     * @return OptionalDouble.empty()
     */
    @Override
    public OptionalDouble defaultValue() {
        return OptionalDouble.empty();
    }

    /**
     * Converts an {@link OptionalDouble} object to its string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     *
     * OptionalDouble opt = OptionalDouble.of(3.14159);
     * String result = type.stringOf(opt);
     * // Returns: "3.14159"
     *
     * opt = OptionalDouble.of(0.0);
     * result = type.stringOf(opt);
     * // Returns: "0.0"
     *
     * opt = OptionalDouble.empty();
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
     * @param x the OptionalDouble object to convert
     * @return the string representation of the double value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalDouble x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.get());
    }

    /**
     * Converts a string representation to an {@link OptionalDouble} object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     *
     * OptionalDouble result = type.valueOf("3.14159");
     * // Returns: OptionalDouble.of(3.14159)
     *
     * result = type.valueOf("0.0");
     * // Returns: OptionalDouble.of(0.0)
     *
     * result = type.valueOf(null);
     * // Returns: OptionalDouble.empty()
     *
     * result = type.valueOf("");
     * // Returns: OptionalDouble.empty()
     * }</pre>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert
     * @return an OptionalDouble containing the parsed double value, or empty if the input is empty or null
     * @throws NumberFormatException if the string cannot be parsed as a double
     * @see #valueOf(Object)
     * @see #stringOf(OptionalDouble)
     */
    @Override
    public OptionalDouble valueOf(final String str) throws NumberFormatException {
        return Strings.isEmpty(str) ? OptionalDouble.empty() : OptionalDouble.of(Numbers.toDouble(str));
    }

    /**
     * Converts an object to an {@link OptionalDouble}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code OptionalDouble} containing the converted value, or {@link OptionalDouble#empty()} if {@code obj} is
     *         {@code null}, an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} cannot be parsed as a {@code double}
     */
    @Override
    public OptionalDouble valueOf(final Object obj) throws NumberFormatException {
        if (obj == null) {
            return OptionalDouble.empty();
        } else if (obj instanceof OptionalDouble opt) {
            return opt;
        }

        final Object val = Utils.unwrapValue(obj);

        if (val == Utils.EMPTY_WRAPPER || val == null) {
            return OptionalDouble.empty();
        }

        final Object unwrapped = val == Utils.NOT_A_WRAPPER ? obj : val;

        if (unwrapped instanceof Double || unwrapped instanceof Integer || unwrapped instanceof Short || unwrapped instanceof Byte) {
            return OptionalDouble.of(((Number) unwrapped).doubleValue());
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a double value from a ResultSet at the specified column index and wraps it in an {@link OptionalDouble}.
     * Handles type conversion if the database column is not a double type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject(1)).thenReturn(3.14159d);
     * Mockito.when(rs.getObject(2)).thenReturn(null);
     *
     * // Column contains double value 3.14159
     * OptionalDouble opt = type.get(rs, 1);
     * // Returns: OptionalDouble.of(3.14159)
     *
     * // Column contains SQL NULL
     * opt = type.get(rs, 2);
     * // Returns: OptionalDouble.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an OptionalDouble containing the double value, or empty if the column value is SQL NULL. A non-double
     *         column value is converted with {@link Numbers#toDouble(Object)}, exactly as {@code DoubleType.get} does:
     *         a {@code Float} (a {@code REAL} column) is widened through its decimal spelling ({@code 0.1f} yields
     *         {@code 0.1}, not {@code 0.10000000149011612}), and a non-{@code Number} value is parsed with
     *         {@link Numbers#toDouble(String)}, so an empty string yields a <i>present</i> zero, unlike
     *         {@link #valueOf(String)} which answers empty for {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     */
    @Override
    public OptionalDouble get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException {
        final Object result = rs.getObject(columnIndex);

        // Numbers.toDouble(Object), like DoubleType.get and N.convert: a Float widens via its decimal spelling.
        return result == null ? OptionalDouble.empty() : OptionalDouble.of(result instanceof Double num ? num : Numbers.toDouble(result));
    }

    /**
     * Retrieves a double value from a ResultSet using the specified column label and wraps it in an {@link OptionalDouble}.
     * Handles type conversion if the database column is not a double type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject("price")).thenReturn(99.99d);
     * Mockito.when(rs.getObject("discount")).thenReturn(null);
     *
     * // Column "price" contains double value 99.99
     * OptionalDouble opt = type.get(rs, "price");
     * // Returns: OptionalDouble.of(99.99)
     *
     * // Column "discount" contains SQL NULL
     * opt = type.get(rs, "discount");
     * // Returns: OptionalDouble.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an OptionalDouble containing the double value, or empty if the column value is SQL NULL. A non-double
     *         column value is converted with {@link Numbers#toDouble(Object)}, exactly as {@code DoubleType.get} does:
     *         a {@code Float} (a {@code REAL} column) is widened through its decimal spelling ({@code 0.1f} yields
     *         {@code 0.1}, not {@code 0.10000000149011612}), and a non-{@code Number} value is parsed with
     *         {@link Numbers#toDouble(String)}, so an empty string yields a <i>present</i> zero, unlike
     *         {@link #valueOf(String)} which answers empty for {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     */
    @Override
    public OptionalDouble get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, NumberFormatException {
        final Object result = rs.getObject(columnName);

        // Numbers.toDouble(Object), like DoubleType.get and N.convert: a Float widens via its decimal spelling.
        return result == null ? OptionalDouble.empty() : OptionalDouble.of(result instanceof Double num ? num : Numbers.toDouble(result));
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link OptionalDouble}.
     * If the OptionalDouble is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     * PreparedStatement stmt = Mockito.mock(PreparedStatement.class);
     *
     * OptionalDouble opt = OptionalDouble.of(99.99);
     * type.set(stmt, 2, opt);
     * // Sets parameter to 99.99
     *
     * opt = OptionalDouble.empty();
     * type.set(stmt, 2, opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the OptionalDouble value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalDouble x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.DOUBLE);
        } else {
            statement.setDouble(columnIndex, x.get());
        }
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link OptionalDouble}.
     * If the OptionalDouble is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalDouble> type = TypeFactory.getType(OptionalDouble.class);
     * CallableStatement stmt = Mockito.mock(CallableStatement.class);
     *
     * OptionalDouble opt = OptionalDouble.of(149.99);
     * type.set(stmt, "p_price", opt);
     * // Sets parameter to 149.99
     *
     * opt = OptionalDouble.empty();
     * type.set(stmt, "p_discount", opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalDouble value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalDouble x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.DOUBLE);
        } else {
            statement.setDouble(parameterName, x.get());
        }
    }

    /**
     * Appends the string representation of an {@link OptionalDouble} to an Appendable.
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form and ignores string quotation/escaping config.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalDouble value to append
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
    public void appendTo(final Appendable appendable, final OptionalDouble x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(N.stringOf(x.get()));
        }
    }

    /**
     * Writes the character representation of an {@link OptionalDouble} to a CharacterWriter.
     * This method is typically used for JSON/XML serialization.
     * <p>
     * A {@code null} or empty optional is written as {@code null} unless {@code config.isWriteNullNumberAsZero()} is
     * set, in which case {@code 0.0} is written - the same substitution {@code DoubleType} and {@code MutableDoubleType}
     * apply to a {@code null} value. A substituted zero reads back as a <i>present</i> {@code OptionalDouble.of(0.0d)},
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
     * @param x the OptionalDouble value to write
     * @param config the serialization configuration; only {@code writeNullNumberAsZero} is consulted, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalDouble x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            if (config != null && config.isWriteNullNumberAsZero()) {
                writer.write(0.0d);
            } else {
                writer.write(NULL_CHAR_ARRAY);
            }
        } else {
            writer.write(x.get());
        }
    }
}
