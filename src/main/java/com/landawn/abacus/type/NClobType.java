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
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Strings;

/**
 * Type handler for {@link NClob} (National Character Large Object) objects, providing
 * database interaction capabilities for handling large Unicode text data.
 * The {@link #stringOf(NClob)} method reads the entire NCLOB content into a {@link String}
 * and then frees the NCLOB; {@link #valueOf(String)} is not supported.
 * {@link #valueOf(Object)} returns an object that already is an instance of the handled
 * {@link NClob} class unchanged, maps {@code null} to {@code null}, and rejects everything else
 * without touching it.
 */
@SuppressWarnings("java:S2160")
public class NClobType extends AbstractType<NClob> {

    /** The type name constant for NClob type identification, equal to {@code "NClob"}. */
    public static final String NCLOB = NClob.class.getSimpleName();

    private final Class<NClob> clazz;

    /**
     * Package-private constructor for NClobType using the standard {@link NClob} class.
     * This constructor is called by the TypeFactory to create NClob type instances.
     */
    NClobType() {
        this(NClob.class);
    }

    /**
     * Package-private constructor for {@code NClobType} bound to a specific {@link NClob}
     * implementation class. The handler name is derived from {@code targetClass}, so a driver-specific
     * implementation remains distinguishable from the standard {@code NClob} interface in type metadata.
     *
     * @param targetClass the specific {@link NClob} class or subclass to handle; must not be {@code null}
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}.
     */
    NClobType(final Class<? extends NClob> targetClass) throws IllegalArgumentException {
        super(resolveTypeName(targetClass));
        this.clazz = (Class<NClob>) targetClass;
    }

    // Fix (review 2026-11-26): an anonymous implementation has an empty simple name, which gave this handler an empty
    // name(); fall back to the class name, as ClobType does.
    private static String resolveTypeName(final Class<? extends NClob> targetClass) {
        final String simpleName = ClassUtil.getSimpleClassName(targetClass);
        return simpleName.isEmpty() ? targetClass.getName() : simpleName;
    }

    /**
     * Returns the Java class type that this type handler manages.
     *
     * @return the configured {@link NClob} class (or {@link NClob} subclass) this handler was created for
     */
    @Override
    public Class<NClob> javaType() {
        return clazz;
    }

    /**
     * Converts an {@link NClob} object to its string representation by extracting the full
     * character content. The {@code NClob} is freed via {@link NClob#free()} after extraction.
     * This operation loads the entire NCLOB content into memory and is therefore not suitable
     * for very large objects.
     *
     * @param x the {@code NClob} object to convert, may be {@code null}
     * @return the string content of the {@code NClob}, an empty string if the NCLOB has zero length,
     *         or {@code null} if the input is {@code null}
     * @throws UnsupportedOperationException if the NCLOB length exceeds {@link Integer#MAX_VALUE}
     * @throws UncheckedSQLException if a database access error occurs during extraction or freeing
     */
    @MayReturnNull
    @Override
    public String stringOf(final NClob x) throws UnsupportedOperationException, UncheckedSQLException {
        if (x == null) {
            return null;
        }

        Throwable primaryException = null;

        try {
            final long len = x.length();
            if (len < 0) {
                throw new SQLException("Negative NClob length: " + len);
            }
            if (len > Integer.MAX_VALUE) {
                throw new UnsupportedOperationException("NClob too large to convert to String: " + len + " characters");
            }
            // Position 1 does not exist in a zero-length lob, so getSubString(1, 0) is rejected by
            // some implementations (e.g. javax.sql.rowset.serial.SerialClob). Stay inside the try so
            // the finally still frees the locator.
            return len == 0 ? Strings.EMPTY : x.getSubString(1, (int) len);
        } catch (final SQLException e) {
            final UncheckedSQLException uncheckedException = new UncheckedSQLException(e);
            primaryException = uncheckedException;
            throw uncheckedException;
        } catch (final RuntimeException | Error e) {
            primaryException = e;
            throw e;
        } finally {
            try {
                x.free();
            } catch (final SQLException e) {
                final UncheckedSQLException freeException = new UncheckedSQLException(e);
                if (primaryException != null) {
                    primaryException.addSuppressed(freeException);
                } else {
                    throw freeException; //NOSONAR
                }
            } catch (final RuntimeException | Error e) {
                if (primaryException == null) {
                    throw e;
                } else if (primaryException != e) {
                    primaryException.addSuppressed(e);
                }
            }
        }
    }

    /**
     * Converts a string representation to an {@link NClob} object.
     * This operation is not supported as NCLOBs cannot be created from strings directly
     * and must be obtained from database operations.
     *
     * @param str the string to convert
     * @return never returns normally
     * @throws UnsupportedOperationException always thrown as this operation is not supported
     */
    @Override
    public NClob valueOf(final String str) throws UnsupportedOperationException {
        throw new UnsupportedOperationException("NClob cannot be created from string representation");
    }

