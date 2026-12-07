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
import java.sql.Struct;
import java.util.Objects;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * Type handler for {@link Struct} values and their driver-specific implementations.
 * SQL structured values are read through {@link ResultSet#getObject(int)} or {@link ResultSet#getObject(String)}
 * and bound through {@link PreparedStatement#setObject(int, Object)} or {@link CallableStatement#setObject(String, Object)}.
 * The result-set value must be a {@code Struct} or SQL {@code NULL}; a connection type map that produces
 * a different Java representation is not converted by this handler.
 *
 * <p>{@link TypeFactory#getType(Class)} supports both {@code Struct.class} and implementation classes.
 * {@link #javaType()} retains the requested class, while {@link #name()} remains {@code "Struct"}.
 * Selecting an implementation class does not construct or convert structured values; JDBC operations
 * transfer the supplied or retrieved instances unchanged.</p>
 *
 * <p>{@link #stringOf(Struct)} reads the attributes with {@link Struct#getAttributes()} and formats them
 * with {@link N#stringOf(Object)}, wrapping SQL failures in {@link UncheckedSQLException}; an attribute that is itself
 * a JDBC value such as a nested {@code Struct} is rejected with {@link ParsingException} (see {@link #stringOf(Struct)}).
 * {@link #isSerializable()} returns {@code false}; the formatted attributes do not recreate the SQL structured value.
 * {@link #valueOf(String)} always throws {@link UnsupportedOperationException}, including for {@code null} arguments.
 * {@link #valueOf(Object)} preserves existing {@code Struct} values, maps {@code null} to {@code null},
 * and rejects other values without reading or serializing them.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Struct address = connection.createStruct("ADDRESS_TYPE", new Object[] { "Main St", "Springfield" });
 * Type<Struct> type = TypeFactory.getType(address.getClass());
 * Class<Struct> implementationClass = type.javaType();   // Returns address.getClass()
 * type.set(statement, 1, address);
 * Struct storedAddress = type.get(resultSet, "address");
 * }</pre>
 */
public class StructType extends AbstractType<Struct> {

    /** The type name identifier for SQL Struct values. */
    public static final String STRUCT = Struct.class.getSimpleName();

    /** The {@link Struct} interface or implementation class represented by this handler. */
    private final Class<Struct> clazz;

    /**
     * Constructs a handler for the standard Struct interface, for use by {@link TypeFactory}.
     */
    StructType() {
        this(Struct.class);
    }

    /**
     * Constructs a handler for a specific SQL Struct interface or implementation class.
     * The class is retained as metadata; the handler name remains {@code "Struct"}.
     *
     * @param targetClass the Struct interface or implementation class managed by this handler
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    StructType(final Class<? extends Struct> targetClass) {
        super(STRUCT);
        N.checkArgNotNull(targetClass, cs.targetClass);
        this.clazz = (Class<Struct>) targetClass;
    }

    /**
     * Returns the Struct interface or implementation class selected for this handler.
     *
     * @return the Struct interface or implementation class managed by this handler
     */
    @Override
    public Class<Struct> javaType() {
        return clazz;
    }

    /**
     * Indicates that formatted attributes cannot recreate a database-specific SQL structured value.
     *
     * @return {@code false}
     */
    @Override
    public boolean isSerializable() {
        return false;
    }

    /**
     * Reads the attributes with {@link Struct#getAttributes()} and formats them with {@link N#stringOf(Object)}.
     * The attribute array is formatted in its existing order by the JSON serializer: an attribute with a serializable
     * type handler (a string, number, date, {@code Clob} and the like) is written by that handler, and a Java array,
     * collection, map or bean attribute is written element by element in the same way. Nested JDBC values are not
     * formatted: an attribute, or a value inside one, that is a {@code Struct}, {@link java.sql.Array}, {@link java.sql.Ref},
     * {@link java.sql.SQLXML} or {@link java.sql.RowId} makes this method throw {@link ParsingException}, although the
     * handler of such a value formats it when it is passed directly; a {@link java.sql.Blob} or any other value the JSON
     * serializer does not support is rejected the same way. The SQL type name is not included, and
     * {@link #valueOf(String)} cannot reconstruct the Struct.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Struct> type = TypeFactory.getType(Struct.class);
     * String attributes = type.stringOf(address);   // For attributes {"Main St", 123}: "[\"Main St\", 123]"
     * type.stringOf(person);   // attributes {"Alice", address}: throws ParsingException (nested Struct)
     * }</pre>
     *
     * @param x the Struct whose attributes are to be read; may be {@code null}
     * @return the formatted attributes, or {@code null} if {@code x} or the attribute array is null
     * @throws UncheckedSQLException if reading the attributes fails; the original SQLException is retained as the cause
     * @throws ParsingException if a nested value cannot be formatted: an attribute, or a value inside one, that is a
     *         Struct, Array, Ref, SQLXML, RowId or Blob, or any other value the JSON serializer does not support
     */
    @Override
    public String stringOf(final Struct x) throws UncheckedSQLException, ParsingException {
        if (x == null) {
            return null;
        }

        try {
            return N.stringOf(x.getAttributes());
        } catch (final SQLException e) {
            throw new UncheckedSQLException(e);
        }
    }

    /**
     * Creating SQL structured values from strings is unsupported.
     *
     * @param str the string to convert; may be {@code null}
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public Struct valueOf(final String str) throws UnsupportedOperationException {
        throw new UnsupportedOperationException("Struct cannot be created from string representation");
    }

    /**
     * Preserves existing Struct values of {@link #javaType()} without reading their attributes. Non-matching values are rejected
     * without calling their {@code toString()} method or otherwise serializing them.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the same Struct instance if {@code obj} is an instance of {@link #javaType()}, or {@code null} if the input is {@code null}
     * @throws UnsupportedOperationException if the input is non-null and is not an instance of {@link #javaType()}
     */
    @MayReturnNull
    @Override
    public Struct valueOf(final Object obj) throws UnsupportedOperationException {
        if (obj == null) {
            return null; // NOSONAR
        } else if (clazz.isInstance(obj)) {
            return clazz.cast(obj);
        }

        throw new UnsupportedOperationException("Struct cannot be created from " + obj.getClass().getName());
    }

    /**
     * Retrieves a SQL structured value by column index.
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the 1-based column index
     * @return the Struct value, or {@code null} for SQL NULL
     * @throws NullPointerException if {@code rs} is null
     * @throws SQLException if a database access error occurs
     * @throws ClassCastException if the column does not contain a Struct value
     */
    @Override
    public Struct get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return (Struct) rs.getObject(columnIndex);
    }

    /**
     * Retrieves a SQL structured value by column label.
     *
     * @param rs the ResultSet to read from
     * @param columnName the column label
     * @return the Struct value, or {@code null} for SQL NULL
     * @throws NullPointerException if {@code rs} is null
     * @throws SQLException if a database access error occurs
     * @throws ClassCastException if the column does not contain a Struct value
     */
    @Override
    public Struct get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return (Struct) rs.getObject(columnName);
    }

    /**
     * Binds a SQL structured value by parameter index.
     *
     * @param statement the PreparedStatement to bind
     * @param columnIndex the 1-based parameter index
     * @param x the Struct value; may be {@code null}
     * @throws NullPointerException if {@code statement} is null
     * @throws SQLException if a database access error occurs
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Struct x) throws NullPointerException, SQLException {
        statement.setObject(columnIndex, x);
    }

    /**
     * Binds a SQL structured value by parameter name.
     *
     * @param statement the CallableStatement to bind
     * @param parameterName the parameter name
     * @param x the Struct value; may be {@code null}
     * @throws NullPointerException if {@code statement} is null
     * @throws SQLException if a database access error occurs
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Struct x) throws NullPointerException, SQLException {
        statement.setObject(parameterName, x);
    }

    /**
     * Appends the formatted attributes of a SQL {@link Struct} to the given {@link Appendable}.
     * Validates that {@code appendable} is non-null before reading {@code x} via {@link #stringOf(Struct)},
     * so {@link Struct#getAttributes()} is not invoked when {@code appendable} is {@code null}.
     * Appends {@code "null"} when {@code x} is {@code null} or {@link #stringOf(Struct)} returns {@code null}.
     *
     * @param appendable the destination to append to; must not be {@code null}
     * @param x the Struct value to format and append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing to {@code appendable} fails
     * @throws UncheckedSQLException if reading the attributes via {@link Struct#getAttributes()} fails
     * @throws ParsingException if an attribute or nested value cannot be formatted
     */
    @Override
    public void appendTo(final Appendable appendable, final Struct x) throws NullPointerException, IOException {
        Objects.requireNonNull(appendable);

        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(stringOf(x));
        }
    }

    /**
     * Writes the formatted attributes of a SQL {@link Struct} to the given {@link CharacterWriter}.
     * Validates that {@code writer} is non-null before reading {@code x} via {@link #stringOf(Struct)},
     * and resolves {@link #stringOf(Struct)} before emitting any opening quotation character so failures do not leave
     * a dangling quote in {@code writer}.
     * Writes unquoted {@code null} when {@code x} is {@code null} or {@link #stringOf(Struct)} returns {@code null}
     * (even when {@code config} specifies a string quotation). Otherwise writes the formatted text, enclosed in
     * {@code config.getStringQuotation()} when non-zero. Because {@link #isSerializable()} returns {@code false},
     * the written text cannot reconstruct a database-specific SQL Struct.
     *
     * @param writer the destination writer; must not be {@code null}
     * @param x the Struct value to format and write; may be {@code null}
     * @param config the serialization configuration specifying optional string quotation; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}
     * @throws IOException if writing to {@code writer} fails
     * @throws UncheckedSQLException if reading the attributes via {@link Struct#getAttributes()} fails
     * @throws ParsingException if an attribute or nested value cannot be formatted
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Struct x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        Objects.requireNonNull(writer);

        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            final String str = stringOf(x);

            if (str == null) {
                writer.write(NULL_CHAR_ARRAY);
            } else {
                final char ch = config == null ? 0 : config.getStringQuotation();

                if (ch == 0) {
                    Utils.writeStringContent(writer, str, ch);
                } else {
                    writer.write(ch);
                    Utils.writeStringContent(writer, str, ch);
                    writer.write(ch);
                }
            }
        }
    }
}
