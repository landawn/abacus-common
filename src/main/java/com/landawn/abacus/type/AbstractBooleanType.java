/*
 * Copyright (C) 2015 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.type;

import java.io.IOException;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Strings;

/**
 * Converts primitive and boxed booleans. Text accepts {@code 1}, {@code Y} and {@code true}
 * for true and {@code 0}, {@code -1}, {@code N} and {@code false} for false, ignoring
 * ASCII case and surrounding padding. Numeric inputs must be {@code Integer}, {@code Short}
 * or {@code Byte} values of {@code 1}, {@code 0} or {@code -1}.
 *
 * <p>JDBC writes use SQL {@link java.sql.Types#BOOLEAN}. A SQL null reads as false
 * for {@code boolean} and as null for {@link Boolean}.</p>
 *
 * @see BooleanType
 * @see PrimitiveBooleanType
 */
public abstract class AbstractBooleanType extends AbstractPrimaryType<Boolean> {

    /**
     * Constructs a new {@code AbstractBooleanType} with the specified type name.
     *
     * @param typeName the name of the boolean type (e.g., "Boolean", "boolean")
     * @throws IllegalArgumentException if {@code typeName} is {@code null}.
     */
    protected AbstractBooleanType(final String typeName) throws IllegalArgumentException {
        super(typeName);
    }

    /**
     * Converts the specified {@code Boolean} value to its string representation.
     * Returns {@code null} if the input is {@code null}, otherwise returns
     * the string representation of the boolean value ("true" or "false").
     *
     * @param b the {@code Boolean} value to convert
     * @return the string representation of the boolean value, or {@code null} if the input is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Boolean b) {
        return (b == null) ? null : b.toString();
    }

    /**
     * Converts a boolean, a supported number or the object's text.
     * The number rules are described in {@link AbstractBooleanType}.
     * Blank text passed through this overload yields {@link Boolean#FALSE}.
     * The {@link #valueOf(String)} overload uses {@link #defaultValue()} for blank text.
     *
     * @param obj the source object to convert, may be {@code null}
     * @return the corresponding {@code Boolean} value, or the default value if the input is {@code null}
     * @throws IllegalArgumentException if {@code obj} is an {@code Integer}, {@code Short} or {@code Byte} other than
     *         {@code -1}, {@code 0} or {@code 1}, a {@code Number} of any other class, or an object whose string form is
     *         not one of the accepted texts
     */
    @Override
    public Boolean valueOf(final Object obj) throws IllegalArgumentException {
        return obj == null ? defaultValue() : booleanValue(obj);
    }

    static Boolean booleanValue(final Object obj) {
        if (obj instanceof Boolean b) {
            return b;
        } else if (obj instanceof Number number) {
            // Test the number before rendering it. A Long equal to 1 would
            // otherwise be accepted as the valid string token "1".
            return booleanOf(number);
        }

        final String str = obj.toString();
        return Strings.isBlank(str) ? Boolean.FALSE : parseBoolean(str);
    }

    /**
     * Converts the specified string to a {@code Boolean} value.
     * This method handles various string formats:
     * <ul>
     *   <li>{@code null}, empty or whitespace-only strings return the default value.</li>
     *   <li>Other strings have leading and trailing padding removed before parsing (so {@code " Y"} and
     *       {@code " true "} are accepted). Padding is a character the blank test above would discard
     *       ({@linkplain Character#isWhitespace(char) Unicode whitespace}, e.g. {@code U+3000}) or a character
     *       {@code <= ' '} (e.g. {@code U+0001}); interior padding is not removed.</li>
     *   <li>{@code "1"}, {@code "y"}, {@code "Y"} and {@code "true"} (any case) return {@code true}.</li>
     *   <li>{@code "0"}, {@code "-1"}, {@code "n"}, {@code "N"} and {@code "false"} (any case) return {@code false}.</li>
     *   <li>Any other string is rejected. Numeric text is not parsed, so {@code "2"}, {@code "1.0"} and {@code "01"}
     *       are rejected, as are {@code "yes"}, {@code "T"} and {@code "abc"}.</li>
     * </ul>
     *
     * @param str the string to convert, may be {@code null}
     * @return the {@code Boolean} value, or the default value if the input is {@code null} or blank
     * @throws IllegalArgumentException if {@code str} is not blank and, without its padding, is none of the accepted texts
     * @see #valueOf(Object)
     * @see #stringOf(Boolean)
     */
    @Override
    public Boolean valueOf(final String str) throws IllegalArgumentException {
        if (Strings.isBlank(str)) {
            return defaultValue();
        }

        return parseBoolean(str);
    }

