/*
 * Copyright (c) 2016, Haiyang Li. All rights reserved.
 */

package com.landawn.abacus.type;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.OptionalLong;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link java.util.OptionalLong}, the JDK primitive-long optional wrapper.
 * This class provides serialization, deserialization, and database access capabilities for
 * {@link OptionalLong} instances. {@link OptionalLong} is a container that may or may not contain
 * a {@code long} value; this handler unboxes the underlying primitive on read/write.
 * Empty optionals (and {@code null} references) are represented as {@code null} in serialized form
 * and as SQL {@code NULL} in database form.
 *
 * <p>JDBC numeric coercion truncates finite fractional values toward zero, then checks the target range.
 * NaN, infinities and out-of-range integer parts throw {@link ArithmeticException}; no wraparound occurs.</p>
 *
 */
public class JdkOptionalLongType extends AbstractOptionalType<OptionalLong> {

    /** The type name constant for {@link OptionalLong} (JDK) type identification. */
    public static final String OPTIONAL_LONG = "JdkOptionalLong";

    /**
     * Constructor for JdkOptionalLongType.
     * This constructor is called by the TypeFactory to create OptionalLong type instances.
     */
    protected JdkOptionalLongType() {
        super(OPTIONAL_LONG);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code OptionalLong.class}
     */
    @Override
    public Class<OptionalLong> javaType() {
        return OptionalLong.class;
    }

    /**
     * Indicates that this handler defines an ordering for {@link OptionalLong} values.
     * The ordering is {@code null < empty < present}; present values are compared numerically.
     *
     * @return {@code true}, because this handler implements comparison even though
     *         {@code OptionalLong} itself does not implement {@link Comparable}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Compares two {@link OptionalLong} values using the ordering
     * {@code null < empty < present}, with present values compared numerically.
     *
     * @param x the first value; may be {@code null}
     * @param y the second value; may be {@code null}
     * @return a negative integer, zero, or a positive integer as {@code x} is less than, equal to,
     *         or greater than {@code y}
     */
    @Override
    public int compare(final OptionalLong x, final OptionalLong y) {
        if (x == null) {
            return y == null ? 0 : -1;
        } else if (y == null) {
            return 1;
        } else if (x.isEmpty()) {
            return y.isEmpty() ? 0 : -1;
        } else if (y.isEmpty()) {
            return 1;
        }

        return Long.compare(x.getAsLong(), y.getAsLong());
    }

