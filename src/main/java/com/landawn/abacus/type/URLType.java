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
 * Type handler for {@link java.net.URL} instances.
 * <p>
 * This class provides conversion between URL objects and their string representations,
 * as well as database operations for storing and retrieving URL values via JDBC.
 * Unlike {@link URIType}, this handler works with URLs which require a valid protocol.
 * </p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Get the URL type handler
 * Type<URL> type = TypeFactory.getType(URL.class);
 *
 * // Convert string to URL
 * URL url = type.valueOf("https://example.com/path");
 *
 * // Convert URL to string (external form)
 * String str = type.stringOf(url);
 *
 * // Use with PreparedStatement
 * type.set(preparedStatement, 1, url);
 *
 * // Retrieve from ResultSet
 * URL result = type.get(resultSet, "url_column");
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
     * Returns the Class object representing the URL class.
     * <p>
     * This method returns {@code URL.class}, which is the Class object for the
     * {@link java.net.URL} class that this URLType handles.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URL> type = TypeFactory.getType(URL.class);
     * Class<URL> clazz = type.javaType();   // Returns URL.class
     * }</pre>
     *
     * @return the Class object for URL.class
     */
    @Override
    public Class<URL> javaType() {
        return URL.class;
    }

    /**
     * Converts a {@link URL} instance to its external string form (suitable for reconstructing a URL).
     * <p>
     * If the input URL is {@code null}, this method returns {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URL> type = TypeFactory.getType(URL.class);
     * URL url = type.valueOf("https://example.com/path");
     * String str = type.stringOf(url);   // Returns "https://example.com/path"
     * }</pre>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the URL instance to convert to string
     * @return the external string representation of the URL, or {@code null} if the input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final URL x) {
        return (x == null) ? null : x.toExternalForm();
    }

    /**
     * Parses a string representation to create a URL instance.
     * <p>
     * This method creates a URL instance from the provided string by first creating a URI
     * and then converting it to a URL. If the string is {@code null} or empty, this method returns {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URL> type = TypeFactory.getType(URL.class);
     * URL url = type.valueOf("https://example.com/path");   // Creates a URL
     * }</pre>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type. Exact round-trip behavior is type-specific ({@code null}/empty inputs typically yield the
     * type's default). Strings produced by {@link Object#toString()} are not guaranteed to be parseable in this way.</p>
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
     * Retrieves a URL value from a ResultSet at the specified column index.
     * <p>
     * This method uses the ResultSet's {@code getURL} method to directly retrieve
     * the URL value from the database.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URL> type = TypeFactory.getType(URL.class);
     * try (ResultSet rs = statement.executeQuery("SELECT website FROM companies")) {
     *     if (rs.next()) {
     *         URL website = type.get(rs, 1);   // Get URL from first column
     *     }
     * }
     * }</pre>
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
     * Retrieves a URL value from a ResultSet using the specified column label.
     * <p>
     * This method uses the ResultSet's {@code getURL} method to directly retrieve
     * the URL value from the database using the column name.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URL> type = TypeFactory.getType(URL.class);
     * try (ResultSet rs = statement.executeQuery("SELECT website FROM companies")) {
     *     if (rs.next()) {
     *         URL website = type.get(rs, "website");   // Get URL by column name
     *     }
     * }
     * }</pre>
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
     * Sets a URL value in a PreparedStatement at the specified parameter index.
     * <p>
     * This method uses the PreparedStatement's {@code setURL} method to directly set
     * the URL value. If the URL is {@code null}, a NULL value is set in the database.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URL> type = TypeFactory.getType(URL.class);
     * PreparedStatement stmt = conn.prepareStatement("INSERT INTO companies (website) VALUES (?)");
     * type.set(stmt, 1, type.valueOf("https://example.com"));   // Set URL at parameter index 1
     * }</pre>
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
     * Sets a URL value in a CallableStatement using the specified parameter name.
     * <p>
     * This method uses the CallableStatement's {@code setURL} method to directly set
     * the URL value. If the URL is {@code null}, a NULL value is set in the database.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URL> type = TypeFactory.getType(URL.class);
     * CallableStatement stmt = conn.prepareCall("{call update_company(?)}");
     * type.set(stmt, "website", type.valueOf("https://example.com"));   // Set URL by parameter name
     * }</pre>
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
