/*
 * Copyright (C) 2018 HaiYang Li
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

package com.landawn.abacus.annotation;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * Specifies that a field represents a database column in an entity class.
 * This annotation is used in ORM (Object-Relational Mapping) contexts to explicitly define
 * the mapping between Java entity fields and database table columns.
 *
 * <p>Use {@link #name()} to supply an explicit column name. With a bare {@code @Column},
 * {@link com.landawn.abacus.parser.ParserUtil.PropInfo#isMarkedAsColumn} is true and
 * {@link com.landawn.abacus.parser.ParserUtil.PropInfo#columnName} is empty. The persistence
 * integration can then apply its naming convention to the property name.</p>
 *
 * <p>This annotation is typically used in conjunction with {@link Entity} annotation on the class level
 * to create complete ORM mappings.</p>
 *
 * <p><b>Common use cases:</b></p>
 * <ul>
 *   <li>Mapping fields to columns with different naming conventions (e.g., camelCase to snake_case)</li>
 *   <li>Handling reserved keywords as column names</li>
 *   <li>Working with legacy database schemas</li>
 *   <li>Explicitly documenting field-to-column mappings</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * @Entity
 * public class User {
 *     @Column(name = "user_id")
 *     private Long id;
 *
 *     @Column(name = "user_name")
 *     private String userName;
 *
 *     @Column  // use the integration's default mapping for "email"
 *     private String email;
 * }
 * }</pre>
 *
 * @see Entity
 * @see Table
 * @see Id
 */
@Documented
@Target(value = { FIELD })
@Retention(RUNTIME)
public @interface Column {

    /**
     * Deprecated alias for {@link #name()}. When both are specified, this element wins:
     * {@link #name()} is consulted only if this one is empty.
     *
     * @return the column name, or an empty string if not specified
     * @deprecated Use {@link #name()} to specify the column name explicitly.
     */
    @Deprecated
    String value() default "";

    /**
     * The name of the database column this field maps to.
     * A non-empty name must have no leading or trailing whitespace.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @Column(name = "created_date")
     * private LocalDateTime createdDate;
     * }</pre>
     *
     * @return the column name, or an empty string if unspecified
     */
    String name() default "";
}
