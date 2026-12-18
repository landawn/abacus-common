/*
 * Copyright (C) 2020 HaiYang Li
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

import com.landawn.abacus.parser.Exclusion;
import com.landawn.abacus.util.EnumType;
import com.landawn.abacus.util.NamingPolicy;

/**
 * Configures JSON and XML serialization/deserialization behavior for the annotated class.
 * This annotation allows customization of various aspects of the serialization process
 * including naming policies, field exclusion, date/time formatting, and more.
 *
 * <p>When applied to a class, the configuration affects how instances of that class
 * are serialized to and deserialized from JSON or XML formats.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * @JsonXmlConfig(namingPolicy = NamingPolicy.UPPER_CAMEL_CASE,
 *                exclusion = Exclusion.DEFAULT)
 * public class User { }
 * }</pre>
 *
 * @see NamingPolicy
 * @see Exclusion
 */
@Documented
@Target({ ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
public @interface JsonXmlConfig {

    /**
     * Specifies the naming policy to use when converting field names during serialization and deserialization.
     * This controls how Java field names are transformed into JSON/XML property names and matched on input.
     * An explicit serializer naming policy overrides the annotation for output.
     *
     * <p><b>Common naming policies:</b></p>
     * <ul>
     *   <li>{@code CAMEL_CASE}: myFieldName (default)</li>
     *   <li>{@code UPPER_CAMEL_CASE}: MyFieldName</li>
     *   <li>{@code SNAKE_CASE}: my_field_name</li>
     *   <li>{@code SCREAMING_SNAKE_CASE}: MY_FIELD_NAME</li>
     * </ul>
     *
     * @return the naming policy to apply to field names during serialization and deserialization
     */
    NamingPolicy namingPolicy() default NamingPolicy.CAMEL_CASE;

    /**
     * Specifies fields to omit from serialized JSON/XML output.
     * Values can be exact field names or regular expressions matched with {@link String#matches(String)}.
     *
     * <p><b>Serialization only:</b> a matching property is still populated when input containing it is
     * deserialized (and is not reported as an unknown property). To drop a property from input, configure
     * the parser with {@code DeserializationConfig.setIgnoredPropNames(Class, Set)};
     * {@link Transient @Transient} is output-only as well and does not block input. A matching field must keep
     * {@link JsonXmlField#direction()} at its default; any other direction is rejected with an
     * {@code IllegalArgumentException} when the bean is first introspected.</p>
     *
     * <p>This is useful for keeping sensitive or computed values out of serialized output.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * @JsonXmlConfig(ignoredFields = {"password", "internal.*"})
     * public class User {
     *     private String password;       // password is omitted from output
     *     private String internalToken;  // internalToken is omitted from output (matches "internal.*")
     * }
     * }</pre>
     *
     * @return an array of field names or regex patterns to exclude from serialization
     * @see String#matches(String)
     * @see JsonXmlField#ignore()
     */
    String[] ignoredFields() default {};

    /**
     * Specifies the date format pattern to use when serializing and deserializing supported
     * date/time fields. An empty value leaves the field-level format and the type handler's
     * serialization configuration in effect; it does not force ISO-8601 text. For example,
     * the default JSON/XML serialization configuration writes legacy date values as epoch milliseconds.
     *
     * <p>Legacy {@link java.util.Date}, {@link java.util.Calendar}, and {@link java.sql.Timestamp}
     * fields use {@link java.text.SimpleDateFormat} pattern syntax, while {@link java.sql.Date},
     * {@link java.sql.Time}, {@code java.time.LocalDateTime}, {@code LocalDate}, {@code LocalTime},
     * and {@code ZonedDateTime} fields use {@link java.time.format.DateTimeFormatter} pattern syntax.
     * When Joda-Time is present,
     * {@code DateTime} and {@code MutableDateTime} fields use its {@code DateTimeFormat} syntax.
     * This class-level setting skips {@code java.time.Instant}, {@code java.time.OffsetDateTime}
     * and non-temporal properties. A field-level {@link JsonXmlField#dateFormat()} takes precedence.</p>
     *
     * <p>The special value {@code "long"} reads and writes epoch milliseconds. It is not valid for
     * {@code java.time.LocalDate} or {@code java.time.LocalTime}.</p>
     *
     * <p><b>Common patterns:</b></p>
     * <ul>
     *   <li>{@code "yyyy-MM-dd"} for dates only</li>
     *   <li>{@code "yyyy-MM-dd HH:mm:ss"} for date and time</li>
     *   <li>{@code "yyyy-MM-dd'T'HH:mm:ss.SSSZ"} for ISO-8601 with milliseconds</li>
     * </ul>
     *
     * @return the date format pattern, or an empty string for no class-level pattern override
     * @see java.text.SimpleDateFormat
     * @see java.time.format.DateTimeFormatter
     */
    String dateFormat() default "";

    /**
     * Specifies the default time zone for date/time formats on this class. Field-level
     * settings take precedence. The parser resolves an empty ID to the JVM default zone
     * when it builds the bean metadata.
     *
     * <p>The parser trims the ID and resolves it with {@link java.util.TimeZone#getTimeZone(String)}.
     * An unknown ID such as {@code "America/New York"} or {@code "UTC+1"} silently selects GMT.
     * Use a region ID or an offset such as {@code "GMT+02:00"}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <ul>
     *   <li>{@code "UTC"} - Coordinated Universal Time</li>
     *   <li>{@code "America/New_York"} - Eastern Time</li>
     *   <li>{@code "Europe/London"} - British Time</li>
     *   <li>{@code "Asia/Tokyo"} - Japan Standard Time</li>
     * </ul>
     *
     * @return the time zone ID, or an empty string for the system default time zone
     * @see java.util.TimeZone#getTimeZone(String)
     */
    String timeZone() default "";

    /**
     * Specifies the number format pattern to use for numeric values during serialization and deserialization
     * (using {@link java.util.Locale#ROOT} decimal symbols).
     * If empty, numbers use their default representation.
     *
     * <p>This is particularly useful for controlling decimal precision and formatting
     * of monetary values or scientific notations.</p>
     *
     * <p><b>Common patterns:</b></p>
     * <ul>
     *   <li>{@code "#,##0.00"} - Two decimal places with thousand separators</li>
     *   <li>{@code "0.000"} - Three decimal places, always showing zeros</li>
     *   <li>{@code "#.##"} - Up to two decimal places, omitting trailing zeros</li>
     *   <li>{@code "0.00E0"} - Scientific notation</li>
     * </ul>
     *
     * @return the number format pattern, or an empty string for default representation
     * @see DecimalFormat
     */
    String numberFormat() default "";

    /**
     * Specifies how enum values are serialized and deserialized.
     * Controls whether enums are represented by their name, ordinal, or predefined code in JSON/XML.
     *
     * <p><b>Options:</b></p>
     * <ul>
     *   <li>{@link EnumType#NAME} (default): Uses the enum constant name (e.g., {@code "ACTIVE"})</li>
     *   <li>{@link EnumType#ORDINAL}: Uses the enum's ordinal position (e.g., 0, 1, 2)</li>
     *   <li>{@link EnumType#CODE}: Uses an integer code defined by the enum (for example, via {@code public int code()})</li>
     * </ul>
     *
     * <p><b>Recommendation:</b> {@code EnumType.NAME} is more readable and resilient to enum
     * reordering; {@code EnumType.ORDINAL} and {@code EnumType.CODE} are compact but require stable ordering or codes.</p>
     *
     * <p><b>Per-field overrides:</b> a field-level {@link JsonXmlField#enumerated()} of {@code ORDINAL}
     * or {@code CODE} overrides this setting, but a field-level {@code NAME} is indistinguishable from
     * the default and does <i>not</i> override a class-level {@code ORDINAL} or {@code CODE}; neither
     * does {@link Type#enumerated() @Type(enumerated = ...)} for JSON/XML. To force names for one field
     * in such a class, spell the type out with {@code @JsonXmlField(type = "com.example.Status(NAME)")}.</p>
     *
     * @return the enum serialization strategy
     */
    EnumType enumerated() default EnumType.NAME;

    /**
     * Specifies the exclusion policy for field serialization.
     * Determines which fields should be excluded from the serialized output.
     *
     * <p><b>Common exclusion policies:</b></p>
     * <ul>
     *   <li>{@link Exclusion#NULL} (default): Excludes fields with {@code null} values</li>
     *   <li>{@link Exclusion#DEFAULT}: Excludes {@code null} values and primitive type default values (0, {@code false}, etc.)</li>
     *   <li>{@link Exclusion#NONE}: Retains null and default values</li>
     * </ul>
     *
     * <p>An explicit serializer exclusion policy overrides this setting. Ignored
     * properties, direction and transient-field rules still apply.</p>
     *
     * @return the exclusion policy to apply during serialization
     * @see Exclusion
     */
    Exclusion exclusion() default Exclusion.NULL;
}