    /**
     * Returns {@code obj} unchanged if it already is an instance of the {@link NClob} class handled by
     * this type; otherwise the conversion is not supported.
     * Unlike the inherited default, this method never reads or frees the supplied object (including a
     * plain {@link java.sql.Clob}, which is not an {@code NClob}): an NCLOB cannot be reconstructed
     * from its string form, so converting through {@link #stringOf(NClob)} would only destroy the
     * caller's locator before failing.
     *
     * @param obj the object to convert; may be {@code null}
     * @return the same {@link NClob} instance if {@code obj} is an instance of {@link #javaType()},
     *         or {@code null} if {@code obj} is {@code null}
     * @throws UnsupportedOperationException if {@code obj} is non-null and not an instance of {@link #javaType()}
     */
    @MayReturnNull
    @Override
    public NClob valueOf(final Object obj) throws UnsupportedOperationException {
        if (obj == null) {
            return null; // NOSONAR
        } else if (clazz.isInstance(obj)) {
            return clazz.cast(obj);
        }

        throw new UnsupportedOperationException("NClob cannot be created from " + obj.getClass().getName());
    }

    /**
     * Retrieves an {@link NClob} value from the specified column in the {@link ResultSet}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the 1-based index of the column to retrieve the {@code NClob} from
     * @return the {@code NClob} object, or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code columnIndex} is invalid
     */
    @Override
    public NClob get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        return rs.getNClob(columnIndex);
    }

    /**
     * Retrieves an {@link NClob} value from the specified column in the {@link ResultSet}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the label of the column to retrieve (as specified in the SQL AS clause)
     * @return the {@code NClob} object, or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code columnName} is not found
     */
    @Override
    public NClob get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return rs.getNClob(columnName);
    }

    /**
     * Sets a parameter in a {@link PreparedStatement} at the specified index to an {@link NClob} value.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code NClob} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code columnIndex} is invalid
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final NClob x) throws NullPointerException, SQLException {
        statement.setNClob(columnIndex, x);
    }

    /**
     * Sets a parameter in a {@link CallableStatement} by name to an {@link NClob} value.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code NClob} value to set, or {@code null} to set SQL {@code NULL}
     * @throws NullPointerException if {@code statement} is null when the JDBC operation is invoked
     * @throws SQLException if a database access error occurs or {@code parameterName} is not found
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final NClob x) throws NullPointerException, SQLException {
        statement.setNClob(parameterName, x);
    }

    /**
     * Appends the text content of a {@link NClob} value to the given {@link Appendable}.
     * Validates that {@code appendable} is non-null before reading, so a {@code null} destination fails with
     * {@link NullPointerException} without reading or freeing the {@code NClob}. Writes {@code "null"} when {@code x} is
     * {@code null}; otherwise appends {@link #stringOf(NClob)}, which reads the content and then frees {@code x}.
     *
     * @param appendable the target {@link Appendable}; must not be {@code null}
     * @param x the {@link NClob} value to append; may be {@code null}
     * @throws NullPointerException if {@code appendable} is {@code null}
     * @throws IOException if writing to {@code appendable} fails
     * @throws com.landawn.abacus.exception.UncheckedSQLException if reading or freeing {@code x} fails
     * @throws UnsupportedOperationException if the NCLOB length exceeds {@link Integer#MAX_VALUE} characters
     */
    @Override
    public void appendTo(final Appendable appendable, final NClob x) throws NullPointerException, IOException {
        // Validate destination before reading so a null appendable does not free the caller's NClob locator.
        Objects.requireNonNull(appendable);

        if (x == null) {
            appendable.append(NULL_STRING);
        } else {
            appendable.append(stringOf(x));
        }
    }

    /**
     * Writes the text content of a {@link NClob} value to the given {@link CharacterWriter} as a string, quoted and
     * escaped per {@code config}. Validates that {@code writer} is non-null and reads {@link #stringOf(NClob)} (which frees
     * {@code x}) before emitting an opening quote, so a {@code null} writer does not free the {@code NClob} and a read
     * failure leaves no unmatched quote. Writes {@code null} when {@code x} is {@code null} or its content is {@code null}.
     *
     * @param writer the target {@link CharacterWriter}; must not be {@code null}
     * @param x the {@link NClob} value to write; may be {@code null}
     * @param config the serialization configuration; may be {@code null} (no quotation)
     * @throws NullPointerException if {@code writer} is {@code null}
     * @throws IOException if writing to {@code writer} fails
     * @throws com.landawn.abacus.exception.UncheckedSQLException if reading or freeing {@code x} fails
     * @throws UnsupportedOperationException if the NCLOB length exceeds {@link Integer#MAX_VALUE} characters
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final NClob x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        // Validate writer and read the NClob before emitting an opening quote so failures neither free the
        // locator on a null writer nor leave an unmatched quote in the destination.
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
