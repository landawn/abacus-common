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
 * Type handler for {@link OptionalBoolean} objects from the {@code com.landawn.abacus.util.u} package,
 * providing serialization, deserialization, and database interaction capabilities for optional boolean values.
 * Note: this handles the abacus-specific {@code OptionalBoolean}, which has no direct JDK equivalent.
 * This handler manages the conversion between database boolean values and {@link OptionalBoolean} wrapper objects.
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
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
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
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert: {@code "1"}, {@code "y"}, {@code "Y"} and {@code "true"} (any case) are
     *            {@code true}; {@code "0"}, {@code "-1"}, {@code "n"}, {@code "N"} and {@code "false"} (any case) are
     *            {@code false}; surrounding padding is removed first ({@linkplain Character#isWhitespace(char) Unicode
     *            whitespace} such as {@code U+3000}, or any character {@code <= ' '})
     * @return an OptionalBoolean containing the parsed boolean value, or empty if the input is {@code null}, empty, or
     *         blank (whitespace only) - the boolean handlers treat a blank string as absent, unlike the numeric
     *         handlers which reject it
     * @throws IllegalArgumentException if {@code str} is not blank and, without its padding, is none of the accepted texts
     * @see #valueOf(Object)
     * @see #stringOf(OptionalBoolean)
     */
    @Override
    public OptionalBoolean valueOf(final String str) throws IllegalArgumentException {
        // parseBoolean already strips padding with the same definition Strings.isBlank uses (plus every
        // character <= ' '), so an outer String.trim() here would be a no-op that only reads narrower.
        return Strings.isBlank(str) ? OptionalBoolean.empty() : OptionalBoolean.of(parseBoolean(str));
    }

    /**
     * Converts an object to {@code OptionalBoolean}. A {@link Number} is read as the {@code Boolean} handler reads it: an
     * {@code Integer}, {@code Short} or {@code Byte} {@code 1} is {@code true}, {@code 0} and {@code -1} are
     * {@code false}, and any other value ({@code 2}), or a {@code Number} of any other class ({@code 1L}, {@code 1.0}),
     * is rejected. Any other object is converted through its string form, read by {@link #valueOf(String)}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the converted value, or {@code OptionalBoolean.empty()} if {@code obj} is {@code null}, an empty
     *         optional/nullable, a wrapper holding {@code null}, or converts to an empty or blank string
     * @throws IllegalArgumentException if {@code obj} (or its unwrapped value) is an {@code Integer}, {@code Short} or
     *         {@code Byte} other than {@code -1}, {@code 0} or {@code 1}, a {@code Number} of any other class, or an
     *         object whose string form is not blank and is none of the texts {@link #valueOf(String)} accepts
     */
    @Override
    public OptionalBoolean valueOf(final Object obj) throws IllegalArgumentException {
        if (obj == null) {
            return OptionalBoolean.empty();
        } else if (obj instanceof OptionalBoolean opt) {
            return opt;
        }

        final Object val = Utils.unwrapValue(obj);

        if (val == Utils.EMPTY_WRAPPER || val == null) {
            return OptionalBoolean.empty();
        }

        final Object unwrapped = val == Utils.NOT_A_WRAPPER ? obj : val;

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
     * Handles type conversion if the database column is not a boolean type: the value is converted with
     * {@link N#convert(Object, Class)} - an {@code Integer}, {@code Short} or {@code Byte} {@code 1} and the texts
     * {@code "1"}, {@code "y"}, {@code "Y"} and {@code "true"} are {@code true}; an {@code Integer}, {@code Short} or
     * {@code Byte} {@code 0} or {@code -1} and the texts {@code "0"}, {@code "-1"}, {@code "n"}, {@code "N"} and
     * {@code "false"} are {@code false}. A {@code Long} or {@code BigDecimal} column value is rejected.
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
     * @return an OptionalBoolean containing the boolean value, or empty if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the column holds any other value, a number of any class other than
     *         {@code Integer}, {@code Short} or {@code Byte} included (blank text reads as {@code false})
     */
    @Override
    public OptionalBoolean get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, IllegalArgumentException {
        final Object result = rs.getObject(columnIndex);

        return result == null ? OptionalBoolean.empty() : OptionalBoolean.of(result instanceof Boolean b ? b : N.convert(result, Boolean.class));
    }

    /**
     * Retrieves a boolean value from a ResultSet using the specified column label and wraps it in an {@link OptionalBoolean}.
     * Handles type conversion if the database column is not a boolean type: the value is converted with
     * {@link N#convert(Object, Class)} - an {@code Integer}, {@code Short} or {@code Byte} {@code 1} and the texts
     * {@code "1"}, {@code "y"}, {@code "Y"} and {@code "true"} are {@code true}; an {@code Integer}, {@code Short} or
     * {@code Byte} {@code 0} or {@code -1} and the texts {@code "0"}, {@code "-1"}, {@code "n"}, {@code "N"} and
     * {@code "false"} are {@code false}. A {@code Long} or {@code BigDecimal} column value is rejected.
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
     * @return an OptionalBoolean containing the boolean value, or empty if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the column holds any other value, a number of any class other than
     *         {@code Integer}, {@code Short} or {@code Byte} included (blank text reads as {@code false})
     */
    @Override
    public OptionalBoolean get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, IllegalArgumentException {
        final Object result = rs.getObject(columnName);

        return result == null ? OptionalBoolean.empty() : OptionalBoolean.of(result instanceof Boolean b ? b : N.convert(result, Boolean.class));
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
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form and ignores string quotation/escaping config.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalBoolean value to append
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
    public void appendTo(final Appendable appendable, final OptionalBoolean x) throws NullPointerException, IOException {
        appendable.append((x == null || x.isEmpty()) ? NULL_STRING : (x.get() ? TRUE_STRING : FALSE_STRING));
    }

    /**
     * Writes the character representation of an {@link OptionalBoolean} to a CharacterWriter.
     * This method is typically used for JSON/XML serialization.
     * <p>
     * A {@code null} or empty optional is written as {@code null} unless {@code config.isWriteNullBooleanAsFalse()} is
     * set, in which case {@code false} is written; a substituted value reads back as a <i>present</i>
     * {@code OptionalBoolean.of(false)}.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes this type's literal form to the
     * {@code CharacterWriter}. String quotation/escaping config is ignored.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML literal output,
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalBoolean value to write
     * @param config the serialization configuration; only {@code writeNullBooleanAsFalse} is consulted, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalBoolean x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            writer.write(config != null && config.isWriteNullBooleanAsFalse() ? FALSE_CHAR_ARRAY : NULL_CHAR_ARRAY);
        } else {
            writer.write(x.get() ? TRUE_CHAR_ARRAY : FALSE_CHAR_ARRAY);
        }
    }
}
