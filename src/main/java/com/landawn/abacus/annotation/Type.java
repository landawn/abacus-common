/*
 * Copyright (C) 2016 HaiYang Li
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
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import com.landawn.abacus.util.EnumType;

/**
 * Specifies custom type handling for fields or methods during serialization and persistence operations.
 * This powerful annotation provides fine-grained control over how values are converted between
 * different representations in contexts such as JSON/XML serialization, database persistence,
 * and data transformation.
 *
 * <p>Key capabilities:</p>
 * <ul>
 *   <li>Override default type conversion behavior</li>
 *   <li>Specify custom type converters for complex transformations</li>
 *   <li>Control enum representation (name, ordinal, or code)</li>
 *   <li>Scope type handling to specific contexts (serialization, persistence, or both)</li>
 * </ul>
 *
 * <p>Common use cases:</p>
 * <ul>
 *   <li>Custom date/time formatting for serialization</li>
 *   <li>Encrypting/decrypting sensitive data during persistence</li>
 *   <li>Converting between different representations (e.g., storing JSON as {@code String} in DB)</li>
 *   <li>Handling legacy data formats</li>
 *   <li>Custom enum mappings</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b> Custom names such as {@code EncryptedString} below assume that a
 * corresponding {@link com.landawn.abacus.type.Type Type} has first been registered with
 * {@link com.landawn.abacus.type.TypeFactory TypeFactory}.</p>
 * <pre>{@code
 * public class User {
 *     @Type(name = "EncryptedString", scope = Scope.PERSISTENCE)
 *     private String password;  // password is encrypted when saved to DB
 *
 *     @Type(enumerated = EnumType.ORDINAL)
 *     private Status status;  // status is stored as integer in DB
 *
 *     @Type(clazz = CustomDateType.class)
 *     private Date createdDate;  // uses custom date formatting
 *
 *     @Type(name = "JsonString", scope = Scope.SERIALIZATION)
 *     private Object metadata;  // metadata is serialized as JSON string in output
 * }
 * }</pre>
 *
 * <p><b>Placement:</b> {@code @Type} may be declared on a field or on a property accessor method
 * (a getter or setter). The framework's reflection layer ({@code com.landawn.abacus.parser.ParserUtil})
 * merges the annotations found on a property's field, getter, and setter into a single view, so a
 * getter/setter-level {@code @Type} is honored exactly like a field-level one. This is why
 * {@link java.lang.annotation.ElementType#METHOD} is included in {@code @Target} (unlike the
 * field-only ORM markers such as {@link Column}).</p>
 *
 * @see JsonXmlField
 * @see Column
 */
@Documented
@Target({ FIELD, METHOD })
@Retention(RUNTIME)
public @interface Type {

    /**
     * Deprecated alias for {@link #name()}. When both are specified, this element wins:
     * {@link #name()} is consulted only if this one is empty.
     *
     * @return the type name, or an empty string if not specified
     * @deprecated Use {@link #name()} to specify the type name explicitly.
     */
    @Deprecated
    String value() default "";

    /**
     * Specifies the type name to use for type conversion.
     * This should match a registered type name in the {@code TypeFactory}.
     *
     * <p>Common built-in type names include:</p>
     * <ul>
     *   <li>{@code "String"}, {@code "Integer"}, {@code "Long"}, etc. - basic types</li>
     *   <li>{@code "Date"}, {@code "LocalDateTime"}, {@code "Instant"} - temporal types</li>
     *   <li>{@code "BigDecimal"}, {@code "BigInteger"} - precise numeric types</li>
     *   <li>Custom type names registered with {@code TypeFactory}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @Type(name = "EncryptedString")
     * private String sensitiveData;
     *
     * @Type(name = "LocalDateTime")
     * private LocalDateTime timestamp;
     * }</pre>
     *
     * @return the type name, or empty string to use default type handling
     */
    String name() default "";

