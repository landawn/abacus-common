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
import java.io.InputStream;
import java.io.Reader;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Charsets;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.Objectory;

/**
 * Type handler for CLOB (Character Large Object) values accessed as ASCII {@link java.io.InputStream}s.
 * This class extends {@link InputStreamType} and overrides the JDBC accessors so that
 * CLOB columns are read via {@link java.sql.Clob#getAsciiStream()} and written via
 * {@link java.sql.PreparedStatement#setAsciiStream setAsciiStream}.
 * All text conversion uses US-ASCII. Encoding replaces non-ASCII characters and malformed surrogate
 * sequences with {@code ?}; decoding replaces non-ASCII bytes with U+FFFD.
 * Non-ASCII content does not round-trip losslessly.
 *
 * <p>When writing CLOB data to a {@link java.io.Writer}-based {@link Appendable}, the stream is
 * decoded as US-ASCII. For other {@link Appendable} targets, the stream is decoded and appended in
 * bounded chunks.</p>
 * <p>Callers must close streams returned by the {@code get} methods; closing a returned stream also
 * releases the internally acquired {@code Clob} locator.</p>
 *
 * @see InputStreamType
 * @see java.sql.Clob
 */
public class ClobAsciiStreamType extends InputStreamType {

    /**
     * The type name constant used for registration, equal to {@code "ClobAsciiStream"}.
     */
    public static final String CLOB_ASCII_STREAM = "ClobAsciiStream";

    /**
     * Package-private constructor for {@code ClobAsciiStreamType}.
     * Instances are created by the {@code TypeFactory}.
     */
    ClobAsciiStreamType() {
        super(CLOB_ASCII_STREAM, Charsets.US_ASCII);
    }

