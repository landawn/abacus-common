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

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.Strings;

/**
 * Converts absolute URI text to {@link URL} values with a supported protocol.
 * JDBC reads and writes use the driver's {@code getURL} and {@code setURL} methods.
 *
 * <pre>{@code
 * Type<URL> type = Type.of(URL.class);
 * URL url = type.valueOf("https://example.com/path");
 * String text = type.stringOf(url);   // "https://example.com/path"
 * }</pre>
 *
 * @see java.net.URL
 * @see URIType
 * @see AbstractType
 */
public class URLType extends AbstractType<URL> {

    /**
     * The type name identifier for {@link java.net.URL} type (the simple class name {@code "URL"}).
     */
    public static final String URL = URL.class.getSimpleName();

    /**
     * Constructs a URLType instance.
     * This constructor is package-private and should only be called by TypeFactory.
     */
    URLType() {
        super(URL);
    }

    /**
     * Returns the Java class handled by this type.
     *
     * @return {@code URL.class}
     */
    @Override
    public Class<URL> javaType() {
        return URL.class;
    }

    /**
     * Returns the URL's {@linkplain URL#toExternalForm() external form}. Some URL
     * instances contain characters such as spaces that {@link #valueOf(String)}
     * rejects when it parses an absolute URI.
     *
     * @param x the URL instance to convert to string
     * @return the external string representation of the URL, or {@code null} if the input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final URL x) {
        return x == null ? null : x.toExternalForm();
    }

    /**
     * Parses an absolute URI with {@link URI#create(String)} and converts it
     * to a URL with {@link URI#toURL()}.
     *
     * @param str the string to convert to a URL
     * @return a URL instance created from the string, or {@code null} if the string is {@code null} or empty
     * @throws IllegalArgumentException if the string is not a valid URI (thrown by {@link URI#create(String)}),
     *         or is a valid but non-absolute URI with no scheme, such as {@code "example.com/path"}
     *         (thrown by {@link URI#toURL()})
     * @throws UncheckedIOException if the URI cannot be converted to a URL
     *         (wraps the thrown {@link MalformedURLException})
     * @see #valueOf(Object)
     * @see #stringOf(URL)
     */
    @MayReturnNull
    @Override
    public URL valueOf(final String str) throws IllegalArgumentException, UncheckedIOException {
        if (Strings.isEmpty(str)) {
            return null; // NOSONAR
        }

        try {
            return URI.create(str).toURL();
        } catch (final MalformedURLException e) {
            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Converts an object to a {@link URL}, returning an existing {@code URL} instance unchanged without
     * re-parsing its external form through {@link URI}.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the same {@code URL} if {@code obj} is already a {@code URL}, a parsed {@code URL} otherwise,
     *         or {@code null} if {@code obj} is {@code null} or converts to an empty string
     * @throws IllegalArgumentException if the string representation is not a valid absolute URI
     * @throws UncheckedIOException if the URI cannot be converted to a URL
     */
    @MayReturnNull
    @Override
    public URL valueOf(final Object obj) throws IllegalArgumentException, UncheckedIOException {
        return obj instanceof URL url ? url : super.valueOf(obj);
    }

    /**
     * Reads the column using {@link ResultSet#getURL(int)}.
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based) of the URL value
     * @return the URL value, or {@code null} if the database value is NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public URL get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getURL(columnIndex);
    }

    /**
     * Reads the column using {@link ResultSet#getURL(String)}.
     *
     * @param rs the ResultSet to read from
     * @param columnName the label of the column containing the URL value
     * @return the URL value, or {@code null} if the database value is NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public URL get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getURL(columnName);
    }

    /**
     * Binds the URL using {@link PreparedStatement#setURL(int, URL)}.
     *
     * @param statement the PreparedStatement to set the value in
     * @param columnIndex the parameter index (1-based) where to set the URL value
     * @param x the URL value to set, or {@code null} for SQL NULL
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final URL x) throws NullPointerException, SQLException {
        statement.setURL(columnIndex, x);
    }

    /**
     * Binds the URL using {@link CallableStatement#setURL(String, URL)}.
     *
     * @param statement the CallableStatement to set the value in
     * @param parameterName the name of the parameter where to set the URL value
     * @param x the URL value to set, or {@code null} for SQL NULL
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final URL x) throws NullPointerException, SQLException {
        statement.setURL(parameterName, x);
    }
}