    /**
     * Parses a region using the same tokens and padding rules as {@link #valueOf(String)}.
     * The built-in handlers read valid tokens directly from the array.
     *
     * @param cbuf the character array to convert, may be {@code null}
     * @param offset the starting position in the array (0-based)
     * @param length the number of characters to read
     * @return the corresponding {@code Boolean} value, or the default value if {@code cbuf} is {@code null}, {@code length} is 0, or the region is blank
     * @throws IndexOutOfBoundsException if the requested nonempty region is read outside {@code cbuf}; a {@code null} buffer or zero length returns the default value without reading.
     * @throws IllegalArgumentException if the region is not blank and, without its padding, is none of the accepted texts
     */
    @Override
    public Boolean valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, IllegalArgumentException {
        if (getClass() == BooleanType.class || getClass() == PrimitiveBooleanType.class) {
            final Boolean value = parseBooleanSlice(cbuf, offset, length);
            return value == null ? defaultValue() : value;
        }

        // Existing subclasses receive the original text for every non-literal token.
        if (cbuf == null || length == 0) {
            return defaultValue();
        }
        final Boolean token = booleanToken(cbuf, offset, length);
        return token != null ? token : valueOf(new String(cbuf, offset, length));
    }

    /**
     * Returns {@code true} because this type represents a boolean type.
     *
     * @return {@code true}
     */
    @Override
    public boolean isBoolean() {
        return true;
    }

    /**
     * Returns {@code false} because boolean values do not require quoting in CSV format.
     *
     * @return {@code false}
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Retrieves a boolean value from the specified {@code ResultSet} at the given column index.
     * Uses {@link java.sql.ResultSet#getBoolean(int)} which returns {@code false} for SQL {@code NULL} values.
     * Subclasses may override this to return {@code null} for SQL {@code NULL} values.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the column index (1-based)
     * @return the boolean value at the specified column, or {@code false} if the value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Boolean get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getBoolean(columnIndex);
    }

    /**
     * Retrieves a boolean value from the specified {@code ResultSet} using the given column label.
     * Uses {@link java.sql.ResultSet#getBoolean(String)} which returns {@code false} for SQL {@code NULL} values.
     * Subclasses may override this to return {@code null} for SQL {@code NULL} values.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the column label
     * @return the boolean value at the specified column, or {@code false} if the value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Boolean get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getBoolean(columnName);
    }

    /**
     * Sets the specified boolean parameter in a {@code PreparedStatement} at the given position.
     * If the value is {@code null}, sets the parameter to SQL {@code NULL}.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the parameter index (1-based)
     * @param x the boolean value to set, or {@code null} for SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Boolean x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, java.sql.Types.BOOLEAN);
        } else {
            statement.setBoolean(columnIndex, x);
        }
    }

    /**
     * Sets the specified boolean parameter in a {@code CallableStatement} using the given parameter name.
     * If the value is {@code null}, sets the parameter to SQL {@code NULL}.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the parameter name
     * @param x the boolean value to set, or {@code null} for SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Boolean x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, java.sql.Types.BOOLEAN);
        } else {
            statement.setBoolean(parameterName, x);
        }
    }

    /**
     * Appends the string representation of the specified boolean value to the given {@code Appendable}.
     * Writes "null" if the value is {@code null}, "true" if {@code true}, or "false" if {@code false}.
     *
     * @param appendable the {@code Appendable} to write to
     * @param x the boolean value to append, may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Boolean x) throws NullPointerException, IOException {
        appendable.append((x == null) ? NULL_STRING : (x ? TRUE_STRING : FALSE_STRING));
    }

    /**
     * Writes the specified boolean value to the given {@code CharacterWriter} with optional configuration.
     * If the configuration specifies {@code writeNullBooleanAsFalse} and the value is {@code null},
     * writes {@code false} instead of {@code null}.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the boolean value to write, may be {@code null}
     * @param config the serialization configuration, may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Boolean x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        writeBoolean(writer, x, config);
    }

    static void writeBoolean(final CharacterWriter writer, final Boolean value, final JsonXmlSerConfig<?> config) throws IOException {
        Objects.requireNonNull(writer);
        if (value == null) {
            writer.write(config != null && config.isWriteNullBooleanAsFalse() ? FALSE_CHAR_ARRAY : NULL_CHAR_ARRAY);
        } else {
            writer.write(value ? TRUE_CHAR_ARRAY : FALSE_CHAR_ARRAY);
        }
    }

    static void writeCode(final CharacterWriter writer, final String code, final JsonXmlSerConfig<?> config) throws IOException {
        Objects.requireNonNull(writer);
        final char quote = config == null ? 0 : config.getCharQuotation();
        if (quote != 0) {
            writer.write(quote);
        }
        writer.write(code);
        if (quote != 0) {
            writer.write(quote);
        }
    }
}
