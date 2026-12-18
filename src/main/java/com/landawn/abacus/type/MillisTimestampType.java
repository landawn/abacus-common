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
import java.sql.Timestamp;
import java.sql.Types;

/**
 * Type handler for {@link java.sql.Timestamp} objects that stores and retrieves timestamp values
 * as milliseconds since the Unix epoch (January 1, 1970, 00:00:00 UTC) in the database.
 *
 * <p>The {@link Types#BIGINT} column stores whole milliseconds. Both reads and writes reject
 * the first partial second of the {@code long} range because a {@link Timestamp} also needs
 * the start of that second to fit in a {@code long}. Sub-millisecond precision is discarded.
 * SQL {@code NULL} maps to Java {@code null} in both directions.</p>
 *
 * @see MillisCalendarType
 * @see MillisDateType
 * @see MillisTimeType
 */
public class MillisTimestampType extends TimestampType {

    /**
     * The type name identifier for this Timestamp type handler that uses milliseconds.
     */
    public static final String MILLIS_TIMESTAMP = "MillisTimestamp";

    /**
     * Package-private constructor for {@code MillisTimestampType}.
     * Instances are created by the {@code TypeFactory}.
     */
    MillisTimestampType() {
        super(MILLIS_TIMESTAMP);
    }

    /**
     * Retrieves a {@link java.sql.Timestamp} value from the specified column in the {@link ResultSet}.
     * The column is read as a {@code BIGINT} representing milliseconds since the Unix epoch
     * and converted to a {@code Timestamp} instance.
     * SQL {@code NULL} (detected via {@link ResultSet#wasNull()}) is returned as {@code null}.
     *
     * @param rs the {@code ResultSet} containing the data
     * @param columnIndex the 1-based index of the column to retrieve
     * @return a {@code Timestamp} created from the stored millisecond value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the epoch millisecond value has no representable JDBC whole-second base
     */
    @Override
    public Timestamp get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException {
        final long lng = rs.getLong(columnIndex);

        return (lng == 0 && rs.wasNull()) ? null : Utils.toTimestamp(lng);
    }

    /**
     * Retrieves a {@link java.sql.Timestamp} value from the specified column in the {@link ResultSet}.
     * The column is read as a {@code BIGINT} representing milliseconds since the Unix epoch
     * and converted to a {@code Timestamp} instance.
     * SQL {@code NULL} (detected via {@link ResultSet#wasNull()}) is returned as {@code null}.
     *
     * @param rs the {@code ResultSet} containing the data
     * @param columnName the label of the column to retrieve (as specified in the SQL AS clause)
     * @return a {@code Timestamp} created from the stored millisecond value,
     *         or {@code null} if the column value is SQL {@code NULL}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the epoch millisecond value has no representable JDBC whole-second base
     */
    @Override
    public Timestamp get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException {
        final long lng = rs.getLong(columnName);

        return (lng == 0 && rs.wasNull()) ? null : Utils.toTimestamp(lng);
    }

    /**
     * Sets a {@link java.sql.Timestamp} parameter in a {@link PreparedStatement} at the specified index.
     * The timestamp's time-in-milliseconds is stored as a {@code BIGINT} value.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#BIGINT}) is set.
     *
     * @param statement the {@code PreparedStatement} to set the parameter on
     * @param columnIndex the 1-based index of the parameter to set
     * @param x the {@code Timestamp} value to set, or {@code null} to set SQL {@code NULL}
     * @throws IllegalArgumentException if the millisecond value has no representable JDBC whole-second base
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final PreparedStatement statement, final int columnIndex, final Timestamp x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(columnIndex, Types.BIGINT);
        } else {
            statement.setLong(columnIndex, Utils.checkedTimestampMillis(x.getTime()));
        }
    }

    /**
     * Sets a {@link java.sql.Timestamp} parameter in a {@link CallableStatement} by name.
     * The timestamp's time-in-milliseconds is stored as a {@code BIGINT} value.
     * If {@code x} is {@code null}, SQL {@code NULL} ({@link java.sql.Types#BIGINT}) is set.
     *
     * @param statement the {@code CallableStatement} to set the parameter on
     * @param parameterName the name of the parameter to set
     * @param x the {@code Timestamp} value to set, or {@code null} to set SQL {@code NULL}
     * @throws IllegalArgumentException if the millisecond value has no representable JDBC whole-second base
     * @throws NullPointerException if {@code statement} is {@code null}.
     * @throws SQLException if the statement is closed, the parameter is invalid, or the JDBC bind fails.
     */
    @Override
    public void set(final CallableStatement statement, final String parameterName, final Timestamp x) throws NullPointerException, SQLException {
        if (x == null) {
            statement.setNull(parameterName, Types.BIGINT);
        } else {
            statement.setLong(parameterName, Utils.checkedTimestampMillis(x.getTime()));
        }
    }
}