    /**
     * Retrieves a CLOB column as an ASCII {@link java.io.InputStream} from a {@link java.sql.ResultSet}
     * at the specified column index.
     *
     * @param rs          the {@link java.sql.ResultSet} to read from
     * @param columnIndex the 1-based column index
     * @return an ASCII {@link java.io.InputStream} for the CLOB value; closing it also releases the Clob locator,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public InputStream get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final Clob clob = rs.getClob(columnIndex);
        return clobToAsciiStream(clob);
    }

    /**
     * Retrieves a CLOB column as an ASCII {@link java.io.InputStream} from a {@link java.sql.ResultSet}
     * using the specified column label.
     *
     * @param rs         the {@link java.sql.ResultSet} to read from
     * @param columnName the label of the column to retrieve
     * @return an ASCII {@link java.io.InputStream} for the CLOB value; closing it also releases the Clob locator,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public InputStream get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return clobToAsciiStream(rs.getClob(columnName));
    }

    /**
     * Sets an ASCII {@link java.io.InputStream} as a parameter in a {@link java.sql.PreparedStatement}.
     * The stream is bound via {@link java.sql.PreparedStatement#setAsciiStream(int, java.io.InputStream)}.
     *
     * @param statement        the {@link java.sql.PreparedStatement} in which to set the parameter
     * @param columnIndex the 1-based parameter index
     * @param x           the ASCII {@link java.io.InputStream} to bind; may be {@code null}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final InputStream x) throws NullPointerException, SQLException {
        statement.setAsciiStream(columnIndex, x);
    }

    /**
     * Sets an ASCII {@link java.io.InputStream} as a named parameter in a {@link java.sql.CallableStatement}.
     * The stream is bound via {@link java.sql.CallableStatement#setAsciiStream(String, java.io.InputStream)}.
     *
     * @param statement          the {@link java.sql.CallableStatement} in which to set the parameter
     * @param parameterName the name of the parameter to set
     * @param x             the ASCII {@link java.io.InputStream} to bind; may be {@code null}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final InputStream x) throws NullPointerException, SQLException {
        statement.setAsciiStream(parameterName, x);
    }

    /**
     * Sets an ASCII {@link java.io.InputStream} as a parameter in a {@link java.sql.PreparedStatement},
     * specifying the number of bytes to read.
     * The stream is bound via {@link java.sql.PreparedStatement#setAsciiStream(int, java.io.InputStream, int)}.
     *
     * @param statement            the {@link java.sql.PreparedStatement} in which to set the parameter
     * @param columnIndex     the 1-based parameter index
     * @param x               the ASCII {@link java.io.InputStream} to bind; may be {@code null}
     * @param sqlTypeOrLength the number of bytes to read from the stream
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final InputStream x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException {
        statement.setAsciiStream(columnIndex, x, sqlTypeOrLength);
    }

    /**
     * Sets an ASCII {@link java.io.InputStream} as a named parameter in a {@link java.sql.CallableStatement},
     * specifying the number of bytes to read.
     * The stream is bound via {@link java.sql.CallableStatement#setAsciiStream(String, java.io.InputStream, int)}.
     *
     * @param statement            the {@link java.sql.CallableStatement} in which to set the parameter
     * @param parameterName   the name of the parameter to set
     * @param x               the ASCII {@link java.io.InputStream} to bind; may be {@code null}
     * @param sqlTypeOrLength the number of bytes to read from the stream
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final InputStream x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException {
        statement.setAsciiStream(parameterName, x, sqlTypeOrLength);
    }

    /**
     * Writes the contents of an ASCII {@link java.io.InputStream} to a {@link CharacterWriter}.
     * The stream is decoded with US-ASCII and read in chunks using a pooled character buffer.
     * If {@code config} specifies a non-zero string quotation character, the entire content is
     * wrapped in that quote character. If {@code x} is {@code null}, the literal {@code null} is written.
     * <p>
     * This method is specifically designed for JSON/XML serialization: it writes the serialized form of {@code x} to the
     * {@code CharacterWriter}, applying string quotation and character escaping according to the supplied serialization
     * config (a {@code null} config means no surrounding quotation). It is the streaming counterpart of {@code stringOf}
     * and is invoked by the JSON/XML serializers.
     * <p>
     * <b>serializeTo vs. appendTo:</b> {@code serializeTo} produces machine-readable JSON/XML (quoted and escaped),
     * whereas {@code appendTo} produces a plain, human-readable {@code toString()}-style rendering without JSON/XML
     * quoting or escaping.
     *
     * @param writer the {@link CharacterWriter} to write to
     * @param x      the ASCII {@link java.io.InputStream} to write; may be {@code null}
     * @param config serialization configuration controlling string quotation; may be {@code null}
     * @throws NullPointerException if {@code writer} is {@code null}.
     * @throws IOException if reading the input or writing the destination through checked I/O operations fails.
     */
    @Override
    public void serializeTo(final CharacterWriter writer, final InputStream x, final JsonXmlSerConfig<?> config) throws NullPointerException, IOException {
        Objects.requireNonNull(writer);

        if (x == null) {
            writer.write(NULL_CHAR_ARRAY);
        } else {
            if (getClass() != ClobAsciiStreamType.class) {
                super.serializeTo(writer, x, config);
                return;
            }

            final char quotation = config == null ? 0 : config.getStringQuotation();

            if (quotation != 0) {
                writer.write(quotation);
            }

            final Reader reader = IOUtil.newInputStreamReader(x, Charsets.US_ASCII); // NOSONAR
            final char[] buf = Objectory.createCharArrayBuffer();

            try {
                int count = 0;

                while ((count = IOUtil.read(reader, buf, 0, buf.length)) > 0) {
                    Utils.writeStringContent(writer, buf, 0, count, quotation);
                }
            } finally {
                Objectory.recycle(buf);
            }

            if (quotation != 0) {
                writer.write(quotation);
            }
        }
    }

    /**
     * Extracts an ASCII {@link java.io.InputStream} from a {@link java.sql.Clob}.
     * This is a package-private utility used by both {@code get} overloads.
     * Closing the returned stream closes the delegate and calls {@link Clob#free()}.
     * This method therefore assumes ownership of a non-null {@code clob}.
     *
     * @param clob the {@link java.sql.Clob} to read from; may be {@code null}
     * @return an ASCII {@link java.io.InputStream} for the CLOB's content,
     *         or {@code null} if {@code clob} is {@code null}
     * @throws SQLException if a database access error occurs while accessing the CLOB
     */
    static InputStream clobToAsciiStream(final Clob clob) throws SQLException {
        return Utils.openAsciiStream(clob);
    }
}
