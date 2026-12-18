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
import java.util.concurrent.atomic.AtomicInteger;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link java.util.concurrent.atomic.AtomicInteger} values.
 * Provides serialization, deserialization, and JDBC operations for {@code AtomicInteger} instances.
 *
 * <p>String representation: the decimal string of the contained {@code int} value.</p>
 * <p>JDBC mapping: stored and retrieved as a SQL {@code INTEGER} column
 * ({@link java.sql.Types#INTEGER}).</p>
 *
 * @see java.util.concurrent.atomic.AtomicInteger
 */
public class AtomicIntegerType extends AbstractAtomicType<AtomicInteger> {

    /**
     * The type name constant used to identify this type within the type system
     * (value: {@code "AtomicInteger"}).
     */
    public static final String ATOMIC_INTEGER = AtomicInteger.class.getSimpleName();

    /**
     * Package-private constructor for {@code AtomicIntegerType}.
     * Instances are created by {@link TypeFactory}; do not instantiate directly.
     */
    AtomicIntegerType() {
        super(ATOMIC_INTEGER);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code AtomicInteger.class}
     */
    @Override
    public Class<AtomicInteger> javaType() {
        return AtomicInteger.class;
    }

    /**
     * Converts an {@link java.util.concurrent.atomic.AtomicInteger} to its decimal string representation.
     * The contained {@code int} value is obtained via {@link java.util.concurrent.atomic.AtomicInteger#get()}.
     *
     * @param x the {@code AtomicInteger} to convert; may be {@code null}
     * @return the decimal string representation of the contained value,
     *         or {@code null} if {@code x} is {@code null}
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final AtomicInteger x) {
        return (x == null) ? null : N.stringOf(x.get());
    }

    /**
     * Parses an integer string and returns a new {@link java.util.concurrent.atomic.AtomicInteger}
     * containing the parsed value. Leading and trailing whitespace is trimmed before parsing; the trimmed text is
     * then parsed with the same grammar as {@link Numbers#toInt(String)}; decimal is tried first (a leading zero is padding, never octal), a
     * {@code 0x}/{@code 0X}/{@code #} prefix selects hexadecimal, a trailing {@code L}/{@code l} long-literal suffix is
     * ignored, and only ASCII digits are accepted. This is a different grammar from {@link Integer#parseInt(String)}:
     * non-ASCII Unicode digits such as Arabic-Indic digits are rejected where {@code parseInt} accepts them, and
     * {@code "0x10"}/{@code "#10"}/{@code "1L"} are accepted where {@code parseInt} rejects them.
     *
     * @param str the integer string to parse; may be {@code null} or empty
     * @return a new {@code AtomicInteger} containing the parsed value,
     *         or {@code null} if {@code str} is {@code null} or empty
     * @throws NumberFormatException if the trimmed string is not a valid integer token (a blank string included)
     * @throws ArithmeticException if the string is a well-formed integer outside the {@code int} range
     * @see #valueOf(Object)
     * @see #stringOf(AtomicInteger)
     */
    @Override
    public AtomicInteger valueOf(final String str) throws NumberFormatException, ArithmeticException {
        if (Strings.isEmpty(str)) {
            return null;
        }

        final String trimmed = str.trim();

        // Numbers.toInt("") answers 0; a blank string has always been rejected by this handler and must stay rejected.
        if (trimmed.isEmpty()) {
            throw new NumberFormatException("Blank string is not a valid int: \"" + str + "\"");
        }

        return new AtomicInteger(Numbers.toInt(trimmed));
    }

    /**
     * Parses a slice with the grammar and empty-value policy of {@link #valueOf(String)}.
     *
     * @throws NumberFormatException if the nonempty slice is malformed
     * @throws ArithmeticException if the integer is outside the target range
     */
    @Override
    public AtomicInteger valueOf(final char[] cbuf, final int offset, final int length)
            throws IndexOutOfBoundsException, NumberFormatException, ArithmeticException {
        final long value = getClass() == AtomicIntegerType.class ? plainInteger(cbuf, offset, length) : Long.MIN_VALUE;
        return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? new AtomicInteger((int) value) : super.valueOf(cbuf, offset, length);
    }

    /**
     * Converts an object to a new {@link AtomicInteger}.
     *
     * <p>Nested Abacus and JDK optionals, {@code Nullable} and {@code Holder} are unwrapped
     * before conversion. An empty wrapper or a held {@code null} is treated as {@code null}.</p>
     *
     * @param obj the object to convert; may be {@code null}
     * @return a new {@code AtomicInteger} containing the converted value, or {@code null} if {@code obj} is
     *         {@code null}, an empty optional/nullable, a wrapper holding {@code null}, or converts to an empty string
     * @throws NumberFormatException if the string representation of {@code obj} is not a valid integer token
     * @throws ArithmeticException if the string representation of {@code obj} is outside the {@code int} range
     * @throws com.landawn.abacus.exception.ParsingException if the wrapper chain contains a cycle
     */
    @Override
    public AtomicInteger valueOf(final Object obj) throws NumberFormatException, ArithmeticException {
        final Object unwrapped = Utils.unwrapScalar(obj);

        if (unwrapped == null) {
            return null;
        }

        if (unwrapped instanceof AtomicInteger ai) {
            return new AtomicInteger(ai.get());
        } else if (unwrapped instanceof Integer || unwrapped instanceof Short || unwrapped instanceof Byte) {
            return new AtomicInteger(((Number) unwrapped).intValue());
        } else if (unwrapped instanceof String str) {
            return valueOf(str);
        }

        return super.valueOf(unwrapped);
    }

    /**
     * Retrieves an {@link java.util.concurrent.atomic.AtomicInteger} from a {@link java.sql.ResultSet}
     * at the specified column index.
     * The column value is read as a SQL {@code INTEGER} and wrapped in a new {@code AtomicInteger}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the 1-based index of the column containing the integer value
     * @return a new {@code AtomicInteger} wrapping the retrieved value, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code columnIndex} is out of range
     */
    @Override
    public AtomicInteger get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final int value = rs.getInt(columnIndex);

        return rs.wasNull() ? null : new AtomicInteger(value);
    }

    /**
     * Retrieves an {@link java.util.concurrent.atomic.AtomicInteger} from a {@link java.sql.ResultSet}
     * using the specified column label.
     * The column value is read as a SQL {@code INTEGER} and wrapped in a new {@code AtomicInteger}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the column label as specified in the SQL AS clause, or the column name if no AS clause was used
     * @return a new {@code AtomicInteger} wrapping the retrieved value, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code columnName} is not found
     */
    @Override
    public AtomicInteger get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final int value = rs.getInt(columnName);

        return rs.wasNull() ? null : new AtomicInteger(value);
    }

    /**
     * Sets an {@link java.util.concurrent.atomic.AtomicInteger} parameter on a
     * {@link java.sql.PreparedStatement} at the specified position.
     * If {@code x} is {@code null}, the parameter is set to SQL NULL
     * ({@link java.sql.Types#INTEGER}); otherwise the contained int value is used.
     *
     * @param statement the {@code PreparedStatement} on which to set the parameter
     * @param columnIndex the 1-based parameter index to set
     * @param x the {@code AtomicInteger} value to set; {@code null} is stored as SQL NULL
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code columnIndex} is out of range
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final AtomicInteger x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, java.sql.Types.INTEGER);
        } else {
            statement.setInt(columnIndex, x.get());
        }
    }

    /**
     * Sets a named {@link java.util.concurrent.atomic.AtomicInteger} parameter on a
     * {@link java.sql.CallableStatement}.
     * If {@code x} is {@code null}, the parameter is set to SQL NULL
     * ({@link java.sql.Types#INTEGER}); otherwise the contained int value is used.
     *
     * @param statement the {@code CallableStatement} on which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x the {@code AtomicInteger} value to set; {@code null} is stored as SQL NULL
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code parameterName} is not found
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final AtomicInteger x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, java.sql.Types.INTEGER);
        } else {
            statement.setInt(parameterName, x.get());
        }
    }

    /**
     * Appends an {@link java.util.concurrent.atomic.AtomicInteger} value to an {@link Appendable}.
     * Appends {@code "null"} if {@code x} is {@code null}; otherwise appends the decimal string of
     * the contained integer value (equivalent to {@link java.util.concurrent.atomic.AtomicInteger#toString()}).
     *
     * @param appendable the target {@code Appendable}
     * @param x the {@code AtomicInteger} value to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}.
     * @throws IOException if appending the current numeric value or null literal to {@code appendable} fails
     */
    @Override
    public void appendTo(final Appendable appendable, final AtomicInteger x) throws NullPointerException, IOException {
        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            AbstractIntegerType.appendInt(appendable, x.get());
        }
    }

    /**
     * Writes an {@link java.util.concurrent.atomic.AtomicInteger} value to a {@link CharacterWriter}.
     * If the configuration specifies {@code writeNullNumberAsZero} and {@code x} is {@code null},
     * writes {@code 0}; otherwise writes {@code null} for a {@code null} value or uses the writer's optimized
     * {@code writeInt} method with the contained integer value.
     *
     * @param writer the {@code CharacterWriter} to write to
     * @param x the {@code AtomicInteger} value to write; may be {@code null}
     * @param config the serialization configuration; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the current numeric value or configured null representation to {@code writer}
     *         fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final AtomicInteger x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        if (!NumberType.writeNullNumberIfNeeded(writer, x == null, config)) {
            writer.writeInt(x == null ? 0 : x.get());
        }
    }
}
