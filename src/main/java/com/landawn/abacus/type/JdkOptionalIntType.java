/*
 * Copyright (c) 2016, Haiyang Li. All rights reserved.
 */

package com.landawn.abacus.type;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.OptionalInt;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link java.util.OptionalInt}, the JDK primitive-int optional wrapper.
 * This class provides serialization, deserialization, and database access capabilities for
 * {@link OptionalInt} instances. {@link OptionalInt} is a container that may or may not contain
 * an {@code int} value; this handler unboxes the underlying primitive on read/write.
 * Empty optionals (and {@code null} references) are represented as {@code null} in serialized form
 * and as SQL {@code NULL} in database form.
 *
 * <p>JDBC numeric coercion truncates finite fractional values toward zero, then checks the target range.
 * NaN, infinities and out-of-range integer parts throw {@link ArithmeticException}; no wraparound occurs.</p>
 *
 */
public class JdkOptionalIntType extends AbstractOptionalType<OptionalInt> {

    /** The type name constant for {@link OptionalInt} (JDK) type identification. */
    public static final String OPTIONAL_INT = "JdkOptionalInt";

    /**
     * Constructor for JdkOptionalIntType.
     * This constructor is called by the TypeFactory to create OptionalInt type instances.
     */
    protected JdkOptionalIntType() {
        super(OPTIONAL_INT);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code OptionalInt.class}
     */
    @Override
    public Class<OptionalInt> javaType() {
        return OptionalInt.class;
    }

