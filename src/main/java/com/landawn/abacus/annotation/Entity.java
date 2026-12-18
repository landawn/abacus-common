/*
 * Copyright (C) 2021 HaiYang Li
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

import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * Marks a class as a persistent entity that maps to a database table.
 * This annotation is the primary marker for ORM (Object-Relational Mapping) frameworks
 * to identify classes that represent database entities and should be managed by the persistence layer.
 *
 * <p>An entity class typically represents a table in a relational database, where:</p>
 * <ul>
 *   <li>Each instance of the entity corresponds to a row in the table</li>
 *   <li>Each field (marked with {@link Column}) corresponds to a column in the table</li>
 *   <li>{@link Table} supplies an explicit table name to Abacus bean metadata</li>
 * </ul>
 *
 * <p>Entity classes should follow these best practices:</p>
 * <ul>
 *   <li>Have a no-argument constructor (can be private)</li>
 *   <li>Define at least one field marked with {@link Id} as the primary key</li>
 *   <li>Override equals() and hashCode() based on the entity's identity</li>
 *   <li>Be serializable if they need to be passed across network boundaries</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * @Entity(name = "User")
 * @Table(name = "users")
 * public class User {
 *     @Id
 *     private Long id;
 *
 *     @Column(name = "user_name")
 *     private String username;
 *
 *     @Column
 *     private String email;
 *
 *     // Constructors, getters, setters, etc.
 * }
 * }</pre>
 *
 * <p><strong>Note:</strong> This annotation is marked as {@link Beta}, indicating it may
 * undergo changes in future versions.</p>
 *
 * <p><strong>Inheritance:</strong> This and the other TYPE-level markers in this package
 * deliberately omit {@link java.lang.annotation.Inherited}. The framework's reflection layer
 * ({@code com.landawn.abacus.parser.ParserUtil}) instead walks the full supertype hierarchy
 * (superclasses <i>and</i> interfaces) when collecting class-level annotations, which is broader
 * than the superclass-only semantics {@code @Inherited} would provide. As a result a subclass (or
 * implementer) of an {@code @Entity}-annotated type is still treated as an entity even though the
 * marker is not declared {@code @Inherited}.</p>
 *
 * <p>This supertype walk is specific to {@code ParserUtil.BeanInfo} ({@code isMarkedAsBean}) and still
 * requires the subclass to expose at least one property.
 * {@link com.landawn.abacus.util.Beans#isBeanClass(Class)} looks for the marker on the class itself
 * only and otherwise relies on property discovery, so a subclass that neither declares nor inherits any
 * property is not a bean class for {@code Beans} even though its superclass is annotated.</p>
 *
 * @see Table
 * @see Column
 * @see Id
 */
@Beta
@Documented
@Target(value = { ElementType.TYPE })
@Retention(RUNTIME)
public @interface Entity {

    /**
     * Deprecated alias for {@link #name()}.
     *
     * @return the entity name, or an empty string if not specified
     * @deprecated Use {@link #name()} to specify the entity name explicitly.
     */
    @Deprecated
    String value() default "";

    /**
     * The logical entity name for persistence integrations. An empty string leaves the
     * choice of name to the integration.
     *
     * <p>Persistence integrations that consume this metadata use the entity name for:</p>
     * <ul>
     *   <li>SQL generation for table references</li>
     *   <li>Query generation to reference the entity</li>
     *   <li>Cache keys and other framework internals</li>
     * </ul>
     *
     * <p><b>Note:</b> {@code abacus-core} itself only tests for the <i>presence</i> of
     * {@code @Entity} (that is how {@link com.landawn.abacus.util.Beans#isBeanClass(Class)} - on the
     * class itself - and the parser's bean introspection - through the supertype walk described above -
     * recognize an entity class); it never reads this element. Table-name
     * resolution inside {@code abacus-core} is driven by {@link Table} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @Entity(name = "Account")  // logical entity name
     * @Table(name = "app_users") // explicit table name
     * public class User { }
     *
     * @Entity  // no explicit entity or table name
     * public class Customer { }
     * }</pre>
     *
     * @return the logical entity name, or an empty string if unspecified
     */
    String name() default "";
}
