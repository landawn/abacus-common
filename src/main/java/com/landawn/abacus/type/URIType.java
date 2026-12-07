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
 * Type handler for {@link java.net.URI} instances.
 * <p>
 * This class provides conversion between URI objects and their string representations,
 * as well as database operations for storing and retrieving URI values via JDBC.
 * </p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Get the URI type handler
 * Type<URI> type = TypeFactory.getType(URI.class);
 *
 * // Convert string to URI
 * URI uri = type.valueOf("https://example.com/path?query=value");
 *
 * // Convert URI to string
 * String str = type.stringOf(uri);
 *
 * // Use with PreparedStatement
 * type.set(preparedStatement, 1, uri);
 *
 * // Retrieve from ResultSet
 * URI result = type.get(resultSet, "uri_column");
 * }</pre>
 *
 * @see java.net.URI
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
     * Returns the Class object representing the URI class.
     * <p>
     * This method returns {@code URI.class}, which is the Class object for the
     * {@link java.net.URI} class that this URIType handles.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URI> type = TypeFactory.getType(URI.class);
     * Class<URI> clazz = type.javaType();   // Returns URI.class
     * }</pre>
     *
     * @return the Class object for URI.class
     */
    @Override
    public Class<URI> javaType() {
        return URI.class;
    }

    /**
     * Converts a {@link URI} instance to its string representation (the URI text).
     * <p>
     * If the input URI is {@code null}, this method returns {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URI> type = TypeFactory.getType(URI.class);
     * URI uri = URI.create("https://example.com/path");
     * String str = type.stringOf(uri);   // Returns "https://example.com/path"
     * }</pre>
     *
     * <p>The returned string is a serializable representation designed to be parsed back into an equivalent value
     * via {@link #valueOf(String)}. Non-null values of this type generally round-trip; {@code null}/empty handling is
     * type-specific (often yielding the type's default) and is not always identity-preserving for {@code null}. This
     * is the key distinction from {@link Object#toString()}, whose result is not guaranteed to be convertible back
     * into the original value.</p>
     *
     * @param x the URI instance to convert to string
     * @return the string representation of the URI, or {@code null} if the input is null
     * @see #valueOf(String)
     * @see #valueOf(Object)
     */
    @Override
    public String stringOf(final URI x) {
        return (x == null) ? null : x.toString();
    }

    /**
     * Parses a string representation to create a URI instance.
     * <p>
     * This method creates a URI instance from the provided string using {@link URI#create(String)}.
     * If the string is {@code null}, this method returns {@code null}. An empty string is a valid
     * relative URI reference under {@link URI}; it is therefore preserved as {@code URI.create("")}
     * instead of being conflated with {@code null}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URI> type = TypeFactory.getType(URI.class);
     * URI uri = type.valueOf("https://example.com/path");   // Creates a URI
     * }</pre>
     *
     * <p>This method is intended as the inverse of {@code stringOf}: it parses the type-defined string form back into
     * a value of this type ({@code null} yields {@code null}, while {@code ""} yields {@code URI.create("")}).
     * Strings produced by {@link Object#toString()} on arbitrary types are not guaranteed to be parseable in this way.</p>
     *
     * @param str the string to convert to a URI
     * @return a URI instance created from the string, or {@code null} if the string is {@code null}
     * @throws IllegalArgumentException if the string violates RFC 2396 URI syntax rules.
     * @see #valueOf(Object)
     * @see #stringOf(URI)
     */
    @MayReturnNull
    @Override
    public URI valueOf(final String str) throws IllegalArgumentException {
        if (str == null) {
            return null; // NOSONAR
        }

        return java.net.URI.create(str); // NOSONAR
    }

    /**
     * Converts an object to a {@link URI}, returning an existing {@code URI} instance unchanged.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the same {@code URI} if {@code obj} is already a {@code URI}, a parsed {@code URI} otherwise,
     *         or {@code null} if {@code obj} is {@code null}
     * @throws IllegalArgumentException if the string representation violates RFC 2396 URI syntax rules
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
     * Retrieves a URI value from a ResultSet at the specified column index.
     * <p>
     * This method reads a string value from the ResultSet and converts it to a URI
     * using the {@link #valueOf(String)} method.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URI> type = TypeFactory.getType(URI.class);
     * try (ResultSet rs = statement.executeQuery("SELECT homepage FROM websites")) {
     *     if (rs.next()) {
     *         URI homepage = type.get(rs, 1);   // Get URI from first column
     *     }
     * }
     * }</pre>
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
     * Retrieves a URI value from a ResultSet using the specified column label.
     * <p>
     * This method reads a string value from the ResultSet and converts it to a URI
     * using the {@link #valueOf(String)} method.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URI> type = TypeFactory.getType(URI.class);
     * try (ResultSet rs = statement.executeQuery("SELECT homepage FROM websites")) {
     *     if (rs.next()) {
     *         URI homepage = type.get(rs, "homepage");   // Get URI by column name
     *     }
     * }
     * }</pre>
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
     * Sets a URI value in a PreparedStatement at the specified parameter index.
     * <p>
     * This method converts the URI to its string representation and sets it in the
     * PreparedStatement. If the URI is {@code null}, a NULL value is set.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URI> type = TypeFactory.getType(URI.class);
     * PreparedStatement stmt = conn.prepareStatement("INSERT INTO websites (homepage) VALUES (?)");
     * type.set(stmt, 1, URI.create("https://example.com"));   // Set URI at parameter index 1
     * }</pre>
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
     * Sets a URI value in a CallableStatement using the specified parameter name.
     * <p>
     * This method converts the URI to its string representation and sets it in the
     * CallableStatement. If the URI is {@code null}, a NULL value is set.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<URI> type = TypeFactory.getType(URI.class);
     * CallableStatement stmt = conn.prepareCall("{call update_website(?)}");
     * type.set(stmt, "homepage", URI.create("https://example.com"));   // Set URI by parameter name
     * }</pre>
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
