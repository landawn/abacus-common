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
import com.landawn.abacus.util.u.OptionalByte;

/**
 * Type handler for {@link OptionalByte} objects from the {@code com.landawn.abacus.util.u} package,
 * providing serialization, deserialization, and database interaction capabilities for optional byte values.
 * Note: this handles the abacus-specific {@code OptionalByte}, which has no direct JDK equivalent.
 * This handler manages the conversion between database byte/numeric values and {@link OptionalByte} wrapper objects.
 *
 * <p>JDBC numeric coercion truncates finite fractional values toward zero, then checks the target range.
 * NaN, infinities and out-of-range integer parts throw {@link ArithmeticException}; no wraparound occurs.</p>
 *
 */
public class OptionalByteType extends AbstractOptionalType<OptionalByte> {

    /** The type name constant for OptionalByte type identification, equal to {@code "OptionalByte"}. */
    public static final String OPTIONAL_BYTE = OptionalByte.class.getSimpleName();

    /**
     * Constructs a new OptionalByteType instance.
     * Instances are normally obtained via the TypeFactory rather than constructed directly.
     */
    protected OptionalByteType() {
        super(OPTIONAL_BYTE);
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalByte> type = TypeFactory.getType(OptionalByte.class);
     * Class<OptionalByte> clazz = type.javaType();
     * // Returns: OptionalByte.class
     * }</pre>
     *
     * @return the {@link OptionalByte} class object
     */
    @Override
    public Class<OptionalByte> javaType() {
        return OptionalByte.class;
    }

    /**
     * Indicates whether values of this type can be compared.
     * OptionalByte values support comparison operations.
     *
     * @return {@code true}, as OptionalByte values are comparable
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalByte values are numeric and do not require quotes in CSV.
     *
     * @return {@code false}, as OptionalByte values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Returns the default value for OptionalByte type, which is an empty OptionalByte.
     *
     * @return OptionalByte.empty()
     */
    @Override
    public OptionalByte defaultValue() {
        return OptionalByte.empty();
    }

    /**
     * Converts an {@link OptionalByte} object to its string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalByte> type = TypeFactory.getType(OptionalByte.class);
     *
     * OptionalByte opt = OptionalByte.of((byte) 42);
     * String result = type.stringOf(opt);
     * // Returns: "42"
     *
     * opt = OptionalByte.of((byte) 0);
     * result = type.stringOf(opt);
     * // Returns: "0"
     *
     * opt = OptionalByte.empty();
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
     * @param x the OptionalByte object to convert
     * @return the string representation of the byte value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalByte x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.get());
    }

    /**
     * Converts a string representation to an {@link OptionalByte} object.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalByte> type = TypeFactory.getType(OptionalByte.class);
     *
     * OptionalByte result = type.valueOf("127");
     * // Returns: OptionalByte.of((byte) 127)
     *
     * result = type.valueOf("-128");
     * // Returns: OptionalByte.of((byte) -128)
     *
     * result = type.valueOf(null);
     * // Returns: OptionalByte.empty()
     *
     * result = type.valueOf("");
     * // Returns: OptionalByte.empty()
     * }</pre>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert
     * @return an OptionalByte containing the parsed byte value, or empty if the input is empty or null
     * @throws NumberFormatException if the string is not a valid integer token
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code byte} range
     * @see #valueOf(Object)
     * @see #stringOf(OptionalByte)
     */
    @Override
    public OptionalByte valueOf(final String str) throws NumberFormatException, ArithmeticException {
        return Strings.isEmpty(str) ? OptionalByte.empty() : OptionalByte.of(Numbers.toByte(str));
    }

    /**
     * Converts an object to an {@link OptionalByte}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code OptionalByte} containing the converted value, or {@link OptionalByte#empty()} if {@code obj} is
     *         {@code null}, an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} is not a valid integer token
     * @throws ArithmeticException if the string representation of {@code obj} is outside the {@code byte} range
     */
    @Override
    public OptionalByte valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        if (obj == null) {
            return OptionalByte.empty();
        } else if (obj instanceof OptionalByte opt) {
            return opt;
        }

        final Object val = Utils.unwrapValue(obj);

        if (val == Utils.EMPTY_WRAPPER || val == null) {
            return OptionalByte.empty();
        }

        final Object unwrapped = val == Utils.NOT_A_WRAPPER ? obj : val;

