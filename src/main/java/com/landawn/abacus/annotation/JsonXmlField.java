/*
 * Copyright (C) 2019 HaiYang Li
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

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.text.DecimalFormat;

import com.landawn.abacus.util.EnumType;

/**
 * Configures JSON and XML serialization/deserialization behavior for individual fields.
 * This annotation provides fine-grained control over how a specific field is handled
 * during JSON or XML processing, allowing customization of field names, formats, and serialization rules.
 *
 * <p>This annotation can be used to:</p>
 * <ul>
 *   <li>Customize field names in the serialized output</li>
 *   <li>Define aliases for deserialization</li>
 *   <li>Specify formatting for dates, numbers, and enums</li>
 *   <li>Control field inclusion/exclusion in serialization</li>
 *   <li>Handle raw JSON values</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * public class User {
 *     @JsonXmlField(name = "user_id")
 *     private Long id;
 *
 *     @JsonXmlField(name = "full_name", aliases = {"name", "userName"})
 *     private String fullName;
 *
 *     @JsonXmlField(dateFormat = "yyyy-MM-dd", timeZone = "UTC")
 *     private Date birthDate;
 *
 *     @JsonXmlField(numberFormat = "#.##")
 *     private Double salary;
 *
 *     @JsonXmlField(ignore = true)
 *     private String password;  // omitted from output only; still read from input
 * }
 * }</pre>
 *
 * @see JsonXmlConfig
 * @see JsonXmlCreator
 * @see JsonXmlValue
 */
@Documented
@Target({ ElementType.FIELD })
@Retention(RetentionPolicy.RUNTIME)
public @interface JsonXmlField {

    /**
     * Specifies the field name to use in JSON/XML serialization and deserialization.
     * If not specified (empty string), the Java field name (transformed by any active {@link com.landawn.abacus.util.NamingPolicy}) is used.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @JsonXmlField(name = "user_id")
     * private Long id;  // maps to "user_id" instead of "id"
     * }</pre>
     *
     * @return the field name for serialization and deserialization, or an empty string to use the default (naming-policy-adjusted) Java field name
     */
    String name() default "";

    /**
     * Defines alternative names that can be used during deserialization.
     * This allows the field to be deserialized from JSON/XML using any of the specified alias names.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @JsonXmlField(name = "full_name", aliases = {"name", "userName", "user_name"})
     * private String fullName;
     * // Can be deserialized from any of: "full_name", "name", "userName", "user_name"
     * }</pre>
     *
     * @return an array of alias names for deserialization
     */
    String[] aliases() default {};

    /**
     * Specifies the explicit type for field serialization/deserialization.
     * This can be used to override the default type inference.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @JsonXmlField(type = "java.util.Date")
     * private Object dateValue;  // treats value as Date type
     * }</pre>
     *
     * @return the explicit type string, or an empty string for automatic type detection
     */
    String type() default "";

    /**
     * Specifies the date format pattern for date/time field serialization and deserialization.
     * Legacy {@link java.util.Date}, {@link java.util.Calendar}, and {@link java.sql.Timestamp}
     * fields use {@link java.text.SimpleDateFormat} pattern syntax, while {@link java.sql.Date},
     * {@link java.sql.Time}, {@code java.time.LocalDateTime}, {@code LocalDate}, {@code LocalTime},
     * and {@code ZonedDateTime} fields use {@link java.time.format.DateTimeFormatter} pattern syntax.
     * When Joda-Time is present,
     * {@code DateTime} and {@code MutableDateTime} fields use its {@code DateTimeFormat} syntax.
     * {@code java.time.Instant} and {@code java.time.OffsetDateTime} are not supported by this format option.
     * Formatted text uses normal string escaping when JSON string quotation is enabled,
     * including literal quotation marks, backslashes and control characters in the pattern.
     *
     * <p>The special value {@code "long"} reads and writes epoch milliseconds. It is not valid for
     * {@code java.time.LocalDate} or {@code java.time.LocalTime}, which do not identify an instant.</p>
     *
     * <p>On a {@code String} field, a valid pattern leaves the text unchanged. On a
     * {@code long} or {@code Long} field the value remains decimal text. Neither case
     * converts the value to a date. These field-level settings take precedence over a
     * class-level date or number format.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @JsonXmlField(dateFormat = "yyyy-MM-dd HH:mm:ss")
     * private Date created;  // "2023-12-25 10:30:45"
     *
     * @JsonXmlField(dateFormat = "uuuu-MM-dd'T'HH:mm:ss.SSSXXX", timeZone = "UTC")
     * private ZonedDateTime timestamp;  // "2023-12-25T10:30:45.123Z"
     * }</pre>
     *
     * @return the date format pattern, or an empty string for the default format
     * @see java.text.SimpleDateFormat
     * @see java.time.format.DateTimeFormatter
     */
    String dateFormat() default "";