    /**
     * Specifies a custom {@code Type} class to handle value conversion.
     * The specified class must implement {@link com.landawn.abacus.type.Type} (typically by
     * extending {@link com.landawn.abacus.type.AbstractType}) and provide the necessary conversion
     * methods.
     *
     * <p>This is useful for complex custom conversions that can't be handled
     * by the built-in types. The custom type class should:</p>
     * <ul>
     *   <li>Have a no-argument constructor; or, when {@link #name()} (or deprecated
     *       {@link #value()}) is specified, a constructor accepting one {@link String}. The
     *       single-argument constructor is preferred when both are present.</li>
     *   <li>Override the necessary conversion methods</li>
     *   <li>Be thread-safe if used in concurrent contexts</li>
     * </ul>
     *
     * <p>The handler's {@link com.landawn.abacus.type.Type#name() name} identifies the conversion.
     * Properties using the same name and implementation share the registered handler. A name
     * already assigned to a different handler causes bean metadata initialization to fail.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * public class EncryptedStringType extends AbstractType<String> {
     *     public EncryptedStringType() {
     *         super("EncryptedString");
     *     }
     *
     *     @Override
     *     public Class<String> javaType() {
     *         return String.class;
     *     }
     *
     *     @Override
     *     public String valueOf(String value) {
     *         return decrypt(value);
     *     }
     *
     *     @Override
     *     public String stringOf(String value) {
     *         return encrypt(value);
     *     }
     * }
     *
     * @Type(clazz = EncryptedStringType.class)
     * private String sensitiveData;
     * }</pre>
     *
     * @return the custom {@link com.landawn.abacus.type.Type Type} implementation class to use, or
     *         {@link com.landawn.abacus.type.Type Type.class} itself when no custom type handling is needed
     */
    @SuppressWarnings("rawtypes")
    Class<? extends com.landawn.abacus.type.Type> clazz() default com.landawn.abacus.type.Type.class;

    /**
     * Specifies how enum values should be represented during conversion.
     * This affects both serialization and persistence operations.
     *
     * <p><b>Precedence for JSON/XML:</b> when the field also carries {@link JsonXmlField @JsonXmlField}, or
     * its class carries {@link JsonXmlConfig @JsonXmlConfig}, the JSON/XML serializers take the enum
     * representation from those annotations (see {@link JsonXmlField#enumerated()}) and this element is
     * not consulted for JSON/XML output - a class-level {@code @JsonXmlConfig(enumerated = ORDINAL)} wins
     * over {@code @Type(enumerated = NAME)}. Within its {@link #scope()}, this element governs the
     * property's general and database conversions: {@code PropInfo.type} when the scope is
     * {@link Scope#ALL} or {@link Scope#SERIALIZATION}, and {@code PropInfo.dbType} when it is
     * {@link Scope#ALL} or {@link Scope#PERSISTENCE}.</p>
     *
     * <p>{@link EnumType#NAME} (default):</p>
     * <ul>
     *   <li>Uses the enum constant name as a string</li>
     *   <li>More readable and maintainable</li>
     *   <li>Resilient to enum reordering</li>
     *   <li>Larger storage size</li>
     * </ul>
     *
     * <p>{@link EnumType#ORDINAL}:</p>
     * <ul>
     *   <li>Uses the enum ordinal position as an integer</li>
     *   <li>Smaller storage size</li>
     *   <li>Fragile - breaks if enum order changes</li>
     *   <li>Less readable in raw data</li>
     * </ul>
     *
     * <p>{@link EnumType#CODE}:</p>
     * <ul>
     *   <li>Uses a predefined integer code from the enum (for example, via {@code public int code()})</li>
     *   <li>Compact representation with stable code values</li>
     *   <li>Requires the enum to expose consistent code values</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * public enum Priority { LOW, MEDIUM, HIGH, URGENT }
     *
     * // Using NAME (default) - stored as "LOW", "MEDIUM", etc.
     * @Type(enumerated = EnumType.NAME)
     * private Priority priorityByName;
     *
     * // Using ORDINAL - stored as 0, 1, 2, 3
     * @Type(enumerated = EnumType.ORDINAL)
     * private Priority priorityByOrdinal;
     * }</pre>
     *
     * @return the enum representation strategy, defaults to {@link EnumType#NAME}
     */
    EnumType enumerated() default EnumType.NAME;

