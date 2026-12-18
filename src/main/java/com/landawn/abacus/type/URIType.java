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

import java.net.URI;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import com.landawn.abacus.annotation.MayReturnNull;

/**
 * Converts relative and absolute {@link URI} references to and from text.
 * JDBC reads and writes use strings, including the empty string for an empty reference.
 *
 * <pre>{@code
 * Type<URI> type = Type.of(URI.class);
 * URI uri = type.valueOf("../items?q=test");
 * String text = type.stringOf(uri);   // "../items?q=test"
 * }</pre>
 *
 * @see java.net.URI
 * @see URLType
 * @see AbstractType
 */
public class URIType extends AbstractType<URI> {

    /**
     * The type name identifier for {@link java.net.URI} type (the simple class name {@code "URI"}).
     */
    public static final String URI = URI.class.getSimpleName();

    /**
     * Constructs a URIType instance.
     * This constructor is package-private and should only be called by TypeFactory.
     */
    URIType() {
        super(URI);
    }

    /**
     * Returns the Java class handled by this type.
     *
     * @return {@code URI.class}
     */
    @Override
    public Class<URI> javaType() {
        return URI.class;
    }

    /**
     * Returns the URI text as supplied by {@link URI#toString()}.
     *
     * @param x the URI instance to convert to string
     * @return the string representation of the URI, or {@code null} if the input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final URI x) {
        return x == null ? null : x.toString();
    }

    /**
     * Uses {@link URI#create(String)} to parse the supplied URI reference.
     * An empty string denotes the valid relative reference {@code URI.create("")}.
     *
     * @param str the string to convert to a URI
     * @return a URI instance created from the string, or {@code null} if the string is {@code null}
     * @throws IllegalArgumentException if {@link URI#create(String)} rejects the supplied text
     * @see #valueOf(Object)
     * @see #stringOf(URI)
     */
    @MayReturnNull
    @Override
    public URI valueOf(final String str) throws IllegalArgumentException {
        return str == null ? null : java.net.URI.create(str);
    }

    /**
     * Converts an object to a {@link URI}, returning an existing {@code URI} instance unchanged.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the same {@code URI} if {@code obj} is already a {@code URI}, a parsed {@code URI} otherwise,
     *         or {@code null} if {@code obj} is {@code null}
     * @throws IllegalArgumentException if {@link URI#create(String)} rejects the string representation
     */
    @MayReturnNull
    @Override
    public URI valueOf(final Object obj) throws IllegalArgumentException {
        return obj instanceof URI uri ? uri : super.valueOf(obj);
    }

    /**
     * Indicates whether {@link URI} values are comparable.
     * {@link URI} implements {@link Comparable}, so this returns {@code true}.
     *
     * @return {@code true}, always, because {@link URI} is {@link Comparable}
     */
    @Override
    public boolean isComparable() {
        return true;
    }

    /**
     * Parses the column text returned by {@link ResultSet#getString(int)}.
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) of the URI value
     * @return the URI value, or {@code null} if the database value is NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the column text violates URI syntax.
     */
    @Override
    public URI get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, IllegalArgumentException {
        return valueOf(rs.getString(columnIndex));
    }

    /**
     * Parses the column text returned by {@link ResultSet#getString(String)}.
     *
     * @param rs the ResultSet to read from
     * @param columnName the label of the column containing the URI value
     * @return the URI value, or {@code null} if the database value is NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the column text violates URI syntax.
     */
    @Override
    public URI get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, IllegalArgumentException {
        return valueOf(rs.getString(columnName));
    }

    /**
     * Binds the URI text using {@link PreparedStatement#setString(int, String)}.
     *
     * @param statement the PreparedStatement to set the value in
     * @param columnIndex the parameter index (1-based) where to set the URI value
     * @param x the URI value to set, or {@code null} for SQL NULL
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final URI x) throws NullPointerException, SQLException {
        statement.setString(columnIndex, stringOf(x));
    }

    /**
     * Binds the URI text using {@link CallableStatement#setString(String, String)}.
     *
     * @param statement the CallableStatement to set the value in
     * @param parameterName the name of the parameter where to set the URI value
     * @param x the URI value to set, or {@code null} for SQL NULL
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final URI x) throws NullPointerException, SQLException {
        statement.setString(parameterName, stringOf(x));
    }
}
