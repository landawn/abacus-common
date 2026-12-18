/*
 * Copyright (C) 2019 HaiYang Li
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

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Strings;

/**
 * Encodes {@link Boolean#TRUE} as {@code "Y"} and both false and null as {@code "N"}.
 * Text and numeric object inputs follow {@link AbstractBooleanType}. Blank text is false.
 *
 * <p>JDBC writes bind a null as SQL {@link java.sql.Types#VARCHAR} null. Reads use
 * {@link ResultSet#getString(int)} and convert SQL null to false.</p>
 */
@SuppressWarnings("java:S2160")
public final class BooleanCharType extends AbstractType<Boolean> {

    private static final String TYPE_NAME = "BooleanChar";
    private static final String Y = "Y";
    private static final String N = "N";

    /**
     * Package-private constructor for {@code BooleanCharType}.
     * Instances are created by {@link TypeFactory}; do not instantiate directly.
     */
    BooleanCharType() {
        super(TYPE_NAME);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code Boolean.class}
     */
    @Override
    public Class<Boolean> javaType() {
        return Boolean.class;
    }

    /**
     * Returns the default value for the {@code BooleanChar} type.
     *
     * @return {@link Boolean#FALSE}
     */
    @Override
    public Boolean defaultValue() {
        return Boolean.FALSE;
    }

    /**
     * Indicates whether values of this type require quoting in CSV output.
     * Single-character {@code Y}/{@code N} values do not require quoting.
     *
     * @return {@code false} always
     */
    @Override
    public boolean isCsvQuoteRequired() {
        return false;
    }

    /**
     * Converts a {@link Boolean} to its single-character string representation.
     * Maps {@code true} to {@code "Y"} and {@code false} / {@code null} to {@code "N"}.
     *
     * <p>Reading back the text of a null value returns {@link Boolean#FALSE}.</p>
     *
     * @param b the {@code Boolean} value to convert; may be {@code null}
     * @return {@code "Y"} if {@code b} is {@code Boolean.TRUE}, {@code "N"} otherwise
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final Boolean b) {
        return (b == null || !b) ? N : Y;
    }

    /**
     * Parses a boolean using {@link AbstractBooleanType#valueOf(String)} token and padding rules.
     *
     * @param str the string to parse; may be {@code null}
     * @return the parsed value, or {@link Boolean#FALSE} if {@code str} is {@code null} or blank
     * @throws IllegalArgumentException if {@code str} is not blank and, without its padding, is none of the accepted texts
     * @see #valueOf(Object)
     * @see #stringOf(Boolean)
     */
    @Override
    public Boolean valueOf(final String str) throws IllegalArgumentException {
        return Strings.isBlank(str) ? Boolean.FALSE : parseBoolean(str);
    }

    /**
     * Converts a boolean, a supported number or the object's text using
     * {@link AbstractBooleanType#valueOf(Object)}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the Boolean value, or {@code false} if {@code obj} is {@code null}
     * @throws IllegalArgumentException if {@code obj} is an {@code Integer}, {@code Short} or {@code Byte} other than
     *         {@code -1}, {@code 0} or {@code 1}, a {@code Number} of any other class, or an object whose string form is
     *         not blank and is none of the texts {@link #valueOf(String)} accepts
     * @see #valueOf(String)
     */
    @Override
    public Boolean valueOf(final Object obj) throws IllegalArgumentException {
        return obj == null ? Boolean.FALSE : AbstractBooleanType.booleanValue(obj);
    }

    /**
     * Indicates that this type supports comparison operations, like every other Boolean handler.
     *
     * @return {@code true}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Returns {@code true} because {@link Boolean} instances are immutable.
     *
     * @return {@code true} always
     */
    @Override
    public boolean isImmutable() {
        return true;
    }