    /**
     * Specifies the time zone for date/time field serialization and deserialization.
     *
     * <p>The parser trims the ID and resolves it with {@link java.util.TimeZone#getTimeZone(String)}
     * when it first inspects the bean. Use a region ID such as {@code "Europe/Paris"},
     * {@code "UTC"}, {@code "GMT"} or an offset such as {@code "GMT+02:00"}. An unknown ID
     * such as {@code "America/New York"} or {@code "UTC+1"} silently selects GMT.</p>
     *
     * <p>An empty ID defers to the field's Jackson time zone, then {@link JsonXmlConfig#timeZone()},
     * then the JVM default in effect when the parser builds the bean metadata.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <ul>
     *   <li>{@code @JsonXmlField(dateFormat = "yyyy-MM-dd HH:mm:ss", timeZone = "UTC")}</li>
     *   <li>{@code @JsonXmlField(timeZone = "America/New_York")}</li>
     * </ul>
     *
     * @return the time zone ID or an empty string to inherit the configured zone
     * @see java.util.TimeZone#getTimeZone(String)
     */
    String timeZone() default "";

    /**
     * Specifies the number format pattern for numeric field serialization and deserialization.
     * Uses {@link DecimalFormat} pattern syntax with {@link java.util.Locale#ROOT} decimal symbols.
     * Formatted values that are not valid JSON number tokens (for example, grouped numbers or
     * currency amounts) use JSON string quotation and escaping according to the serialization
     * configuration. Valid numeric tokens remain numbers. XML retains formatted text.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @JsonXmlField(numberFormat = "#.##")
     * private Double price;  // up to 2 decimal places, trailing zeros omitted (e.g. 19.99, 19.9, 19)
     *
     * @JsonXmlField(numberFormat = "###,###.00")
     * private BigDecimal amount;  // "1,234.56" with comma separators
     * }</pre>
     *
     * @return the number format pattern, or an empty string for default formatting
     * @see DecimalFormat
     */
    String numberFormat() default "";

    /**
     * Specifies how enum values are serialized and deserialized for this field.
     *
     * <p><b>Options:</b></p>
     * <ul>
     *   <li>{@link EnumType#NAME} (default) - Uses the enum constant name.</li>
     *   <li>{@link EnumType#ORDINAL} - Uses the enum ordinal value.</li>
     *   <li>{@link EnumType#CODE} - Uses an integer code defined by the enum (for example, via {@code public int code()}).</li>
     * </ul>
     *
     * <p><b>Interaction with {@link JsonXmlConfig#enumerated()}:</b> a field-level {@code NAME} is
     * indistinguishable from the default and is therefore overridden by a class-level
     * {@code @JsonXmlConfig(enumerated = ORDINAL)} or {@code CODE}; only {@code ORDINAL} and {@code CODE}
     * override the class-level setting. To force names for one field in such a class, spell the type
     * out through {@link #type()}, e.g. {@code @JsonXmlField(type = "com.example.Status(NAME)")}, which
     * is consulted before either {@code enumerated} setting.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @JsonXmlField(enumerated = EnumType.ORDINAL)
     * private Status status;  // 0, 1, 2... instead of "ACTIVE", "INACTIVE"...
     * }</pre>
     *
     * @return the enum serialization strategy
     */
    EnumType enumerated() default EnumType.NAME;

    /**
     * Specifies whether this field is omitted from serialized JSON/XML output. When set to {@code true},
     * the property is never written by the JSON/XML serializers.
     *
     * <p><b>Deserialization is not affected:</b> the parsers still resolve the property by name, so a
     * matching value in the input is read and applied to the bean exactly as without the annotation, and
     * it is not reported as an unknown property even with {@code setIgnoreUnmatchedProperty(false)}. To
     * drop a property from input as well, configure the parser with
     * {@code DeserializationConfig.setIgnoredPropNames(Class, Set)}; {@link Transient @Transient} and the
     * {@code transient} modifier are output-only too and do not block input.
     * To write a property while preventing assignment from input, use {@link #direction()} {@code = Direction.SERIALIZE_ONLY}
     * instead; combining {@code ignore = true} with a non-default {@link #direction()} is rejected with an
     * {@code IllegalArgumentException} when the bean is first introspected.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * public class User {
     *     private String username;
     *
     *     @JsonXmlField(ignore = true)
     *     private String password;  // never written to JSON/XML output; still populated from input
     *
     *     @JsonXmlField(ignore = true)
     *     private String internalId;  // omitted from serialized output
     * }
     * }</pre>
     *
     * @return {@code true} to omit this field from serialized output, {@code false} to include it
     */
    boolean ignore() default false;

