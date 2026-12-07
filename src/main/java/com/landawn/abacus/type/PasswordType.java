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

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

import com.landawn.abacus.util.Password;

/**
 * Legacy type handler that applies a message digest before binding a string to a database statement.
 * This type extends {@link AbstractStringType} and uses SHA-256 as the default digest algorithm,
 * delegating to {@link Password} which performs a one-way digest via {@link java.security.MessageDigest}
 * and returns the digest as Base64 text.
 *
 * <p><strong>Security warning:</strong> a single deterministic, unsalted SHA-256 digest is not a
 * password-storage hash. New authentication systems should use a dedicated password hashing or
 * key-derivation algorithm with a unique salt and configurable work factor, and should not use this
 * type for stored credentials. The name is retained for API compatibility.</p>
 *
 * <p>When setting password values via {@link #set(PreparedStatement, int, String)} or
 * {@link #set(CallableStatement, String, String)}, the input plain-text password is hashed before
 * being bound to the statement. Reads via {@link #get(ResultSet, int)} or
 * {@link #get(ResultSet, String)} return the stored hashed value as-is; because hashing is one-way,
 * there is no {@code stringOf}/{@code valueOf} round-trip that recovers the original plain-text password.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Storing a password (automatically hashed before being bound)
 * String plainPassword = "mySecretPassword";
 * Type<String> passwordType = TypeFactory.getType("Password");
 * try (PreparedStatement insertStmt = conn.prepareStatement("INSERT INTO users (username, password) VALUES (?, ?)")) {
 *     insertStmt.setString(1, "john");
 *     passwordType.set(insertStmt, 2, plainPassword);   // Password is hashed before storage
 *     insertStmt.executeUpdate();
 * }
 *
 * // Retrieving a password (returns the stored hashed form)
 * try (PreparedStatement selectStmt = conn.prepareStatement("SELECT password FROM users WHERE username = ?")) {
 *     selectStmt.setString(1, "john");
 *     try (ResultSet rs = selectStmt.executeQuery()) {
 *         if (rs.next()) {
 *             String hashedPassword = passwordType.get(rs, 1);   // Returns the hashed value
 *         }
 *     }
 * }
 * }</pre>
 *
 */
public class PasswordType extends AbstractStringType {

    /** The type name constant for Password type identification, equal to {@code "Password"}. */
    public static final String PASSWORD = "Password";

    private static final String DEFAULT_ALGORITHM = "SHA-256";

    private final Password password; //NOSONAR

    /**
     * Constructs a new PasswordType with the default SHA-256 hashing algorithm.
     * This constructor is package-private and intended to be called only by the TypeFactory.
     * @throws RuntimeException if no registered security provider supplies the default digest algorithm.
     */
    PasswordType() throws RuntimeException {
        this(DEFAULT_ALGORITHM);
    }

    /**
     * Constructs a new PasswordType with the specified hashing algorithm.
     * This constructor is protected to allow subclassing with custom hashing algorithms
     * while maintaining controlled instantiation through the TypeFactory.
     *
     * @param algorithm the message-digest algorithm to use for password hashing (e.g., "SHA-256", "MD5")
     * @throws IllegalArgumentException if {@code algorithm} is {@code null}
     * @throws RuntimeException wrapping {@link java.security.NoSuchAlgorithmException} if the specified algorithm
     *         is not available from any registered security provider
     * @see Password#Password(String)
     */
    protected PasswordType(final String algorithm) throws IllegalArgumentException, RuntimeException {
        this(new Password(algorithm));
    }

    private PasswordType(final Password pwd) {
        super(DEFAULT_ALGORITHM.equals(pwd.getAlgorithm()) ? PASSWORD : PASSWORD + "(" + pwd.getAlgorithm() + ")");
        password = pwd;
    }

    String algorithm() {
        return password.getAlgorithm();
    }

    /**
     * Retrieves a password value from a ResultSet at the specified column index.
     * The password is returned as-is from the database (typically the previously stored hashed form).
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the column index (1-based)
     * @return the password string from the database, or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public String get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getString(columnIndex);
    }

    /**
     * Retrieves a password value from a ResultSet using the specified column label.
     * The password is returned as-is from the database (typically the previously stored hashed form).
     *
     * @param rs the ResultSet to read from
     * @param columnName the column label/name
     * @return the password string from the database, or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public String get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getString(columnName);
    }

    /**
     * Sets a password value in a PreparedStatement at the specified parameter index.
     * The plain-text password is automatically hashed using the configured algorithm before being bound.
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the parameter index (1-based)
     * @param x the plain-text password to hash and set; may be {@code null} (binds SQL {@code NULL})
     * @throws IllegalArgumentException if {@code x} contains an unpaired UTF-16 surrogate.
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or binding the password digest fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final String x)
            throws IllegalArgumentException, NullPointerException, SQLException {
        statement.setString(columnIndex, password.digest(x));
    }

    /**
     * Sets a password value in a CallableStatement using the specified parameter name.
     * The plain-text password is automatically hashed using the configured algorithm before being bound.
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter
     * @param x the plain-text password to hash and set; may be {@code null} (binds SQL {@code NULL})
     * @throws IllegalArgumentException if {@code x} contains an unpaired UTF-16 surrogate.
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or binding the password digest fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final String x)
            throws IllegalArgumentException, NullPointerException, SQLException {
        statement.setString(parameterName, password.digest(x));
    }

    @Override
    public int hashCode() {
        return Objects.hash(name(), password);
    }

    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof PasswordType other && Objects.equals(name(), other.name()) && Objects.equals(password, other.password));
    }
}
