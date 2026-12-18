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

import java.io.Reader;
import java.sql.CallableStatement;
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Type handler for NCLOB (National Character Large Object) values accessed as character {@link Reader}s.
 * This class extends {@link ReaderType} and overrides the JDBC accessors so that NCLOB columns
 * are read via {@link NClob#getCharacterStream()} and written via
 * {@link java.sql.PreparedStatement#setNClob(int, Reader) setNClob}.
 * Callers must close readers returned by the {@code get} methods; closing a returned reader also
 * releases the internally acquired {@code NClob} locator.
 * Once closed, attempts to read data throw {@link java.io.IOException}. Further calls to
 * {@code close()} have no effect, even if the first close failed.
 *
 * @see ReaderType
 * @see ClobReaderType
 * @see NClob
 * @see Reader
 */
public class NClobReaderType extends ReaderType {

    /** The type name constant for NClobReader type identification, equal to {@code "NClobReader"}. */
    public static final String NCLOB_READER = "NClobReader";

    /**
     * Package-private constructor for NClobReaderType.
     * This constructor is called by the TypeFactory to create NClobReader type instances.
     */
    NClobReaderType() {
        super(NCLOB_READER);
    }

    /**
     * Retrieves an {@link java.sql.NClob} from the specified column in the {@link ResultSet}
     * and converts it to a {@link java.io.Reader} via {@link java.sql.NClob#getCharacterStream()}.
     * Closing the returned {@code Reader} closes the character stream and releases the
     * internally acquired {@code NClob} locator.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the 1-based index of the column to retrieve the {@code NClob} from
     * @return a {@code Reader} for the {@code NClob} character stream; closing it also releases the NClob locator,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Reader get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final NClob clob = rs.getNClob(columnIndex);
        return clobToReader(clob);
    }

    /**
     * Retrieves an {@link java.sql.NClob} from the specified column in the {@link ResultSet}
     * and converts it to a {@link java.io.Reader} via {@link java.sql.NClob#getCharacterStream()}.
     * Closing the returned {@code Reader} closes the character stream and releases the
     * internally acquired {@code NClob} locator.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the label of the column to retrieve (as specified in the SQL AS clause)
     * @return a {@code Reader} for the {@code NClob} character stream; closing it also releases the NClob locator,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     */
    @Override
    public Reader get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        return clobToReader(rs.getNClob(columnName));
    }

    /**
     * Sets a parameter in a {@link PreparedStatement} to an {@code NCLOB} value using a {@link java.io.Reader}.
     * The database will read from the {@code Reader} until end-of-file is reached.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code Reader} containing the character data to be stored as {@code NCLOB}; may be {@code null}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Reader x) throws NullPointerException, SQLException {
        statement.setNClob(columnIndex, x);
    }

    /**
     * Sets a parameter in a {@link CallableStatement} by name to an {@code NCLOB} value using a {@link java.io.Reader}.
     * The database will read from the {@code Reader} until end-of-file is reached.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code Reader} containing the character data to be stored as {@code NCLOB}; may be {@code null}
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Reader x) throws NullPointerException, SQLException {
        statement.setNClob(parameterName, x);
    }

    /**
     * Sets a parameter in a {@link PreparedStatement} at the specified index to an {@code NCLOB} value,
     * declaring that the {@link java.io.Reader} contains exactly {@code sqlTypeOrLength} characters.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code Reader} containing the character data to be stored as {@code NCLOB}; may be {@code null}
     * @param sqlTypeOrLength the declared number of characters in the stream
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Reader x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException {
        statement.setNClob(columnIndex, x, sqlTypeOrLength);
    }

    /**
     * Sets a parameter in a {@link CallableStatement} by name to an {@code NCLOB} value,
     * declaring that the {@link java.io.Reader} contains exactly {@code sqlTypeOrLength} characters.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code Reader} containing the character data to be stored as {@code NCLOB}; may be {@code null}
     * @param sqlTypeOrLength the declared number of characters in the stream
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Reader x, final int sqlTypeOrLength)
            throws NullPointerException, SQLException {
        statement.setNClob(parameterName, x, sqlTypeOrLength);
    }

    /**
     * Extracts a character {@link Reader} from an {@link NClob}.
     * This is a package-private utility used by both {@code get} overloads.
     * Closing the returned reader closes the delegate and calls {@link NClob#free()},
     * so this method takes ownership of the {@code clob} when it is non-null.
     *
     * @param clob the {@link NClob} to read from; may be {@code null}
     * @return a {@link Reader} for the NCLOB's character stream,
     *         or {@code null} if {@code clob} is {@code null}
     * @throws SQLException if a database access error occurs while accessing the NCLOB
     */
    static Reader clobToReader(final NClob clob) throws SQLException {
        return Utils.openCharacterStream(clob);
    }
}