        if (unwrapped instanceof Byte b) {
            return OptionalByte.of(b);
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves a byte value from a ResultSet at the specified column index and wraps it in an {@link OptionalByte}.
     * Handles type conversion if the database column is not a byte type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalByte> type = TypeFactory.getType(OptionalByte.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject(1)).thenReturn((byte) 42);
     * Mockito.when(rs.getObject(2)).thenReturn(null);
     *
     * // Column contains byte value 42
     * OptionalByte opt = type.get(rs, 1);
     * // Returns: OptionalByte.of((byte) 42)
     *
     * // Column contains SQL NULL
     * opt = type.get(rs, 2);
     * // Returns: OptionalByte.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return an OptionalByte containing the byte value, or empty if the column value is SQL NULL. A non-{@code Number}
     *         column value is coerced with {@link Numbers#toByte(Object)}, so an empty string yields a <i>present</i>
     *         zero (the same answer {@code ByteType.get} gives), unlike {@link #valueOf(String)} which answers empty for
     *         {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalByte get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnIndex);

        return result == null ? OptionalByte.empty() : OptionalByte.of(Numbers.toByte(result));
    }

    /**
     * Retrieves a byte value from a ResultSet using the specified column label and wraps it in an {@link OptionalByte}.
     * Handles type conversion if the database column is not a byte type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalByte> type = TypeFactory.getType(OptionalByte.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Mockito.when(rs.getObject("status_code")).thenReturn((byte) 1);
     * Mockito.when(rs.getObject("priority")).thenReturn(null);
     *
     * // Column "status_code" contains byte value 1
     * OptionalByte opt = type.get(rs, "status_code");
     * // Returns: OptionalByte.of((byte) 1)
     *
     * // Column "priority" contains SQL NULL
     * opt = type.get(rs, "priority");
     * // Returns: OptionalByte.empty()
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label for the column specified with the SQL AS clause
     * @return an OptionalByte containing the byte value, or empty if the column value is SQL NULL. A non-{@code Number}
     *         column value is coerced with {@link Numbers#toByte(Object)}, so an empty string yields a <i>present</i>
     *         zero (the same answer {@code ByteType.get} gives), unlike {@link #valueOf(String)} which answers empty for
     *         {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalByte get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnName);

        return result == null ? OptionalByte.empty() : OptionalByte.of(Numbers.toByte(result));
    }

    /**
     * Sets a parameter in a PreparedStatement to the value contained in an {@link OptionalByte}.
     * If the OptionalByte is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalByte> type = TypeFactory.getType(OptionalByte.class);
     * PreparedStatement stmt = Mockito.mock(PreparedStatement.class);
     *
     * OptionalByte opt = OptionalByte.of((byte) 1);
     * type.set(stmt, 2, opt);
     * // Sets parameter to 1
     *
     * opt = OptionalByte.empty();
     * type.set(stmt, 2, opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based) to set
     * @param x the OptionalByte value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalByte x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.TINYINT);
        } else {
            statement.setByte(columnIndex, x.get());
        }
    }

    /**
     * Sets a named parameter in a CallableStatement to the value contained in an {@link OptionalByte}.
     * If the OptionalByte is {@code null} or empty, sets the parameter to SQL NULL.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalByte> type = TypeFactory.getType(OptionalByte.class);
     * CallableStatement stmt = Mockito.mock(CallableStatement.class);
     *
     * OptionalByte opt = OptionalByte.of((byte) 3);
     * type.set(stmt, "p_status_code", opt);
     * // Sets parameter to 3
     *
     * opt = OptionalByte.empty();
     * type.set(stmt, "p_priority", opt);
     * // Sets parameter to SQL NULL
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalByte value to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalByte x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.TINYINT);
        } else {
            statement.setByte(parameterName, x.get());
        }
    }

    /**
     * Appends the string representation of an {@link OptionalByte} to an Appendable.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalByte> type = TypeFactory.getType(OptionalByte.class);
     * StringBuilder sb = new StringBuilder();
     *
     * OptionalByte opt = OptionalByte.of((byte) 100);
     * type.appendTo(sb, opt);
     * // sb.toString() equals "100"
     *
     * sb = new StringBuilder();
     * type.appendTo(sb, OptionalByte.empty());
     * // sb.toString() equals "null"
     * }</pre>
     *
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form and ignores string quotation/escaping config.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalByte value to append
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
    public void appendTo(final Appendable appendable, final OptionalByte x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(N.stringOf(x.get()));
        }
    }

    /**
     * Writes the character representation of an {@link OptionalByte} to a CharacterWriter.
     * This method is typically used for JSON/XML serialization.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<OptionalByte> type = TypeFactory.getType(OptionalByte.class);
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
     * BufferedJsonWriter nullWriter = Objectory.createBufferedJsonWriter();
     * BufferedJsonWriter zeroWriter = Objectory.createBufferedJsonWriter();
     * try {
     *     OptionalByte opt = OptionalByte.of((byte) 127);
     *     type.serializeTo(writer, opt, null);
     *     // Writes: 127
     *
     *     type.serializeTo(nullWriter, OptionalByte.empty(), null);
     *     // Writes: null
     *
     *     type.serializeTo(zeroWriter, OptionalByte.empty(), JsonSerConfig.create().setWriteNullNumberAsZero(true));
     *     // Writes: 0
     * } finally {
     *     Objectory.recycle(writer);
     *     Objectory.recycle(nullWriter);
     *     Objectory.recycle(zeroWriter);
     * }
     * }</pre>
     *
     * <p>
     * A {@code null} or empty optional is written as {@code null} unless {@code config.isWriteNullNumberAsZero()} is
     * set, in which case {@code 0} is written - the same substitution {@code ByteType} and {@code MutableByteType}
     * apply to a {@code null} value. A substituted zero reads back as a <i>present</i> {@code OptionalByte.of((byte) 0)},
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
     * @param x the OptionalByte value to write
     * @param config the serialization configuration; only {@code writeNullNumberAsZero} is consulted, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalByte x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            if (config != null && config.isWriteNullNumberAsZero()) {
                writer.write((byte) 0);
            } else {
                writer.write(NULL_CHAR_ARRAY);
            }
        } else {
            writer.write(x.get());
        }
    }
}