    /**
     * Indicates whether values of this type require quoting in CSV format.
     * OptionalLong values are numeric and do not require quotes.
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
     * Converts an OptionalLong to its string representation.
     * If the optional is empty or {@code null}, returns {@code null}.
     * Otherwise, returns the string representation of the contained long value.
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the OptionalLong to convert to string
     * @return the string representation of the long value, or {@code null} if empty or null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final OptionalLong x) {
        return x == null || x.isEmpty() ? null : N.stringOf(x.getAsLong());
    }

    /**
     * Parses a string representation into an OptionalLong.
     * Empty or {@code null} strings result in an empty OptionalLong.
     * Non-empty strings are parsed as long values and wrapped in OptionalLong.
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to parse
     * @return OptionalLong.empty() if the string is {@code null} or empty, otherwise OptionalLong containing the parsed value
     * @throws NumberFormatException if a non-empty string is not a valid integer token
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code long} range
     * @see #valueOf(Object)
     * @see #stringOf(OptionalLong)
     */
    @Override
    public OptionalLong valueOf(final String str) throws NumberFormatException, ArithmeticException {
        return Strings.isEmpty(str) ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(str));
    }

    /**
     * Converts an object to an {@link OptionalLong}, converting date/time objects ({@code Date}, {@code Calendar},
     * {@code Instant}, {@code ZonedDateTime}, {@code OffsetDateTime}, {@code LocalDateTime}) to epoch milliseconds
     * consistently with {@link LongType#valueOf(Object)}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return an {@code OptionalLong} containing the converted value, or {@link OptionalLong#empty()} if {@code obj} is
     *         {@code null}, an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} is not a valid integer token
     * @throws ArithmeticException if a date/time epoch-millisecond value or integer token is outside the {@code long} range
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
     * Retrieves an OptionalLong value from the specified column in a ResultSet.
     * If the column value is {@code null}, returns an empty OptionalLong.
     * Otherwise, converts the value to long and wraps it in OptionalLong.
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the index of the column to read (1-based)
     * @return OptionalLong.empty() if the column is {@code null}, otherwise OptionalLong containing the value. A
     *         non-{@code Number} column value is coerced with {@link Numbers#toLong(Object)}, so an empty string yields a
     *         <i>present</i> zero (the same answer {@code LongType.get} gives), unlike {@link #valueOf(String)} which
     *         answers empty for {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string
     *         included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalLong get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnIndex);

        return result == null ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(result));
    }

    /**
     * Retrieves an OptionalLong value from the specified column in a ResultSet using the column label.
     * If the column value is {@code null}, returns an empty OptionalLong.
     * Otherwise, converts the value to long and wraps it in OptionalLong.
     *
     * @param rs the ResultSet to read from
     * @param columnName the label of the column to read
     * @return OptionalLong.empty() if the column is {@code null}, otherwise OptionalLong containing the value. A
     *         non-{@code Number} column value is coerced with {@link Numbers#toLong(Object)}, so an empty string yields a
     *         <i>present</i> zero (the same answer {@code LongType.get} gives), unlike {@link #valueOf(String)} which
     *         answers empty for {@code ""}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-{@code Number} column value is not a valid number token (a blank string
     *         included)
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @Override
    public OptionalLong get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnName);

        return result == null ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(result));
    }

    /**
     * Sets an OptionalLong parameter in a PreparedStatement.
     * If the OptionalLong is {@code null} or empty, sets the parameter to SQL NULL.
     * Otherwise, sets the long value.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the index of the parameter to set (1-based)
     * @param x the OptionalLong to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final OptionalLong x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(columnIndex, java.sql.Types.BIGINT);
        } else {
            statement.setLong(columnIndex, x.getAsLong());
        }
    }

    /**
     * Sets an OptionalLong parameter in a CallableStatement using a parameter name.
     * If the OptionalLong is {@code null} or empty, sets the parameter to SQL NULL.
     * Otherwise, sets the long value.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the OptionalLong to set
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final OptionalLong x) throws NullPointerException, SQLException {
        if (x == null || x.isEmpty()) {
            statement.setNull(parameterName, java.sql.Types.BIGINT);
        } else {
            statement.setLong(parameterName, x.getAsLong());
        }
    }

    /**
     * Appends the string representation of an OptionalLong to an Appendable.
     * Empty optionals are written as "null".
     * <p>
     * <b>appendTo vs. serializeTo:</b> {@code appendTo} produces a plain, {@code toString()}-style rendering with no
     * JSON/XML quoting or escaping (for general text output), whereas {@code serializeTo} writes this type's JSON/XML
     * literal form and honors {@code writeLongAsString} when a non-zero string quotation is configured.
     *
     * @param appendable the Appendable to write to
     * @param x the OptionalLong to append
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
            appendable.append(N.stringOf(x.getAsLong()));
        }
    }

    /**
     * Writes the character representation of an OptionalLong to a CharacterWriter.
     * A {@code null} or empty optional is written as {@code null} unless {@code config.isWriteNullNumberAsZero()} is
     * set, in which case {@code 0} is written (quoted as {@code "0"} when {@code writeLongAsString} also applies) - the
     * same substitution {@code LongType} applies to a {@code null} value; a substituted zero reads back as a
     * <i>present</i> {@code OptionalLong.of(0L)}, which is what the flag asks for. The XML serializers represent an
     * empty optional property with the {@code isNull="true"} attribute form rather than with the text written here.
     * Otherwise, the contained long value is written via the
     * writer's optimized {@code write(long)} method; when {@code config.isWriteLongAsString()} is set with a
     * non-zero {@code stringQuotation}, the value is wrapped in that quotation character.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes this type's literal form to the
     * {@code CharacterWriter}.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML literal output,
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the CharacterWriter to write to
     * @param x the OptionalLong to write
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
            final long value = absent ? 0L : x.getAsLong();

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
