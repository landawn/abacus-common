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
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;

/**
 * Type handler for SQL {@link java.sql.Blob} (Binary Large Object) values.
 * Provides direct JDBC read/write operations for {@code Blob} objects.
 *
 * <p>String conversion ({@link #stringOf(java.sql.Blob)} and {@link #valueOf(String)}) is
 * <em>not supported</em> for {@code Blob} values; both methods throw
 * {@link UnsupportedOperationException}. {@link #valueOf(Object)} returns an object that already is
 * an instance of the handled {@code Blob} class unchanged, maps {@code null} to {@code null}, and
 * rejects everything else without touching it.
 * Use {@link BlobInputStreamType} to work with BLOB data as an {@link java.io.InputStream}.</p>
 *
 * <p>JDBC mapping: retrieved via {@link java.sql.ResultSet#getBlob(int)} /
 * {@link java.sql.ResultSet#getBlob(String)} and stored via
 * {@link java.sql.PreparedStatement#setBlob(int, java.sql.Blob)} /
 * {@link java.sql.CallableStatement#setBlob(String, java.sql.Blob)}.</p>
 *
 * @see BlobInputStreamType
 * @see java.sql.Blob
 */
@SuppressWarnings("java:S2160")
public class BlobType extends AbstractType<Blob> {

    /**
     * The type name constant used to identify this type within the type system
     * (value: {@code "Blob"}).
     */
    public static final String BLOB = Blob.class.getSimpleName();

    /** The specific {@link java.sql.Blob} implementation class managed by this handler. */
    private final Class<Blob> clazz;

    /**
     * Package-private constructor for {@code BlobType} using the standard {@link java.sql.Blob} interface.
     * Instances are created by {@link TypeFactory}; do not instantiate directly.
     */
    BlobType() {
        this(Blob.class);
    }

    /**
     * Package-private constructor for {@code BlobType} with a specific {@link java.sql.Blob} implementation class.
     * Instances are created by {@link TypeFactory}; do not instantiate directly. The handler name is
     * derived from {@code targetClass}, so a driver-specific implementation remains distinguishable from
     * the standard {@code Blob} interface in type metadata.
     *
     * @param targetClass the specific {@code Blob} implementation class to use as the Java type
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    BlobType(final Class<? extends Blob> targetClass) throws IllegalArgumentException {
        super(resolveTypeName(targetClass));
        this.clazz = (Class<Blob>) targetClass;
    }

    private static String resolveTypeName(final Class<? extends Blob> targetClass) {
        final String simpleName = ClassUtil.getSimpleClassName(targetClass);
        return simpleName.isEmpty() ? targetClass.getName() : simpleName;
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return the {@code Class} for the {@link java.sql.Blob} type or its specific implementation
     */
    @Override
    public Class<Blob> javaType() {
        return clazz;
    }

    /**
     * Indicates that {@code Blob} values do not support the type system's string-based
     * serialization path. They must be handled through the dedicated JDBC operations.
     *
     * @return {@code false}, because both string conversion directions are unsupported
     */
    @Override
    public boolean isSerializable() {
        return false;
    }

    /**
     * Not supported for {@code Blob} types.
     * {@code Blob} objects contain raw binary data with no meaningful string representation.
     *
     * @param x the {@code Blob} value (ignored)
     * @return this method never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public String stringOf(final Blob x) throws UnsupportedOperationException {
        throw new UnsupportedOperationException("Blob cannot be converted to string representation");
    }

    /**
     * Not supported for {@code Blob} types.
     * {@code Blob} objects cannot be created from a string representation.
     *
     * @param str the string value (ignored)
     * @return this method never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public Blob valueOf(final String str) throws UnsupportedOperationException {
        throw new UnsupportedOperationException("Blob cannot be created from string representation");
    }

    /**
     * Returns {@code obj} unchanged if it already is an instance of the {@link Blob} class handled by
     * this type; otherwise the conversion is not supported.
     * Unlike the inherited default, this method never reads or frees the supplied object: a
     * {@link Blob} cannot be reconstructed from its string form, so converting through
     * {@link #stringOf(Blob)} would only fail after the caller's locator had been read.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the same {@link Blob} instance if {@code obj} is an instance of {@link #javaType()},
     *         or {@code null} if {@code obj} is {@code null}
     * @throws UnsupportedOperationException if {@code obj} is non-null and not an instance of {@link #javaType()}
     */
    @MayReturnNull
    @Override
    public Blob valueOf(final Object obj) throws UnsupportedOperationException {
        if (obj == null) {
            return null; // NOSONAR
        } else if (clazz.isInstance(obj)) {
            return clazz.cast(obj);
        }

        throw new UnsupportedOperationException("Blob cannot be created from " + obj.getClass().getName());
    }

