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

import java.sql.ResultSet;
import java.sql.SQLException;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.Numbers;

/**
 * Type handler for the {@link Short} wrapper type.
 * This class provides functionality to handle Short objects in database operations and type conversions,
 * reading JDBC columns via {@link ResultSet#getObject(int)} / {@link ResultSet#getObject(String)} and converting
 * non-null values through {@link Numbers#toShort(Object)} / {@link Numbers#toShort(String)}.
 * It extends {@link AbstractShortType} to inherit common short type handling behavior.
 */
public final class ShortType extends AbstractShortType {

    /**
     * The type name constant for Short type identification, equal to {@code "Short"}.
     */
    public static final String SHORT = Short.class.getSimpleName();

    /**
     * Package-private constructor for ShortType.
     * This constructor is called by the TypeFactory to create Short type instances.
     */
    ShortType() {
        super(SHORT);
    }

    /**
     * Returns the Class object representing the Short class.
     *
     * @return the Class object for Short.class
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Override
    public Class javaType() {
        return Short.class;
    }

    /**
     * Indicates whether this type represents a primitive wrapper class.
     * Short is the wrapper class for the primitive short type.
     *
     * @return {@code true}, indicating Short is a primitive wrapper
     */
    @Override
    public boolean isPrimitiveWrapper() {
        return true;
    }

    /**
     * Retrieves a {@link Short} value from a {@link ResultSet} at the specified column index.
     * The column value is read via {@link ResultSet#getObject(int)}: if the result is
     * a {@link Number}, it is narrowed via {@link Numbers#toShort(Object)}; for any other (non-{@link Number})
     * value, its string representation is parsed using {@link Numbers#toShort(String)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Short> type = TypeFactory.getType(Short.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Short value = type.get(rs, 1);   // retrieves Short from column 1
     * }</pre>
     *
     * @param rs the ResultSet containing the data, must not be {@code null}
     * @param columnIndex the column index (1-based) to retrieve the value from
     * @return the Short value at the specified column, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-numeric string value cannot be parsed as a {@code short}
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @MayReturnNull
    @Override
    public Short get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnIndex);

        if (result == null) {
            return null; // NOSONAR
        } else if (result instanceof Short s) {
            return s;
        } else if (result instanceof Number) {
            return Numbers.toShort(result);
        } else {
            return Numbers.toShort(result.toString());
        }
    }

    /**
     * Retrieves a {@link Short} value from a {@link ResultSet} using the specified column label.
     * The column value is read via {@link ResultSet#getObject(String)}: if the result is
     * a {@link Number}, it is narrowed via {@link Numbers#toShort(Object)}; for any other (non-{@link Number})
     * value, its string representation is parsed using {@link Numbers#toShort(String)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Short> type = TypeFactory.getType(Short.class);
     * ResultSet rs = Mockito.mock(ResultSet.class);
     * Short value = type.get(rs, "value");   // retrieves Short from "value" column
     * }</pre>
     *
     * @param rs the ResultSet containing the data, must not be {@code null}
     * @param columnName the label of the column to retrieve the value from, must not be {@code null}
     * @return the Short value in the specified column, or {@code null} if the column value is SQL NULL
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws NumberFormatException if a non-numeric string value cannot be parsed as a {@code short}
     * @throws ArithmeticException if the numeric value is nonfinite or its integer part is out of range
     */
    @MayReturnNull
    @Override
    public Short get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, NumberFormatException, ArithmeticException {
        final Object result = rs.getObject(columnName);

        if (result == null) {
            return null; // NOSONAR
        } else if (result instanceof Short s) {
            return s;
        } else if (result instanceof Number) {
            return Numbers.toShort(result);
        } else {
            return Numbers.toShort(result.toString());
        }
    }
}
