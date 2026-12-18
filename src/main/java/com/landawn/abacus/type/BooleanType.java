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
import com.landawn.abacus.util.N;

/**
 * JDBC handler for boxed booleans. Reads use {@link ResultSet#getObject(int)} or
 * {@link ResultSet#getObject(String)} to preserve SQL nulls. Other column values
 * go through {@link N#convert(Object, Class)}. With the default converter, the rules in
 * {@link AbstractBooleanType#valueOf(Object)} apply. In particular a {@code Long} or
 * {@code BigDecimal} column is rejected, and blank text is false.
 *
 * @see AbstractBooleanType
 */
public final class BooleanType extends AbstractBooleanType {

    /**
     * The type name constant used to identify this type within the type system
     * (value: {@code "Boolean"}).
     */
    public static final String BOOLEAN = Boolean.class.getSimpleName();

    /**
     * Package-private constructor for {@code BooleanType}.
     * Instances are created by {@link TypeFactory}; do not instantiate directly.
     */
    BooleanType() {
        super(BOOLEAN);
    }

    /**
     * Returns the Java class represented by this type handler.
     *
     * @return {@code Boolean.class}
     */
    @Override
    public Class<Boolean> javaType() {
        return Boolean.class;
    }

    /**
     * Indicates that {@link Boolean} is the wrapper class for the primitive {@code boolean} type.
     *
     * @return {@code true} always
     */
    @Override
    public boolean isPrimitiveWrapper() {
        return true;
    }

    /**
     * Reads a nullable boolean using the conversion rules described in {@link BooleanType}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnIndex the 1-based index of the column containing the boolean value
     * @return the converted value, or {@code null} for SQL null or a converter result of {@code null}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the column holds any other value, a number of any class other than
     *         {@code Integer}, {@code Short} or {@code Byte} included (blank text reads as {@code false})
     */
    @MayReturnNull
    @Override
    public Boolean get(final ResultSet rs, final int columnIndex) throws NullPointerException, SQLException, IllegalArgumentException {
        return fromColumn(rs.getObject(columnIndex));
    }

    /**
     * Reads a nullable boolean by label using the conversion rules described in {@link BooleanType}.
     *
     * @param rs the {@code ResultSet} to read from
     * @param columnName the column label as specified in the SQL AS clause, or the column name if no AS clause was used
     * @return the converted value, or {@code null} for SQL null or a converter result of {@code null}
     * @throws NullPointerException if {@code rs} is {@code null}.
     * @throws SQLException if the result set is closed, the requested column is invalid, or the JDBC read fails.
     * @throws IllegalArgumentException if the column holds any other value, a number of any class other than
     *         {@code Integer}, {@code Short} or {@code Byte} included (blank text reads as {@code false})
     */
    @MayReturnNull
    @Override
    public Boolean get(final ResultSet rs, final String columnName) throws NullPointerException, SQLException, IllegalArgumentException {
        return fromColumn(rs.getObject(columnName));
    }

    static Boolean fromColumn(final Object result) {
        return result == null || result instanceof Boolean ? (Boolean) result : N.convert(result, Boolean.class);
    }
}
