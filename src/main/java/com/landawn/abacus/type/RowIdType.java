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
import java.sql.RowId;
import java.sql.SQLException;
import java.util.Objects;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * Type handler for {@link RowId} objects and their driver-specific implementations.
 * A SQL ROWID identifies a row in a database table. Its representation and whether it denotes a
 * physical or logical location are database-specific; RowId values are typically used for efficient
 * row identification and retrieval.
 *
 * <p>This type handler provides limited functionality because RowId objects are database-specific
 * identifiers that cannot be reliably reconstructed from strings across different database sessions
 * or database restarts. The primary use cases are for reading RowId values from ResultSets and
 * setting them in PreparedStatements or CallableStatements.
 *
 * <p>{@link TypeFactory#getType(Class)} supports both {@code RowId.class} and implementation classes.
 * {@link #javaType()} retains the requested class, while {@link #name()} remains {@code "RowId"}.
 * Selecting an implementation class does not construct or convert row identifiers; JDBC operations
 * transfer the supplied or retrieved instances unchanged.</p>
 *
 * <p><b>Important Notes:</b></p>
 * <ul>
 *   <li>This type is NOT serializable (isSerializable() returns false)</li>
 *   <li>valueOf(String) operation is not supported and will throw UnsupportedOperationException</li>
 *   <li>valueOf(Object) returns an object that already is an instance of {@link #javaType()} unchanged, maps null to null, and rejects
 *       everything else</li>
 *   <li>stringOf() is supported for display purposes but the result cannot be converted back to RowId</li>
 *   <li>RowId lifetime and validity are database-specific; query
 *       {@link java.sql.DatabaseMetaData#getRowIdLifetime()} for the driver's declared lifetime</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Type<RowId> type = TypeFactory.getType(RowId.class);
 *
 * // Reading a RowId from database (Oracle example)
 * try (ResultSet rs = stmt.executeQuery("SELECT ROWID, name FROM employees WHERE id = 1")) {
 *     if (rs.next()) {
 *         RowId rowId = type.get(rs, 1);
 *         String name = rs.getString(2);
 *
 *         // Converting to string is supported for logging, but is not reversible
 *         System.out.println("Row ID: " + type.stringOf(rowId));
 *
 *         // Use RowId for quick row access
 *         try (PreparedStatement updateStmt = conn.prepareStatement("UPDATE employees SET name = ? WHERE ROWID = ?")) {
 *             updateStmt.setString(1, "New Name");
 *             type.set(updateStmt, 2, rowId);
 *             updateStmt.executeUpdate();
 *         }
 *     }
 * }
 * // Note: This operation is NOT supported
 * // RowId restored = type.valueOf("driver-specific text");   // Throws UnsupportedOperationException
 * }</pre>
 *
 */
public class RowIdType extends AbstractType<RowId> {

    /**
     * The type name identifier for SQL RowId type, equal to the simple class name {@code "RowId"}.
     */
    public static final String ROW_ID = RowId.class.getSimpleName();

    /** The {@link RowId} interface or implementation class represented by this handler. */
    private final Class<RowId> clazz;

    /**
     * Constructs a handler for the standard RowId interface, for use by {@link TypeFactory}.
     */
    RowIdType() {
        this(RowId.class);
    }

    /**
     * Constructs a handler for a specific SQL RowId interface or implementation class.
     * The class is retained as metadata; the handler name remains {@code "RowId"}.
     *
     * @param targetClass the RowId interface or implementation class managed by this handler
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    RowIdType(final Class<? extends RowId> targetClass) {
        super(ROW_ID);
        N.checkArgNotNull(targetClass, cs.targetClass);
        this.clazz = (Class<RowId>) targetClass;
    }

    /**
     * Returns the RowId interface or implementation class selected for this handler.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<RowId> type = TypeFactory.getType(RowId.class);
     * Class<RowId> clazz = type.javaType();   // Returns RowId.class
     * Type<RowId> implementationType = TypeFactory.getType(rowId.getClass());
     * Class<RowId> implementationClass = implementationType.javaType();   // Returns rowId.getClass()
     * }</pre>
     *
     * @return the RowId interface or implementation class managed by this handler
     */
    @Override
    public Class<RowId> javaType() {
        return clazz;
    }

    /**
     * Indicates whether this type is serializable.
     * SQL RowId types are not serializable as they represent database-specific row identifiers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<RowId> type = TypeFactory.getType(RowId.class);
     * boolean serializable = type.isSerializable();   // Returns false
     * }</pre>
     *
     * @return {@code false}, indicating this type is not serializable
     */
    @Override
    public boolean isSerializable() {
        return false;
    }

    /**
     * Converts a {@link RowId} object to its string representation.
     * The format is vendor-specific and is not guaranteed to round-trip through {@link #valueOf(String)}
     * (which is unsupported for this type).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<RowId> type = TypeFactory.getType(RowId.class);
     * RowId rowId = resultSet.getRowId(1);
     * String str = type.stringOf(rowId);   // Converts RowId to String
     * }</pre>
     *
     * @param x the RowId object to convert
     * @return the string representation of the RowId, or {@code null} if the input is null
     */
    @Override
    public String stringOf(final RowId x) {
        return x == null ? null : x.toString();
    }

    /**
     * Creates a RowId object from a string representation.
     * This operation is not supported for SQL RowId types as they are database-specific
     * and cannot be reliably reconstructed from a string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<RowId> type = TypeFactory.getType(RowId.class);
     * // This will throw UnsupportedOperationException
     * RowId rowId = type.valueOf("some-string");
     * }</pre>
     *
     * @param str the string to convert
     * @return never returns normally
     * @throws UnsupportedOperationException always thrown as RowId cannot be created from string
     */
    @Override
    public RowId valueOf(final String str) throws UnsupportedOperationException {
        throw new UnsupportedOperationException("RowId cannot be created from string representation");
    }

    /**
     * Returns {@code obj} unchanged if it already is an instance of the {@link RowId} class handled by this type;
     * otherwise the conversion is not supported.
     * Unlike the inherited default, this method never serializes the value: {@code AbstractType.valueOf(Object)}
     * renders {@code obj} with the handler registered for its own runtime class and feeds that text to
     * {@link #valueOf(String)}, which always throws - a {@code RowId} cannot be rebuilt from text.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the same {@link RowId} instance if {@code obj} is an instance of {@link #javaType()}, or {@code null} if {@code obj}
     *         is {@code null}
     * @throws UnsupportedOperationException if {@code obj} is non-null and not an instance of {@link #javaType()}
     */
    @MayReturnNull
    @Override
    public RowId valueOf(final Object obj) throws UnsupportedOperationException {
        if (obj == null) {
            return null; // NOSONAR
        } else if (clazz.isInstance(obj)) {
            return clazz.cast(obj);
        }

        throw new UnsupportedOperationException("RowId cannot be created from " + obj.getClass().getName());
    }

    /**
     * Retrieves a SQL ROWID value from the specified column in the ResultSet.
     * A ROWID is a unique identifier for a row in a database table.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<RowId> type = TypeFactory.getType(RowId.class);
     * try (ResultSet rs = statement.executeQuery("SELECT ROWID, name FROM users")) {
     *     if (rs.next()) {
     *         RowId rowId = type.get(rs, 1);   // Get RowId from first column
     *     }
     * }
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnIndex the 1-based index of the column to retrieve
     * @return the RowId value from the specified column, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the column index is invalid
     */
    @Override
    public RowId get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getRowId(columnIndex);
    }

    /**
     * Retrieves a SQL ROWID value from the specified column in the ResultSet.
     * A ROWID is a unique identifier for a row in a database table.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<RowId> type = TypeFactory.getType(RowId.class);
     * try (ResultSet rs = statement.executeQuery("SELECT ROWID as row_id, name FROM users")) {
     *     if (rs.next()) {
     *         RowId rowId = type.get(rs, "row_id");   // Get RowId by column name
     *     }
     * }
     * }</pre>
     *
     * @param rs the ResultSet to read from
     * @param columnName the label of the column to retrieve (column name or alias)
     * @return the RowId value from the specified column, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the column label is not found
     */
    @Override
    public RowId get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getRowId(columnName);
    }

    /**
     * Sets a RowId parameter in a PreparedStatement.
     * The RowId represents a unique identifier for a row in a database table.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<RowId> type = TypeFactory.getType(RowId.class);
     * PreparedStatement stmt = conn.prepareStatement("UPDATE users SET status = ? WHERE ROWID = ?");
     * type.set(stmt, 2, rowId);   // Set RowId at parameter index 2
     * }</pre>
     *
     * @param statement the PreparedStatement to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the RowId value to set as the parameter; may be {@code null}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the parameter index is invalid
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final RowId x) throws NullPointerException, SQLException {
        statement.setRowId(columnIndex, x);
    }

    /**
     * Sets a RowId parameter in a CallableStatement.
     * The RowId represents a unique identifier for a row in a database table.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<RowId> type = TypeFactory.getType(RowId.class);
     * CallableStatement stmt = conn.prepareCall("{call update_user_status(?, ?)}");
     * type.set(stmt, "user_rowid", rowId);   // Set RowId by parameter name
     * }</pre>
     *
     * @param statement the CallableStatement to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the RowId value to set as the parameter; may be {@code null}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or the parameter name is not found
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final RowId x) throws NullPointerException, SQLException {
        statement.setRowId(parameterName, x);
    }

    /**
     * Appends the display representation of a {@link RowId} to the given {@link Appendable}.
     * Validates that {@code appendable} is non-null before invoking {@link #stringOf(RowId)}.
     * Appends {@code "null"} when {@code x} is {@code null} or {@link RowId#toString()} returns {@code null}.
     *
     * @param appendable the destination to append to; must not be {@code null}
     * @param x the RowId value to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing to {@code appendable} fails
     */
    @Override
    public void appendTo(final Appendable appendable, final RowId x) throws NullPointerException, IOException {
        Objects.requireNonNull(appendable);

        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(stringOf(x));
        }
    }

    /**
     * Writes the character representation of a RowId to the given CharacterWriter.
     * Validates that {@code writer} is non-null before invoking {@link #stringOf(RowId)}.
     * If the RowId is {@code null}, or if its {@code toString()} method returns {@code null}, writes "null".
     * Otherwise, writes the string representation of the RowId obtained from its {@code toString()} method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<RowId> type = TypeFactory.getType(RowId.class);
     * BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
     * try {
     *     type.serializeTo(writer, rowId, null);   // Writes RowId to character stream
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * <p>
     * This method writes the display form of {@code x} to the {@code CharacterWriter}. The value is unquoted and
     * unescaped, and the supplied serialization config is not applied. Because this type reports
     * {@link #isSerializable()} as {@code false}, the resulting driver-specific text is not guaranteed to be valid
     * standalone JSON or to round-trip. It is the streaming counterpart of {@code stringOf}.
     * <p>
     * <b>serializeTo vs. appendTo:</b> both methods produce the same plain, driver-specific display rendering;
     * neither applies JSON/XML quoting or escaping.
     *
     * @param writer the CharacterWriter to write to
     * @param x the RowId to write; may be {@code null}
     * @param config the serialization configuration (currently unused for RowId)
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if writing the row identifier representation or null literal to {@code writer} fails
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final RowId x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        Objects.requireNonNull(writer);

        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            final String str = stringOf(x);

            if (str == null) {
                writer.write(NULL_CHAR_ARRAY);
            } else {
                writer.write(str);
            }
        }
    }
}