    /**
     * Retrieves a {@link java.sql.Blob} from a {@link java.sql.ResultSet} at the specified column index.
     * Delegates to {@link java.sql.ResultSet#getBlob(int)}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the 1-based index of the BLOB column
     * @return the {@code Blob} object at the specified column, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code columnIndex} is out of range
     */
    @Override
    public Blob get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getBlob(columnIndex);
    }

    /**
     * Retrieves a {@link java.sql.Blob} from a {@link java.sql.ResultSet} using the specified column label.
     * Delegates to {@link java.sql.ResultSet#getBlob(String)}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the column label as specified in the SQL AS clause, or the column name if no AS clause was used
     * @return the {@code Blob} object in the specified column, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code columnName} is not found
     */
    @Override
    public Blob get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getBlob(columnName);
    }

    /**
     * Sets a {@link java.sql.Blob} parameter on a {@link java.sql.PreparedStatement} at the specified position.
     * Delegates to {@link java.sql.PreparedStatement#setBlob(int, java.sql.Blob)}.
     *
     * @param statement the {@code PreparedStatement} on which to set the parameter
     * @param columnIndex the 1-based parameter index to set
     * @param x the {@code Blob} value to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code columnIndex} is out of range
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Blob x) throws NullPointerException, SQLException {
        statement.setBlob(columnIndex, x);
    }

    /**
     * Sets a named {@link java.sql.Blob} parameter on a {@link java.sql.CallableStatement}.
     * Delegates to {@link java.sql.CallableStatement#setBlob(String, java.sql.Blob)}.
     *
     * @param statement the {@code CallableStatement} on which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x the {@code Blob} value to set; may be {@code null}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code parameterName} is not found
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Blob x) throws NullPointerException, SQLException {
        statement.setBlob(parameterName, x);
    }

    /**
     * Appends the string representation of a {@link Blob} value to the given {@link Appendable}.
     * Validates that {@code appendable} is non-null before consulting {@link #stringOf(Blob)} so a
     * {@code null} destination fails with {@link NullPointerException} even for non-null {@code Blob} values.
     * Writes {@code "null"} when {@code x} is {@code null}; otherwise delegates to {@link #stringOf(Blob)},
     * which throws {@link UnsupportedOperationException} on {@code BlobType} unless overridden by a subclass.
     *
     * @param appendable the target {@link Appendable}; must not be {@code null}
     * @param x the {@link Blob} value to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing to {@code appendable} fails
     * @throws UnsupportedOperationException if {@code x} is non-null and {@link #stringOf(Blob)} is not supported
     */
    @Override
    public void appendTo(final Appendable appendable, final Blob x) throws NullPointerException, IOException, UnsupportedOperationException {
        Objects.requireNonNull(appendable);

        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(stringOf(x));
        }
    }

    /**
     * Writes the serialized representation of a {@link Blob} value to the given {@link CharacterWriter}.
     * Validates that {@code writer} is non-null before consulting {@link #stringOf(Blob)} so a
     * {@code null} destination fails with {@link NullPointerException} even for non-null {@code Blob} values.
     * Writes {@code "null"} when {@code x} is {@code null}; otherwise evaluates {@link #stringOf(Blob)} before
     * emitting any quotation character so an {@link UnsupportedOperationException} (or other failure) does not
     * leave an unmatched opening quote in {@code writer}, and writes the resulting string with quotation and
     * escaping per {@code config} when a subclass overrides {@link #stringOf(Blob)}.
     *
     * @param writer the target {@link CharacterWriter}; must not be {@code null}
     * @param x the {@link Blob} value to write; may be {@code null}
     * @param config the serialization configuration; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}
     * @throws IOException if writing to {@code writer} fails
     * @throws UnsupportedOperationException if {@code x} is non-null and {@link #stringOf(Blob)} is not supported
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final Blob x, final JsonXmlSerConfig<?> config)
            throws NullPointerException, IOException, UnsupportedOperationException {
        Objects.requireNonNull(writer);

        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            // Evaluate stringOf(x) before emitting any quote so unsupported BlobType fails cleanly without
            // leaving an unmatched opening quote, while subclasses overriding stringOf(Blob) emit their text.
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