    /**
     * Specifies the scope where this type conversion should apply.
     * This allows different type handling for different contexts.
     *
     * <p>Scope options:</p>
     * <ul>
     *   <li>{@link Scope#SERIALIZATION} - Only for JSON/XML/etc. serialization</li>
     *   <li>{@link Scope#PERSISTENCE} - Only for database operations</li>
     *   <li>{@link Scope#ALL} (default) - Applies to both contexts</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * public class User {
     *     // Encrypted in database but not in JSON/XML
     *     @Type(name = "EncryptedString", scope = Scope.PERSISTENCE)
     *     private String password;
     *
     *     // Custom date format only for JSON/XML output
     *     @Type(name = "ISODate", scope = Scope.SERIALIZATION)
     *     private Date birthDate;
     *
     *     // Custom handling for both database and JSON/XML
     *     @Type(name = "JsonString", scope = Scope.ALL)
     *     private Map<String, Object> metadata;
     * }
     * }</pre>
     *
     * @return the scope of type conversion, defaults to {@link Scope#ALL}
     */
    Scope scope() default Scope.ALL;

    /**
     * Defines the operational contexts where custom type conversion should be applied.
     * This enables different data representations for different use cases, such as
     * human-readable formats for APIs versus efficient storage for databases.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * public class SecureDocument {
     *     // Encrypted only when persisting to database
     *     @Type(name = "EncryptedString", scope = Scope.PERSISTENCE)
     *     private String content;
     *
     *     // Custom format only for JSON/XML output
     *     @Type(name = "ISO8601Date", scope = Scope.SERIALIZATION)
     *     private Date publishedDate;
     *
     *     // Custom handling everywhere
     *     @Type(name = "JsonString", scope = Scope.ALL)
     *     private Object metadata;
     * }
     * }</pre>
     *
     */
    enum Scope {
        /**
         * Apply type conversion for serialization/deserialization operations.
         * This includes JSON, XML, and other data interchange formats.
         *
         * <p>Useful for controlling how data appears in API responses, configuration files,
         * or when transferring data between systems.</p>
         *
         * <p>Use cases:</p>
         * <ul>
         *   <li>Custom date formats for REST APIs</li>
         *   <li>Simplified representations for external consumers</li>
         *   <li>Masking sensitive data in responses</li>
         *   <li>Converting complex types to strings for JSON</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @Type(name = "ISO8601", scope = Scope.SERIALIZATION)
         * private Date timestamp;  // timestamp is affected only in JSON/XML, not database
         * }</pre>
         *
         */
        SERIALIZATION,

        /**
         * Apply type conversion for database persistence operations.
         * This affects how values are stored in and retrieved from the database.
         *
         * <p>Useful for custom database mappings, encryption, compression, or adapting
         * to legacy database schemas.</p>
         *
         * <p>Use cases:</p>
         * <ul>
         *   <li>Encrypting sensitive data before storage</li>
         *   <li>Compressing large text fields</li>
         *   <li>Converting between incompatible types</li>
         *   <li>Adapting to legacy column types</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @Type(name = "EncryptedString", scope = Scope.PERSISTENCE)
         * private String password;  // password is affected only in database, not JSON/XML
         * }</pre>
         *
         */
        PERSISTENCE,

        /**
         * Apply type conversion in all contexts (both serialization and persistence).
         * This ensures consistent data handling across all operations.
         *
         * <p>Use this when the same conversion logic should apply everywhere,
         * providing uniform behavior regardless of the operation type.</p>
         *
         * <p>Use cases:</p>
         * <ul>
         *   <li>Consistent date/time formatting</li>
         *   <li>Standard enum representations</li>
         *   <li>Universal type mappings</li>
         *   <li>Cross-cutting concerns</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @Type(name = "JsonString", scope = Scope.ALL)
         * private Map<String, Object> settings;  // settings is affected for both DB and JSON/XML
         * }</pre>
         *
         */
        ALL
    }
}