    /**
     * Indicates that this handler defines an ordering for {@link OptionalInt} values.
     * The ordering is {@code null < empty < present}; present values are compared numerically.
     *
     * @return {@code true}, because this handler implements comparison even though
     *         {@code OptionalInt} itself does not implement {@link Comparable}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Compares two {@link OptionalInt} values using the ordering
     * {@code null < empty < present}, with present values compared numerically.
     *
     * @param x the first value; may be {@code null}
     * @param y the second value; may be {@code null}
     * @return a negative integer, zero, or a positive integer as {@code x} is less than, equal to,
     *         or greater than {@code y}
     */
    @Override
    public int compare(final OptionalInt x, final OptionalInt y) {
        if (x == null) {
            return y == null ? 0 : -1;
        } else if (y == null) {
            return 1;
        } else if (x.isEmpty()) {
            return y.isEmpty() ? 0 : -1;
        } else if (y.isEmpty()) {
            return 1;
        }

        return Integer.compare(x.getAsInt(), y.getAsInt());
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalInt values are numeric and do not require quotes.
     *
     * @return {@code false}, as OptionalInt values do not require quoting in CSV format
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Returns the default value for OptionalInt type, which is an empty OptionalInt.
     *
     * @return OptionalInt.empty()
     */
    @Override
    public OptionalInt defaultValue() {
        return OptionalInt.empty();
    }

    /**
     * Converts an OptionalInt to its string representation.
     * If the optional is empty or {@code null}, returns {@code null}.
     * Otherwise, returns the string representation of the contained int value.
     *
     * @param x the OptionalInt to convert to string
     * @return the string representation of the int value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalInt x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.getAsInt());
    }

    /**
     * Parses a string representation into an OptionalInt.
     * Empty or {@code null} strings result in an empty OptionalInt.
     * Non-empty strings are parsed as int values and wrapped in OptionalInt.
     *
     * @param str the string to parse
     * @return OptionalInt.empty() if the string is {@code null} or empty, otherwise OptionalInt containing the parsed value
     * @throws NumberFormatException if a non-empty string is not a valid integer token
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code int} range
     * @see #valueOf(Object)
     * @see #stringOf(OptionalInt)
     */
    @Override
    public OptionalInt valueOf(final String str) throws NumberFormatException, ArithmeticException {
        return Strings.isEmpty(str) ? OptionalInt.empty() : OptionalInt.of(Numbers.toInt(str));
    }

    /**
     * Parses a slice with the grammar and empty-value policy of {@link #valueOf(String)}.
     *
     * @throws NumberFormatException if the nonempty slice is malformed
     * @throws ArithmeticException if the integer is outside the target range
     */
    @Override
    public OptionalInt valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, NumberFormatException, ArithmeticException {
        final long value = getClass() == JdkOptionalIntType.class ? plainInteger(cbuf, offset, length) : Long.MIN_VALUE;
        return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? OptionalInt.of((int) value) : super.valueOf(cbuf, offset, length);
    }

    /**
     * Converts an object to an {@link OptionalInt}.
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code OptionalInt} containing the converted value, or {@link OptionalInt#empty()} if {@code obj} is
     *         {@code null}, an empty optional, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} is not a valid integer token
     * @throws ArithmeticException if the string representation of {@code obj} is outside the {@code int} range
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public OptionalInt valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        if (obj == null) {
            return OptionalInt.empty();
        } else if (obj instanceof OptionalInt opt) {
            return opt;
        }

        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return OptionalInt.empty();
        }

        if (unwrapped instanceof Integer || unwrapped instanceof Short || unwrapped instanceof Byte) {
            return OptionalInt.of(((Number) unwrapped).intValue());
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves an OptionalInt value from the specified column in a ResultSet.
     * If the column value is {@code null}, returns an empty OptionalInt.
     * Otherwise, converts the value to int and wraps it in OptionalInt.
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the index of the column to read (1-based)
     * @return OptionalInt.empty() if the column is {@code null}, otherwise OptionalInt containing the value. A
     *         non-{@code Number} column value is coerced with {@link Numbers#toInt(Object)}, so an empty string yields a
     *         <i>present</i> zero (the same answer {@code IntegerType.get} gives), unlike {@link #valueOf(String)}
     *         which answers empty for {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalInt get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnIndex);

        return result == null ? OptionalInt.empty() : OptionalInt.of(Numbers.toInt(result));
    }

    /**
     * Retrieves an OptionalInt value from the specified column in a ResultSet using the column label.
     * If the column value is {@code null}, returns an empty OptionalInt.
     * Otherwise, converts the value to int and wraps it in OptionalInt.
     *
     * @param rs the ResultSet to read from
     * @param columnName the label of the column to read
     * @return OptionalInt.empty() if the column is {@code null}, otherwise OptionalInt containing the value. A
     *         non-{@code Number} column value is coerced with {@link Numbers#toInt(Object)}, so an empty string yields a
     *         <i>present</i> zero (the same answer {@code IntegerType.get} gives), unlike {@link #valueOf(String)}
     *         which answers empty for {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalInt get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnName);

        return result == null ? OptionalInt.empty() : OptionalInt.of(Numbers.toInt(result));
    }

    /**
     * Sets an OptionalInt parameter in a PreparedStatement.
     * If the OptionalInt is {@code null} or empty, sets the parameter to SQL NULL.
     * Otherwise, sets the int value.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the index of the parameter to set (1-based)
     * @param x the OptionalInt to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalInt x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.INTEGER);
        } else {
            statement.setInt(columnIndex, x.getAsInt());
        }
    }

    /**
     * Sets an OptionalInt parameter in a CallableStatement using a parameter name.
     * If the OptionalInt is {@code null} or empty, sets the parameter to SQL NULL.
     * Otherwise, sets the int value.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalInt to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalInt x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.INTEGER);
        } else {
            statement.setInt(parameterName, x.getAsInt());
        }
    }

    /**
     * Appends the contained decimal value, or {@code null} for a null or empty optional.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalInt to append
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final OptionalInt x) throws NullPointerException, IOException {
        if (x == null || x.isEmpty()) {
            appendable.append(NULL_STRING);
        } else {
            AbstractIntegerType.appendInt(appendable, x.getAsInt());
        }
    }

    /**
     * Writes the numeric value of a present optional. A null or empty optional produces {@code null} by default.
     * With {@code writeNullNumberAsZero}, it produces {@code 0}, which reads back as a present optional.
     * XML serializers mark an empty optional property with the {@code isNull="true"} attribute.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalInt to write
     * @param config the serialization configuration; only {@code writeNullNumberAsZero} is consulted, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final OptionalInt x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        final boolean absent = x == null || x.isEmpty();
        if (!NumberType.writeNullNumberIfNeeded(writer, absent, config)) {
            writer.writeInt(absent ? 0 : x.getAsInt());
        }
    }
}