    /**
     * Parses a character array sub-sequence to a {@link Boolean}, exactly as {@link #valueOf(String)} parses the same
     * text; a {@code null} {@code cbuf} or a {@code length} of {@code 0} yields {@link Boolean#FALSE}.
     *
     * @param cbuf the character array; may be {@code null}
     * @param offset the 0-based start position within {@code cbuf}
     * @param length the number of characters to examine
     * @return the parsed value, or {@link Boolean#FALSE} if the region is empty or blank
     * @throws IndexOutOfBoundsException if {@code cbuf} is non-null, {@code length} is non-zero, and the region is outside the array.
     * @throws IllegalArgumentException if the region is not blank and, without its padding, is none of the accepted texts
     */
    @Override
    public Boolean valueOf(final char[] cbuf, final int offset, final int length) throws IndexOutOfBoundsException, IllegalArgumentException {
        final Boolean value = parseBooleanSlice(cbuf, offset, length);
        return value == null ? Boolean.FALSE : value;
    }

    /**
     * Retrieves a {@link Boolean} from a {@link java.sql.ResultSet} at the specified column index.
     * The column value is read as a {@code VARCHAR} string and converted via {@link #valueOf(String)}.
     * SQL NULL values are treated as {@code Boolean.FALSE}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the 1-based index of the column containing the Y/N value
     * @return the column value read by {@link #valueOf(String)} ({@code "Y"} is {@code true}, {@code "N"} is
     *         {@code false}), or {@link Boolean#FALSE} for SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the column value is not blank and is none of the texts {@link #valueOf(String)} accepts
     */
    @Override
    public Boolean get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, IllegalArgumentException {
        return super.get(rs, columnIndex);
    }

    /**
     * Retrieves a {@link Boolean} from a {@link java.sql.ResultSet} using the specified column label.
     * The column value is read as a {@code VARCHAR} string and converted via {@link #valueOf(String)}.
     * SQL NULL values are treated as {@code Boolean.FALSE}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the column label as specified in the SQL AS clause, or the column name if no AS clause was used
     * @return the column value read by {@link #valueOf(String)} ({@code "Y"} is {@code true}, {@code "N"} is
     *         {@code false}), or {@link Boolean#FALSE} for SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the column value is not blank and is none of the texts {@link #valueOf(String)} accepts
     */
    @Override
    public Boolean get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, IllegalArgumentException {
        return super.get(rs, columnName);
    }

    /**
     * Sets a {@link Boolean} parameter on a {@link java.sql.PreparedStatement} at the specified position.
     * Converts {@code true} to the string {@code "Y"} and {@code false} to {@code "N"}.
     * A {@code null} value is stored as SQL NULL ({@link java.sql.Types#VARCHAR}).
     *
     * @param statement the {@code PreparedStatement} on which to set the parameter
     * @param columnIndex the 1-based parameter index to set
     * @param x the {@code Boolean} value to set; {@code null} is stored as SQL NULL
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Boolean x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, java.sql.Types.VARCHAR);
        } else {
            statement.setString(columnIndex, x ? Y : N);
        }
    }

    /**
     * Sets a named {@link Boolean} parameter on a {@link java.sql.CallableStatement}.
     * Converts {@code true} to the string {@code "Y"} and {@code false} to {@code "N"}.
     * A {@code null} value is stored as SQL NULL ({@link java.sql.Types#VARCHAR}).
     *
     * @param statement the {@code CallableStatement} on which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x the {@code Boolean} value to set; {@code null} is stored as SQL NULL
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Boolean x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, java.sql.Types.VARCHAR);
        } else {
            statement.setString(parameterName, x ? Y : N);
        }
    }

    /**
     * Appends {@code "Y"} for true or {@code "N"} for false or null, without quotation marks.
     *
     * @param appendable the target {@code Appendable}
     * @param x the {@code Boolean} value to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void appendTo(final Appendable appendable, final Boolean x) throws NullPointerException, IOException {
        appendable.append(stringOf(x));
    }

    /**
     * Writes {@code "Y"} for true or {@code "N"} for false or null.
     * A nonzero {@linkplain JsonXmlSerConfig#getCharQuotation() character quote}
     * surrounds the value.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code Boolean} value to write; may be {@code null}
     * @param config the quotation settings, or {@code null} for unquoted output
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the representation to the destination fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Boolean x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        AbstractBooleanType.writeCode(writer, stringOf(x), config);
    }
}