    /**
     * Indicates whether the field value should be written as a JSON payload.
     * In JSON output, character sequences and other scalar values use their text form
     * without additional quoting or escaping. This also applies to a scalar inside a
     * holder or optional. The text must already contain valid JSON. Structured values,
     * including tuples, entries and wrapped containers, keep their delimiters and
     * share the enclosing path when circular-reference handling is enabled.
     *
     * <p>In XML output, the property value is first serialized as JSON, then embedded as
     * element text. XML markup characters are entity-escaped, and characters forbidden in
     * XML text are represented by JSON Unicode escapes. This does not insert raw XML markup.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * public class Document {
     *     private String title;
     *
     *     @JsonXmlField(isJsonRawValue = true)
     *     private String metadata;  // contains already-serialized JSON, e.g. {"key":"value"}
     *     // Result:    {"title":"My Doc","metadata":{"key":"value"}}
     *     // Instead of: {"title":"My Doc","metadata":"{\"key\":\"value\"}"}
     * }
     * }</pre>
     *
     * @return {@code true} to write a JSON payload, {@code false} for normal processing
     */
    boolean isJsonRawValue() default false;

    /**
     * Controls whether the field is included during serialization, deserialization, or both.
     *
     * <p><b>Options:</b></p>
     * <ul>
     *   <li>{@link Direction#BOTH} - Include in both serialization and deserialization (default)</li>
     *   <li>{@link Direction#SERIALIZE_ONLY} - Include only when writing JSON/XML output</li>
     *   <li>{@link Direction#DESERIALIZE_ONLY} - Include only when reading from JSON/XML input</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * public class User {
     *     @JsonXmlField(direction = Direction.SERIALIZE_ONLY)
     *     private String displayName;  // serialization includes it, input cannot overwrite it
     *
     *     @JsonXmlField(direction = Direction.DESERIALIZE_ONLY)
     *     private String tempPassword;  // field is read from JSON but not written to it
     * }
     * }</pre>
     *
     * @return the exposure mode for this field
     */
    Direction direction() default Direction.BOTH;

    /**
     * Defines the exposure levels for field serialization and deserialization operations.
     * This enum controls whether a field participates in JSON/XML reading, writing, or both.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * public class User {
     *     // Always included
     *     private String username;
     *
     *     // Read-only: included in responses but not accepted in requests
     *     @JsonXmlField(direction = Direction.SERIALIZE_ONLY)
     *     private String userId;
     *
     *     // Write-only: accepted in requests but never in responses
     *     @JsonXmlField(direction = Direction.DESERIALIZE_ONLY)
     *     private String password;
     * }
     * }</pre>
     *
     */
    enum Direction {
        /**
         * The field participates in both serialization and deserialization operations.
         * This is the default behavior and is equivalent to not specifying a direction at all.
         */
        BOTH,

        /**
         * The field is only included during serialization (object to JSON/XML).
         * During deserialization the parser never assigns the incoming value to this property.
         * The parser may still read, validate or convert that value, so malformed input can cause a parsing error.
         *
         * <p>Use this for:</p>
         * <ul>
         *   <li>Computed fields that should appear in output but not be set from input</li>
         *   <li>Read-only properties like timestamps, IDs, or calculated values</li>
         *   <li>Fields that contain sensitive information in responses but shouldn't be settable</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @JsonXmlField(direction = Direction.SERIALIZE_ONLY)
         * private String displayName;  // field is computed from firstName + lastName
         *
         * @JsonXmlField(direction = Direction.SERIALIZE_ONLY)
         * private Long userId;  // field is auto-generated
         * }</pre>
         *
         */
        SERIALIZE_ONLY,

        /**
         * The field is only included during deserialization (JSON/XML to object).
         * During serialization (object to JSON/XML), this field will be ignored.
         *
         * <p>Use this for:</p>
         * <ul>
         *   <li>Input-only fields like passwords or temporary data</li>
         *   <li>Fields that should accept values but never expose them in output</li>
         *   <li>Configuration fields that are needed for setup but not for output</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * @JsonXmlField(direction = Direction.DESERIALIZE_ONLY)
         * private String password;  // field is accepted but never returned
         *
         * @JsonXmlField(direction = Direction.DESERIALIZE_ONLY)
         * private String resetToken;  // field is used for validation, not exposed in output
         * }</pre>
         *
         */
        DESERIALIZE_ONLY
    }
}
