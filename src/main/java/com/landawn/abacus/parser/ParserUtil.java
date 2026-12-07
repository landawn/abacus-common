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

package com.landawn.abacus.parser;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.invoke.VarHandle;
import java.lang.invoke.VarHandle.AccessMode;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.sql.Timestamp;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.text.ParsePosition;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedSet;
import java.util.Set;
import java.util.SortedSet;
import java.util.Spliterator;
import java.util.TimeZone;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.landawn.abacus.annotation.AccessFieldByMethod;
import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.Column;
import com.landawn.abacus.annotation.Entity;
import com.landawn.abacus.annotation.Id;
import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.JsonXmlConfig;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.JsonXmlField.Direction;
import com.landawn.abacus.annotation.ReadOnly;
import com.landawn.abacus.annotation.ReadOnlyId;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.annotation.Table;
import com.landawn.abacus.annotation.Transient;
import com.landawn.abacus.annotation.Type.Scope;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.type.BeanType;
import com.landawn.abacus.type.ObjectType;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.type.TypeFactory;
import com.landawn.abacus.util.Beans;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.ConcurrentCacheMap;
import com.landawn.abacus.util.Dates;
import com.landawn.abacus.util.EnumType;
import com.landawn.abacus.util.EscapeUtil;
import com.landawn.abacus.util.ExceptionUtil;
import com.landawn.abacus.util.ImmutableList;
import com.landawn.abacus.util.ImmutableMap;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.NamingPolicy;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.SK;
import com.landawn.abacus.util.Splitter;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.TypeAttrParser;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;

/**
 * Utility class for parser-related operations, providing methods for handling
 * bean metadata, property information, and serialization/deserialization configurations.
 *
 * <p>This class is marked as {@code @Internal} and is not intended for direct use
 * by application code. It provides low-level utilities for the parser framework.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Get bean metadata
 * BeanInfo beanInfo = ParserUtil.getBeanInfo(MyBean.class);
 * List<PropInfo> properties = beanInfo.propInfoList;
 *
 * // Access property information
 * PropInfo nameProp = beanInfo.getPropInfo("name");
 * Object value = nameProp.getPropValue(myBeanInstance);
 * }</pre>
 *
 * @see BeanInfo
 * @see PropInfo
 */
@Internal
@SuppressWarnings({ "java:S1192", "java:S1942", "java:S2143" })
public final class ParserUtil {

    static final Logger logger = LoggerFactory.getLogger(ParserUtil.class);

    static final char[] NULL_CHAR_ARRAY = "null".toCharArray();

    // private static final PropInfo PROP_INFO_MASK = new PropInfo("PROP_INFO_MASK");

    private static final char PROP_NAME_SEPARATOR = '.';

    // Shared, stateless splitter for nested property paths (e.g. "address.city"); reused to avoid per-call allocation.
    private static final Splitter PROP_NAME_SPLITTER = Splitter.with(PROP_NAME_SEPARATOR);

    // Conventional JavaBean accessor prefixes.
    private static final String GET = "get";

    private static final String SET = "set";

    private static final String IS = "is";

    private static final String HAS = "has";

    private static final Set<Class<?>> idTypeSet = N.asSet(int.class, Integer.class, long.class, Long.class, String.class, Timestamp.class, UUID.class);

    @SuppressWarnings("deprecation")
    private static final int POOL_SIZE = InternalUtil.POOL_SIZE;

    private static final int defaultNameIndex = NamingPolicy.CAMEL_CASE.ordinal();

    // Cached once: NamingPolicy.values() clones its backing array on every call, and name tags are built per property.
    private static final NamingPolicy[] NAMING_POLICIES = NamingPolicy.values();

    private static final PropInfo[] EMPTY_PROP_INFOS = new PropInfo[0];

    // Bean metadata cache, keyed by the complete reflective type.
    private static final Map<java.lang.reflect.Type, BeanInfo> beanInfoPool = new ConcurrentCacheMap<>(POOL_SIZE);

    // Monotonic epoch incremented on refreshBeanPropInfo (guarded by beanInfoPool) so an unlocked build
    // that started before a refresh never republishes stale metadata into beanInfoPool.
    private static long beanInfoPoolEpoch = 0;

    // Upper bound of beanInfoPool; see the eviction in getBeanInfo(Class, Type) for the victim choice and its effect.
    private static final int MAX_BEAN_INFO_POOL_SIZE = POOL_SIZE * 8;

    /**
     * The point past which a {@link BeanInfo}'s lookup-time caches ({@code fuzzyPropInfoMap} hits, the
     * negative cache of unknown names and {@code propInfoQueueMap}) stop accepting new entries.
     *
     * <p>Those caches are keyed by caller-supplied strings (JSON keys, XML element names, map keys), so without
     * a cap a stream of documents with distinct unknown names grows them for the lifetime of the JVM (the
     * {@code BeanInfo} itself is pooled forever). Skipping an insert only costs a recomputation on the next
     * lookup and changes no result. Same precedent as {@code Beans.MAX_CACHED_NAMES}.</p>
     */
    private static final int MAX_CACHED_PROP_NAMES = POOL_SIZE * 2;

    /**
     * Maximum property-name length eligible for {@link BeanInfo}'s lookup-time memoization caches
     * ({@code fuzzyPropInfoMap}, {@code missedPropNames}, and {@code propInfoQueueMap}) as well as its
     * length-indexed single-property fast table ({@code propInfoArray}).
     *
     * <p>A count limit alone could retain arbitrarily large ignored JSON keys for the lifetime of a pooled
     * {@code BeanInfo}. Names longer than this threshold bypass memoization and {@code propInfoArray} (falling
     * back to {@code propInfoMap} / {@code sortedPropInfos}), so declared names and lookup results are unchanged.</p>
     */
    private static final int MAX_CACHED_PROP_NAME_LENGTH = 256;

    private ParserUtil() {
        // Singleton.
    }

    /**
     * Determines whether a field should be serialized to JSON or XML based on its modifiers and annotations.
     *
     * <p>A field is considered serializable if it is not static and not explicitly marked as ignored
     * through various annotation mechanisms including {@code @JsonXmlField(ignore=true)},
     * {@code @JSONField(serialize=false)}, or {@code @JsonIgnore}. It is also excluded when its name
     * equals, or matches as a regular expression, one of {@code JsonXmlConfig.ignoredFields()}.</p>
     *
     * <p>A {@code null} field is reported as serializable: this overload knows the property only through its
     * field, so it cannot apply {@code ignoredFields} to a method-only property. Bean introspection uses
     * {@link #isJsonXmlSerializable(String, Field, JsonXmlConfig)}, which matches by property name and
     * therefore also honours {@code ignoredFields} for getter-only (computed) properties.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field field = MyBean.class.getDeclaredField("name");
     * JsonXmlConfig config = MyBean.class.getAnnotation(JsonXmlConfig.class);
     * boolean canSerialize = ParserUtil.isJsonXmlSerializable(field, config);
     * }</pre>
     *
     * @param field the field to check for serializability
     * @param jsonXmlConfig the JSON/XML configuration that may contain ignored field patterns
     * @return {@code true} if the field should be serialized, {@code false} otherwise
     * @throws PatternSyntaxException if an entry of {@code jsonXmlConfig.ignoredFields()} that is not equal to the field name is not a
     *         valid regular expression
     */
    static boolean isJsonXmlSerializable(final Field field, final JsonXmlConfig jsonXmlConfig) throws PatternSyntaxException {
        return isJsonXmlSerializable(field == null ? null : field.getName(), field, jsonXmlConfig);
    }

    /**
     * Determines whether a property should be serialized to JSON or XML based on its name, its backing field's
     * modifiers and annotations, and the class-level {@code JsonXmlConfig}.
     *
     * <p>A field-backed property is excluded when the field is static or explicitly marked as ignored through
     * {@code @JsonXmlField(ignore=true)}, {@code @JSONField(serialize=false)} or {@code @JsonIgnore}. Any
     * property, field-backed or not, is excluded when {@code propName} (or, for a field-backed property whose
     * field is named differently, the field name) equals or matches as a regular expression one of
     * {@code JsonXmlConfig.ignoredFields()}. That is what lets {@code ignoredFields} drop a getter-only
     * computed property such as {@code getFullName()}, the "computed values" use case the annotation
     * documents.</p>
     *
     * @param propName the property name; {@code null} when unknown, in which case only the field is consulted
     * @param field the backing field, or {@code null} for a method-only property
     * @param jsonXmlConfig the JSON/XML configuration that may contain ignored field patterns
     * @return {@code true} if the property should be serialized, {@code false} otherwise
     * @throws PatternSyntaxException if an entry of {@code jsonXmlConfig.ignoredFields()} that is not equal to the property (or field)
     *         name is not a valid regular expression
     */
    static boolean isJsonXmlSerializable(final String propName, final Field field, final JsonXmlConfig jsonXmlConfig) throws PatternSyntaxException {
        return isJsonXmlSerializable(propName, field, jsonXmlConfig, null);
    }

    private static boolean isJsonXmlSerializable(final String propName, final Field field, final JsonXmlConfig jsonXmlConfig,
            final Map<String, Pattern> ignoredFieldPatterns) throws PatternSyntaxException {
        if (field != null) {
            if (Modifier.isStatic(field.getModifiers())
                    || (field.isAnnotationPresent(JsonXmlField.class) && field.getAnnotation(JsonXmlField.class).ignore())) {
                return false;
            }

            try {
                if (field.isAnnotationPresent(com.alibaba.fastjson2.annotation.JSONField.class)
                        && !field.getAnnotation(com.alibaba.fastjson2.annotation.JSONField.class).serialize()) {
                    return false;
                }
            } catch (final Throwable e) { // NOSONAR
                // ignore
            }

            try {
                if (field.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonIgnore.class)
                        && field.getAnnotation(com.fasterxml.jackson.annotation.JsonIgnore.class).value()) {
                    return false;
                }
            } catch (final Throwable e) { // NOSONAR
                // ignore
            }
        }

        if (jsonXmlConfig != null && N.notEmpty(jsonXmlConfig.ignoredFields())) {
            // Match the PROPERTY name so a getter-only property can be ignored; keep matching the field name
            // too so an existing config that lists a differently-named backing field keeps working.
            final String fieldName = field == null || field.getName().equals(propName) ? null : field.getName();

            for (final String ignoreFieldName : jsonXmlConfig.ignoredFields()) {
                if (isIgnoredName(propName, ignoreFieldName, ignoredFieldPatterns) || isIgnoredName(fieldName, ignoreFieldName, ignoredFieldPatterns)) {
                    return false;
                }
            }
        }

        return true;
    }

    private static boolean isIgnoredName(final String name, final String ignoreFieldName, final Map<String, Pattern> ignoredFieldPatterns) {
        // Compile only after literal equality fails: an exact name can legally contain regex metacharacters.
        return name != null && (name.equals(ignoreFieldName) || (ignoredFieldPatterns == null ? name.matches(ignoreFieldName)
                : ignoredFieldPatterns.computeIfAbsent(ignoreFieldName, Pattern::compile).matcher(name).matches()));
    }

    /**
     * Retrieves the date format pattern for a field based on annotations and configuration.
     *
     * <p>The method checks for date format patterns in the following order:</p>
     * <ol>
     *   <li>{@code @JsonXmlField(dateFormat="...")}</li>
     *   <li>{@code @JSONField(format="...")}</li>
     *   <li>{@code @JsonFormat(pattern="...")}</li>
     *   <li>Global date format from {@code JsonXmlConfig}</li>
     * </ol>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field dateField = MyBean.class.getDeclaredField("createdDate");
     * JsonXmlConfig config = MyBean.class.getAnnotation(JsonXmlConfig.class);
     * String format = ParserUtil.getDateFormat(dateField, config);
     * // Returns "yyyy-MM-dd" if specified in annotations
     * }</pre>
     *
     * @param field the field to check for date format annotations
     * @param jsonXmlConfig the configuration that may contain a default date format
     * @return the date format pattern, or {@code null} if none is specified
     */
    static String getDateFormat(final Field field, final JsonXmlConfig jsonXmlConfig) {
        if (field != null) {
            if (field.isAnnotationPresent(JsonXmlField.class) && Strings.isNotEmpty(field.getAnnotation(JsonXmlField.class).dateFormat())) {
                return field.getAnnotation(JsonXmlField.class).dateFormat();
            }

            try {
                if (field.isAnnotationPresent(com.alibaba.fastjson2.annotation.JSONField.class)
                        && Strings.isNotEmpty(field.getAnnotation(com.alibaba.fastjson2.annotation.JSONField.class).format())) {
                    return field.getAnnotation(com.alibaba.fastjson2.annotation.JSONField.class).format();
                }
            } catch (final Throwable e) { // NOSONAR
                // ignore
            }

            try {
                if (field.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonFormat.class)
                        && Strings.isNotEmpty(field.getAnnotation(com.fasterxml.jackson.annotation.JsonFormat.class).pattern())) {
                    return field.getAnnotation(com.fasterxml.jackson.annotation.JsonFormat.class).pattern();
                }
            } catch (final Throwable e) { // NOSONAR
                // ignore
            }
        }

        if (jsonXmlConfig != null && Strings.isNotEmpty(jsonXmlConfig.dateFormat())) {
            return jsonXmlConfig.dateFormat();
        }

        return null;
    }

    /**
     * Retrieves the time zone for a field based on annotations and configuration.
     *
     * <p>The method checks for time zone settings in the following order:</p>
     * <ol>
     *   <li>{@code @JsonXmlField(timeZone="...")}</li>
     *   <li>{@code @JsonFormat(timezone="...")}, excluding its {@code ##default} sentinel</li>
     *   <li>Global time zone from {@code JsonXmlConfig}</li>
     * </ol>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field timestampField = MyBean.class.getDeclaredField("timestamp");
     * JsonXmlConfig config = MyBean.class.getAnnotation(JsonXmlConfig.class);
     * String timeZone = ParserUtil.getTimeZone(timestampField, config);
     * // Returns "UTC" if specified in annotations
     * }</pre>
     *
     * @param field the field to check for time zone annotations
     * @param jsonXmlConfig the configuration that may contain a default time zone
     * @return the time zone identifier, or {@code null} if none is specified
     */
    static String getTimeZone(final Field field, final JsonXmlConfig jsonXmlConfig) {
        if (field != null) {
            if (field.isAnnotationPresent(JsonXmlField.class) && Strings.isNotEmpty(field.getAnnotation(JsonXmlField.class).timeZone())) {
                return field.getAnnotation(JsonXmlField.class).timeZone();
            }

            try {
                if (field.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonFormat.class)) {
                    final String timeZone = field.getAnnotation(com.fasterxml.jackson.annotation.JsonFormat.class).timezone();

                    // Jackson's sentinel leaves the context default unspecified; treating it as a zone ID silently selects GMT.
                    if (Strings.isNotEmpty(timeZone) && !com.fasterxml.jackson.annotation.JsonFormat.DEFAULT_TIMEZONE.equals(timeZone)) {
                        return timeZone;
                    }
                }
            } catch (final Throwable e) { // NOSONAR
                // ignore
            }
        }

        if (jsonXmlConfig != null && Strings.isNotEmpty(jsonXmlConfig.timeZone())) {
            return jsonXmlConfig.timeZone();
        }

        return null;
    }

    /**
     * Retrieves the number format pattern for a field based on annotations and configuration.
     *
     * <p>The method checks for number format patterns in the following order:</p>
     * <ol>
     *   <li>{@code @JsonXmlField(numberFormat="...")}</li>
     *   <li>Global number format from {@code JsonXmlConfig}</li>
     * </ol>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field priceField = MyBean.class.getDeclaredField("price");
     * JsonXmlConfig config = MyBean.class.getAnnotation(JsonXmlConfig.class);
     * String format = ParserUtil.getNumberFormat(priceField, config);
     * // Returns "#,##0.00" if specified in annotations
     * }</pre>
     *
     * @param field the field to check for number format annotations
     * @param jsonXmlConfig the configuration that may contain a default number format
     * @return the number format pattern, or {@code null} if none is specified
     */
    static String getNumberFormat(final Field field, final JsonXmlConfig jsonXmlConfig) {
        if ((field != null) && (field.isAnnotationPresent(JsonXmlField.class) && Strings.isNotEmpty(field.getAnnotation(JsonXmlField.class).numberFormat()))) {
            return field.getAnnotation(JsonXmlField.class).numberFormat();
        }

        if (jsonXmlConfig != null && Strings.isNotEmpty(jsonXmlConfig.numberFormat())) {
            return jsonXmlConfig.numberFormat();
        }

        return null;
    }

    /**
     * Determines how enum values should be serialized for a field.
     *
     * <p>The method checks for enumeration settings in the following order:</p>
     * <ol>
     *   <li>{@code @JsonXmlField(enumerated=...)}</li>
     *   <li>Global enumeration setting from {@code JsonXmlConfig}</li>
     *   <li>Default to {@code EnumType.NAME}</li>
     * </ol>
     *
     * <p>The field-level value is only taken into account when it differs from {@code EnumType.NAME}:
     * the annotation attribute always has a value, so a field annotated only for some other attribute
     * would otherwise silently override the class-level {@code @JsonXmlConfig(enumerated = ...)} setting.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field statusField = MyBean.class.getDeclaredField("status");
     * JsonXmlConfig config = MyBean.class.getAnnotation(JsonXmlConfig.class);
     * EnumType enumType = ParserUtil.getEnumerated(statusField, config);
     * // Returns EnumType.ORDINAL if specified in annotations
     * }</pre>
     *
     * @param field the field to check for enumeration annotations
     * @param jsonXmlConfig the configuration that may contain a default enumeration setting
     * @return the enumeration strategy, never {@code null} (defaults to {@code EnumType.NAME})
     */
    static EnumType getEnumerated(final Field field, final JsonXmlConfig jsonXmlConfig) {
        // Annotation methods never return null, so compare against the NAME default to detect an unset
        // field-level value; otherwise a field annotated for any other attribute (e.g. name) would always
        // report NAME and silently override the class-level @JsonXmlConfig(enumerated = ...) setting.
        if ((field != null) && field.isAnnotationPresent(JsonXmlField.class) && field.getAnnotation(JsonXmlField.class).enumerated() != EnumType.NAME) {
            return field.getAnnotation(JsonXmlField.class).enumerated();
        }

        if (jsonXmlConfig != null && jsonXmlConfig.enumerated() != null) {
            return jsonXmlConfig.enumerated();
        }

        return EnumType.NAME;
    }

    /**
     * Determines whether a field's value should be serialized as raw JSON.
     *
     * <p>A field is considered a raw JSON value if it's annotated with:</p>
     * <ul>
     *   <li>{@code @JsonXmlField(isJsonRawValue=true)}</li>
     *   <li>{@code @JsonRawValue}</li>
     *   <li>{@code @JSONField(jsonDirect=true)}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field jsonField = MyBean.class.getDeclaredField("rawJson");
     * boolean isRaw = ParserUtil.isJsonRawValue(jsonField);
     * // Returns true if field has @JsonRawValue annotation
     * }</pre>
     *
     * @param field the field to check for raw JSON value annotations
     * @return {@code true} if the field should be serialized as raw JSON, {@code false} otherwise
     */
    static boolean isJsonRawValue(final Field field) {
        boolean isJsonRawValue = false;

        if (field != null && field.isAnnotationPresent(JsonXmlField.class)) {
            isJsonRawValue = field.getAnnotation(JsonXmlField.class).isJsonRawValue();
        }

        if (!isJsonRawValue) {
            try {
                if (field != null && field.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonRawValue.class)
                        && field.getAnnotation(com.fasterxml.jackson.annotation.JsonRawValue.class).value()) {
                    isJsonRawValue = true;
                }
            } catch (final Throwable e) { // NOSONAR
                // ignore.
            }
        }

        if (!isJsonRawValue) {
            try {
                if (field != null && field.isAnnotationPresent(com.alibaba.fastjson2.annotation.JSONField.class)
                        && field.getAnnotation(com.alibaba.fastjson2.annotation.JSONField.class).jsonDirect()) {
                    isJsonRawValue = true;
                }
            } catch (final Throwable e) { // NOSONAR
                // ignore.
            }
        }

        //    if (isJsonRawValue && !CharSequence.class.isAssignableFrom(field.getType())) {
        //        throw new IllegalArgumentException("'isJsonRawValue' can only be applied to CharSequence type field");
        //    }

        return isJsonRawValue;
    }

    /**
     * Generates JSON name tags for all naming policies for a given name.
     *
     * <p>This method creates an array of {@code JsonNameTag} objects, one for each
     * {@code NamingPolicy}, containing the converted name according to that policy.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonNameTag[] tags = ParserUtil.getJsonNameTags("firstName");
     * // tags[0].name holds "firstName"  (NamingPolicy.CAMEL_CASE)
     * // tags[1].name holds "FirstName"  (NamingPolicy.UPPER_CAMEL_CASE)
     * // tags[2].name holds "first_name" (NamingPolicy.SNAKE_CASE)
     * }</pre>
     *
     * @param name the original name to convert
     * @return an array of JSON name tags, indexed by {@link NamingPolicy#ordinal()}
     */
    static JsonNameTag[] getJsonNameTags(final String name) {
        final NamingPolicy[] namingPolicies = NAMING_POLICIES;
        final String[] names = new String[namingPolicies.length];

        for (int i = 0, len = namingPolicies.length; i < len; i++) {
            names[i] = convertName(name, namingPolicies[i]);
        }

        return buildJsonNameTags(names);
    }

    /**
     * Generates XML name tags for all naming policies for a given name.
     *
     * <p>This method creates an array of {@code XmlNameTag} objects, one for each
     * {@code NamingPolicy}, containing the converted name, type name, and bean flag.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * XmlNameTag[] tags = ParserUtil.getXmlNameTags("firstName", "string", false);
     * // tags[0].namedStart holds "<firstName>"  (NamingPolicy.CAMEL_CASE)
     * // tags[2].namedStart holds "<first_name>" (NamingPolicy.SNAKE_CASE)
     * }</pre>
     *
     * @param name the original name to convert
     * @param typeName the type name for XML serialization
     * @param isBean whether this represents a bean type
     * @return an array of XML name tags, indexed by {@link NamingPolicy#ordinal()}
     */
    static XmlNameTag[] getXmlNameTags(final String name, final String typeName, final boolean isBean) {
        final NamingPolicy[] namingPolicies = NAMING_POLICIES;
        final String[] names = new String[namingPolicies.length];

        for (int i = 0, len = namingPolicies.length; i < len; i++) {
            names[i] = convertName(name, namingPolicies[i]);
        }

        return buildXmlNameTags(names, typeName, isBean);
    }

    /**
     * Generates JSON name tags for a property field considering custom naming annotations.
     *
     * <p>This method checks for custom field names from various annotations including
     * {@code @JsonXmlField}, {@code @JSONField}, and {@code @JsonProperty}. If a custom
     * name is found, it's used for all naming policies; otherwise, standard conversion applies.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field field = MyBean.class.getDeclaredField("firstName");
     * JsonNameTag[] tags = ParserUtil.getJsonNameTags("firstName", field);
     * // If field has @JsonProperty("first_name"), all tags will use "first_name"
     * }</pre>
     *
     * @param propName the property name
     * @param field the field to check for naming annotations
     * @return an array of JSON name tags, indexed by {@link NamingPolicy#ordinal()}; every entry holds the
     *         custom name when one is configured, otherwise the policy-converted property name
     * @throws IllegalArgumentException if the custom name contains leading/trailing whitespace.
     */
    static JsonNameTag[] getJsonNameTags(final String propName, final Field field) throws IllegalArgumentException {
        final String jsonXmlFieldName = getCustomFieldName(field);

        final NamingPolicy[] namingPolicies = NAMING_POLICIES;
        final String[] names = new String[namingPolicies.length];
        final boolean hasCustomName = Strings.isNotEmpty(jsonXmlFieldName);

        for (int i = 0, len = namingPolicies.length; i < len; i++) {
            names[i] = hasCustomName ? jsonXmlFieldName : convertName(propName, namingPolicies[i]);
        }

        return buildJsonNameTags(names);
    }

    /**
     * Resolves the custom JSON/XML field name for a property from naming annotations.
     *
     * <p>Checks {@code @JsonXmlField(name=...)}, then {@code @JSONField(name=...)}, then
     * {@code @JsonProperty(value=...)}, returning the first non-empty value found.</p>
     *
     * @param field the field to inspect (may be {@code null})
     * @return the custom field name, or {@code null} if none is specified
     * @throws IllegalArgumentException if the custom name contains leading/trailing whitespace.
     */
    private static String getCustomFieldName(final Field field) throws IllegalArgumentException {
        String jsonXmlFieldName = null;

        if (field != null) {
            if (field.isAnnotationPresent(JsonXmlField.class) && Strings.isNotEmpty(field.getAnnotation(JsonXmlField.class).name())) {
                jsonXmlFieldName = field.getAnnotation(JsonXmlField.class).name();
            } else {
                if (Strings.isEmpty(jsonXmlFieldName)) {
                    try {
                        if (field.isAnnotationPresent(com.alibaba.fastjson2.annotation.JSONField.class)
                                && Strings.isNotEmpty(field.getAnnotation(com.alibaba.fastjson2.annotation.JSONField.class).name())) {
                            jsonXmlFieldName = field.getAnnotation(com.alibaba.fastjson2.annotation.JSONField.class).name();
                        }
                    } catch (final Throwable e) { // NOSONAR
                        // ignore
                    }
                }

                if (Strings.isEmpty(jsonXmlFieldName)) {
                    try {
                        if (field.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonProperty.class)
                                && Strings.isNotEmpty(field.getAnnotation(com.fasterxml.jackson.annotation.JsonProperty.class).value())) {
                            jsonXmlFieldName = field.getAnnotation(com.fasterxml.jackson.annotation.JsonProperty.class).value();
                        }
                    } catch (final Throwable e) { // NOSONAR
                        // ignore
                    }
                }
            }
        }

        if (Strings.isNotEmpty(jsonXmlFieldName) && !jsonXmlFieldName.equals(Strings.strip(jsonXmlFieldName))) {
            throw new IllegalArgumentException(
                    "JsonXmlFieldName name: \"" + jsonXmlFieldName + "\" must not start or end with any whitespace for field: " + field);
        }

        return jsonXmlFieldName;
    }

    /**
     * Generates XML name tags for a property field considering custom naming annotations.
     *
     * <p>Similar to {@link #getJsonNameTags(String, Field)} but includes XML-specific
     * information such as type name and bean flag.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field field = MyBean.class.getDeclaredField("firstName");
     * XmlNameTag[] tags = ParserUtil.getXmlNameTags("firstName", field, "string", false);
     * }</pre>
     *
     * @param propName the property name
     * @param field the field to check for naming annotations
     * @param typeName the type name for XML serialization
     * @param isBean whether this represents a bean type
     * @return an array of XML name tags, indexed by {@link NamingPolicy#ordinal()}; every entry holds the
     *         custom name when one is configured, otherwise the policy-converted property name
     * @throws IllegalArgumentException if the custom name contains leading/trailing whitespace.
     */
    static XmlNameTag[] getXmlNameTags(final String propName, final Field field, final String typeName, final boolean isBean) throws IllegalArgumentException {
        final String jsonXmlFieldName = getCustomFieldName(field);

        final NamingPolicy[] namingPolicies = NAMING_POLICIES;
        final String[] names = new String[namingPolicies.length];
        final boolean hasCustomName = Strings.isNotEmpty(jsonXmlFieldName);

        for (int i = 0, len = namingPolicies.length; i < len; i++) {
            names[i] = hasCustomName ? jsonXmlFieldName : convertName(propName, namingPolicies[i]);
        }

        return buildXmlNameTags(names, typeName, isBean);
    }

    /**
     * Retrieves the aliases for a field from various annotation sources.
     *
     * <p>This method checks for aliases from the following annotations:</p>
     * <ul>
     *   <li>{@code @JsonXmlField(aliases={...})}</li>
     *   <li>{@code @JSONField(alternateNames={...})}</li>
     *   <li>{@code @JsonAlias(value={...})}</li>
     * </ul>
     *
     * <p>The field's own name is automatically removed from the alias list if present.</p>
     *
     * <p>An alias is an <i>explicit</i> binding, and {@link BeanInfo} registers it before the naming-policy
     * spellings it derives from the property names, in one pass over all properties. So the outcome does not
     * depend on the order the fields are declared in, and an alias wins over another property's derived
     * spelling: {@code @JsonXmlField(aliases = {"first_name"}) String surname} claims {@code "first_name"}
     * even when the bean also declares {@code firstName}, whose SNAKE_CASE spelling that is. An alias that
     * collides with another property's <i>own</i> name, {@code @Column} name or alias is rejected with an
     * {@link IllegalArgumentException} when the {@code BeanInfo} is built, again in every declaration order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Field field = MyBean.class.getDeclaredField("firstName");
     * String[] aliases = ParserUtil.getAliases(field);
     * // Returns ["first_name", "fname"] if specified in annotations
     * }</pre>
     *
     * @param field the field to check for alias annotations
     * @return an array of aliases, or {@code null} if none is defined. The array is empty when the only
     *         declared alias was the field's own name, which is always removed
     */
    static String[] getAliases(final Field field) {
        String[] alias = null;

        if (field != null) {
            if (field.isAnnotationPresent(JsonXmlField.class) && N.notEmpty(field.getAnnotation(JsonXmlField.class).aliases())) {
                alias = field.getAnnotation(JsonXmlField.class).aliases();
            } else {
                if (N.isEmpty(alias)) {
                    try {
                        if (field.isAnnotationPresent(com.alibaba.fastjson2.annotation.JSONField.class)
                                && N.notEmpty(field.getAnnotation(com.alibaba.fastjson2.annotation.JSONField.class).alternateNames())) {
                            alias = field.getAnnotation(com.alibaba.fastjson2.annotation.JSONField.class).alternateNames();
                        }
                    } catch (final Throwable e) { // NOSONAR
                        // ignore
                    }
                }

                if (N.isEmpty(alias)) {
                    try {
                        if (field.isAnnotationPresent(com.fasterxml.jackson.annotation.JsonAlias.class)
                                && N.notEmpty(field.getAnnotation(com.fasterxml.jackson.annotation.JsonAlias.class).value())) {
                            alias = field.getAnnotation(com.fasterxml.jackson.annotation.JsonAlias.class).value();
                        }
                    } catch (final Throwable e) { // NOSONAR
                        // ignore
                    }
                }
            }
        }

        //noinspection ConstantValue
        if (N.notEmpty(alias) && field != null) {
            alias = N.removeAllOccurrences(alias, field.getName());
        }

        return alias;
    }

    /**
     * Builds one {@link JsonNameTag} per naming policy from the already-resolved per-policy names,
     * sharing a single tag instance whenever two policies resolve to the same name.
     *
     * <p>Many properties resolve to the same name under several policies (e.g. {@code "id"} is
     * identical for camel/snake/kebab/no-change, and an annotation-supplied name is identical for
     * all policies). Since {@link JsonNameTag} is immutable and the returned array is only ever
     * indexed by {@link NamingPolicy#ordinal()} and read, sharing instances is behavior-preserving
     * and avoids allocating duplicate tags and their backing {@code char[]} arrays.</p>
     *
     * @param names the converted name for each naming policy, indexed by ordinal
     * @return the name tags, indexed by naming-policy ordinal
     */
    private static JsonNameTag[] buildJsonNameTags(final String[] names) {
        final int len = names.length;
        final JsonNameTag[] result = new JsonNameTag[len];

        for (int i = 0; i < len; i++) {
            JsonNameTag tag = null;

            for (int j = 0; j < i; j++) {
                if (names[j].equals(names[i])) {
                    tag = result[j];
                    break;
                }
            }

            result[i] = tag != null ? tag : new JsonNameTag(names[i]);
        }

        return result;
    }

    /**
     * Builds one {@link XmlNameTag} per naming policy from the already-resolved per-policy names,
     * sharing a single tag instance whenever two policies resolve to the same name. See
     * {@link #buildJsonNameTags(String[])} for the rationale. Within a single call {@code typeName}
     * and {@code isBean} are constant, so equal names yield identical tags.
     *
     * @param names the converted name for each naming policy, indexed by ordinal
     * @param typeName the type name for XML serialization
     * @param isBean whether this represents a bean type
     * @return the name tags, indexed by naming-policy ordinal
     */
    private static XmlNameTag[] buildXmlNameTags(final String[] names, final String typeName, final boolean isBean) {
        final int len = names.length;
        final XmlNameTag[] result = new XmlNameTag[len];

        for (int i = 0; i < len; i++) {
            XmlNameTag tag = null;

            for (int j = 0; j < i; j++) {
                if (names[j].equals(names[i])) {
                    tag = result[j];
                    break;
                }
            }

            result[i] = tag != null ? tag : new XmlNameTag(names[i], typeName, isBean);
        }

        return result;
    }

    /**
     * Converts a name according to the specified naming policy.
     *
     * <p>Special handling is provided for names starting with underscore when using
     * {@code UPPER_CAMEL_CASE} policy.</p>
     *
     * @param name the name to convert
     * @param namingPolicy the naming policy to apply
     * @return the converted name
     */
    private static String convertName(final String name, final NamingPolicy namingPolicy) {
        return namingPolicy == null || namingPolicy == NamingPolicy.NO_CHANGE || namingPolicy == NamingPolicy.CAMEL_CASE ? name
                : ((namingPolicy == NamingPolicy.UPPER_CAMEL_CASE && name.startsWith("_")) ? "_" + namingPolicy.convert(name.substring(1))
                        : namingPolicy.convert(name));
    }

    /**
     * Calculates the hash code for a character array.
     *
     * <p>The hash code is computed using the standard Java hash algorithm:
     * {@code result = 31 * result + element} for each character.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = "hello".toCharArray();
     * int hash = ParserUtil.hashCode(chars);
     * }</pre>
     *
     * @param a the character array
     * @return the hash code value
     */
    static int hashCode(final char[] a) {
        int result = 1;

        for (final char e : a) {
            result = 31 * result + e;
        }

        return result;
    }

    /**
     * Calculates the hash code for a portion of a character array.
     *
     * <p>This method computes the hash code for the specified range within the array,
     * useful for substring operations without creating new arrays.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] chars = "hello world".toCharArray();
     * int hash = ParserUtil.hashCode(chars, 0, 5);   // hash is computed for "hello"
     * }</pre>
     *
     * @param a the character array
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return the hash code value for the specified range
     */
    static int hashCode(final char[] a, final int fromIndex, final int toIndex) {
        return N.hashCode(a, fromIndex, toIndex);
    }

    /**
     * Retrieves or creates a {@link BeanInfo} instance for the specified java type.
     *
     * <p>This method maintains a cache of BeanInfo instances to improve performance.
     * The BeanInfo contains metadata about the class including property information,
     * annotations, and type details. Property types retain resolved arguments from generic
     * superclasses and their parameterized owners, including reordered owner arguments.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BeanInfo beanInfo = ParserUtil.getBeanInfo(MyBean.class);
     * List<PropInfo> properties = beanInfo.propInfoList;
     * }</pre>
     *
     * @param beanType the java type of the bean class to get information for: a {@link Class}, or a
     *        {@link ParameterizedType} whose raw type is a {@code Class}
     * @return a BeanInfo instance containing metadata about the class
     * @throws IllegalArgumentException if {@code beanType} is {@code null}, is neither a {@code Class} nor a
     *         {@code ParameterizedType} with a {@code Class} raw type (for example a {@code TypeVariable},
     *         {@code WildcardType} or {@code GenericArrayType}), or is not a bean class (including any
     *         {@link Throwable} subclass), or its metadata is invalid when its {@code BeanInfo} is first built
     *         (conflicting aliases; a custom, type, column or table name with surrounding whitespace; an empty
     *         {@code @Id}/{@code @ReadOnlyId} value list; an invalid date or number format pattern or
     *         {@code ignoredFields} regular expression; or a declared exposure on a transient or non-serializable
     *         field).
     * @throws UnsupportedOperationException if, when the {@code BeanInfo} is first built, a {@code java.time.LocalDate} or
     *         {@code java.time.LocalTime} property is annotated with the {@code "long"} date format
     * @see BeanInfo
     */
    public static BeanInfo getBeanInfo(final java.lang.reflect.Type beanType) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(beanType, cs.beanType);

        final Class<?> beanClass;

        if (beanType instanceof ParameterizedType pt && pt.getRawType() instanceof Class cls) {
            beanClass = cls;
        } else if (beanType instanceof Class cls) {
            beanClass = cls;
        } else {
            throw new IllegalArgumentException("Unsupported bean type: " + beanType + " (" + beanType.getClass().getName()
                    + "); expected a Class or a ParameterizedType whose raw type is a Class");
        }

        return getBeanInfo(beanClass, beanType);
    }

    /**
     * Retrieves or creates a {@link BeanInfo} instance for the specified class.
     *
     * <p>This method maintains a cache of BeanInfo instances to improve performance.
     * The BeanInfo contains metadata about the class including property information,
     * annotations, and type details.</p>
     *
     * <p>The cache is bounded. Repeated calls normally return the same instance, but once the cache is full an
     * arbitrary entry is evicted for each newly built one, and an evicted class gets a new, equivalent
     * {@code BeanInfo} on its next lookup. Do not rely on instance identity across calls.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BeanInfo beanInfo = ParserUtil.getBeanInfo(MyBean.class);
     * List<PropInfo> properties = beanInfo.propInfoList;
     * }</pre>
     *
     * @param beanClass the class to get bean information for
     * @return a BeanInfo instance containing metadata about the class
     * @throws IllegalArgumentException if {@code beanClass} is {@code null} or is not a bean class (including any
     *         {@link Throwable} subclass), or its metadata is invalid when its {@code BeanInfo} is first built
     *         (conflicting aliases; a custom, type, column or table name with surrounding whitespace; an empty
     *         {@code @Id}/{@code @ReadOnlyId} value list; an invalid date or number format pattern or
     *         {@code ignoredFields} regular expression; or a declared exposure on a transient or non-serializable
     *         field).
     * @throws UnsupportedOperationException if, when the {@code BeanInfo} is first built, a {@code java.time.LocalDate} or
     *         {@code java.time.LocalTime} property is annotated with the {@code "long"} date format
     * @see BeanInfo
     */
    public static BeanInfo getBeanInfo(final Class<?> beanClass) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(beanClass, cs.beanClass);

        return getBeanInfo(beanClass, beanClass);
    }

    /**
     * @throws IllegalArgumentException if the class is not a bean class (including any {@link Throwable} subclass), or its property
     *         metadata contains conflicting aliases, invalid names, or incompatible field exposure
     * @throws UnsupportedOperationException if a {@code LocalDate} or {@code LocalTime} property uses the {@code "long"} date format
     */
    private static BeanInfo getBeanInfo(final Class<?> beanClass, java.lang.reflect.Type javaType)
            throws IllegalArgumentException, UnsupportedOperationException {
        Beans.checkBeanClass(beanClass);

        BeanInfo beanInfo = beanInfoPool.get(javaType);

        if (beanInfo == null) {
            final long epoch;
            synchronized (beanInfoPool) {
                beanInfo = beanInfoPool.get(javaType);

                if (beanInfo != null) {
                    return beanInfo;
                }

                epoch = beanInfoPoolEpoch;
            }

            // Build BeanInfo outside the global pool monitor: BeanInfo instantiation runs user <clinit>/constructors,
            // which may call back into getBeanInfo for another class and deadlock with JVM class-init locks.
            final BeanInfo created = new BeanInfo(beanClass, javaType);

            synchronized (beanInfoPool) {
                beanInfo = beanInfoPool.get(javaType);

                if (beanInfo == null) {
                    beanInfo = created;

                    if (epoch == beanInfoPoolEpoch) {
                        // The pool used to grow without limit: keys are complete reflective types, so every distinct
                        // parameterization (Box<String>, Box<List<Integer>>, ...) built from input-driven type names adds
                        // an entry that is never released. It is now capped at MAX_BEAN_INFO_POOL_SIZE entries. When
                        // full, one entry is dropped before the new one is added; the victim is simply the first key the
                        // map's iterator yields (hash-bucket order: arbitrary, neither oldest nor least used), which keeps
                        // eviction O(1) without usage tracking. Consequence: an evicted type gets a NEW BeanInfo (and new
                        // PropInfo/accessors) on its next lookup, so two lookups of one type are no longer guaranteed to
                        // return the same instance once the cap is reached; instances handed out earlier stay usable.
                        if (beanInfoPool.size() >= MAX_BEAN_INFO_POOL_SIZE) {
                            final var it = beanInfoPool.keySet().iterator();
                            if (it.hasNext()) {
                                it.next();
                                it.remove();
                            }
                        }
                        beanInfoPool.put(javaType, beanInfo);
                    }
                }
            }
        }

        return beanInfo;
    }

    /**
     * Retrieves or creates a {@link BeanInfo} instance for the specified class,
     * optionally supporting ASM-based property access.
     *
     * <p>This method is similar to {@link #getBeanInfo(java.lang.reflect.Type)} but allows specifying
     * whether ASM support is enabled, which can improve performance for certain operations.</p>
     *
     * <p><b>For internal test only.</b></p>
     *
     * @param beanType the java type of the bean class to get information for
     * @param isASMSupported whether ASM support is enabled
     * @return a BeanInfo instance containing metadata about the class
     * @throws IllegalArgumentException if the class is not a bean class (including any {@link Throwable} subclass), or its property
     *         metadata contains conflicting aliases, invalid names, or incompatible field exposure
     * @throws UnsupportedOperationException if a {@code LocalDate} or {@code LocalTime} property uses the {@code "long"} date format
     * @see BeanInfo
     * @deprecated This overload is for internal tests only. Use {@link #getBeanInfo(java.lang.reflect.Type)} for normal bean metadata lookup.
     */
    @Deprecated
    @Internal
    static BeanInfo getBeanInfo(final java.lang.reflect.Type beanType, final boolean isASMSupported)
            throws IllegalArgumentException, UnsupportedOperationException {
        final Class<?> beanClass;

        if (beanType instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> cls) {
            beanClass = cls;
        } else if (beanType instanceof Class<?> cls) {
            beanClass = cls;
        } else {
            throw new IllegalArgumentException(
                    "Invalid bean type: " + beanType + ". It must be a Class or ParameterizedType and must not be primitive, array, enum, or Object.");
        }

        Beans.checkBeanClass(beanClass);

        return new BeanInfo(beanClass, beanType, isASMSupported);
    }

    /**
     * Refreshes the cached bean property information for the specified class.
     *
     * <p>This method removes the cached BeanInfo for the specified class (for a {@code Class}, also the ones cached for
     * its parameterized types such as {@code Box<String>}), forcing
     * it to be recreated on the next call to {@link #getBeanInfo(java.lang.reflect.Type)}. The nested-path chains
     * memoized by the other cached {@code BeanInfo}s ({@link BeanInfo#getPropInfoChain(String)}, e.g.
     * {@code "inner.city"} on an outer bean) are dropped as well, because they may hold properties of the evicted
     * class.</p>
     *
     * <p>This method is primarily intended for internal framework use and testing scenarios
     * where bean definitions may change at runtime (e.g., through bytecode manipulation or
     * dynamic class reloading).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BeanInfo first = ParserUtil.getBeanInfo(User.class);
     * BeanInfo cached = ParserUtil.getBeanInfo(User.class);      // normally the same cached instance as first (the cache is bounded)
     *
     * ParserUtil.refreshBeanPropInfo(User.class);                // evicts the cached BeanInfo for User.class
     *
     * BeanInfo recreated = ParserUtil.getBeanInfo(User.class);   // a new BeanInfo instance (not the cached one)
     * }</pre>
     *
     * @param beanType the java type of the bean class to refresh
     * @deprecated This method is for internal use only and should not be called by application code.
     *             Bean property information is automatically cached and refreshed as needed by the framework.
     *             If you encounter stale cached data, consider whether the underlying bean class
     *             definition has been modified at runtime (which is generally not recommended in production).
     *             There is no public replacement as this operation should not be needed in normal usage.
     */
    @Deprecated
    @Internal
    public static void refreshBeanPropInfo(final java.lang.reflect.Type beanType) {
        synchronized (beanInfoPool) {
            beanInfoPoolEpoch++;
            beanInfoPool.remove(beanType);

            // The pool is keyed by the full reflective type, so a parameterized use of the class (Box<String>)
            // has its own BeanInfo built from the same class metadata; evict it too.
            if (beanType instanceof Class) {
                beanInfoPool.keySet().removeIf(key -> key instanceof ParameterizedType pt && beanType.equals(pt.getRawType()));
            }

            // Another bean's memoized nested-path chain (e.g. "inner.city" on Outer) holds PropInfos taken from the
            // evicted BeanInfo, and lookup-time alias/miss caches (fuzzyPropInfoMap / missedPropNames) depend on
            // whether nested properties exist on referenced bean classes; clear them so they re-resolve cleanly.
            for (final BeanInfo cachedBeanInfo : beanInfoPool.values()) {
                cachedBeanInfo.propInfoQueueMap.clear();
                cachedBeanInfo.fuzzyPropInfoMap.clear();
                cachedBeanInfo.missedPropNames.clear();
            }
        }
    }

    /**
     * Tells whether {@code str}, the text a type handler wrote for a value, is already enclosed in quotes, so that a
     * map-key writer can emit it as-is instead of wrapping it in another pair of quotes.
     *
     * <p>The text counts as quoted if it is at least two characters long, its first character is either a double quote
     * ({@code "}) or the non-zero {@link JsonXmlSerConfig#getStringQuotation() string quotation} of {@code config}
     * (for example {@code '}), and its last character is the same as its first. A double quote is accepted whatever
     * the configured quotation is. Only the first and last characters are inspected; the content in between is not
     * checked for escaping.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonSerConfig config = JsonSerConfig.create();                          // stringQuotation = '"'
     * ParserUtil.isQuoted("\"5\"", config);                                   // returns true
     * ParserUtil.isQuoted("'5'", config);                                     // returns false
     * ParserUtil.isQuoted("5", config);                                       // returns false
     * ParserUtil.isQuoted("\"", config);                                      // returns false
     *
     * JsonSerConfig singleQuoted = JsonSerConfig.create().setStringQuotation('\'');
     * ParserUtil.isQuoted("'5'", singleQuoted);                               // returns true
     * ParserUtil.isQuoted("\"5\"", singleQuoted);                             // returns true
     * ParserUtil.isQuoted("'5\"", singleQuoted);                              // returns false
     * }</pre>
     *
     * @param str the serialized text to inspect; must not be {@code null}
     * @param config the configuration supplying the string quotation; consulted when {@code str.length() >= 2} and {@code str.charAt(0) != '"'}
     * @return {@code true} if {@code str} starts and ends with the same quote character, being a double quote or the
     *         configured string quotation; {@code false} otherwise
     * @throws NullPointerException if {@code str} is {@code null}, or if {@code config} is {@code null} when {@code str.length() >= 2}
     *         and {@code str.charAt(0)} is neither {@code '"'} nor {@code '\0'}
     */
    public static boolean isQuoted(String str, final JsonXmlSerConfig<?> config) {
        final int len = str.length();
        final char first = len >= 2 ? str.charAt(0) : 0;
        // The type quotes with config.getStringQuotation(), which may be '\'' rather than '"': wrapping its
        // '5' in another pair of quotes produced the key "'5'", which no longer reads back as the key.
        return len >= 2 && (first == SK._DOUBLE_QUOTE || (first != 0 && first == config.getStringQuotation())) && str.charAt(len - 1) == first;
    }

    /**
     * Creates a {@link VarHandle} for direct read/write access to the specified field.
     *
     * <p>A plain lookup is attempted first; if that is rejected, a private lookup in
     * {@code entityClass} is tried. Failure is not fatal - the caller falls back to
     * ordinary reflection - so this method logs at debug level and returns {@code null}
     * instead of throwing.</p>
     *
     * @param entityClass the class used as the host for a private lookup when the plain lookup fails
     * @param field the field to unreflect, may be {@code null}
     * @return a VarHandle for the field, or {@code null} if {@code field} is {@code null} or access was denied
     */
    static VarHandle unreflect(final Class<?> entityClass, final Field field) {
        if (field == null) {
            return null;
        }

        final Lookup lookup = MethodHandles.lookup();

        try {
            return lookup.unreflectVarHandle(field);
        } catch (IllegalAccessException e) {
            try {
                final Lookup privateLookup = MethodHandles.privateLookupIn(entityClass, lookup);

                return privateLookup.unreflectVarHandle(field);
            } catch (IllegalAccessException e2) {
                logger.debug("Failed to unreflect field: {}, error: {}", field, e2);
            }
        }

        return null;
    }

    /**
     * Container class holding comprehensive metadata about a bean class.
     *
     * <p>BeanInfo provides access to all property information, annotations, naming policies,
     * and other metadata needed for serialization/deserialization operations.</p>
     *
     * <p>This class implements {@link JsonReader.SymbolReader} for efficient property lookup
     * during JSON parsing.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BeanInfo beanInfo = ParserUtil.getBeanInfo(MyBean.class);
     *
     * // Access property information
     * PropInfo nameProp = beanInfo.getPropInfo("name");
     * Object value = nameProp.getPropValue(myBeanInstance);
     *
     * // Check annotations
     * if (beanInfo.isAnnotationPresent(Entity.class)) {
     *     String tableName = beanInfo.tableName.orElse(beanInfo.simpleClassName);
     * }
     * }</pre>
     *
     * @see PropInfo
     */
    public static class BeanInfo implements JsonReader.SymbolReader {

        /** Type information for this class */
        public final Type<Object> type;

        /** The Java type of the class */
        public final java.lang.reflect.Type javaType;

        /** The class this BeanInfo describes */
        public final Class<Object> clazz;

        /** Simple class name without package */
        public final String simpleClassName;

        /** Fully qualified class name */
        public final String canonicalClassName;

        /** Immutable list of all property names */
        public final ImmutableList<String> propNameList;

        /** Immutable list of all property information */
        public final ImmutableList<PropInfo> propInfoList;

        /**
         * Immutable list of the ID property names: the properties marked as IDs or, when none is marked, a property
         * named {@code id} of type {@code int}, {@code long}, their wrappers, {@code String}, {@code Timestamp} or
         * {@code UUID}.
         */
        public final ImmutableList<String> idPropNameList;

        /** Immutable list of property information for ID properties */
        public final ImmutableList<PropInfo> idPropInfoList;

        /** Immutable list of read-only ID property names */
        public final ImmutableList<String> readOnlyIdPropNameList;

        /** Immutable list of read-only ID property information */
        public final ImmutableList<PropInfo> readOnlyIdPropInfoList;

        /** Immutable list of sub-entity property names */
        public final ImmutableList<String> subEntityPropNameList;

        /** Immutable list of sub-entity property information */
        public final ImmutableList<PropInfo> subEntityPropInfoList;

        /**
         * All annotations present on this class, its superclasses and the interfaces they implement; see
         * {@link #getAnnotation(Class)} for which declaration wins when several of them declare the same annotation.
         */
        public final ImmutableMap<Class<? extends Annotation>, Annotation> annotations;

        /** Naming policy applied to property names during JSON/XML processing; {@code CAMEL_CASE} when unconfigured. */
        final NamingPolicy jsonXmlNamingPolicy;

        /** Value-exclusion rule applied during serialization; {@code Exclusion.NULL} when unconfigured. */
        final Exclusion jsonXmlSeriExclusion;

        /** The name of {@link #type}, used as the XML {@code type} attribute for this bean. */
        final String typeName;

        /** JSON tags for this bean's own element name, indexed by {@link NamingPolicy#ordinal()}. */
        final JsonNameTag[] jsonNameTags;

        /** XML tags for this bean's own element name, indexed by {@link NamingPolicy#ordinal()}. */
        final XmlNameTag[] xmlNameTags;

        /** All properties of the bean, in declaration order; the array backing {@link #propInfoList}. */
        final PropInfo[] propInfos;

        /** The subset of {@link #propInfos} that is not excluded from JSON/XML serialization. */
        final PropInfo[] jsonXmlSerializablePropInfos;

        /** The serializable properties that are not transient - the ones written by default. */
        final PropInfo[] nonTransientSeriPropInfos;

        /** The serializable properties that are transient - written only when transient output is requested. */
        final PropInfo[] transientSeriPropInfos;

        /**
         * Declared property names, naming-policy tags, column names and aliases. Populated only during
         * construction; fuzzy resolution must scan this stable vocabulary rather than previous lookup results.
         *
         * <p>Kept as a {@code ConcurrentCacheMap} with its original capacity although it is read-only after
         * construction: {@link #resolveAlias(String)} breaks equal-rank ties by iteration order, and
         * {@code get(null)} must return {@code null} so that {@link #getPropInfo(String)} rejects a {@code null}
         * name with {@code IllegalArgumentException} rather than a {@code NullPointerException}.</p>
         */
        private final Map<String, PropInfo> propInfoMap;

        // Keep memoized hits out of the alias candidates: otherwise looking up "getValue" teaches the
        // next lookup to accept "getgetValue". This also bounds each scan by declared metadata instead
        // of all caller spellings that have ever resolved successfully.
        private final Map<String, PropInfo> fuzzyPropInfoMap = new ConcurrentHashMap<>();

        /**
         * Negative cache of {@link #getPropInfo(String)}: names that resolved to nothing. Bounded by
         * {@link ParserUtil#MAX_CACHED_PROP_NAMES} because the keys are caller-supplied (unknown JSON keys).
         */
        private final Set<String> missedPropNames = ConcurrentHashMap.newKeySet();

        private final Map<String, List<PropInfo>> propInfoQueueMap;

        private final PropInfo[] propInfoArray;
        private final int maxPropNameLength;

        /**
         * Properties sorted by their default JSON names. The companion of {@link #propInfoArray}: it lets
         * {@link #readPropInfo(char[], int, int)} use an allocation-free binary search when several properties
         * share a name length, without scanning the whole group or boxing a hash code for each key.
         */
        private final PropInfo[] sortedPropInfos;

        /**
         * {@code true} when some property's naming-policy tag or column name is bound in {@link #propInfoMap}
         * to a DIFFERENT property (e.g. {@code userName} and {@code user_name} both spell {@code USER_NAME}).
         * Lets {@link #readPropInfo(char[], int, int)} skip the exact-binding check for every bean without such
         * a collision.
         */
        private final boolean hasSharedNameTags;

        /** Optional table name if this bean is mapped to a database table */
        public final Optional<String> tableName;

        private final Class<?>[] fieldTypes;
        private final Object[] defaultFieldValues;
        private final Constructor<?> noArgsConstructor;
        private final Constructor<?> allArgsConstructor;

        /**
         * {@code true} when {@link #createBeanResult()} may invoke {@link #noArgsConstructor} directly: the class is a
         * plain (top-level or static nested), non-abstract, non-container class with a no-args constructor - exactly
         * the case in which {@code N.newInstance(clazz)} resolves and invokes that same cached constructor, after
         * re-deriving this classification on every call (for a top-level class through two native {@code Class}
         * queries, {@code isAnonymousClass()} and {@code isMemberClass()}). The classification never changes for a
         * class, so it is taken once here.
         */
        private final boolean invokeNoArgsConstructorDirectly;

        /** Whether this bean is immutable (e.g., a record or has no setters) */
        public final boolean isImmutable;
        private final boolean isByBuilder;
        private final Beans.BuilderInfo builderInfo;

        /** Whether this class is marked with @Entity or similar annotations */
        public final boolean isMarkedAsBean;

        /**
         * Constructs a new BeanInfo for the specified class.
         *
         * <p>This constructor analyzes the class structure, extracts property information,
         * processes annotations, and builds comprehensive metadata about the bean.</p>
         *
         * @param beanClass the class to analyze
         * @param beanType the Java type of the class
         * @throws IllegalArgumentException if the class-level {@code @Id}/{@code @ReadOnlyId} value list is empty, a property's metadata
         *         is invalid (a custom, type or column name with surrounding whitespace, an invalid date or number format pattern, or an
         *         invalid {@code ignoredFields} regular expression), field exposure conflicts with a transient or non-serializable field,
         *         property aliases conflict, or a table name has surrounding whitespace
         * @throws UnsupportedOperationException if a {@code LocalDate} or {@code LocalTime} property uses the {@code "long"} date format
         */
        BeanInfo(final Class<?> beanClass, final java.lang.reflect.Type beanType) throws IllegalArgumentException, UnsupportedOperationException {
            this(beanClass, beanType, ASMUtil.isASMAvailable());
        }

        /**
         * Constructs a new BeanInfo for the specified class with optional ASM support.
         *
         * <p>When ASM support is enabled, property access may be optimized using bytecode
         * generation instead of reflection.</p>
         *
         * @param beanClass the class to analyze
         * @param beanType the Java type of the class
         * @param isASMSupported whether to enable ASM-based optimizations
         * @throws IllegalArgumentException if the class-level {@code @Id}/{@code @ReadOnlyId} value list is empty, a property's metadata
         *         is invalid (a custom, type or column name with surrounding whitespace, an invalid date or number format pattern, or an
         *         invalid {@code ignoredFields} regular expression), field exposure conflicts with a transient or non-serializable field,
         *         property aliases conflict, or a table name has surrounding whitespace
         * @throws UnsupportedOperationException if a {@code LocalDate} or {@code LocalTime} property uses the {@code "long"} date format
         */
        @SuppressWarnings("deprecation")
        BeanInfo(final Class<?> beanClass, final java.lang.reflect.Type beanType, final boolean isASMSupported)
                throws IllegalArgumentException, UnsupportedOperationException {
            final Map<Class<? extends Annotation>, Annotation> rawClassAnnotations = getAnnotations(beanClass);
            annotations = rawClassAnnotations.isEmpty() ? ImmutableMap.empty() : ImmutableMap.wrap(rawClassAnnotations);
            simpleClassName = ClassUtil.getSimpleClassName(beanClass);
            canonicalClassName = ClassUtil.getCanonicalClassName(beanClass);
            clazz = (Class<Object>) beanClass;
            this.javaType = beanType;
            type = Type.of(beanType);
            typeName = type.name();

            final Map<Class<?>, Map<TypeVariable<?>, java.lang.reflect.Type>> typeParamArgMapByClass = new HashMap<>();
            collectTypeArguments(beanType, Collections.emptyMap(), typeParamArgMapByClass, new HashSet<>());

            propNameList = Beans.getPropNameList(beanClass);

            boolean localIsImmutable = true;

            if (Beans.isRecordClass(beanClass)) {
                //noinspection DataFlowIssue
                localIsImmutable = true;
            } else if (Beans.isRegisteredXmlBindingClass(beanClass) && (Modifier.isAbstract(beanClass.getModifiers()) ? Beans.getBuilderInfo(beanClass) == null
                    : ClassUtil.getDeclaredConstructor(beanClass) != null)) {
                // "Mutable" means created through the no-arg constructor. An abstract class with a builder, and a
                // concrete class without a no-arg constructor (e.g. an immutable subclass of a registered base), can
                // never be created that way, so they go through the probe below instead, which makes them immutable
                // and created through their builder or all-arguments constructor, as without the registration.
                localIsImmutable = false;
            } else {
                try {
                    N.newInstance(beanClass);
                    Field field = null;
                    Method setMethod = null;

                    for (final String propName : propNameList) {
                        field = Beans.getPropField(beanClass, propName);
                        setMethod = Beans.getPropSetter(beanClass, propName);

                        if (setMethod != null) {
                            localIsImmutable = false;
                            break;
                        } else if (field != null) {
                            final Method getMethod = Beans.getPropGetter(beanClass, propName);
                            final boolean isAccessFieldByMethod = annotations.containsKey(AccessFieldByMethod.class)
                                    || field.isAnnotationPresent(AccessFieldByMethod.class)
                                    || (getMethod != null && getMethod.isAnnotationPresent(AccessFieldByMethod.class));

                            // Determine field writability from modifiers and @AccessFieldByMethod rather than probing
                            // Field.set on the cached Field whose accessible flag PropInfo later mutates to true.
                            if (!isAccessFieldByMethod && Modifier.isPublic(field.getModifiers()) && !Modifier.isFinal(field.getModifiers())) {
                                localIsImmutable = false;
                                break;
                            }
                        }
                    }
                } catch (final Throwable e) { // NOSONAR
                    // ignore.
                }
            }

            isImmutable = localIsImmutable;
            builderInfo = localIsImmutable ? Beans.getBuilderInfo(beanClass) : null;
            isByBuilder = localIsImmutable && builderInfo != null;

            final JsonXmlConfig jsonXmlConfig = (JsonXmlConfig) annotations.get(JsonXmlConfig.class);
            // Shared only while building this metadata; avoid recompiling each ignored expression per property.
            final Map<String, Pattern> ignoredFieldPatterns = jsonXmlConfig == null ? null : new HashMap<>();
            jsonXmlNamingPolicy = jsonXmlConfig == null || jsonXmlConfig.namingPolicy() == null ? NamingPolicy.CAMEL_CASE : jsonXmlConfig.namingPolicy();
            jsonXmlSeriExclusion = jsonXmlConfig == null || jsonXmlConfig.exclusion() == null ? Exclusion.NULL : jsonXmlConfig.exclusion();

            final String name = Beans.normalizePropName(simpleClassName);
            jsonNameTags = getJsonNameTags(name);
            xmlNameTags = getXmlNameTags(name, typeName, true);

            final List<String> idPropNames = new ArrayList<>();
            final List<String> readOnlyIdPropNames = new ArrayList<>();

            // Resolve identifiers from the same hierarchy view as the other class metadata. Direct
            // reflection would lose non-@Inherited markers declared on a superclass or interface.
            if (annotations.containsKey(Id.class)) {
                final String[] values = ((Id) annotations.get(Id.class)).value();
                N.checkArgNotEmpty(values, "values for annotation @Id on Type/Class cannot be null or empty");
                idPropNames.addAll(Arrays.asList(values));
            }

            if (annotations.containsKey(ReadOnlyId.class)) {
                final String[] values = ((ReadOnlyId) annotations.get(ReadOnlyId.class)).value();
                N.checkArgNotEmpty(values, "values for annotation @ReadOnlyId on Type/Class cannot be null or empty");
                idPropNames.addAll(Arrays.asList(values));
                readOnlyIdPropNames.addAll(Arrays.asList(values));
            }

            final List<PropInfo> seriPropInfoList = new ArrayList<>();
            final List<PropInfo> nonTransientSeriPropInfoList = new ArrayList<>();
            final List<PropInfo> transientSeriPropInfoList = new ArrayList<>();

            propInfos = new PropInfo[propNameList.size()];
            propInfoMap = new ConcurrentCacheMap<>((propNameList.size() + 1) * 2);
            propInfoQueueMap = new ConcurrentCacheMap<>((propNameList.size() + 1) * 2);

            PropInfo propInfo = null;
            int idx = 0;

            final Multiset<Integer> multiSet = N.newMultiset(propNameList.size() + 16);
            int maxLength = 0;
            Field field = null;
            Method getMethod = null;
            Method setMethod = null;
            final ASMAccessors asmAccessors = ASMUtil.isASMAvailable() && isASMSupported ? new ASMAccessors() : null;
            final TimeZone defaultTimeZone = TimeZone.getDefault();
            final ZoneId defaultZoneId = defaultTimeZone.toZoneId();

            for (final String propName : propNameList) {
                field = Beans.getPropField(beanClass, propName);
                getMethod = Beans.getPropGetter(beanClass, propName);
                setMethod = isByBuilder ? Beans.getPropSetter(builderInfo.builderClass(), propName) : Beans.getPropSetter(beanClass, propName);

                // When isByBuilder is true, setMethod belongs to the builder class (not the bean hierarchy in
                // typeParamArgMapByClass), so prefer getMethod on the bean class just like declaringClass does.
                final Class<?> memberDeclaringClass = field != null ? field.getDeclaringClass()
                        : ((!isByBuilder && setMethod != null) || getMethod == null ? setMethod.getDeclaringClass() : getMethod.getDeclaringClass());
                final Map<TypeVariable<?>, java.lang.reflect.Type> propTypeParamArgMap = typeParamArgMapByClass.getOrDefault(memberDeclaringClass,
                        Collections.emptyMap());

                propInfo = asmAccessors != null && isASMAccessible(beanClass, field, getMethod, setMethod)
                        ? new ASMPropInfo(propName, field, getMethod, setMethod, jsonXmlConfig, annotations, idx, isImmutable, isByBuilder, idPropNames,
                                readOnlyIdPropNames, propTypeParamArgMap, defaultTimeZone, defaultZoneId, asmAccessors)
                        : new PropInfo(propName, field, getMethod, setMethod, jsonXmlConfig, annotations, idx, isImmutable, isByBuilder, idPropNames,
                                readOnlyIdPropNames, propTypeParamArgMap, defaultTimeZone, defaultZoneId);

                propInfos[idx++] = propInfo;

                // Pass 1 of the name registration: the property's own name. Column names, aliases and
                // naming-policy tags are registered in the passes after this loop.
                propInfoMap.put(propName, propInfo);

                // These two checks reject a DECLARED direction on a property that cannot honour it. The SERIALIZE_ONLY
                // of a read-only property is not a declaration when it was implied - no @JsonXmlField, or one left at
                // (or set to) BOTH, which a read-only property cannot honour for input (see PropInfo.jsonXmlExpose).
                final boolean implicitReadOnlyDirection = propInfo.isReadOnlyProperty && (field == null || !field.isAnnotationPresent(JsonXmlField.class)
                        || field.getAnnotation(JsonXmlField.class).direction() == JsonXmlField.Direction.BOTH);

                if (!isJsonXmlSerializable(propInfo.name, propInfo.field, jsonXmlConfig, ignoredFieldPatterns)) {
                    if (propInfo.jsonXmlExpose != JsonXmlField.Direction.BOTH && !implicitReadOnlyDirection) {
                        throw new IllegalArgumentException(
                                "JsonXmlField.Expose cannot be: " + propInfo.jsonXmlExpose + " for non-serializable field: " + propInfo.field);
                    }

                    // skip
                } else {
                    seriPropInfoList.add(propInfo);

                    if (propInfo.isTransient) {
                        if (propInfo.jsonXmlExpose != JsonXmlField.Direction.BOTH && !implicitReadOnlyDirection) {
                            throw new IllegalArgumentException(
                                    "JsonXmlField.Expose cannot be: " + propInfo.jsonXmlExpose + " for transient field: " + propInfo.field);
                        }

                        transientSeriPropInfoList.add(propInfo);
                    } else {
                        nonTransientSeriPropInfoList.add(propInfo);
                    }
                }

                multiSet.add(propInfo.jsonNameTags[defaultNameIndex].name.length);
                maxLength = Math.max(propInfo.jsonNameTags[defaultNameIndex].name.length, maxLength);
            }

            // Name registration is done in passes over ALL properties, explicit bindings before derived
            // ones, so the outcome for a bean does not depend on the order its fields are declared in:
            //   pass 1 (above): property names;
            //   pass 2: @Column names (+ ROOT lower/upper case), first declared wins;
            //   pass 3: aliases - an alias may not restate another property's name/column/alias;
            //   pass 3b: explicit custom field names (@JsonXmlField(name=...), @JSONField, @JsonProperty), before derived spellings;
            //   pass 4: naming-policy tags, first declared wins, and never over an explicit binding, so an
            //           explicit alias or custom name beats another property's derived spelling in every declaration order.
            for (final PropInfo e : propInfos) {
                if (e.columnName.isPresent()) {
                    final String colName = e.columnName.get();
                    final PropInfo existing = propInfoMap.get(colName);

                    if (existing == null || existing == e) {
                        if (existing == null) {
                            propInfoMap.put(colName, e);
                        }

                        // Use Locale.ROOT so case-folded lookup keys match across JVM locales.
                        // tr_TR turns "ID".toLowerCase() into "ıd" (dotless i), breaking lookups.
                        final String lower = colName.toLowerCase(java.util.Locale.ROOT);
                        if (!propInfoMap.containsKey(lower)) {
                            propInfoMap.put(lower, e);
                        }

                        final String upper = colName.toUpperCase(java.util.Locale.ROOT);
                        if (!propInfoMap.containsKey(upper)) {
                            propInfoMap.put(upper, e);
                        }
                    }
                }
            }

            for (final PropInfo e : propInfos) {
                if (N.notEmpty(e.aliases)) {
                    for (final String alias : e.aliases) {
                        final PropInfo existing = propInfoMap.get(alias);

                        if (existing != null) {
                            // An alias restating the property's own name or column is redundant, not a
                            // collision. Only explicit bindings are registered at this point, so anything
                            // else here really is another property's name, column or alias.
                            if (existing == e) {
                                continue;
                            }

                            throw new IllegalArgumentException(
                                    "Cannot set alias: " + alias + " for property/field: " + (e.field == null ? e.name : e.field) + " because " + alias
                                            + " is already the name, column name or alias of property: " + existing.name + " in class: " + beanClass);
                        }

                        propInfoMap.put(alias, e);
                    }
                }
            }

            for (final PropInfo e : propInfos) {
                if (e.customFieldName != null) {
                    final PropInfo existing = propInfoMap.get(e.customFieldName);

                    if (existing != null) {
                        if (existing == e) {
                            continue;
                        }

                        throw new IllegalArgumentException("Cannot set field name: " + e.customFieldName + " for property/field: "
                                + (e.field == null ? e.name : e.field) + " because " + e.customFieldName
                                + " is already the name, column name, alias or explicit field name of property: " + existing.name + " in class: " + beanClass);
                    }

                    propInfoMap.put(e.customFieldName, e);
                }
            }

            for (final PropInfo e : propInfos) {
                JsonNameTag prevTag = null;

                for (final JsonNameTag nameTag : e.jsonNameTags) {
                    if (nameTag == prevTag) {
                        continue;
                    }
                    prevTag = nameTag;
                    final String jsonTagName = String.valueOf(nameTag.name);

                    if (!propInfoMap.containsKey(jsonTagName)) {
                        propInfoMap.put(jsonTagName, e);
                    }
                }
            }

            jsonXmlSerializablePropInfos = seriPropInfoList.isEmpty() ? EMPTY_PROP_INFOS : seriPropInfoList.toArray(EMPTY_PROP_INFOS);
            nonTransientSeriPropInfos = nonTransientSeriPropInfoList.isEmpty() ? EMPTY_PROP_INFOS : nonTransientSeriPropInfoList.toArray(EMPTY_PROP_INFOS);
            transientSeriPropInfos = transientSeriPropInfoList.isEmpty() ? EMPTY_PROP_INFOS : transientSeriPropInfoList.toArray(EMPTY_PROP_INFOS);

            maxPropNameLength = maxLength;
            propInfoArray = new PropInfo[Math.min(maxLength, MAX_CACHED_PROP_NAME_LENGTH) + 1];
            sortedPropInfos = propInfos.clone();
            Arrays.sort(sortedPropInfos, (a, b) -> Arrays.compare(a.jsonNameTags[defaultNameIndex].name, b.jsonNameTags[defaultNameIndex].name));
            boolean sharedNameTags = false;

            for (final PropInfo e : propInfos) {
                final int nameLength = e.jsonNameTags[defaultNameIndex].name.length;
                if (nameLength < propInfoArray.length && multiSet.getCount(nameLength) == 1) {
                    propInfoArray[nameLength] = e;
                }

                // readPropInfo accepts a candidate through any of its tags/column; note whether one of those
                // spellings is bound to another property, so that only such beans pay for the exact check.
                JsonNameTag prevTag = null;
                for (final JsonNameTag nameTag : e.jsonNameTags) {
                    if (nameTag == prevTag) {
                        continue;
                    }
                    prevTag = nameTag;
                    sharedNameTags |= propInfoMap.get(String.valueOf(nameTag.name)) != e;
                }

                if (e.columnName.isPresent()) {
                    sharedNameTags |= propInfoMap.get(e.columnName.get()) != e;
                }
            }

            hasSharedNameTags = sharedNameTags;

            propInfoList = propInfos.length == 0 ? ImmutableList.empty() : ImmutableList.wrap(N.toList(propInfos));

            final List<PropInfo> tmpIdPropInfoList = N.filter(propInfos, it -> it.isMarkedAsId);

            if (N.isEmpty(tmpIdPropInfoList)) {
                tmpIdPropInfoList.addAll(N.filter(propInfos, it -> "id".equals(it.name) && idTypeSet.contains(it.clazz)));
            }

            idPropInfoList = tmpIdPropInfoList.isEmpty() ? ImmutableList.empty() : ImmutableList.wrap(tmpIdPropInfoList);
            idPropNameList = idPropInfoList.isEmpty() ? ImmutableList.empty() : ImmutableList.wrap(N.map(idPropInfoList, it -> it.name));

            final List<PropInfo> tmpReadOnlyIdPropInfoList = N.filter(propInfos, it -> it.isMarkedAsReadOnlyId);
            readOnlyIdPropInfoList = tmpReadOnlyIdPropInfoList.isEmpty() ? ImmutableList.empty() : ImmutableList.wrap(tmpReadOnlyIdPropInfoList);
            readOnlyIdPropNameList = readOnlyIdPropInfoList.isEmpty() ? ImmutableList.empty()
                    : ImmutableList.wrap(N.map(readOnlyIdPropInfoList, it -> it.name));

            final List<PropInfo> tmpSubEntityPropInfoList = N.filter(propInfos, it -> it.isSubEntity);
            subEntityPropInfoList = tmpSubEntityPropInfoList.isEmpty() ? ImmutableList.empty() : ImmutableList.wrap(tmpSubEntityPropInfoList);
            subEntityPropNameList = subEntityPropInfoList.isEmpty() ? ImmutableList.empty() : ImmutableList.wrap(N.map(subEntityPropInfoList, it -> it.name));

            String tmpTableName = null;

            if (annotations.containsKey(Table.class)) {
                tmpTableName = ((Table) annotations.get(Table.class)).value();

                if (Strings.isEmpty(tmpTableName)) {
                    tmpTableName = ((Table) annotations.get(Table.class)).name();
                }
            } else {
                try {
                    if (annotations.containsKey(javax.persistence.Table.class)) {
                        tmpTableName = ((javax.persistence.Table) annotations.get(javax.persistence.Table.class)).name();
                    }
                } catch (final Throwable e) { // NOSONAR
                    // ignore
                }

                if (Strings.isEmpty(tmpTableName)) {
                    try {
                        if (annotations.containsKey(jakarta.persistence.Table.class)) {
                            tmpTableName = ((jakarta.persistence.Table) annotations.get(jakarta.persistence.Table.class)).name();
                        }
                    } catch (final Throwable e) { // NOSONAR
                        // ignore
                    }
                }
            }

            if (Strings.isNotEmpty(tmpTableName) && !tmpTableName.equals(Strings.strip(tmpTableName))) {
                throw new IllegalArgumentException("Table name: \"" + tmpTableName + "\" must not start or end with any whitespace in class: " + beanClass);
            }

            tableName = Strings.isEmpty(tmpTableName) ? Optional.empty() : Optional.ofNullable(tmpTableName);

            noArgsConstructor = ClassUtil.getDeclaredConstructor(beanClass);

            if (beanClass.isRecord()) {
                // Derived get*/is*/has* helper methods on a record appear in propInfos as method-only properties,
                // whereas the canonical constructor takes only the record's declared components.
                final java.lang.reflect.RecordComponent[] components = beanClass.getRecordComponents();
                fieldTypes = new Class[components.length];
                defaultFieldValues = new Object[components.length];
                final Map<String, Integer> componentIndexes = N.newHashMap(components.length);
                for (int i = 0; i < components.length; i++) {
                    fieldTypes[i] = components[i].getType();
                    defaultFieldValues[i] = N.defaultValueOf(fieldTypes[i]);
                    componentIndexes.put(components[i].getName(), i);
                }
                for (final PropInfo pi : propInfos) {
                    final Integer componentIdx = componentIndexes.get(pi.name);
                    pi.fieldOrder = componentIdx == null ? -1 : componentIdx;
                }
                allArgsConstructor = ClassUtil.getDeclaredConstructor(beanClass, fieldTypes);
            } else {
                Class<?>[] resolvedFieldTypes = new Class[propInfos.length];
                boolean hasMethodOnlyProp = false;
                int fieldBackedCount = 0;
                for (int i = 0, len = propInfos.length; i < len; i++) {
                    resolvedFieldTypes[i] = propInfos[i].field == null ? propInfos[i].clazz : propInfos[i].field.getType();
                    if (propInfos[i].field == null) {
                        hasMethodOnlyProp = true;
                    } else {
                        fieldBackedCount++;
                    }
                }
                Constructor<?> resolvedAllArgsCtor = ClassUtil.getDeclaredConstructor(beanClass, resolvedFieldTypes);
                if (resolvedAllArgsCtor == null && isImmutable && !isByBuilder && hasMethodOnlyProp) {
                    final Class<?>[] fieldOnlyTypes = new Class[fieldBackedCount];
                    int k = 0;
                    for (final PropInfo pi : propInfos) {
                        if (pi.field != null) {
                            fieldOnlyTypes[k++] = pi.field.getType();
                        }
                    }
                    final Constructor<?> fieldOnlyCtor = ClassUtil.getDeclaredConstructor(beanClass, fieldOnlyTypes);
                    if (fieldOnlyCtor != null) {
                        resolvedAllArgsCtor = fieldOnlyCtor;
                        resolvedFieldTypes = fieldOnlyTypes;
                        int slot = 0;
                        for (final PropInfo pi : propInfos) {
                            pi.fieldOrder = pi.field != null ? slot++ : -1;
                        }
                    }
                }
                fieldTypes = resolvedFieldTypes;
                defaultFieldValues = new Object[fieldTypes.length];
                for (int i = 0; i < fieldTypes.length; i++) {
                    defaultFieldValues[i] = N.defaultValueOf(fieldTypes[i]);
                }
                allArgsConstructor = resolvedAllArgsCtor;
            }

            if (noArgsConstructor != null) {
                ClassUtil.setAccessibleQuietly(noArgsConstructor, true);
            }

            if (allArgsConstructor != null) {
                ClassUtil.setAccessibleQuietly(allArgsConstructor, true);
            }

            // Mirrors the checks N.newInstance(Class) makes before it invokes a no-args constructor; any class that
            // fails one of them keeps going through N.newInstance in createBeanResult().
            final int classModifiers = beanClass.getModifiers();
            invokeNoArgsConstructorDirectly = noArgsConstructor != null && !Collection.class.isAssignableFrom(beanClass)
                    && !Map.class.isAssignableFrom(beanClass) && !beanClass.isPrimitive() && !beanClass.isArray() && !Modifier.isAbstract(classModifiers)
                    && (Modifier.isStatic(classModifiers) || !ClassUtil.isAnonymousOrMemberClass(beanClass));

            boolean tmpIsMarkedToBean = annotations.containsKey(Entity.class);

            if (!tmpIsMarkedToBean) {
                try {
                    tmpIsMarkedToBean = annotations.containsKey(javax.persistence.Entity.class);
                } catch (final Throwable e) { // NOSONAR
                    // ignore
                }
            }

            if (!tmpIsMarkedToBean) {
                try {
                    tmpIsMarkedToBean = annotations.containsKey(jakarta.persistence.Entity.class);
                } catch (final Throwable e) { // NOSONAR
                    // ignore
                }
            }

            isMarkedAsBean = tmpIsMarkedToBean;
        }

        private static void collectTypeArguments(final java.lang.reflect.Type currentType, final Map<TypeVariable<?>, java.lang.reflect.Type> incomingBindings,
                final Map<Class<?>, Map<TypeVariable<?>, java.lang.reflect.Type>> bindingsByClass, final Set<Class<?>> visitedClasses) {
            final Class<?> currentClass;
            final Map<TypeVariable<?>, java.lang.reflect.Type> currentBindings;

            if (currentType instanceof ParameterizedType parameterizedType && parameterizedType.getRawType() instanceof Class<?>) {
                currentClass = (Class<?>) parameterizedType.getRawType();

                if (!visitedClasses.add(currentClass)) {
                    return;
                }

                // Build an isolated scope map for currentClass so superclass owner rebindings (e.g. Outer<B, A>.Member)
                // never overwrite the subtype's own bindings, and resolve type arguments against incomingBindings only.
                currentBindings = new HashMap<>();
                final java.lang.reflect.Type ownerType = parameterizedType.getOwnerType();
                if (ownerType != null) {
                    collectOwnerTypeArguments(PropInfo.resolvePropertyType(ownerType, incomingBindings), currentBindings);
                }

                final TypeVariable<?>[] typeParams = currentClass.getTypeParameters();
                final java.lang.reflect.Type[] typeArgs = parameterizedType.getActualTypeArguments();

                for (int i = 0, len = typeParams.length; i < len; i++) {
                    final java.lang.reflect.Type resolved = PropInfo.resolvePropertyType(typeArgs[i], incomingBindings);
                    if (!typeParams[i].equals(resolved)) {
                        currentBindings.put(typeParams[i], resolved);
                    }
                }

                bindingsByClass.put(currentClass, currentBindings);
            } else if (currentType instanceof Class<?>) {
                currentClass = (Class<?>) currentType;

                if (!visitedClasses.add(currentClass)) {
                    return;
                }

                currentBindings = Collections.emptyMap();
                bindingsByClass.put(currentClass, currentBindings);
            } else {
                return;
            }

            collectTypeArguments(currentClass.getGenericSuperclass(), currentBindings, bindingsByClass, visitedClasses);

            for (final java.lang.reflect.Type interfaceType : currentClass.getGenericInterfaces()) {
                collectTypeArguments(interfaceType, currentBindings, bindingsByClass, visitedClasses);
            }
        }

        private static boolean isASMAccessible(final Class<?> beanClass, final Field field, final Method getter, final Method setter) {
            // Generated accessors use a separate class loader, so even package-private declaring classes are inaccessible.
            // They also cast a written value to the setter's parameter type, or to the type of a public non-final field
            // they assign directly. Public types must also be exported to the generated accessor's module. Only a public
            // non-final field gets a FieldAccess (see ASMPropInfo), so any other field puts no requirement on its class.
            return isASMAccessibleType(beanClass)
                    && (field == null || !Modifier.isPublic(field.getModifiers()) || Modifier.isFinal(field.getModifiers())
                            || isASMAccessibleType(field.getDeclaringClass()) && isASMAccessibleType(field.getType()))
                    && (getter == null || Modifier.isPublic(getter.getModifiers()) && isASMAccessibleType(getter.getDeclaringClass()))
                    && (setter == null || Modifier.isPublic(setter.getModifiers()) && isASMAccessibleType(setter.getDeclaringClass())
                            && areASMAccessibleTypes(setter.getParameterTypes()));
        }

        /**
         * Whether every parameter type can be named by an accessor generated in another runtime package and module.
         */
        private static boolean areASMAccessibleTypes(final Class<?>[] types) {
            for (final Class<?> type : types) {
                if (!isASMAccessibleType(type)) {
                    return false;
                }
            }

            return true;
        }

        private static boolean isASMAccessibleType(Class<?> type) {
            while (type.isArray()) {
                type = type.getComponentType();
            }

            // Checking exports to ParserUtil's module is insufficient: reflectasm defines its accessor in a separate
            // unnamed module. Require an unqualified export and conservatively use reflection for qualified exports.
            return type.isPrimitive() || Modifier.isPublic(type.getModifiers()) && type.getModule().isExported(type.getPackageName());
        }

        private static void collectOwnerTypeArguments(final java.lang.reflect.Type ownerType,
                final Map<TypeVariable<?>, java.lang.reflect.Type> typeParamArgMap) {
            if (!(ownerType instanceof ParameterizedType parameterizedOwner) || !(parameterizedOwner.getRawType() instanceof Class<?> ownerClass)) {
                return;
            }

            collectOwnerTypeArguments(parameterizedOwner.getOwnerType(), typeParamArgMap);

            final TypeVariable<?>[] typeParams = ownerClass.getTypeParameters();
            final java.lang.reflect.Type[] typeArgs = parameterizedOwner.getActualTypeArguments();

            for (int i = 0, len = typeParams.length; i < len; i++) {
                if (!typeParams[i].equals(typeArgs[i])) {
                    typeParamArgMap.put(typeParams[i], typeArgs[i]);
                }
            }
        }

        /**
         * Gets property information by property name.
         *
         * <p>This method resolves a single property and supports various property name formats including:</p>
         * <ul>
         *   <li>Direct property names</li>
         *   <li>Aliases defined via annotations</li>
         *   <li>Column names from database mappings</li>
         *   <li>Case-insensitive and normalized name matching</li>
         * </ul>
         *
         * <p>This method does not resolve nested property paths (dot notation). Use
         * {@link #getPropInfoChain(String)} for nested paths such as {@code "address.city"}.</p>
         *
         * <p>Lookup outcomes are memoized per spelling, hits and misses alike, but only up to a fixed number of
         * caller-supplied names per bean; beyond that the answer is recomputed on every call. This keeps a
         * stream of documents with ever-new unknown keys from growing the bean's caches without bound.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * PropInfo nameInfo = beanInfo.getPropInfo("name");
         * }</pre>
         *
         * @param propName the property name to look up
         * @return the PropInfo for the property, or {@code null} if not found
         * @throws IllegalArgumentException if {@code propName} is {@code null}
         * @see PropInfo
         */
        @Override
        public PropInfo getPropInfo(final String propName) throws IllegalArgumentException {
            PropInfo propInfo = propInfoMap.get(propName);

            if (propInfo == null) {
                N.checkArgNotNull(propName, cs.propName);

                propInfo = fuzzyPropInfoMap.get(propName);

                if (propInfo != null) {
                    return propInfo;
                }

                if (missedPropNames.contains(propName)) {
                    return null;
                }

                // The ranked scan over this bean's own names runs FIRST, and Beans.getPropGetter is only the
                // fallback: the getter map does not contain a property backed solely by a public field, so
                // asking it first let a getter-backed `children` win "haschildren" over a field-only
                // `hasChildren` through the has-prefix rule. propInfoMap holds bindings only (misses are kept
                // apart in missedPropNames), so this scan is bounded by the bean's own vocabulary.
                propInfo = resolveAlias(propName);

                if (propInfo == null) {
                    final Method method = Beans.getPropGetter(clazz, propName);

                    if (method != null) {
                        propInfo = propInfoMap.get(Beans.getPropNameByMethod(method));
                    }
                }

                if (propInfo == null) {
                    // the normalized candidate is computed WITHOUT Beans.normalizePropName,
                    // which memoizes every input into Beans' name pools and NameUtil's process-global pool. Here
                    // the input is an unknown caller-supplied spelling - a JSON/XML key the bean lacks under
                    // ignoreUnmatchedProperty, a foreign map key, a DataSet column - and a stream of them filled
                    // those bounded pools with junk for the JVM's lifetime (NameUtil then refused every later
                    // legitimate name). Resolved spellings are memoized on the HIT path (fuzzyPropInfoMap).
                    final String normalized = normalizePropNameUncached(propName);

                    if (!propName.equalsIgnoreCase(normalized)) {
                        // The recursive call memoizes its own outcome under the normalized spelling, through
                        // the same bounded caches.
                        propInfo = getPropInfo(normalized);
                    }
                }

                // Memoize reasonably sized names only while the caches are below MAX_CACHED_PROP_NAMES: both keys
                // are caller data (a fuzzy HIT can be spelled in unboundedly many ways too). size() on a
                // ConcurrentHashMap is cheap and a small overshoot under concurrency is harmless.
                if (propInfo == null) {
                    if (propName.length() <= MAX_CACHED_PROP_NAME_LENGTH && missedPropNames.size() < MAX_CACHED_PROP_NAMES) {
                        missedPropNames.add(propName);
                    }

                    return null;
                }

                if (propName.length() <= MAX_CACHED_PROP_NAME_LENGTH && fuzzyPropInfoMap.size() < MAX_CACHED_PROP_NAMES - propInfoMap.size()) {
                    fuzzyPropInfoMap.put(propName, propInfo);
                }
            }

            return propInfo;
        }

        /**
         * Gets property information using property information from another bean.
         *
         * <p>This method attempts to find a matching property by first checking the
         * property name, then checking any aliases if the direct name match fails.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BeanInfo sourceBeanInfo = ParserUtil.getBeanInfo(SourceBean.class);
         * BeanInfo targetBeanInfo = ParserUtil.getBeanInfo(TargetBean.class);
         * PropInfo sourceProp = sourceBeanInfo.getPropInfo("firstName");
         * PropInfo targetProp = targetBeanInfo.getPropInfo(sourceProp);
         * }</pre>
         *
         * @param propInfoFromOtherBean property information from another bean
         * @return matching PropInfo in this bean, or {@code null} if no match found
         * @throws NullPointerException if {@code propInfoFromOtherBean} is {@code null}
         */
        public PropInfo getPropInfo(final PropInfo propInfoFromOtherBean) {
            if (propInfoFromOtherBean.aliases.isEmpty()) {
                return getPropInfo(propInfoFromOtherBean.name);
            } else {
                PropInfo ret = getPropInfo(propInfoFromOtherBean.name);

                if (ret == null) {
                    for (final String alias : propInfoFromOtherBean.aliases) {
                        ret = getPropInfo(alias);

                        if (ret != null) {
                            break;
                        }
                    }
                }

                return ret;
            }
        }

        /**
         * Gets the value of a property from the specified object.
         *
         * <p>Supports nested property access using dot notation (e.g., "address.street").
         * Collection properties on an intermediate path are traversed through their first element,
         * matching {@link #setPropValue(Object, String, Object)}. An empty collection is treated like
         * a {@code null} intermediate property; a collection at the end of the path is returned as is.
         * If any intermediate property in a nested path is {@code null}, returns the default
         * value for the final property type.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Person person = new Person("John", 30);
         * Object value = beanInfo.getPropValue(person, "name");
         * Object nestedValue = beanInfo.getPropValue(person, "address.city");
         * }</pre>
         *
         * @param <T> the expected type of the property value
         * @param obj the object to get the property value from
         * @param propName the property name (supports nested paths)
         * @return the property value, or the type's default value if an intermediate object in a nested path is {@code null}
         * @throws IllegalArgumentException if {@code propName} is {@code null} or no getter method is found for the property.
         * @throws IndexOutOfBoundsException if {@code obj} (or an intermediate immutable-bean constructor-argument {@code Object[]})
         *         is shorter than the target property's constructor slot index
         * @throws RuntimeException if reading a property on the path fails (see {@link PropInfo#getPropValue(Object)})
         */
        @SuppressWarnings("unchecked")
        public <T> T getPropValue(final Object obj, final String propName) throws IllegalArgumentException, RuntimeException {
            final PropInfo propInfo = getPropInfo(propName);

            if (propInfo == null) {
                final List<PropInfo> propInfoQueue = getPropInfoChain(propName);

                if (propInfoQueue.size() == 0) {
                    throw new IllegalArgumentException("No getter method found with property name: " + propName + " in class: " + clazz.getCanonicalName());
                } else {
                    final int len = propInfoQueue.size();
                    Object propBean = obj;

                    for (int i = 0; i < len; i++) {
                        final PropInfo info = propInfoQueue.get(i);
                        propBean = info.getPropValue(propBean);

                        // The next PropInfo belongs to the collection's element type, not the collection
                        // itself. Only intermediate collections are unwrapped, preserving terminal values.
                        if (i < len - 1 && info.type.isCollection() && propBean != null) {
                            propBean = N.firstOrNullIfEmpty((Collection<?>) propBean);
                        }

                        if (propBean == null) {
                            return (T) propInfoQueue.get(len - 1).type.defaultValue();
                        }
                    }

                    return (T) propBean;
                }
            } else {
                return propInfo.getPropValue(obj);
            }
        }

        /**
         * Sets the value of a property on the specified object.
         *
         * <p>This method delegates to {@link #setPropValue(Object, String, Object, boolean)}
         * with {@code ignoreUnmatchedProperty} set to {@code false}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Person person = new Person();
         * beanInfo.setPropValue(person, "name", "John");
         * beanInfo.setPropValue(person, "age", 30);
         * }</pre>
         *
         * @param obj the object to set the property value on
         * @param propName the property name
         * @param propValue the value to set
         * @throws IllegalArgumentException if {@code propName} is {@code null}, no setter is found for {@code propName}, or the
         *         property (the last property of a nested path) is read-only (no supported write path).
         * @throws RuntimeException if reading an intermediate property on a nested path, creating a missing intermediate value, or storing
         *         the value fails (see {@link PropInfo#setPropValue(Object, Object)})
         * @throws UnsupportedOperationException if an intermediate property on a nested path is read-only and its value is
         *         {@code null} (so a newly created value would have to be stored into it), or if an intermediate
         *         {@link Set} on a nested path cannot be updated without breaking set invariants or losing data: it does
         *         not support both removing and adding elements (such as an unmodifiable set or a {@link Map#keySet()}
         *         view), it wraps a {@link ConcurrentHashMap} key set, or it is a concurrent set that cannot remove the
         *         selected element atomically and is not coordinated through its monitor (see
         *         {@link #setPropValue(Object, String, Object, boolean)})
         */
        public void setPropValue(final Object obj, final String propName, final Object propValue)
                throws IllegalArgumentException, RuntimeException, UnsupportedOperationException {
            setPropValue(obj, propName, propValue, false);
        }

        /**
         * Sets the value of a property on the specified object with optional unmatched property handling.
         *
         * <p>Supports nested property access using dot notation. For nested properties,
         * intermediate objects are created as needed if they are {@code null}. When an intermediate property is a
         * non-empty {@link Collection}, the write targets its first element (materializing a new element if that slot
         * is {@code null}); for a {@link CopyOnWriteArraySet}, replacing a leading {@code null} appends the new element
         * after existing members rather than reordering them, so a subsequent nested write targets the current head
         * element (unlike insertion-ordered sets such as {@link LinkedHashSet}, which keep the replacement at the head;
         * sorted sets such as {@link TreeSet} place the replacement according to their sort order).</p>
         * <p>For a key set created by {@link ConcurrentHashMap#keySet(Object)}, an existing key is detached before
         * its properties are written. If reinserted, it retains the value object associated with it at removal.
         * An equal key already present at reinsertion keeps its mapping. For all sets, including map-backed and
         * sorted sets, if a write changes equality, hashing, or comparison order, callers must prevent other threads from reinserting
         * that same key instance until the write completes. One way is to hold a lock for the entire call and
         * have every writer that can reinsert that instance acquire the same lock. Custom sets with no concurrent
         * spliterator characteristic require external coordination of all structural changes.</p>
         * <p>A set that wraps a {@link ConcurrentHashMap} key set (for example a synchronized, checked or forwarding
         * wrapper) is rejected: removing and re-adding the key through the wrapper would replace its mapped value.
         * A wrapper of a set from {@link Collections#newSetFromMap(Map)} over a {@link ConcurrentHashMap} exposes the
         * same key view and is rejected too. Pass the concurrent map key set or the map-backed set directly so the
         * original mapped values can be restored. Any other concurrent set, other than a {@link ConcurrentSkipListSet}
         * or a set from {@link Collections#newSetFromMap(Map)} over an unsorted concurrent map, cannot remove the selected
         * instance atomically: a sorted view locates members by comparison only, and a custom set can only be checked
         * by adding the member back, which could undo a concurrent removal. Such a set is updated only under its
         * monitor: either the caller holds it (and every writer must synchronize on the set), or the set is a wrapper
         * from {@link Collections#synchronizedSet(Set)} whose own operations lock it. Synchronized sorted and navigable
         * wrappers are not trusted this way because their subviews lock the parent wrapper instead of themselves.
         * A Guava forwarding collection
         * is inspected through its delegate; when the delegate is not accessible, only the forwarding set's own
         * iterator and spliterator are checked. A key set hidden behind several layers that each wrap both the
         * iterator and the spliterator (for example a checked set around a Guava forwarding set) cannot be
         * recognized; its mapped value is replaced by the key set's default value, so pass such key sets directly.
         * A {@link ConcurrentHashMap} subclass that overrides
         * {@code remove(Object)}, {@code computeIfPresent} and {@code compute} detaches the key through its
         * {@code computeIfPresent}; confirming the identical key can then take time proportional to the map size.
         * For an empty set, an invalid leaf can fail before insertion is attempted. Replacing a leading null in
         * a copy-on-write set involves separate operations and can overlap a concurrent clear.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Person person = new Person();
         * beanInfo.setPropValue(person, "name", "John", false);
         * beanInfo.setPropValue(person, "address.city", "New York", true);
         * }</pre>
         *
         * @param obj the object to set the property value on
         * @param propName the property name (supports nested paths)
         * @param propValue the value to set
         * @param ignoreUnmatchedProperty if {@code true}, silently ignore properties that don't exist or that are
         *        read-only (no supported write path); for a nested path, the last property is checked
         *        before any missing intermediate value is created
         * @return {@code true} if the property was set, {@code false} if it was ignored
         * @throws IllegalArgumentException if {@code propName} is {@code null}, or if no setter is found for {@code propName} or the
         *         property (the last property of a nested path) is read-only and {@code ignoreUnmatchedProperty} is {@code false}.
         * @throws RuntimeException if reading an intermediate property on a nested path, creating a missing intermediate value, or storing
         *         the value fails (see {@link PropInfo#setPropValue(Object, Object)})
         * @throws UnsupportedOperationException if an intermediate property on a nested path is read-only and its value is
         *         {@code null} (so a newly created value would have to be stored into it), or if an intermediate
         *         {@link Set} on a nested path cannot be updated without breaking set invariants or losing data: it does
         *         not support both removing and adding elements (such as an unmodifiable set or a {@link Map#keySet()}
         *         view), it wraps a {@link ConcurrentHashMap} key set (a remove and add through the wrapper would replace
         *         the key's mapped value), or it is a concurrent set (other than a {@link ConcurrentSkipListSet}, a
         *         {@link ConcurrentHashMap} key set or a set from {@link Collections#newSetFromMap(Map)} over an unsorted
         *         concurrent map) that cannot remove the selected element atomically and whose monitor is not held
         */
        @SuppressWarnings("rawtypes")
        public boolean setPropValue(final Object obj, final String propName, final Object propValue, final boolean ignoreUnmatchedProperty)
                throws IllegalArgumentException, RuntimeException, UnsupportedOperationException {
            PropInfo propInfo = getPropInfo(propName);

            if (propInfo != null && propInfo.isReadOnlyProperty) {
                // Nothing can store the value; treat it like an unmatched name rather than failing inside setPropValue.
                if (!ignoreUnmatchedProperty) {
                    throw new IllegalArgumentException("No setter method found with property name: " + propName + " in class: " + clazz.getCanonicalName()
                            + " (the property is read-only: no supported write path)");
                }

                return false;
            }

            if (propInfo == null) {
                final List<PropInfo> propInfoQueue = getPropInfoChain(propName);

                if (propInfoQueue.size() == 0) {
                    if (!ignoreUnmatchedProperty) {
                        throw new IllegalArgumentException("No setter method found with property name: " + propName + " in class: " + clazz.getCanonicalName());
                    } else {
                        return false;
                    }
                } else {
                    // Same rule as a plain read-only name above. Checked before the walk, which creates and attaches
                    // missing intermediate values that must not be left behind for a value that cannot be stored.
                    if (propInfoQueue.get(propInfoQueue.size() - 1).isReadOnlyProperty) {
                        if (!ignoreUnmatchedProperty) {
                            throw new IllegalArgumentException("No setter method found with property name: " + propName + " in class: "
                                    + clazz.getCanonicalName() + " (the last property of the path is read-only: no supported write path)");
                        }

                        return false;
                    }

                    Object propBean = obj;
                    Object subPropValue = null;

                    // Deferred Set insertions/rehashes run in reverse order (innermost first) after the leaf
                    // property is populated. Actions flagged runOnError restore existing elements that were
                    // temporarily removed before mutation so a failing leaf write or inner setter never drops them.
                    List<Runnable> deferredSetActions = null;
                    List<Boolean> deferredRunOnError = null;
                    boolean leafWritten = false;
                    Throwable primaryFailure = null;

                    try {
                        for (int i = 0, len = propInfoQueue.size(); i < len; i++) {
                            propInfo = propInfoQueue.get(i);

                            if (i == (len - 1)) {
                                propInfo.setPropValue(propBean, propValue);
                                leafWritten = true;
                            } else {
                                subPropValue = propInfo.getPropValue(propBean);

                                if (subPropValue == null) {
                                    if (propInfo.type.isCollection()) {
                                        subPropValue = N.newInstance(propInfo.type.elementType().javaType());
                                        final Collection c = N.newCollection((Class) propInfo.type.javaType());
                                        if (c instanceof Set) {
                                            // Defer both inserting into the Set and invoking the parent setter until after
                                            // the leaf property is populated so hashCode/equals reflect the updated state
                                            // and setters that defensively copy their argument receive the populated Set.
                                            final Object elemToAdd = subPropValue;
                                            final PropInfo ownerPropInfo = propInfo;
                                            final Object ownerBean = propBean;
                                            if (deferredSetActions == null) {
                                                deferredSetActions = new ArrayList<>(2);
                                                deferredRunOnError = new ArrayList<>(2);
                                            }
                                            deferredSetActions.add(() -> {
                                                c.add(elemToAdd);
                                                ownerPropInfo.setPropValue(ownerBean, c);
                                            });
                                            deferredRunOnError.add(Boolean.FALSE);
                                        } else {
                                            c.add(subPropValue);
                                            propInfo.setPropValue(propBean, c);
                                        }
                                    } else {
                                        // TODO: What about when propInfo.clazz is immutable, such as a record?
                                        // For example: set "account.Name.firstName" key in Beans.mapToBean, if Account.Name is a Record?
                                        subPropValue = N.newInstance(propInfo.clazz);
                                        propInfo.setPropValue(propBean, subPropValue);
                                    }
                                } else if (propInfo.type.isCollection()) {
                                    final Collection c = (Collection) subPropValue;

                                    if (c.size() == 0) {
                                        // Validate the new leaf before publishing it, including for opaque map views.
                                        subPropValue = N.newInstance(propInfo.type.elementType().javaType());
                                        if (c instanceof Set) {
                                            final Object elemToAdd = subPropValue;
                                            if (deferredSetActions == null) {
                                                deferredSetActions = new ArrayList<>(2);
                                                deferredRunOnError = new ArrayList<>(2);
                                            }
                                            deferredSetActions.add(() -> c.add(elemToAdd));
                                            deferredRunOnError.add(Boolean.FALSE);
                                        } else {
                                            c.add(subPropValue);
                                        }
                                    } else if (c instanceof List) {
                                        subPropValue = ((List) c).get(0);
                                        if (subPropValue == null) {
                                            subPropValue = N.newInstance(propInfo.type.elementType().javaType());
                                            ((List) c).set(0, subPropValue);
                                        }
                                    } else if (c instanceof CopyOnWriteArraySet) {
                                        final Iterator<?> cowIter = c.iterator();
                                        if (!cowIter.hasNext()) {
                                            final Object elemToAdd = N.newInstance(propInfo.type.elementType().javaType());
                                            subPropValue = elemToAdd;
                                            if (deferredSetActions == null) {
                                                deferredSetActions = new ArrayList<>(2);
                                                deferredRunOnError = new ArrayList<>(2);
                                            }
                                            deferredSetActions.add(() -> c.add(elemToAdd));
                                            deferredRunOnError.add(Boolean.FALSE);
                                        } else {
                                            final Object firstElem = cowIter.next();
                                            // Do not probe c.add(firstElem) here: CopyOnWriteArraySet uses a snapshot iterator,
                                            // so a concurrent removal of firstElem between cowIter.next() and c.add(firstElem)
                                            // would re-append firstElem and undo the removal.
                                            if (firstElem == null) {
                                                final Object replacement = N.newInstance(propInfo.type.elementType().javaType());
                                                subPropValue = replacement;
                                                if (deferredSetActions == null) {
                                                    deferredSetActions = new ArrayList<>(2);
                                                    deferredRunOnError = new ArrayList<>(2);
                                                }
                                                deferredSetActions.add(() -> replaceLeadingNullInCopyOnWriteSet(c, replacement));
                                                deferredRunOnError.add(Boolean.FALSE);
                                            } else {
                                                // Mutate in place so element order and concurrent add/remove operations are untouched.
                                                // Run collision cleanup in finally even if the setter throws after mutating key fields,
                                                // and remove strictly by identity (==) so a concurrent removal of firstElem never
                                                // deletes an equal sibling.
                                                subPropValue = firstElem;
                                                if (deferredSetActions == null) {
                                                    deferredSetActions = new ArrayList<>(2);
                                                    deferredRunOnError = new ArrayList<>(2);
                                                }
                                                deferredSetActions.add(() -> deduplicateMutatedCopyOnWriteElement(c, firstElem));
                                                deferredRunOnError.add(Boolean.TRUE);
                                            }
                                        }
                                    } else if (c instanceof ConcurrentSkipListSet<?> skipListSet) {
                                        // Atomically pop the first element in a single lock-free CAS so there is no race
                                        // window between selecting A and removing it (ConcurrentSkipListSet forbids null,
                                        // so pollFirst() == null unambiguously means empty). Reinsertion via c.add(polled)
                                        // delegates to putIfAbsent, preserving any concurrently installed equal sibling B.
                                        final Object polled = skipListSet.pollFirst();
                                        if (polled == null) {
                                            final Object elemToAdd = N.newInstance(propInfo.type.elementType().javaType());
                                            subPropValue = elemToAdd;
                                            if (deferredSetActions == null) {
                                                deferredSetActions = new ArrayList<>(2);
                                                deferredRunOnError = new ArrayList<>(2);
                                            }
                                            deferredSetActions.add(() -> c.add(elemToAdd));
                                            deferredRunOnError.add(Boolean.FALSE);
                                        } else {
                                            subPropValue = polled;
                                            if (deferredSetActions == null) {
                                                deferredSetActions = new ArrayList<>(2);
                                                deferredRunOnError = new ArrayList<>(2);
                                            }
                                            deferredSetActions.add(() -> c.add(polled));
                                            deferredRunOnError.add(Boolean.TRUE);
                                        }
                                    } else if (c instanceof ConcurrentHashMap.KeySetView<?, ?> keySetView) {
                                        ensureSetSupportsAdd(keySetView);
                                        final Iterator<?> kvIter = keySetView.iterator();
                                        if (!kvIter.hasNext()) {
                                            final Object elemToAdd = N.newInstance(propInfo.type.elementType().javaType());
                                            subPropValue = elemToAdd;
                                            if (deferredSetActions == null) {
                                                deferredSetActions = new ArrayList<>(2);
                                                deferredRunOnError = new ArrayList<>(2);
                                            }
                                            deferredSetActions.add(() -> c.add(elemToAdd));
                                            deferredRunOnError.add(Boolean.FALSE);
                                        } else {
                                            final Object firstElem = kvIter.next();
                                            @SuppressWarnings("unchecked")
                                            final ConcurrentHashMap<Object, Object> backingMap = (ConcurrentHashMap<Object, Object>) keySetView.getMap();
                                            final Object savedValue = removeIdenticalKeyFromConcurrentHashMap(backingMap, firstElem);
                                            subPropValue = firstElem;
                                            if (savedValue != null) {
                                                if (deferredSetActions == null) {
                                                    deferredSetActions = new ArrayList<>(2);
                                                    deferredRunOnError = new ArrayList<>(2);
                                                }
                                                deferredSetActions.add(() -> backingMap.putIfAbsent(firstElem, savedValue));
                                                deferredRunOnError.add(Boolean.TRUE);
                                            }
                                        }
                                    } else if (c instanceof Set) {
                                        // True when the selected element must be removed through its iterator under the set's
                                        // monitor: a map-backed or concurrent set whose monitor the caller holds, or a
                                        // concurrent set inside a Collections.synchronizedSet wrapper that locks itself.
                                        final boolean coordinatedSet = ensureSetSupportsAdd(c);
                                        boolean removedExisting = false;
                                        Object existingOrNull;
                                        synchronized (c) {
                                            final Iterator<?> firstIter = c.iterator();
                                            // Forwarding sets may inherit Set.spliterator() while forwarding the map's key
                                            // iterator. Removing and adding through that wrapper would discard the mapped value.
                                            if (c.getClass() != SET_FROM_MAP_CLASS && firstIter.getClass() == CHM_KEY_ITERATOR_CLASS) {
                                                throw new UnsupportedOperationException(WRAPPED_KEY_SET_MESSAGE);
                                            }
                                            if (!firstIter.hasNext()) {
                                                existingOrNull = N.newInstance(propInfo.type.elementType().javaType());
                                                subPropValue = existingOrNull;
                                                final Object elemToAdd = existingOrNull;
                                                if (deferredSetActions == null) {
                                                    deferredSetActions = new ArrayList<>(2);
                                                    deferredRunOnError = new ArrayList<>(2);
                                                }
                                                deferredSetActions.add(() -> {
                                                    synchronized (c) {
                                                        c.add(elemToAdd);
                                                    }
                                                });
                                                deferredRunOnError.add(Boolean.FALSE);
                                            } else {
                                                existingOrNull = firstIter.next();
                                                if (existingOrNull == null) {
                                                    if (!isKnownMutableSet(c)) {
                                                        // Check before removing the null. Some ordered views move a duplicate on add.
                                                        c.add(null);
                                                        final Iterator<?> headCheck = c.iterator();
                                                        if (headCheck.hasNext() && headCheck.next() != null) {
                                                            moveInsertedElementToHead(c, null);
                                                        }
                                                    }
                                                    // Instantiate before mutating c and defer replacing the leading null until after
                                                    // the leaf property is set so a default-state replacement neither collides with
                                                    // an existing default-state element nor gets hashed with stale fields.
                                                    final Object replacement = N.newInstance(propInfo.type.elementType().javaType());
                                                    subPropValue = replacement;
                                                    if (deferredSetActions == null) {
                                                        deferredSetActions = new ArrayList<>(2);
                                                        deferredRunOnError = new ArrayList<>(2);
                                                    }
                                                    deferredSetActions.add(() -> replaceLeadingNullInSet(c, replacement));
                                                    deferredRunOnError.add(Boolean.FALSE);
                                                } else {
                                                    // Remove before mutating so a property contributing to hashCode()/equals()/compareTo()
                                                    // neither strands the element in a stale bucket, corrupts TreeSet order, nor leaves
                                                    // duplicate equal elements; reinsert in finally only if this call actually removed it.
                                                    if (isSingleThreadedMonitorSet(c)) {
                                                        firstIter.remove();
                                                        removedExisting = true;
                                                    } else if (coordinatedSet) {
                                                        // Every writer is serialized by this monitor, so the selected member is
                                                        // still present. Probe add support first: a map key view (for example of
                                                        // a synchronized sorted map) can remove but not add, and must not lose it.
                                                        if (c.getClass() != SET_FROM_MAP_CLASS) {
                                                            c.add(existingOrNull);
                                                        }
                                                        try {
                                                            firstIter.remove();
                                                            removedExisting = true;
                                                        } catch (final UnsupportedOperationException e) {
                                                            // A read-only iterator: remove the identified member through the set. The
                                                            // monitor excludes every other writer, and a set holds at most one member
                                                            // equal to it, so remove(Object) detaches exactly this member. If the set
                                                            // still refuses, fail before the member is mutated in place.
                                                            if (!c.remove(existingOrNull)) {
                                                                throw e;
                                                            }
                                                            removedExisting = true;
                                                        }
                                                    } else if (isKnownMutableSet(c)) {
                                                        removedExisting = removeExistingElementFromSet(c, existingOrNull);
                                                    } else if (c.contains(existingOrNull)) {
                                                        // A custom set can allow removal but reject add. Probe only while the
                                                        // member is present. If a removal wins during the probe, undo the
                                                        // insertion during detach and leave the member out on completion.
                                                        final boolean insertedByProbe = c.add(existingOrNull);
                                                        removedExisting = removeExistingElementFromSet(c, existingOrNull) && !insertedByProbe;
                                                    }
                                                    subPropValue = existingOrNull;
                                                }
                                            }
                                        }
                                        if (removedExisting) {
                                            final Object existingElem = existingOrNull;
                                            if (deferredSetActions == null) {
                                                deferredSetActions = new ArrayList<>(2);
                                                deferredRunOnError = new ArrayList<>(2);
                                            }
                                            deferredSetActions.add(() -> reinsertSetElementIfAbsent(c, existingElem));
                                            deferredRunOnError.add(Boolean.TRUE);
                                        }
                                    } else {
                                        final Iterator<?> iter = c.iterator();
                                        subPropValue = iter.next();
                                        if (subPropValue == null) {
                                            final Object replacement = N.newInstance(propInfo.type.elementType().javaType());
                                            subPropValue = replacement;
                                            try {
                                                iter.remove();
                                            } catch (final UnsupportedOperationException uoe) {
                                                if (!c.remove(null)) {
                                                    throw uoe;
                                                }
                                            }
                                            c.add(replacement);
                                        }
                                    }
                                }

                                propBean = subPropValue;
                            }
                        }
                    } catch (final Throwable t) {
                        primaryFailure = t;
                        throw t;
                    } finally {
                        if (deferredSetActions != null) {
                            Throwable deferredFailure = null;
                            for (int i = deferredSetActions.size() - 1; i >= 0; i--) {
                                if ((leafWritten && deferredFailure == null) || Boolean.TRUE.equals(deferredRunOnError.get(i))) {
                                    try {
                                        deferredSetActions.get(i).run();
                                    } catch (final Throwable t) {
                                        if (deferredFailure == null) {
                                            deferredFailure = t;
                                        } else if (t != deferredFailure) {
                                            // Fix (review 2026-11-26): the same cached Throwable thrown again would make
                                            // addSuppressed throw IllegalArgumentException ("Self-suppression not permitted").
                                            deferredFailure.addSuppressed(t);
                                        }
                                    }
                                }
                            }
                            if (deferredFailure != null) {
                                if (primaryFailure != null) {
                                    // Fix (review 2026-11-26): a deferred action rethrowing the primary failure's own
                                    // instance must not replace it with "Self-suppression not permitted".
                                    if (deferredFailure != primaryFailure) {
                                        primaryFailure.addSuppressed(deferredFailure);
                                    }
                                } else {
                                    if (deferredFailure instanceof RuntimeException re) {
                                        throw re;
                                    }
                                    if (deferredFailure instanceof Error err) {
                                        throw err;
                                    }
                                    throw new RuntimeException(deferredFailure);
                                }
                            }
                        }
                    }
                }
            } else {
                propInfo.setPropValue(obj, propValue);
            }

            return true;
        }

        private static final Class<?> SET_FROM_MAP_CLASS = Collections.newSetFromMap(new HashMap<>(0)).getClass();
        private static final Class<?> HASH_MAP_KEY_SPLITERATOR_CLASS = new HashSet<>(0).spliterator().getClass();
        private static final Class<?> CHM_KEY_ITERATOR_CLASS = ConcurrentHashMap.newKeySet().iterator().getClass();
        private static final Class<?> CHM_KEY_SPLITERATOR_CLASS = ConcurrentHashMap.newKeySet().spliterator().getClass();

        // A wrapper from Collections.synchronizedSet locks itself for every operation, so holding its monitor coordinates
        // the selection, removal and reinsertion with all other writers. The same class also wraps a synchronized map's
        // key set (locked by the map), which cannot add and is rejected by the add probe before anything is removed.
        // The sorted and navigable variants are excluded: their subviews lock the parent wrapper, not themselves.
        private static final Class<?> SYNCHRONIZED_SET_CLASS = Collections.synchronizedSet(new HashSet<>(0)).getClass();

        private static final String WRAPPED_KEY_SET_MESSAGE = "A set that wraps a ConcurrentHashMap key set cannot be updated: removing and re-adding"
                + " the key through the wrapper would replace its mapped value. Pass the key set itself";

        // Bounds the delegate walk so a forwarding cycle cannot loop forever.
        private static final int MAX_FORWARDING_DEPTH = 32;

        // Guava is optional, so its forwarding base class is matched by name. Inspect the delegate for capability
        // checks only: writes still pass through the original wrapper's type checks, predicates and mutability
        // constraints. Returns null for a non-forwarding class or a delegate() method that cannot be made accessible.
        private static final ClassValue<Method> FORWARDING_COLLECTION_DELEGATE = new ClassValue<>() {
            @Override
            protected Method computeValue(final Class<?> type) {
                for (Class<?> base = type; base != null; base = base.getSuperclass()) {
                    if ("com.google.common.collect.ForwardingCollection".equals(base.getName())) {
                        // The most derived implementation of delegate() is the one invoked.
                        for (Class<?> owner = type; owner != base; owner = owner.getSuperclass()) {
                            try {
                                final Method delegate = owner.getDeclaredMethod("delegate");
                                return delegate.trySetAccessible() ? delegate : null;
                            } catch (final NoSuchMethodException ignored) {
                                // An intermediate forwarding class supplies the implementation.
                            }
                        }
                        return null;
                    }
                }
                return null;
            }
        };

        /**
         * Returns the innermost collection reachable through accessible Guava forwarding delegates. The walk stops at a
         * delegate that is not accessible, a {@code null} or self-referencing delegate, or after
         * {@value #MAX_FORWARDING_DEPTH} steps (a delegate cycle).
         *
         * @param c the set being written through
         * @return the collection whose characteristics describe {@code c}'s storage
         * @throws RuntimeException if a {@code delegate()} implementation throws; its exception is rethrown unchanged
         */
        private static Collection<?> forwardedBacking(final Collection<?> c) {
            Collection<?> backing = c;
            for (int depth = 0; depth < MAX_FORWARDING_DEPTH; depth++) {
                final Method delegate = FORWARDING_COLLECTION_DELEGATE.get(backing.getClass());
                if (delegate == null) {
                    return backing;
                }
                final Object next;
                try {
                    next = delegate.invoke(backing);
                } catch (final InvocationTargetException e) {
                    // A failing delegate() is the application's error: report it as thrown, not as an unsupported set.
                    final Throwable cause = e.getCause();
                    if (cause instanceof RuntimeException re) {
                        throw re;
                    }
                    if (cause instanceof Error err) {
                        throw err;
                    }
                    throw new RuntimeException(cause);
                } catch (final IllegalAccessException e) {
                    return backing;
                }
                if (!(next instanceof Collection<?> nextCollection) || next == backing) {
                    return backing;
                }
                backing = nextCollection;
            }
            return backing;
        }

        private static final ClassValue<Boolean> INHERITS_ABSTRACT_COLLECTION_ADD = inheritsMethod(AbstractCollection.class, "add", Object.class);
        private static final ClassValue<Boolean> INHERITS_CHM_REMOVE = inheritsMethod(ConcurrentHashMap.class, "remove", Object.class);
        private static final ClassValue<Boolean> INHERITS_CHM_COMPUTE_IF_PRESENT = inheritsMethod(ConcurrentHashMap.class, "computeIfPresent", Object.class,
                BiFunction.class);
        private static final ClassValue<Boolean> INHERITS_CHM_COMPUTE = inheritsMethod(ConcurrentHashMap.class, "compute", Object.class, BiFunction.class);
        private static final ClassValue<Boolean> INHERITS_CHM_GET = inheritsMethod(ConcurrentHashMap.class, "get", Object.class);

        private static ClassValue<Boolean> inheritsMethod(final Class<?> owner, final String name, final Class<?>... parameters) {
            return new ClassValue<>() {
                @Override
                protected Boolean computeValue(final Class<?> type) {
                    try {
                        return type.getMethod(name, parameters).getDeclaringClass() == owner;
                    } catch (final NoSuchMethodException e) {
                        return false;
                    }
                }
            };
        }

        private static Object removeIdenticalKeyFromConcurrentHashMap(final ConcurrentHashMap<Object, Object> backingMap, final Object firstElem) {
            final Class<?> mapClass = backingMap.getClass();
            final IdentityMatchKey identityKey = new IdentityMatchKey(firstElem);
            if (INHERITS_CHM_REMOVE.get(mapClass)) {
                return backingMap.remove(identityKey);
            }
            // An inherited remapping method accepts the identity probe even if a subclass has typed bridges on
            // other methods. Capture the exact value in that one bucket operation, without calling user code inside it.
            final Object[] savedValue = new Object[1];
            final BiFunction<Object, Object, Object> detach = (key, value) -> {
                savedValue[0] = value;
                return null;
            };
            if (INHERITS_CHM_COMPUTE_IF_PRESENT.get(mapClass)) {
                backingMap.computeIfPresent(identityKey, detach);
            } else if (INHERITS_CHM_COMPUTE.get(mapClass)) {
                backingMap.compute(identityKey, detach);
            } else {
                // Every atomic removal is overridden, so only the typed computeIfPresent can detach the key. It locates
                // the mapping by equality; inside that bucket operation, confirm that its key is the selected instance
                // (equal keys are unique, so an identity match anywhere in the map is this mapping's key).
                backingMap.computeIfPresent(firstElem, (key, value) -> {
                    final boolean sameKey = INHERITS_CHM_GET.get(mapClass) ? backingMap.get(identityKey) != null
                            : backingMap.searchKeys(Long.MAX_VALUE, stored -> stored == firstElem ? stored : null) != null;
                    if (!sameKey) {
                        return value;
                    }
                    savedValue[0] = value;
                    return null;
                });
            }
            return savedValue[0];
        }

        private static boolean isSingleThreadedMonitorSet(final Collection<?> c) {
            final Class<?> cls = c.getClass();
            return cls == HashSet.class || cls == LinkedHashSet.class || cls == TreeSet.class || c instanceof EnumSet;
        }

        private static boolean isKnownMutableSet(final Collection<?> c) {
            final Class<?> cls = c.getClass();
            return cls == HashSet.class || cls == LinkedHashSet.class || cls == TreeSet.class || cls == CopyOnWriteArraySet.class
                    || cls == ConcurrentSkipListSet.class || cls == SET_FROM_MAP_CLASS || c instanceof EnumSet;
        }

        /**
         * Rejects a set whose nested write would break its invariants or lose data, before anything is removed.
         *
         * @param c the non-empty or empty set on a nested path
         * @return {@code true} if {@code c} is a map-backed or concurrent set that must be updated through its iterator under
         *         its monitor (held by the caller, or taken by the set's own synchronized wrapper)
         * @throws UnsupportedOperationException if {@code c} cannot add elements, wraps a {@link ConcurrentHashMap} key
         *         set, or is an uncoordinated concurrent set without atomic identity removal
         * @throws RuntimeException if a forwarding set's {@code delegate()} throws
         */
        private static boolean ensureSetSupportsAdd(final Collection<?> c) {
            if (c instanceof ConcurrentHashMap.KeySetView<?, ?> kv) {
                if (kv.getMappedValue() == null) {
                    throw new UnsupportedOperationException();
                }
                return false;
            }
            final Class<?> cls = c.getClass();
            if (isSingleThreadedMonitorSet(c) || cls == CopyOnWriteArraySet.class || cls == ConcurrentSkipListSet.class) {
                // Fast path: no spliterator or reflection for the common JDK sets.
                return false;
            }
            if (cls != SET_FROM_MAP_CLASS && INHERITS_ABSTRACT_COLLECTION_ADD.get(cls)) {
                throw new UnsupportedOperationException();
            }
            final Collection<?> backing = forwardedBacking(c);
            final Spliterator<?> spliterator = c.spliterator();
            final Spliterator<?> backingSpliterator = backing == c ? spliterator : backing.spliterator();
            // JDK wrappers (synchronized, checked, unmodifiable) return their backing set's spliterator, which exposes a
            // wrapped key set even when its iterator is wrapped. Its mapped values cannot be read or restored here.
            // A set from newSetFromMap owns its map and always maps keys to TRUE, so its own key view is safe.
            if (cls != SET_FROM_MAP_CLASS
                    && (spliterator.getClass() == CHM_KEY_SPLITERATOR_CLASS || backingSpliterator.getClass() == CHM_KEY_SPLITERATOR_CLASS)) {
                throw new UnsupportedOperationException(WRAPPED_KEY_SET_MESSAGE);
            }
            final int characteristics = spliterator.characteristics() | backingSpliterator.characteristics();
            // Subviews of a concurrent sorted map (for example a tail set of a synchronized navigable wrapper around a
            // ConcurrentSkipListSet) report no CONCURRENT characteristic, but their spliterators come from java.util.concurrent.
            final boolean concurrent = (characteristics & Spliterator.CONCURRENT) != 0 || isConcurrentPackageSpliterator(spliterator)
                    || isConcurrentPackageSpliterator(backingSpliterator);
            // A caller holding a map-backed set's monitor coordinates its writers, as documented.
            boolean coordinated = cls == SET_FROM_MAP_CLASS && Thread.holdsLock(c);
            // Only a set from newSetFromMap over an unsorted concurrent map removes the selected instance atomically through
            // remove(IdentityMatchKey) and needs no add probe. A concurrent sorted view locates members by comparison only,
            // so a concurrent writer could swap in an equal sibling that would be removed in the selected element's place.
            // Any other concurrent set must first be probed by adding the member back, which could resurrect a member
            // removed concurrently or swallow an equal one inserted concurrently. Both need all writers to share a monitor.
            if (concurrent && (cls != SET_FROM_MAP_CLASS || (characteristics & Spliterator.SORTED) != 0)) {
                if (!Thread.holdsLock(c) && cls != SYNCHRONIZED_SET_CLASS) {
                    throw new UnsupportedOperationException("A concurrent set view cannot remove the selected element atomically."
                            + " Synchronize on the set in every writer, or use a ConcurrentSkipListSet or a ConcurrentHashMap key set");
                }
                coordinated = true;
            }
            if (cls != SET_FROM_MAP_CLASS) {
                c.addAll(Collections.emptyList());
            }
            return coordinated;
        }

        private static boolean isConcurrentPackageSpliterator(final Spliterator<?> spliterator) {
            return "java.util.concurrent".equals(spliterator.getClass().getPackageName());
        }

        private static boolean isUnorderedOrSortedSet(final Collection<?> c) {
            if (c.getClass() == HashSet.class || c instanceof SortedSet || c instanceof EnumSet || c instanceof ConcurrentHashMap.KeySetView) {
                return true;
            }
            if (c.getClass() == SET_FROM_MAP_CLASS) {
                final int ch = c.spliterator().characteristics();
                return (ch & Spliterator.ORDERED) == 0 || (ch & Spliterator.SORTED) != 0;
            }
            // A sorted set or HashSet behind a wrapper (for example Collections.synchronizedSet / checkedSet):
            // its order depends only on its contents or hash buckets, so moving elements to the head would only churn.
            final Spliterator<?> spliterator = c.spliterator();
            return spliterator.getClass() == HASH_MAP_KEY_SPLITERATOR_CLASS || (spliterator.characteristics() & Spliterator.SORTED) != 0;
        }

        private static final class IdentityMatchKey {
            private final Object target;

            IdentityMatchKey(final Object target) {
                this.target = target;
            }

            @Override
            public int hashCode() {
                return target.hashCode();
            }

            @Override
            public boolean equals(final Object obj) {
                return obj == target;
            }
        }

        private static boolean removeExistingElementFromSet(final Collection<?> c, final Object target) {
            final int characteristics = c.spliterator().characteristics();
            final boolean isConcurrent = (characteristics & Spliterator.CONCURRENT) != 0;
            if (!(c instanceof SortedSet) && (characteristics & Spliterator.SORTED) == 0) {
                try {
                    if (c.remove(new IdentityMatchKey(target))) {
                        return true;
                    }
                } catch (final ClassCastException | NullPointerException | UnsupportedOperationException e) {
                    if (isConcurrent) {
                        throw new UnsupportedOperationException("Concurrent set does not support atomic identity removal", e);
                    }
                }
                if (isConcurrent) {
                    // A type-guarded backing map (e.g. a ConcurrentHashMap subclass returning null for non-K keys
                    // in remove(Object)) rejects IdentityMatchKey without throwing, leaving target in the set.
                    // Confirm target is actually absent before allowing in-place mutation of key fields.
                    if (c.contains(target)) {
                        for (final Object member : c) {
                            if (member == target) {
                                throw new UnsupportedOperationException("Concurrent set does not support atomic identity removal");
                            }
                        }
                    }
                    return false;
                }
            }
            // An identity map or sorted map can reject the probe. Stop at the selected member instead of
            // scanning every sibling. This iterator fallback is only for externally coordinated sets.
            final Iterator<?> remIter = c.iterator();
            while (remIter.hasNext()) {
                if (remIter.next() == target) {
                    try {
                        remIter.remove();
                    } catch (final UnsupportedOperationException e) {
                        // Filtered views (sorted or not) can remove members through the set but expose read-only
                        // iterators. We have identified the exact member under the set's coordination, and a set holds
                        // at most one member equal to it. If the set still refuses, fail before the caller mutates the
                        // member in place: leaving it inside would strand it in a stale bucket or break sort order.
                        if (!isConcurrent && c.remove(target)) {
                            return true;
                        }
                        throw e;
                    }
                    return true;
                }
            }
            return false;
        }

        private static void removeNullFromSet(final Collection<?> c) {
            final Iterator<?> removeIter = c.iterator();
            while (removeIter.hasNext()) {
                if (removeIter.next() == null) {
                    try {
                        removeIter.remove();
                    } catch (final UnsupportedOperationException uoe) {
                        if (!c.remove(null)) {
                            throw uoe;
                        }
                    }
                    return;
                }
            }
        }

        /**
         * Moves {@code headElem} to the head of an insertion-ordered set by detaching every element ahead of it and adding
         * those elements back in their original order. Detaching uses the iterator, then {@code removeIf}, then
         * {@code remove(Object)} for sets whose iterator is read-only. Every detached element is added back even if a
         * later step fails, so a failure can change only the order, never the contents.
         *
         * @param c the insertion-ordered set, already containing {@code headElem}
         * @param headElem the element to place first
         */
        @SuppressWarnings({ "rawtypes", "unchecked" })
        private static void moveInsertedElementToHead(final Collection c, final Object headElem) {
            // An element is recorded before it is detached. Adding back one that is still present does nothing.
            final List<Object> moved = new ArrayList<>();
            try {
                boolean iteratorRemoves = true;
                final Iterator<?> rotIter = c.iterator();
                while (rotIter.hasNext()) {
                    final Object e = rotIter.next();
                    if (e == headElem) {
                        break;
                    }
                    try {
                        rotIter.remove();
                        moved.add(e);
                    } catch (final UnsupportedOperationException uoe) {
                        iteratorRemoves = false;
                        break;
                    }
                }
                if (!iteratorRemoves) {
                    final Set<Object> ahead = Collections.newSetFromMap(new IdentityHashMap<>());
                    final List<Object> aheadInOrder = new ArrayList<>();
                    for (final Object x : c) {
                        if (x == headElem) {
                            break;
                        }
                        ahead.add(x);
                        aheadInOrder.add(x);
                    }
                    try {
                        c.removeIf(x -> {
                            if (ahead.contains(x)) {
                                moved.add(x);
                                return true;
                            }
                            return false;
                        });
                    } catch (final UnsupportedOperationException uoe) {
                        // Collection.removeIf's default removes through the same read-only iterator.
                        for (final Object x : aheadInOrder) {
                            if (c.contains(x)) {
                                moved.add(x);
                                c.remove(x);
                            }
                        }
                    }
                }
            } finally {
                for (final Object e : moved) {
                    c.add(e);
                }
            }
        }

        @SuppressWarnings({ "rawtypes", "unchecked" })
        private static void replaceLeadingNullInCopyOnWriteSet(final Collection c, final Object replacement) {
            // Serialize competing parser replacements. External writers still use the set's internal lock.
            // If clear/remove wins between the append and the null removal, withdraw only our own insertion.
            synchronized (c) {
                if (c.contains(null)) {
                    final boolean inserted = c.add(replacement);
                    if (!c.remove(null) && inserted) {
                        c.removeIf(member -> member == replacement);
                    }
                }
            }
        }

        private static void deduplicateMutatedCopyOnWriteElement(final Collection<?> c, final Object mutatedElem) {
            for (final Object e : c) {
                if (e != mutatedElem && Objects.equals(e, mutatedElem)) {
                    c.removeIf(x -> x == mutatedElem);
                    return;
                }
            }
        }

        @SuppressWarnings({ "rawtypes", "unchecked" })
        private static void replaceLeadingNullInSet(final Collection c, final Object replacement) {
            synchronized (c) {
                if (c.contains(replacement)) {
                    removeNullFromSet(c);
                    // Retain the existing equal sibling and its non-key state rather than overwriting it.
                    return;
                }
                if (c instanceof SequencedSet && !(c instanceof SortedSet)) {
                    try {
                        // Call addFirst before removing null so an optional-operation UOE never drops the leading null.
                        ((SequencedSet) c).addFirst(replacement);
                        removeNullFromSet(c);
                        return;
                    } catch (final UnsupportedOperationException ignored) {
                        // SequencedSet.addFirst is optional; fall through to standard add + removeNull (+ head rotation).
                    }
                }
                if (!isUnorderedOrSortedSet(c)) {
                    final boolean inserted = c.add(replacement);
                    removeNullFromSet(c);
                    if (inserted) {
                        moveInsertedElementToHead(c, replacement);
                    }
                } else {
                    c.add(replacement);
                    removeNullFromSet(c);
                }
            }
        }

        @SuppressWarnings({ "rawtypes", "unchecked" })
        private static void reinsertSetElementIfAbsent(final Collection c, final Object existingElem) {
            synchronized (c) {
                if (c.contains(existingElem)) {
                    // Retain the existing equal sibling and its non-key state rather than overwriting it.
                    return;
                }
                if (c instanceof SequencedSet && !(c instanceof SortedSet)) {
                    try {
                        ((SequencedSet) c).addFirst(existingElem);
                        return;
                    } catch (final UnsupportedOperationException ignored) {
                        // SequencedSet.addFirst is optional; fall through to standard add (+ head rotation).
                    }
                }
                if (!isUnorderedOrSortedSet(c)) {
                    if (c.add(existingElem)) {
                        moveInsertedElementToHead(c, existingElem);
                    }
                } else {
                    c.add(existingElem);
                }
            }
        }

        /**
         * Sets a property value using property information from another bean.
         *
         * <p>This method delegates to {@link #setPropValue(Object, PropInfo, Object, boolean)}
         * with {@code ignoreUnmatchedProperty} set to {@code false}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Person source = new Person("John", 30);
         * Person target = new Person();
         * PropInfo sourceProp = sourceBeanInfo.getPropInfo("name");
         * targetBeanInfo.setPropValue(target, sourceProp, source.getName());
         * }</pre>
         *
         * @param obj the object to set the property value on
         * @param propInfoFromOtherBean property information from another bean
         * @param propValue the value to set
         * @throws NullPointerException if {@code propInfoFromOtherBean} is {@code null}
         * @throws IllegalArgumentException if no writable property is found for the name or any of its aliases (a
         *         read-only property with no supported write path counts as no match).
         * @throws RuntimeException if storing the value into the matched property fails (see
         *         {@link #setPropValue(Object, String, Object, boolean)})
         * @throws UnsupportedOperationException if the matched name is a nested path through a read-only intermediate property
         *         whose value is {@code null}, or through an intermediate {@link Set} that cannot be updated without breaking
         *         set invariants or losing data (see {@link #setPropValue(Object, String, Object, boolean)})
         */
        public void setPropValue(final Object obj, final PropInfo propInfoFromOtherBean, final Object propValue)
                throws IllegalArgumentException, RuntimeException, UnsupportedOperationException {
            setPropValue(obj, propInfoFromOtherBean, propValue, false);
        }

        /**
         * Sets a property value using property information from another bean with optional unmatched property handling.
         *
         * <p>This method attempts to match properties by name and aliases defined in the
         * property information from the other bean.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Person source = new Person("John", 30);
         * Person target = new Person();
         * PropInfo sourceProp = sourceBeanInfo.getPropInfo("name");
         * boolean wasSet = targetBeanInfo.setPropValue(target, sourceProp, source.getName(), true);
         * }</pre>
         *
         * @param obj the object to set the property value on
         * @param propInfoFromOtherBean property information from another bean
         * @param propValue the value to set
         * @param ignoreUnmatchedProperty if {@code true}, silently ignore properties that don't exist or that are
         *        read-only (no supported write path)
         * @return {@code true} if the property was set, {@code false} if it was ignored
         * @throws NullPointerException if {@code propInfoFromOtherBean} is {@code null}
         * @throws IllegalArgumentException if no writable property is found for the name or any of its aliases and
         *         {@code ignoreUnmatchedProperty} is {@code false}.
         * @throws RuntimeException if storing the value into the matched property fails (see
         *         {@link #setPropValue(Object, String, Object, boolean)})
         * @throws UnsupportedOperationException if the matched name is a nested path through a read-only intermediate property
         *         whose value is {@code null}, or through an intermediate {@link Set} that cannot be updated without breaking
         *         set invariants or losing data (see {@link #setPropValue(Object, String, Object, boolean)})
         */
        public boolean setPropValue(final Object obj, final PropInfo propInfoFromOtherBean, final Object propValue, final boolean ignoreUnmatchedProperty)
                throws IllegalArgumentException, RuntimeException, UnsupportedOperationException {
            if (propInfoFromOtherBean.aliases.isEmpty()) {
                return setPropValue(obj, propInfoFromOtherBean.name, propValue, ignoreUnmatchedProperty);
            } else {
                if (setPropValue(obj, propInfoFromOtherBean.name, propValue, true)) {
                    return true;
                }

                for (final String alias : propInfoFromOtherBean.aliases) {
                    if (setPropValue(obj, alias, propValue, true)) {
                        return true;
                    }
                }

                if (!ignoreUnmatchedProperty) {
                    throw new IllegalArgumentException(
                            "No setter method found with property name: " + propInfoFromOtherBean.name + " in class: " + clazz.getCanonicalName());
                }

                return false;
            }
        }

        /**
         * {@code Beans.normalizePropName} without the memoization: {@link Strings#toCamelCase(String)} plus the
         * single {@code "class" -> "clazz"} keyword remapping that method applies, computed fresh so an unknown
         * spelling is never written into Beans' name pools or NameUtil's process-global pool. A copy of
         * {@code Beans.normalizePropNameUncached} (package-private there, different package here) - keep the two
         * in sync.
         *
         * @param propName the caller-supplied spelling; returned as-is if empty
         * @return the normalized spelling
         */
        private static String normalizePropNameUncached(final String propName) {
            if (Strings.isEmpty(propName)) {
                return propName;
            }

            final String camel = Strings.toCamelCase(propName);

            return "class".equalsIgnoreCase(camel) ? "clazz" : camel;
        }

        /**
         * Resolves a tolerant spelling against this bean's bound names by <b>best</b> match: the lowest
         * {@link #aliasRank} wins and the first entry wins a tie, instead of the first entry any alias rule
         * accepts (which made {@code "haschildren"} resolve to {@code children} whenever that was reached first).
         *
         * <p>Nested paths win over the class-qualified alias: when the best match is the qualified form
         * ({@code "node.name"} read as {@code Node.name}) but the head segment names a property whose type is a bean
         * class on which the remainder resolves, {@code null} is returned so {@link #getPropInfoChain(String)} can
         * handle the path. Names longer than 128 characters (after trimming) never match.</p>
         *
         * <p>A copy of {@code Beans.resolveAlias} (private there, different package here; sharing one would need
         * new public API). Keep the two in sync - they have diverged before. Both decide the nested-path override
         * with {@code ParserUtil.getBeanInfo(headType).getPropInfo(tail)}, so a tail backed
         * only by a public field is a nested path for both, and the {@code Beans.getPropGetter} fallback in
         * {@link #getPropInfo(String)} can no longer re-resolve such a name to the outer property.</p>
         *
         * @param propName the caller-supplied spelling
         * @return the best match, or {@code null}
         */
        private PropInfo resolveAlias(final String propName) {
            // Trim before measuring: the cap is about the length of the name, not of the caller's padding.
            final String input = propName.trim();

            if (input.length() > 128) {
                return null;
            }

            final int dot = input.indexOf(SK._PERIOD);
            final String head = dot > 0 ? input.substring(0, dot) : null;
            // computed once per lookup rather than once per candidate inside aliasRank.
            final String inputWithoutUnderscores = input.indexOf(SK._UNDERSCORE) >= 0 ? input.replace(SK.UNDERSCORE, Strings.EMPTY) : null;
            PropInfo headProp = null;
            PropInfo best = null;
            int bestRank = Integer.MAX_VALUE;

            for (final Map.Entry<String, PropInfo> entry : propInfoMap.entrySet()) { //NOSONAR
                if (head != null && headProp == null && head.equalsIgnoreCase(entry.getKey())) {
                    headProp = entry.getValue();
                }

                final int rank = aliasRank(simpleClassName, input, inputWithoutUnderscores, entry.getKey());

                if (rank != 0 && rank < bestRank) {
                    best = entry.getValue();
                    bestRank = rank;

                    if (rank == 1) {
                        break;
                    }
                }
            }

            if (bestRank == 3 && headProp != null && dot < input.length() - 1) {
                final Type<?> headType = headProp.type.isCollection() ? headProp.type.elementType() : headProp.type;
                if (Beans.isBeanClass(headType.javaType()) && ParserUtil.getBeanInfo(headType.reflectType()).getPropInfo(input.substring(dot + 1)) != null) {
                    return null;
                }
            }

            return best;
        }

        /**
         * How well the trimmed spelling {@code input} names the property {@code propNameByMethod}: {@code 1}
         * case-insensitive equal, {@code 2} equal once underscores are removed, {@code 3} the class-qualified form
         * {@code SimpleClassName.prop}, {@code 4} equal once a get/set/is/has prefix is removed; {@code 0} no match.
         * A copy of {@code Beans.aliasRank} - keep the two in sync.
         *
         * @param simpleClassName the simple name of the class containing the property
         * @param input the trimmed caller-supplied spelling
         * @param inputWithoutUnderscores {@code input} with every underscore removed, or {@code null} when it has
         *        none; computed once per lookup by {@link #resolveAlias(String)}, not once per candidate
         * @param propNameByMethod the bound property name
         * @return the rank, {@code 0} for no match
         */
        private static int aliasRank(final String simpleClassName, final String input, final String inputWithoutUnderscores, final String propNameByMethod) {
            if (input.equalsIgnoreCase(propNameByMethod)) {
                return 1;
            }

            // The underscore-stripped spelling is computed once per lookup by resolveAlias. Qualified and
            // accessor-prefixed forms are compared in place, without a temporary String per candidate.
            if (inputWithoutUnderscores != null && inputWithoutUnderscores.equalsIgnoreCase(propNameByMethod)) {
                return 2;
            }

            if (input.length() == (simpleClassName.length() + 1 + propNameByMethod.length()) && input.charAt(simpleClassName.length()) == SK._PERIOD
                    && input.regionMatches(true, 0, simpleClassName, 0, simpleClassName.length())
                    && input.regionMatches(true, simpleClassName.length() + 1, propNameByMethod, 0, propNameByMethod.length())) {
                return 3;
            }

            if ((input.length() == propNameByMethod.length() + 3 && input.length() > 3
                    && (input.startsWith(GET) || input.startsWith(SET) || input.startsWith(HAS))
                    && input.regionMatches(true, 3, propNameByMethod, 0, propNameByMethod.length()))
                    || (input.length() == propNameByMethod.length() + 2 && input.length() > 2 && input.startsWith(IS)
                            && input.regionMatches(true, 2, propNameByMethod, 0, propNameByMethod.length()))) {
                return 4;
            }

            return 0;
        }

        /**
         * Gets a queue of property information for nested property paths.
         *
         * <p>This method parses dot-separated property paths and returns a list of
         * PropInfo objects representing each level of the path. Resolved generic arguments are
         * retained for the root bean, intermediate beans, and intermediate collection element types.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<PropInfo> queue = beanInfo.getPropInfoChain("address.street.name");
         * // Returns [PropInfo(address), PropInfo(street), PropInfo(name)]
         * }</pre>
         *
         * @param propName the property path (e.g., "address.street")
         * @return an immutable list holding one PropInfo per path segment; an empty list if {@code propName}
         *         contains no {@code '.'} separator, or if any segment cannot be resolved
         * @throws IllegalArgumentException if {@code propName} is {@code null}
         */
        public List<PropInfo> getPropInfoChain(final String propName) throws IllegalArgumentException {
            N.checkArgNotNull(propName, cs.propName);

            List<PropInfo> propInfoQueue = propInfoQueueMap.get(propName);

            if (propInfoQueue == null) {
                // A name without a separator can never be a chain. Answer without caching: the tolerant map/bean
                // paths ask for every unmatched flat key, and each one would otherwise pin an empty list here.
                if (propName.indexOf(PROP_NAME_SEPARATOR) < 0) {
                    return N.emptyList();
                }

                propInfoQueue = new ArrayList<>();

                final String[] strs = PROP_NAME_SPLITTER.splitToArray(propName);

                if (strs.length > 1) {
                    BeanInfo propBeanInfo = this;

                    PropInfo propInfo = null;

                    for (int i = 0, len = strs.length; i < len; i++) {
                        propInfo = propBeanInfo == null ? null : propBeanInfo.getPropInfo(strs[i]);

                        if (propInfo == null) {
                            if (i == 0) {
                                return N.emptyList(); // return directly because the first part is not valid property/field name of the target bean class.
                            }

                            propInfoQueue.clear();
                            break;
                        }

                        propInfoQueue.add(propInfo);

                        if (i < len - 1) {
                            // A raw Class loses bindings such as Box<Child>, preventing the next segment from resolving through T.
                            final Type<?> propType = propInfo.type.isCollection() ? propInfo.type.elementType() : propInfo.type;
                            propBeanInfo = Beans.isBeanClass(propType.javaType()) ? ParserUtil.getBeanInfo(propType.reflectType()) : null;
                        }
                    }
                }

                propInfoQueue = N.isEmpty(propInfoQueue) ? N.emptyList() : ImmutableList.wrap(propInfoQueue);

                // Keys are caller-supplied paths; cap the memoization like getPropInfo does.
                if (propName.length() <= MAX_CACHED_PROP_NAME_LENGTH && propInfoQueueMap.size() < MAX_CACHED_PROP_NAMES) {
                    propInfoQueueMap.put(propName, propInfoQueue);
                }
            }

            return propInfoQueue;
        }

        /**
         * Reads property information from a character buffer for efficient parsing.
         *
         * <p>This method is used internally by parsers for fast property lookup
         * during deserialization. A unique name length selects its candidate directly; other default names are
         * found by an allocation-free binary search. A key that matches neither shortcut (an alias, a column name,
         * another naming-policy spelling or an unknown key) is then looked up by its text.</p>
         *
         * <p>For a bound spelling (a property name, alias, column name or naming-policy spelling) the answer is the
         * same one {@link #getPropInfo(String)} gives for the exact text: when two
         * properties share a naming-policy spelling or column name (for example {@code userName} and
         * {@code user_name} both spell {@code USER_NAME}), the explicit binding - {@code @Column}, alias, then
         * declaration order - wins, whichever property the length shortcut proposed.</p>
         *
         * <p>Unlike {@link #getPropInfo(String)}, this method does not resolve tolerant spellings such as
         * {@code firstname} or {@code getFirstName} for {@code firstName}: it returns {@code null} for them unless
         * {@code getPropInfo} has already resolved (and memoized) that spelling. A caller that needs tolerant matching
         * falls back to {@code getPropInfo} on {@code null}, as the JSON parser does.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * char[] buffer = "name".toCharArray();
         * PropInfo propInfo = beanInfo.readPropInfo(buffer, 0, buffer.length);
         * }</pre>
         *
         * @param cbuf the character buffer containing the property name
         * @param fromIndex the starting index in the buffer (inclusive)
         * @param toIndex the ending index in the buffer (exclusive)
         * @return the PropInfo if found, {@code null} otherwise
         * @throws NullPointerException if {@code cbuf} is {@code null} when {@code fromIndex != toIndex}
         * @throws IndexOutOfBoundsException if the specified range is out of bounds for {@code cbuf}
         */
        @Override
        public PropInfo readPropInfo(final char[] cbuf, final int fromIndex, final int toIndex) {
            final int len = toIndex - fromIndex;

            if (len == 0) {
                return null;
            }

            PropInfo propInfo = null;
            boolean matchedDefaultTag = false;

            if (len <= maxPropNameLength) {
                if (len < propInfoArray.length) {
                    propInfo = propInfoArray[len];
                }

                if (propInfo == null) {
                    int low = 0;
                    int high = sortedPropInfos.length - 1;

                    while (low <= high) {
                        final int mid = (low + high) >>> 1;
                        final PropInfo candidate = sortedPropInfos[mid];
                        final char[] name = candidate.jsonNameTags[defaultNameIndex].name;
                        final int cmp = Arrays.compare(cbuf, fromIndex, toIndex, name, 0, name.length);

                        if (cmp < 0) {
                            high = mid - 1;
                        } else if (cmp > 0) {
                            low = mid + 1;
                        } else {
                            propInfo = candidate;
                            matchedDefaultTag = true;
                            break;
                        }
                    }
                }
            }

            if (propInfo != null && !(matchedDefaultTag && !hasSharedNameTags) && !matches(cbuf, fromIndex, len, propInfo.name)) {
                if (!matchedDefaultTag && !matchesNameTagOrColumn(propInfo, cbuf, fromIndex, len)) {
                    propInfo = null;
                } else if (hasSharedNameTags) {
                    // The shortcut candidate matched only through a derived spelling, and in this bean some
                    // derived spelling belongs to another property: let the exact binding decide, so that the
                    // JSON path routes the key exactly like getPropInfo (map/XML/Avro) does. Beans without such
                    // a collision, and every exact-name key, never reach this allocation.
                    final PropInfo exact = propInfoMap.get(new String(cbuf, fromIndex, len));

                    if (exact != null) {
                        propInfo = exact;
                    }
                }
            }

            if (propInfo == null) {
                final String propName = new String(cbuf, fromIndex, len);
                propInfo = propInfoMap.get(propName);

                if (propInfo == null) {
                    propInfo = fuzzyPropInfoMap.get(propName);
                }
            }

            return propInfo;
        }

        private boolean matchesNameTagOrColumn(final PropInfo propInfo, final char[] cbuf, final int fromIndex, final int length) {
            JsonNameTag prevTag = null;
            for (final JsonNameTag nameTag : propInfo.jsonNameTags) {
                if (nameTag == prevTag) {
                    continue;
                }
                prevTag = nameTag;
                if (matches(cbuf, fromIndex, length, nameTag.name)) {
                    return true;
                }
            }

            if (propInfo.columnName.isPresent()) {
                return matches(cbuf, fromIndex, length, propInfo.columnName.get());
            }

            return false;
        }

        private boolean matches(final char[] cbuf, final int fromIndex, final int length, final String propName) {
            if (propName == null || propName.length() != length) {
                return false;
            }

            for (int i = 0; i < length; i++) {
                if (cbuf[fromIndex + i] != propName.charAt(i)) {
                    return false;
                }
            }

            return true;
        }

        private boolean matches(final char[] cbuf, final int fromIndex, final int length, final char[] propName) {
            if (propName == null || propName.length != length) {
                return false;
            }

            for (int i = 0; i < length; i++) {
                if (cbuf[fromIndex + i] != propName[i]) {
                    return false;
                }
            }

            return true;
        }

        /**
         * Checks if this class has the specified annotation.
         *
         * <p>This method checks for annotations on the class, all its superclasses and the interfaces they implement.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * if (beanInfo.isAnnotationPresent(Entity.class)) {
         *     // Process as entity
         * }
         * }</pre>
         *
         * @param annotationClass the annotation class to check for
         * @return {@code true} if the annotation is present, {@code false} otherwise
         */
        public boolean isAnnotationPresent(final Class<? extends Annotation> annotationClass) {
            return annotations.containsKey(annotationClass);
        }

        /**
         * Gets the specified annotation from this class.
         *
         * <p>This method returns annotations from the class, any of its superclasses or any interface they implement.
         * When several of them declare the annotation, the class's own declaration wins, then one on an interface the
         * class implements (directly or through another interface), then one on its superclass, then on the
         * superclass's interfaces, and so on up the hierarchy. An annotation type meta-annotated with
         * {@link java.lang.annotation.Inherited @Inherited} is the exception: {@link Class#getAnnotations()} of the class
         * already reports the declaration of its nearest annotated superclass, so a declaration on the class or on any
         * superclass wins over one on an interface.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Table tableAnnotation = beanInfo.getAnnotation(Table.class);
         * if (tableAnnotation != null) {
         *     String tableName = tableAnnotation.value();
         * }
         * }</pre>
         *
         * @param <T> the annotation type
         * @param annotationClass the annotation class to retrieve
         * @return the annotation instance, or {@code null} if not present
         */
        public <T extends Annotation> T getAnnotation(final Class<T> annotationClass) {
            return (T) annotations.get(annotationClass);
        }

        /**
         * Collects all annotations from the class hierarchy.
         *
         * <p>This method traverses the class hierarchy from superclasses to the target class,
         * collecting all annotations. Annotations on subclasses override those on superclasses, and the interfaces
         * a class implements override its superclass - except for {@code @Inherited} annotation types, whose
         * superclass declaration {@link Class#getAnnotations()} reports on the subclass itself (see
         * {@link #getAnnotation(Class)}).</p>
         *
         * @param targetClass the class to collect annotations from
         * @return a map of annotation types to annotation instances
         */
        private Map<Class<? extends Annotation>, Annotation> getAnnotations(final Class<?> targetClass) {
            final Map<Class<? extends Annotation>, Annotation> annos = new HashMap<>();

            final Set<Class<?>> classes = ClassUtil.getAllSuperTypes(targetClass);
            N.reverse(classes);
            classes.add(targetClass);

            for (final Class<?> e : classes) {
                if (N.notEmpty(e.getAnnotations())) {
                    for (final Annotation anno : e.getAnnotations()) {
                        annos.put(anno.annotationType(), anno);
                    }
                }
            }

            return annos;
        }

        /**
         * Creates a new instance of this bean class using the no-args constructor.
         *
         * <p>If no no-args constructor is available, the all-args constructor is invoked
         * with default values for every argument.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BeanInfo beanInfo = ParserUtil.getBeanInfo(Person.class);
         * Person person = beanInfo.newInstance();
         * }</pre>
         *
         * @param <T> the type of the instance
         * @return a new instance of the bean class
         * @throws RuntimeException if the selected bean constructor is unavailable, cannot be invoked, or throws an exception
         */
        @Beta
        <T> T newInstance() throws RuntimeException {
            return (T) (noArgsConstructor == null ? ClassUtil.invokeConstructor(allArgsConstructor, defaultFieldValues)
                    : ClassUtil.invokeConstructor(noArgsConstructor));
        }

        /**
         * Creates a new instance of this bean class using the specified arguments.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BeanInfo beanInfo = ParserUtil.getBeanInfo(Person.class);
         * Person person = beanInfo.newInstance("John", 30);
         * }</pre>
         *
         * @param <T> the type of the instance
         * @param arguments constructor arguments
         * @return a new instance of the bean class
         * @throws RuntimeException if the selected constructor is unavailable, its arguments are incompatible, or its invocation throws an exception
         */
        @Beta
        <T> T newInstance(final Object... arguments) throws RuntimeException {
            if (N.isEmpty(arguments)) {
                return newInstance();
            }

            return (T) ClassUtil.invokeConstructor(allArgsConstructor, arguments);
        }

        /**
         * Creates an intermediate result object for bean construction.
         *
         * <p>For immutable beans, this returns either a builder instance or an array
         * to collect constructor arguments. For mutable beans, returns a new instance.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Object result = beanInfo.createBeanResult();
         * // For immutable beans: returns builder or args array
         * // For mutable beans: returns new instance
         * }</pre>
         *
         * @return an intermediate object for bean construction
         * @throws UnsupportedOperationException if the immutable bean has neither a builder nor an all-arguments constructor
         * @throws RuntimeException if invoking the bean constructor or creating its builder is not possible or throws an exception
         */
        @Beta
        public Object createBeanResult() throws UnsupportedOperationException, RuntimeException {
            if (isImmutable) {
                return builderInfo != null ? builderInfo.newBuilder() : createArgsForConstructor();
            }

            // The direct call invokes the constructor N.newInstance(clazz) would resolve for this class, minus the
            // per-instance re-classification of the class (see invokeNoArgsConstructorDirectly).
            return invokeNoArgsConstructorDirectly ? ClassUtil.invokeConstructor(noArgsConstructor) : N.newInstance(clazz);
        }

        /**
         * Finalizes bean construction from an intermediate result object.
         *
         * <p>For immutable beans with builders, calls the build method. For immutable
         * beans without builders, calls the all-args constructor. For mutable beans,
         * returns the object as-is.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Object intermediate = beanInfo.createBeanResult();
         * beanInfo.setPropValue(intermediate, "name", "Ada");
         * Person person = beanInfo.finishBeanResult(intermediate);
         * }</pre>
         *
         * @param <T> the type of the finished bean
         * @param result the intermediate result from createBeanResult (may be {@code null})
         * @return the finished bean instance, or {@code null} if {@code result} is {@code null}
         * @throws RuntimeException if {@code result} has the wrong representation for this bean, its constructor arguments are incompatible, or its
         *         constructor or builder build method throws an exception
         */
        @Beta
        public <T> T finishBeanResult(final Object result) throws RuntimeException {
            if (result == null) {
                return null;
            }

            return isImmutable ? (builderInfo != null ? (T) builderInfo.build(result) : newInstance(((Object[]) result))) : (T) result;
        }

        /**
         * Creates an array of default values for all constructor arguments.
         *
         * <p>This method is used internally when constructing immutable beans without builders.</p>
         *
         * @return an array of default values matching the all-args constructor
         * @throws UnsupportedOperationException if no all-args constructor exists
         */
        private Object[] createArgsForConstructor() throws UnsupportedOperationException {
            if (allArgsConstructor == null) {
                throw new UnsupportedOperationException("No all arguments constructor found in class: " + ClassUtil.getCanonicalClassName(clazz));
            }

            return defaultFieldValues.clone();
        }

        /**
         * Computes the hash code for this BeanInfo based on the represented Java type.
         *
         * @return the hash code value
         */
        @Override
        public int hashCode() {
            final java.lang.reflect.Type key = javaType != null ? javaType : clazz;
            return (key == null) ? 0 : key.hashCode();
        }

        /**
         * Checks if this BeanInfo equals another object.
         *
         * <p>Two BeanInfo instances are considered equal if they represent the same Java type.</p>
         *
         * @param obj the object to compare with
         * @return {@code true} if the objects are equal
         */
        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof BeanInfo other)) {
                return false;
            }
            final java.lang.reflect.Type key = javaType != null ? javaType : clazz;
            final java.lang.reflect.Type otherKey = other.javaType != null ? other.javaType : other.clazz;
            return N.equals(otherKey, key);
        }

        /**
         * Returns the canonical class name of the bean type this {@code BeanInfo} describes.
         *
         * <p>Useful for logging and debugging; the value is the same as
         * {@link ClassUtil#getCanonicalClassName(Class)} applied to the represented class.</p>
         *
         * @return the canonical name of the bean class; never {@code null} for a valid {@code BeanInfo}
         */
        @Override
        public String toString() {
            return ClassUtil.getCanonicalClassName(clazz);
        }
    }

    /**
     * Represents metadata and runtime information about a property (field or getter/setter pair) in a Java class.
     *
     * <p>This class encapsulates all the information needed to access and manipulate a property at runtime,
     * including reflection metadata, type information, formatting rules, and database mapping details.
     * It serves as a central hub for property introspection and manipulation in serialization/deserialization
     * and ORM contexts.</p>
     *
     * <p>Key features:</p>
     * <ul>
     *   <li>Unified access to properties via fields or methods</li>
     *   <li>Support for various date/time and number formatting options</li>
     *   <li>JSON/XML serialization configuration</li>
     *   <li>Database column mapping information</li>
     *   <li>Performance optimizations for property access</li>
     *   <li>Support for immutable beans and builder patterns</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Person {
     *     public String name;
     * }
     * Person person = new Person();
     * person.name = "old value";
     * PropInfo propInfo = ParserUtil.getBeanInfo(Person.class).getPropInfo("name");
     * Object value = propInfo.getPropValue(person); // returns "old value"
     * propInfo.setPropValue(person, "new value");
     * }</pre>
     *
     * @see BeanInfo
     * @see Type
     * @see JsonXmlField
     */
    public static class PropInfo {
        private static final Pattern JSON_NUMBER_TOKEN = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");

        /**
         * The class that declares this property.
         * This is the class where the field or getter method is defined.
         */
        public final Class<Object> declaringClass;

        /**
         * The name of the property.
         * This is typically the field name or the property name derived from getter/setter methods.
         */
        public final String name;

        /**
         * Immutable list of alternative names (aliases) for this property.
         * These can be used during deserialization to map different input names to this property.
         */
        public final ImmutableList<String> aliases;

        /**
         * The Type object representing this property's type.
         * This includes generic type information for parameterized types.
         */
        public final Type<Object> type;

        /**
         * The Type object specifically for JSON/XML serialization.
         * May differ from the general type if custom type mappings are specified.
         */
        public final Type<Object> jsonXmlType;

        /**
         * The Type object specifically for database operations.
         * May differ from the general type if custom database type mappings are specified.
         */
        public final Type<Object> dbType;

        /**
         * The Java class type of this property.
         * For collections, this is the collection type, not the element type.
         */
        public final Class<Object> clazz;

        /**
         * Immutable map of all annotations present on this property.
         * Includes annotations from the field, getter, and setter.
         */
        public final ImmutableMap<Class<? extends Annotation>, Annotation> annotations;

        /**
         * The Field object for direct field access, or {@code null} if property is only accessible via methods.
         */
        public final Field field;

        /**
         * The getter method for this property, or {@code null} if the property has no getter (it is then backed by {@link #field}).
         */
        public final Method getMethod;

        /**
         * The setter method for this property, or {@code null} if it has none. For a bean built through a builder,
         * this is the setter declared by the <i>builder</i> class, invoked on the builder instance (see
         * {@link #setPropValue(Object, Object)}).
         */
        public final Method setMethod;

        final VarHandle fieldHandle;
        private final boolean isFieldVolatile;

        //    final MethodHandle getMethodHandle;
        //    final MethodHandle setMethodHandle;

        /**
         * Indicates whether the field is accessible for direct read access.
         * True if the field exists, is accessible, and not marked for method-only access.
         */
        final boolean isFieldGettable;

        /**
         * Indicates whether the field is settable directly.
         * True if the field is accessible and not final (and not in a builder pattern).
         */
        final boolean isFieldSettable;

        final boolean isFieldHandleGettable;
        final boolean isFieldHandleSettable;

        //    final boolean isMethodHandleGettable;
        //    final boolean isMethodHandleSettable;

        /**
         * Array of JSON name tags for custom JSON field naming.
         */
        final JsonNameTag[] jsonNameTags;

        /**
         * Array of XML name tags for custom XML element/attribute naming.
         */
        final XmlNameTag[] xmlNameTags;

        /**
         * The date format pattern for formatting/parsing date values.
         * Null if no specific format is specified.
         */
        final String dateFormat;

        /**
         * The timezone to use for date/time operations.
         * Defaults to system timezone if not specified.
         */
        final TimeZone timeZone;

        /**
         * The ZoneId corresponding to the timezone.
         * Used for Java 8+ time API operations.
         */
        final ZoneId zoneId;

        /**
         * Pre-compiled DateTimeFormatter for Java 8+ date/time types.
         * Null if no date format is specified, if the format is the {@code "long"} epoch-millis marker, or if a
         * {@code java.util.Date}, {@code Calendar}, {@code Timestamp} or Joda-Time property's pattern is valid only in that
         * property's own pattern syntax.
         */
        final DateTimeFormatter dateTimeFormatter;

        /**
         * Indicates whether this property should be serialized as raw JSON value.
         * When {@code true}, the value is written directly without quotes or escaping.
         */
        final boolean isJsonRawValue;

        /**
         * Holder for Joda-Time formatter, if Joda-Time is available.
         * Null if no date format is specified or Joda-Time is not on the classpath.
         */
        final JodaDateTimeFormatterHolder jodaDTFH;

        /**
         * Indicates whether the date format is "long" (epoch milliseconds).
         */
        final boolean isLongDateFormat;

        /**
         * Prototype number format for formatting/parsing numeric values.
         * Null if no specific format is specified. Not used concurrently — callers must use
         * {@link #numberFormatTL} (or clone) because {@link NumberFormat} is not thread-safe.
         */
        final NumberFormat numberFormat;

        /**
         * Shared per-thread {@link DecimalFormat} cache (from {@code cachedNumberFormatTL}, keyed by pattern and
         * {@code parseBigDecimal} mode) to avoid synchronized parse/format on the hot path.
         * {@code null} when {@link #numberFormat} is {@code null}.
         */
        private final ThreadLocal<NumberFormat> numberFormatTL;

        /**
         * The (boxed) property class a number-format read must hand back; {@code null} when
         * {@link #numberFormat} is {@code null}. Boxed so a {@code Double} parsed for a primitive
         * {@code double} property is recognized as already having the right type.
         */
        private final Class<?> numberTargetClass;

        /**
         * Indicates whether any formatting (date or number) is specified for this property.
         */
        final boolean hasFormat;

        /**
         * Indicates whether this property is transient and should be skipped during serialization.
         * True if marked with @Transient annotation or has the transient modifier.
         */
        public final boolean isTransient;

        /**
         * The JSON/XML exposure setting for this property.
         * Controls when this property should be included in serialization/deserialization.
         *
         * <p>Taken from {@code @JsonXmlField(direction = ...)} when declared; otherwise {@link Direction#BOTH}.
         * A read-only property ({@link #isReadOnlyProperty}) whose direction is {@code BOTH} - by default or as
         * declared - is {@link Direction#SERIALIZE_ONLY} instead, so that a document carrying its value is read
         * without error and the value is skipped.</p>
         */
        public final Direction jsonXmlExpose;

        /**
         * Indicates whether this property is marked as an identifier (primary key).
         * True if annotated with @Id or listed in id property names.
         */
        public final boolean isMarkedAsId;

        /**
         * Indicates whether this property is marked as a read-only identifier.
         * True if annotated with @ReadOnlyId, is an @Id with @ReadOnly, or listed in read-only id property names.
         */
        public final boolean isMarkedAsReadOnlyId;

        /**
         * Indicates whether this property is explicitly marked as a database column.
         * True if annotated with @Column (from any supported persistence API).
         */
        public final boolean isMarkedAsColumn;

        /**
         * Indicates whether this property represents a sub-entity relationship.
         * True if the type is a bean or collection of beans and not marked as a column.
         */
        public final boolean isSubEntity;

        /**
         * The database column name for this property.
         * Empty if no custom column name is specified.
         */
        public final Optional<String> columnName;

        /**
         * The table alias prefix for entity properties.
         * Used in SQL generation for disambiguating columns from different tables.
         */
        public final Optional<String> tablePrefix;

        /**
         * Indicates whether this property can be set through its getter method.
         * True for certain collection/map properties in XML binding contexts.
         */
        final boolean canSetFieldByGetMethod;

        /**
         * {@code true} when this property has no permitted field write, setter or supported getter-returned
         * collection to fill, and is not a component of an immutable bean assembled through a constructor or builder.
         * This includes a backing field restricted by {@link AccessFieldByMethod} when there is no write accessor.
         * {@link #setPropValue(Object, Object)} rejects such a property. It is exposed as {@link Direction#SERIALIZE_ONLY},
         * so parsers skip its value on input, unless its field's {@link JsonXmlField} explicitly declares
         * {@link Direction#SERIALIZE_ONLY} or {@link Direction#DESERIALIZE_ONLY}. A {@code @JsonXmlField} that leaves the
         * direction at {@code BOTH} - typically one used only to rename or format the field - does not ask for input
         * the property cannot accept, so it is treated as serialize-only as well; an explicit
         * {@code DESERIALIZE_ONLY} still makes deserialization reject the write.
         */
        public final boolean isReadOnlyProperty;

        private static final Type<String> STRING_TYPE = Type.of(String.class);
        private static final Map<String, ThreadLocal<NumberFormat>> NUMBER_FORMAT_TL_CACHE = new ConcurrentHashMap<>();

        private static ThreadLocal<NumberFormat> cachedNumberFormatTL(final String pattern, final boolean parseBigDecimal) {
            final String key = (parseBigDecimal ? "B:" : "D:") + pattern;
            ThreadLocal<NumberFormat> cached = NUMBER_FORMAT_TL_CACHE.get(key);
            if (cached != null) {
                return cached;
            }
            final ThreadLocal<NumberFormat> created = ThreadLocal.withInitial(() -> {
                final DecimalFormat df = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(java.util.Locale.ROOT));
                if (parseBigDecimal) {
                    df.setParseBigDecimal(true);
                }
                return df;
            });
            if (NUMBER_FORMAT_TL_CACHE.size() < POOL_SIZE) {
                final ThreadLocal<NumberFormat> existing = NUMBER_FORMAT_TL_CACHE.putIfAbsent(key, created);
                return existing != null ? existing : created;
            }
            return created;
        }

        /**
         * The ordinal position of this field in the bean (or constructor slot index, {@code -1} when not a constructor parameter).
         * Used for array-based storage in immutable beans.
         */
        int fieldOrder;

        /** Explicit custom field name from {@code @JsonXmlField}, {@code @JSONField}, or {@code @JsonProperty}, or {@code null}. */
        final String customFieldName;

        /**
         * Indicates whether this property belongs to an immutable bean.
         */
        final boolean isImmutableBean;

        /**
         * Indicates whether this property is set via a builder pattern.
         */
        final boolean isByBuilder;

        /**
         * Counter for tracking repeated failures in setting property values.
         * Used for performance optimization to avoid repeated conversion attempts.
         */
        volatile int failureCountForSetProp = 0;

        /**
         * Constructs a new PropInfo instance with complete metadata about a property.
         *
         * <p>This constructor performs extensive initialization including:</p>
         * <ul>
         *   <li>Annotation processing from field and methods</li>
         *   <li>Type resolution with generic information</li>
         *   <li>Format configuration (date/number)</li>
         *   <li>Database mapping detection</li>
         *   <li>Accessibility configuration</li>
         * </ul>
         *
         * @param propName the name of the property
         * @param field the field object (may be {@code null} for method-only properties)
         * @param getMethod the getter method (may be {@code null} for write-only properties)
         * @param setMethod the setter method (may be {@code null} for read-only properties)
         * @param jsonXmlConfig configuration for JSON/XML processing
         * @param classAnnotations annotations from the declaring class
         * @param fieldOrder the ordinal position of this field
         * @param isImmutableBean whether this property belongs to an immutable bean
         * @param isByBuilder whether this property uses builder pattern
         * @param idPropNames list of property names that are identifiers
         * @param readOnlyIdPropNames list of property names that are read-only identifiers
         * @param typeParamArgMap mapping of type variables to actual types for generic resolution
         * @throws IllegalArgumentException if the {@code @Type} annotation names a type with surrounding whitespace or a type class without
         *         a usable constructor, the custom name or the column name has surrounding whitespace, or the date or number format is not a
         *         valid pattern
         * @throws UnsupportedOperationException if the long date format is selected for LocalDate or LocalTime
         */
        PropInfo(final String propName, final Field field, final Method getMethod, final Method setMethod, final JsonXmlConfig jsonXmlConfig,
                final ImmutableMap<Class<? extends Annotation>, Annotation> classAnnotations, final int fieldOrder, final boolean isImmutableBean,
                final boolean isByBuilder, final List<String> idPropNames, final List<String> readOnlyIdPropNames,
                final Map<TypeVariable<?>, java.lang.reflect.Type> typeParamArgMap) throws IllegalArgumentException, UnsupportedOperationException {
            this(propName, field, getMethod, setMethod, jsonXmlConfig, classAnnotations, fieldOrder, isImmutableBean, isByBuilder, idPropNames,
                    readOnlyIdPropNames, typeParamArgMap, null, null);
        }

        @SuppressWarnings("deprecation")
        PropInfo(final String propName, final Field field, final Method getMethod, final Method setMethod, final JsonXmlConfig jsonXmlConfig,
                final ImmutableMap<Class<? extends Annotation>, Annotation> classAnnotations, final int fieldOrder, final boolean isImmutableBean,
                final boolean isByBuilder, final List<String> idPropNames, final List<String> readOnlyIdPropNames,
                final Map<TypeVariable<?>, java.lang.reflect.Type> typeParamArgMap, final TimeZone sharedDefaultTimeZone, final ZoneId sharedDefaultZoneId)
                throws IllegalArgumentException, UnsupportedOperationException {
            declaringClass = (Class<Object>) (field != null ? field.getDeclaringClass()
                    : (getMethod != null ? getMethod.getDeclaringClass() : setMethod.getDeclaringClass()));
            this.field = field;
            this.name = propName;
            final String[] rawAliases = getAliases(field);
            this.aliases = N.isEmpty(rawAliases) ? ImmutableList.empty() : ImmutableList.wrap(N.toList(rawAliases));

            this.getMethod = getMethod;
            this.setMethod = setMethod;
            this.isByBuilder = isByBuilder;
            final Map<Class<? extends Annotation>, Annotation> rawAnnotations = getAnnotations();
            annotations = rawAnnotations.isEmpty() ? ImmutableMap.empty() : ImmutableMap.wrap(rawAnnotations);

            this.fieldHandle = unreflect(declaringClass, field);
            isFieldVolatile = field != null && Modifier.isVolatile(field.getModifiers());
            //    this.getMethodHandle = unreflect(declaringClass, getMethod);
            //    this.setMethodHandle = unreflect(declaringClass, setMethod);

            final boolean isAccessFieldByMethod = annotations.containsKey(AccessFieldByMethod.class) || classAnnotations.containsKey(AccessFieldByMethod.class);

            if (field != null && !isAccessFieldByMethod) {
                ClassUtil.setAccessibleQuietly(field, true);
            }

            this.isFieldGettable = field != null && !isAccessFieldByMethod && field.isAccessible();
            this.isFieldSettable = field != null && isFieldGettable && !Modifier.isFinal(field.getModifiers()) && !isByBuilder;

            // Must honor @AccessFieldByMethod just like isFieldGettable/isFieldSettable above (and like the ASM
            // path, where fieldAccessIndex is -1 when !isFieldGettable): otherwise getPropValue/setPropValue would
            // prefer the VarHandle and read/write the field directly, bypassing the mandated getter/setter.
            // isFieldHandleSettable must also exclude isByBuilder just like isFieldSettable: setPropValue's target for
            // a builder-based bean is the BUILDER instance, while the VarHandle's coordinate is the BEAN, so the retry
            // branch that prefers the VarHandle threw "ClassCastException: Cannot cast Bean$Builder to Bean" for a
            // non-final field. The Gettable twin must NOT exclude it - getPropValue's target is the finished BEAN,
            // which is how serialization reads a builder-based bean.
            this.isFieldHandleGettable = !isAccessFieldByMethod && fieldHandle != null && fieldHandle.isAccessModeSupported(AccessMode.GET);
            this.isFieldHandleSettable = !isAccessFieldByMethod && fieldHandle != null && fieldHandle.isAccessModeSupported(AccessMode.SET) && !isByBuilder;

            isTransient = annotations.containsKey(Transient.class) || annotations.keySet().stream().anyMatch(it -> it.getSimpleName().equals("Transient"))
                    || (field != null && Modifier.isTransient(field.getModifiers()));

            final java.lang.reflect.Type rawGenericPropType = field != null ? field.getGenericType()
                    : ((!isByBuilder && setMethod != null) || getMethod == null ? setMethod.getGenericParameterTypes()[0] : getMethod.getGenericReturnType());
            final Class<?> propClass = rawClassOf(resolvePropertyType(rawGenericPropType, typeParamArgMap));

            final String annoTypeStr = getAnnoType(this.field, propClass, jsonXmlConfig);
            final String jsonXmlAnnoTypeStr = getJsonXmlAnnoType(this.field, propClass, jsonXmlConfig);
            final String dbAnnoTypeStr = getDBAnnoType(propClass);

            type = getType(annoTypeStr, this.field, this.getMethod, this.setMethod, declaringClass, typeParamArgMap);
            jsonXmlType = Objects.equals(jsonXmlAnnoTypeStr, annoTypeStr) ? type
                    : getType(jsonXmlAnnoTypeStr, this.field, this.getMethod, this.setMethod, declaringClass, typeParamArgMap);
            dbType = Objects.equals(dbAnnoTypeStr, annoTypeStr) ? type
                    : (Objects.equals(dbAnnoTypeStr, jsonXmlAnnoTypeStr) ? jsonXmlType
                            : getType(dbAnnoTypeStr, this.field, this.getMethod, this.setMethod, declaringClass, typeParamArgMap));

            clazz = type.javaType();
            final Class<?> jsonXmlClass = jsonXmlType.javaType();

            final String rawCustomFieldName = getCustomFieldName(field);
            customFieldName = Strings.isEmpty(rawCustomFieldName) ? null : rawCustomFieldName;
            jsonNameTags = getJsonNameTags(propName, field);
            xmlNameTags = getXmlNameTags(propName, field, jsonXmlType.name(), false);

            final String timeZoneStr = Strings.trim(getTimeZone(field, jsonXmlConfig));
            // The class-level dateFormat applies to date/time properties only. propFuncMap also holds String/long/Long
            // (for a FIELD-level dateFormat), but offering them the class-level pattern quoted every long ("id": "123")
            // and shadowed a class-level numberFormat on long/Long properties.
            final boolean isClassLevelDateFormatType = propFuncMap.containsKey(jsonXmlClass) && !String.class.equals(jsonXmlClass)
                    && !long.class.equals(jsonXmlClass) && !Long.class.equals(jsonXmlClass);
            final String dateFormatStr = Strings.trim(getDateFormat(field, isClassLevelDateFormatType ? jsonXmlConfig : null));
            dateFormat = Strings.isEmpty(dateFormatStr) ? null : dateFormatStr;
            if (Strings.isEmpty(timeZoneStr)) {
                timeZone = sharedDefaultTimeZone != null ? sharedDefaultTimeZone : TimeZone.getDefault();
                zoneId = sharedDefaultZoneId != null ? sharedDefaultZoneId : timeZone.toZoneId();
            } else {
                timeZone = TimeZone.getTimeZone(timeZoneStr);
                zoneId = timeZone.toZoneId();
            }
            isLongDateFormat = Strings.isNotEmpty(dateFormat) && "long".equalsIgnoreCase(dateFormat);

            final boolean isJodaDateTimeType = "org.joda.time.DateTime".equals(jsonXmlClass.getName())
                    || "org.joda.time.MutableDateTime".equals(jsonXmlClass.getName());

            // "long" is the epoch-millis marker, not a pattern; DateTimeFormatter.ofPattern would reject it.
            dateTimeFormatter = Strings.isEmpty(dateFormat) || isLongDateFormat || isJodaDateTimeType ? null
                    : newDateTimeFormatter(dateFormat, zoneId, jsonXmlClass);
            isJsonRawValue = isJsonRawValue(field);

            // Only build the Joda holder for Joda-Time properties with a date format, and let invalid-pattern
            // IllegalArgumentException propagate instead of swallowing it and leaving jodaDTFH null.
            jodaDTFH = isJodaDateTimeType && Strings.isNotEmpty(dateFormat) ? new JodaDateTimeFormatterHolder(dateFormat, timeZone) : null;

            if (isLongDateFormat && (java.time.LocalTime.class.isAssignableFrom(jsonXmlClass) || java.time.LocalDate.class.isAssignableFrom(jsonXmlClass))) {
                throw new UnsupportedOperationException("Date format cannot be 'long' for type java.time.LocalTime/LocalDate");
            }

            final String numberFormatStr = Strings.trim(getNumberFormat(field, jsonXmlType.isNumber() ? jsonXmlConfig : null));

            if (Strings.isEmpty(numberFormatStr)) {
                numberFormat = null;
                numberFormatTL = null;
                numberTargetClass = null;
            } else {
                // Use Locale.ROOT-derived symbols so the wire format ("#,##0.00") parses/formats
                // identically on every JVM. Default-locale DecimalFormat would write "1.234,56" on
                // de_DE (German) and "1,234.56" elsewhere, breaking round-trips across systems.
                final DecimalFormat decimalFormat = new DecimalFormat(numberFormatStr, DecimalFormatSymbols.getInstance(java.util.Locale.ROOT));
                final boolean parseBigDecimal = isExactOrIntegralNumberType(jsonXmlClass);

                // DecimalFormat.parse answers Long/Double by default, which silently rounds a BigDecimal
                // (12345678901234567.89 -> ...568) or a BigInteger beyond 2^53. Exact BigDecimal parsing fixes
                // that for the exact and integral targets only: for float/double targets it would turn "-0.00"
                // into BigDecimal 0.00 (no negative zero) and break the -0.0 round trip, and for Number/Object
                // targets it would change the runtime class the caller receives.
                if (parseBigDecimal) {
                    decimalFormat.setParseBigDecimal(true);
                }

                numberFormat = decimalFormat;
                numberFormatTL = cachedNumberFormatTL(numberFormatStr, parseBigDecimal);
                numberTargetClass = ClassUtil.wrap(jsonXmlClass);
            }

            hasFormat = Strings.isNotEmpty(dateFormat) || numberFormat != null;

            boolean tmpIsMarkedToId = annotations.containsKey(Id.class) || annotations.containsKey(ReadOnlyId.class) || idPropNames.contains(propName);

            if (!tmpIsMarkedToId) {
                try {
                    tmpIsMarkedToId = annotations.containsKey(javax.persistence.Id.class);
                } catch (final Throwable e) {
                    // ignore
                }
            }

            if (!tmpIsMarkedToId) {
                try {
                    tmpIsMarkedToId = annotations.containsKey(jakarta.persistence.Id.class);
                } catch (final Throwable e) {
                    // ignore
                }
            }

            isMarkedAsId = tmpIsMarkedToId;

            isMarkedAsReadOnlyId = annotations.containsKey(ReadOnlyId.class) || (isMarkedAsId && annotations.containsKey(ReadOnly.class))
                    || readOnlyIdPropNames.contains(propName);

            String tmpColumnName = null;
            boolean tmpIsMarkedToColumn = false;

            if (annotations.containsKey(Column.class)) {
                tmpIsMarkedToColumn = true;

                tmpColumnName = ((Column) annotations.get(Column.class)).value();

                if (Strings.isEmpty(tmpColumnName)) {
                    tmpColumnName = ((Column) annotations.get(Column.class)).name();
                }
            } else {
                try {
                    if (annotations.containsKey(javax.persistence.Column.class)) {
                        tmpIsMarkedToColumn = true;

                        tmpColumnName = ((javax.persistence.Column) annotations.get(javax.persistence.Column.class)).name();
                    }
                } catch (final Throwable e) {
                    // ignore
                }

                if (!tmpIsMarkedToColumn) {
                    try {
                        if (annotations.containsKey(jakarta.persistence.Column.class)) {
                            tmpIsMarkedToColumn = true;

                            tmpColumnName = ((jakarta.persistence.Column) annotations.get(jakarta.persistence.Column.class)).name();
                        }
                    } catch (final Throwable e) {
                        // ignore
                    }
                }
            }

            if (Strings.isNotEmpty(tmpColumnName) && !tmpColumnName.equals(Strings.strip(tmpColumnName))) {
                throw new IllegalArgumentException("Column name: \"" + tmpColumnName + "\" must not start or end with any whitespace for field: " + field);
            }

            isMarkedAsColumn = tmpIsMarkedToColumn;

            isSubEntity = !isMarkedAsColumn && (type.isBean() || (type.isCollection() && type.elementType().isBean()));

            columnName = Strings.isEmpty(tmpColumnName) ? Optional.empty() : Optional.ofNullable(tmpColumnName);

            final String tmpTableAlias = type.isBean() && clazz.getAnnotation(Table.class) != null ? clazz.getAnnotation(Table.class).alias() : null;

            tablePrefix = Strings.isEmpty(tmpTableAlias) ? Optional.empty() : Optional.of(tmpTableAlias);

            canSetFieldByGetMethod = Beans.isRegisteredXmlBindingClass(declaringClass) && getMethod != null
                    && (Map.class.isAssignableFrom(getMethod.getReturnType()) || Collection.class.isAssignableFrom(getMethod.getReturnType()));

            // A method-only property must not reach the final field.set fallback just because its setter is absent.
            // Constructor/builder slots and supported getter-bound collections still provide valid write paths.
            isReadOnlyProperty = (field == null || isAccessFieldByMethod) && setMethod == null && !canSetFieldByGetMethod && !isImmutableBean;

            // A declared direction wins; a read-only property is implicitly serialize-only, which is exactly what the
            // JSON/XML parsers need to skip its value on read (a document may legitimately carry the computed value
            // this bean wrote out) instead of dereferencing the missing field. BOTH - the annotation's default, which
            // Java cannot tell apart from an explicit BOTH - is narrowed to SERIALIZE_ONLY for a read-only property:
            // a @JsonXmlField used only to rename or format the field must not turn a skipped value into a failure.
            final JsonXmlField.Direction declaredDirection = field != null && field.isAnnotationPresent(JsonXmlField.class)
                    ? field.getAnnotation(JsonXmlField.class).direction()
                    : JsonXmlField.Direction.BOTH;

            jsonXmlExpose = isReadOnlyProperty && declaredDirection == JsonXmlField.Direction.BOTH ? JsonXmlField.Direction.SERIALIZE_ONLY : declaredDirection;

            this.fieldOrder = fieldOrder;
            this.isImmutableBean = isImmutableBean;
        }

        /**
         * Returns {@code true} if {@link #setPropValue(Object, Object)} cannot write this property (either because
         * it is read-only on a mutable bean, or because this bean is immutable and has no constructor parameter or
         * builder setter for this property).
         */
        public boolean isSkippedOnWrite() {
            return isReadOnlyProperty || (isImmutableBean && (isByBuilder ? setMethod == null : fieldOrder < 0));
        }

        // Builds - and so validates - the java.time formatter, which only the java.time readers/writers use. Date, Calendar
        // and Timestamp properties are read and written with SimpleDateFormat syntax, which both accepts patterns java.time
        // rejects ("hh:mm aa", "dd MMMMMM yyyy", '#') and rejects java.time-only patterns ("yyyy-MM-dd VV"). Validate in
        // SimpleDateFormat syntax unconditionally for legacy date types so invalid patterns fail fast at PropInfo construction.
        // java.sql.Date/Time are not in the list: their readers parse with java.time syntax (Dates.parseToLocalDate/LocalTime).
        private static DateTimeFormatter newDateTimeFormatter(final String dateFormat, final ZoneId zoneId, final Class<?> propClass)
                throws IllegalArgumentException {
            final boolean isLegacyDate = propClass == java.util.Date.class || propClass == Calendar.class || propClass == Timestamp.class;

            if (isLegacyDate) {
                new java.text.SimpleDateFormat(dateFormat, java.util.Locale.US).hashCode(); //NOSONAR - validation only
            }

            try {
                return DateTimeFormatter.ofPattern(dateFormat, java.util.Locale.US).withZone(zoneId);
            } catch (final IllegalArgumentException e) {
                if (isLegacyDate) {
                    return null;
                }

                throw e;
            }
        }

        /**
         * Gets the value of this property from the specified object.
         *
         * <p>This method handles different access strategies:</p>
         * <ul>
         *   <li>For immutable beans stored as arrays, directly accesses the array element</li>
         *   <li>For regular objects, uses field access if available, otherwise uses the getter method</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * class Person {
         *     public String name;
         * }
         * Person person = new Person();
         * person.name = "John";
         * PropInfo nameProp = ParserUtil.getBeanInfo(Person.class).getPropInfo("name");
         * String name = nameProp.getPropValue(person); // returns "John"
         * }</pre>
         *
         * @param <T> the expected type of the property value
         * @param obj the object to get the property value from
         * @return the property value, cast to type T (may be {@code null})
         * @throws IndexOutOfBoundsException if this property belongs to an immutable bean, {@code obj} is an {@code Object[]}
         *         constructor-argument buffer, {@code fieldOrder >= 0}, and {@code obj.length <= fieldOrder}
         * @throws RuntimeException if the target is incompatible with this property, or reading its field or invoking its getter
         *         throws an exception
         */
        @SuppressWarnings("unchecked")
        public <T> T getPropValue(final Object obj) throws RuntimeException {
            if (isImmutableBean && obj instanceof Object[]) {
                return (T) (fieldOrder >= 0 ? ((Object[]) obj)[fieldOrder] : type.defaultValue());
            }

            try {
                if (isFieldHandleGettable) {
                    // VarHandle's access mode overrides the field modifier: plain get loses volatile read semantics.
                    return (T) (isFieldVolatile ? fieldHandle.getVolatile(obj) : fieldHandle.get(obj));
                } else {
                    return (T) (isFieldGettable ? field.get(obj) : getMethod.invoke(obj));
                }
            } catch (final Exception e) {
                throw ExceptionUtil.toRuntimeException(e, true);
            }
        }

        /**
         * The message for the {@code UnsupportedOperationException} raised when a value is stored into a
         * read-only property.
         */
        final String readOnlyMessage() {
            return "Property '" + name + "' of class " + ClassUtil.getCanonicalClassName(declaringClass)
                    + " is read-only (no permitted field write, setter, or supported getter-based write); its value cannot be set";
        }

        /**
         * Sets the value of this property on the specified object.
         *
         * <p>This method provides intelligent property setting with the following features:</p>
         * <ul>
         *   <li>Automatic type conversion when necessary</li>
         *   <li>Support for immutable beans and builder patterns</li>
         *   <li>Handling of JSON raw values</li>
         *   <li>Performance optimization for repeated operations</li>
         *   <li>Fallback strategies for different access methods</li>
         * </ul>
         *
         * <p>The method attempts to set the value in the following order:</p>
         * <ol>
         *   <li>Direct field access (if accessible and settable)</li>
         *   <li>Setter method invocation</li>
         *   <li>Setting via getter for collections/maps (XML binding)</li>
         *   <li>Forced field access as last resort, unless {@link AccessFieldByMethod} forbids it</li>
         * </ol>
         *
         * <p>For a builder-based immutable bean {@code obj} is the builder instance, so the value is routed to the
         * <i>builder's</i> setter. A property whose builder declares no setter is silently skipped - the bean's own
         * field cannot be written into the builder, and the builder author chose not to accept that property.</p>
         *
         * <p>For a constructor-based immutable bean, {@code obj} holds constructor arguments. Values already
         * accepted by the constructor, including unboxing followed by primitive widening, are retained; other
         * values use the same configured-type conversion as mutable properties. A {@code null} uses the property's
         * default value, so primitive constructor arguments remain valid.</p>
         * <p>A resolved generic property is converted to its bound type when needed, even when its erased
         * field or setter parameter would accept the original value as {@code Object}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * class Person {
         *     public int age;
         * }
         * Person person = new Person();
         * PropInfo ageProp = ParserUtil.getBeanInfo(Person.class).getPropInfo("age");
         * ageProp.setPropValue(person, 25);
         * ageProp.setPropValue(person, "30");   // value is converted from String
         * }</pre>
         *
         * @param obj the object to set the property value on
         * @param propValue the value to set (will be converted if necessary)
         * @throws UnsupportedOperationException if this property is read-only and cannot accept {@code propValue}
         * @throws RuntimeException if the target cannot accept the property value, conversion to the property type is unsupported,
         *         or accessing the field or invoking its getter or setter throws an exception
         */
        @SuppressFBWarnings
        public void setPropValue(final Object obj, Object propValue) throws UnsupportedOperationException, RuntimeException {
            if (isReadOnlyProperty) {
                throw new UnsupportedOperationException(readOnlyMessage());
            }

            if (isJsonRawValue && propValue != null && !clazz.isAssignableFrom(propValue.getClass())) {
                propValue = N.toJson(propValue);
            }

            propValue = resolvedGenericValue(this, propValue);

            if (isImmutableBean) {
                if (!isByBuilder) {
                    if (fieldOrder >= 0) {
                        ((Object[]) obj)[fieldOrder] = constructorArgument(this, propValue);
                    }
                    return;
                }

                if (setMethod == null) {
                    // `obj` is the BUILDER and the builder declares no setter for this property, so the value has
                    // nowhere to go: every writer below ends up at `field`, which belongs to the BEAN, and writing it
                    // into the builder throws ("Can not set final ... field Bean.x to Bean$Builder"). The builder
                    // author chose not to accept this property, so skip it - the same thing the parsers do for a
                    // value the target cannot take (ignoreUnmatchedProperty defaults to true), and what keeps
                    // fromJson(toJson(bean)), mapToBean(beanToMap(bean)) and copyAs(bean, sameClass) working for a
                    // bean whose builder omits a property the bean itself still serializes.
                    return;
                }
            }

            propValue = propValue == null ? type.defaultValue() : propValue;

            if (failureCountForSetProp > 100 && propValue != null && !clazz.isInstance(propValue) && !acceptsPrimitiveArgument(clazz, propValue.getClass())) {
                // Review 2026-11-28 (owner decision): convert to the Java type (type: @Type first), not jsonXmlType - the two
                // differ only when @Type and @JsonXmlField(type) disagree, and then jsonXmlType names the JSON/XML text type.
                propValue = N.convert(propValue, type);

                try {
                    if (isFieldHandleSettable) {
                        // Preserve the volatile write that the ordinary Field.set path performs for this field.
                        if (isFieldVolatile) {
                            fieldHandle.setVolatile(obj, propValue);
                        } else {
                            fieldHandle.set(obj, propValue);
                        }
                    } else if (isFieldSettable) {
                        field.set(obj, propValue);
                    } else if (setMethod != null) {
                        setMethod.invoke(obj, propValue);
                    } else if (canSetFieldByGetMethod) {
                        Beans.setPropValueByGetter(obj, getMethod, propValue);
                    } else {
                        field.set(obj, propValue);
                    }

                    // A converted success is not evidence that the original value is assignable. Decrementing here
                    // made repeated conversions alternate between counts 100/101 and throw on every other write.
                    // Only a successful unconverted assignment below reduces the counter.
                } catch (IllegalAccessException | InvocationTargetException e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }
            } else {
                try {
                    if (isFieldSettable) {
                        field.set(obj, propValue);
                    } else if (setMethod != null) {
                        setMethod.invoke(obj, propValue);
                    } else if (canSetFieldByGetMethod) {
                        Beans.setPropValueByGetter(obj, getMethod, propValue);
                    } else {
                        field.set(obj, propValue);
                    }

                    if (failureCountForSetProp > 0) {
                        failureCountForSetProp--;
                    }
                } catch (IllegalAccessException | InvocationTargetException e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                } catch (final Exception e) {
                    if (obj != null && (setMethod != null ? setMethod.getDeclaringClass().isInstance(obj) : declaringClass.isInstance(obj))
                            && (propValue == null ? !clazz.isPrimitive()
                                    : (clazz.isInstance(propValue) || acceptsPrimitiveArgument(clazz, propValue.getClass())))) {
                        throw ExceptionUtil.toRuntimeException(e, true);
                    }

                    if (failureCountForSetProp < 1000) {
                        failureCountForSetProp++;
                    }

                    if (logger.isWarnEnabled() && (failureCountForSetProp % 100 == 0)) {
                        logger.warn("Failed to set value for field: {} in class: {} with value type {}", field == null ? name : field.getName(),
                                ClassUtil.getClassName(declaringClass), propValue == null ? "null" : ClassUtil.getClassName(propValue.getClass()));
                    }

                    // Review 2026-11-28 (owner decision): convert to the Java type (type: @Type first), not jsonXmlType - the two
                    // differ only when @Type and @JsonXmlField(type) disagree, and then jsonXmlType names the JSON/XML text type.
                    final Object convertedValue = N.convert(propValue, type);

                    if (convertedValue == propValue) {
                        throw ExceptionUtil.toRuntimeException(e, true);
                    }

                    propValue = convertedValue;

                    try {
                        if (isFieldSettable) {
                            field.set(obj, propValue);
                        } else if (setMethod != null) {
                            setMethod.invoke(obj, propValue);
                        } else if (canSetFieldByGetMethod) {
                            Beans.setPropValueByGetter(obj, getMethod, propValue);
                        } else {
                            field.set(obj, propValue);
                        }
                    } catch (IllegalAccessException | InvocationTargetException e2) {
                        throw ExceptionUtil.toRuntimeException(e2, true);
                    }
                }
            }
        }

        /**
         * Converts an incompatible value when a generic write member has a narrower resolved property type.
         * Reflection accepts any reference in an erased Object field or setter parameter, so its usual
         * argument-mismatch fallback cannot enforce a binding such as T = Integer. Raw JSON normalization
         * runs first; ordinary members, unresolved bounds, nulls and compatible references are unchanged.
         * A property omitted by a builder remains ignored without attempting a conversion.
         *
         * @param propInfo the resolved property's metadata
         * @param value the value after raw-JSON normalization
         * @return the compatible original value, or the value converted to the property's Java type ({@code type}: a
         *         {@code @Type} override, else {@code @JsonXmlField(type)}, else the resolved generic binding)
         * @throws RuntimeException if conversion to the resolved type fails
         */
        private static Object resolvedGenericValue(final PropInfo propInfo, final Object value) throws RuntimeException {
            if (value == null || propInfo.clazz.isPrimitive() || propInfo.clazz.isInstance(value)
                    || (propInfo.isImmutableBean && (propInfo.isByBuilder ? propInfo.setMethod == null : propInfo.fieldOrder < 0))) {
                return value;
            }

            final Class<?> erasedClass;
            final java.lang.reflect.Type genericType;

            if (propInfo.field != null && (propInfo.isFieldSettable || propInfo.isFieldHandleSettable || propInfo.setMethod == null)) {
                erasedClass = propInfo.field.getType();
                genericType = propInfo.field.getGenericType();
            } else if (propInfo.setMethod != null) {
                erasedClass = propInfo.setMethod.getParameterTypes()[0];
                genericType = propInfo.setMethod.getGenericParameterTypes()[0];
            } else {
                return value;
            }

            // Review 2026-11-28 (owner decision): convert to the property's Java type (type: @Type first), the type the guard
            // above tested with clazz - not to jsonXmlType, which differs only when @Type and @JsonXmlField(type) disagree
            // and names the JSON/XML text type (r163 stored a String in a Box<Integer> for 42L but kept an Integer 42).
            return !(genericType instanceof Class<?>) && erasedClass != propInfo.clazz && erasedClass.isAssignableFrom(propInfo.clazz)
                    ? N.convert(value, propInfo.type)
                    : value;
        }

        /**
         * Prepares a constructor slot using the mutable setter's conversion policy. An Object array accepts
         * every reference, so storing directly would defer incompatible values (for example a String for an
         * int component) until constructor invocation, bypassing conversion altogether.
         *
         * @param propInfo the constructor property's metadata
         * @param value the already-normalized raw-JSON value, or {@code null}
         * @return the original compatible value, the property's default, or its converted value
         * @throws RuntimeException if conversion to the configured property type fails
         */
        private static Object constructorArgument(final PropInfo propInfo, final Object value) throws RuntimeException {
            if (value == null) {
                return propInfo.type.defaultValue();
            }

            if (propInfo.clazz.isInstance(value) || acceptsPrimitiveArgument(propInfo.clazz, value.getClass())) {
                return value;
            }

            // Review 2026-11-28 (owner decision): convert to the Java type (type: @Type first), not jsonXmlType - the two
            // differ only when @Type and @JsonXmlField(type) disagree, and then jsonXmlType names the JSON/XML text type.
            return N.convert(value, propInfo.type);
        }

        /**
         * Checks the unboxing and widening conversions accepted by reflective constructor invocation. In
         * particular, Character widens numerically without parsing its text, and narrowing is left to the
         * configured type converter rather than silently cast here.
         *
         * @param target the property class
         * @param source the non-null argument's runtime class
         * @return whether the argument can be passed unchanged to this primitive parameter
         */
        private static boolean acceptsPrimitiveArgument(final Class<?> target, final Class<?> source) {
            if (!target.isPrimitive()) {
                return false;
            }

            if (ClassUtil.wrap(target) == source) {
                return true;
            }

            if (source == Byte.class) {
                return target == short.class || target == int.class || target == long.class || target == float.class || target == double.class;
            } else if (source == Short.class || source == Character.class) {
                return target == int.class || target == long.class || target == float.class || target == double.class;
            } else if (source == Integer.class) {
                return target == long.class || target == float.class || target == double.class;
            } else if (source == Long.class) {
                return target == float.class || target == double.class;
            } else if (source == Float.class) {
                return target == double.class;
            }

            return false;
        }

        /**
         * Map of property type to their corresponding date/time reader/writer implementations.
         * Supports various date/time types from Java SE and Joda-Time.
         */
        static final Map<Class<?>, DateTimeReaderWriter<?>> propFuncMap = new HashMap<>();

        static {
            propFuncMap.put(String.class, new DateTimeReaderWriter<String>() {
                @Override
                public String read(final PropInfo propInfo, final String strValue) {
                    return strValue;
                }

                @Override
                public void write(final PropInfo propInfo, final String x, final CharacterWriter writer) throws IOException {
                    writer.write(x);
                }
            });

            propFuncMap.put(long.class, new DateTimeReaderWriter<Long>() {
                @Override
                public Long read(final PropInfo propInfo, final String strValue) {
                    // Same null markers as the ten temporal readers below: Numbers.toLong("") returns 0,
                    // which fabricated the 1970 epoch, and the literal "null" threw NumberFormatException.
                    return isNullDateText(strValue) ? 0L : Numbers.toLong(strValue);
                }

                @Override
                public void write(final PropInfo propInfo, final Long x, final CharacterWriter writer) throws IOException {
                    writer.write(x);
                }
            });

            propFuncMap.put(Long.class, new DateTimeReaderWriter<Long>() {
                @Override
                public Long read(final PropInfo propInfo, final String strValue) {
                    // Same null markers as the ten temporal readers below: Numbers.toLong("") returns 0,
                    // which fabricated the 1970 epoch, and the literal "null" threw NumberFormatException.
                    return isNullDateText(strValue) ? null : Numbers.toLong(strValue);
                }

                @Override
                public void write(final PropInfo propInfo, final Long x, final CharacterWriter writer) throws IOException {
                    if (x == null) {
                        writer.write(Strings.NULL);
                    } else {
                        writer.write(x);
                    }
                }
            });

            propFuncMap.put(java.util.Date.class, new DateTimeReaderWriter<java.util.Date>() {
                @Override
                public java.util.Date read(final PropInfo propInfo, final String strValue) {
                    if (isNullDateText(strValue)) {
                        return null;
                    }

                    if (propInfo.isLongDateFormat) {
                        return new java.util.Date(Numbers.toLong(strValue));
                    } else {
                        return Dates.parseToJUDate(strValue, propInfo.dateFormat, propInfo.timeZone);
                    }
                }

                /**
                 * @throws IllegalArgumentException if the formatted branch receives a null writer, or the property's date pattern, time zone,
                 *         year or UTC offset cannot be represented by the selected format
                 * @throws UncheckedIOException if appending the date text in the formatted branch to {@code writer} fails
                 * @throws IOException if writing epoch milliseconds in the long-format branch to {@code writer} fails
                 */
                @Override
                public void write(final PropInfo propInfo, final java.util.Date x, final CharacterWriter writer)
                        throws IllegalArgumentException, UncheckedIOException, IOException {
                    if (propInfo.isLongDateFormat) {
                        writer.write(x.getTime());
                    } else {
                        Dates.formatTo(x, propInfo.dateFormat, propInfo.timeZone, writer);
                    }
                }
            });

            // Additional date/time type handlers...
            propFuncMap.put(java.util.Calendar.class, new DateTimeReaderWriter<java.util.Calendar>() {
                @Override
                public java.util.Calendar read(final PropInfo propInfo, final String strValue) {
                    if (isNullDateText(strValue)) {
                        return null;
                    }

                    if (propInfo.isLongDateFormat) {
                        return Dates.createCalendar(Numbers.toLong(strValue), propInfo.timeZone);
                    } else {
                        return Dates.parseToCalendar(strValue, propInfo.dateFormat, propInfo.timeZone);
                    }
                }

                /**
                 * @throws IllegalArgumentException if the formatted branch receives a null writer, or the property's date pattern, time zone,
                 *         year or UTC offset cannot be represented by the selected format
                 * @throws UncheckedIOException if appending the date text in the formatted branch to {@code writer} fails
                 * @throws IOException if writing epoch milliseconds in the long-format branch to {@code writer} fails
                 */
                @Override
                public void write(final PropInfo propInfo, final java.util.Calendar x, final CharacterWriter writer)
                        throws IllegalArgumentException, UncheckedIOException, IOException {
                    if (propInfo.isLongDateFormat) {
                        writer.write(x.getTimeInMillis());
                    } else {
                        Dates.formatTo(x, propInfo.dateFormat, propInfo.timeZone, writer);
                    }

                }
            });

            propFuncMap.put(java.sql.Timestamp.class, new DateTimeReaderWriter<java.sql.Timestamp>() {
                @Override
                public java.sql.Timestamp read(final PropInfo propInfo, final String strValue) {
                    if (isNullDateText(strValue)) {
                        return null;
                    }

                    if (propInfo.isLongDateFormat) {
                        return new java.sql.Timestamp(Numbers.toLong(strValue));
                    } else {
                        return Dates.parseToTimestamp(strValue, propInfo.dateFormat, propInfo.timeZone);
                    }
                }

                /**
                 * @throws IllegalArgumentException if the formatted branch receives a null writer, or the property's date pattern, time zone,
                 *         year or UTC offset cannot be represented by the selected format
                 * @throws UncheckedIOException if appending the date text in the formatted branch to {@code writer} fails
                 * @throws IOException if writing epoch milliseconds in the long-format branch to {@code writer} fails
                 */
                @Override
                public void write(final PropInfo propInfo, final java.sql.Timestamp x, final CharacterWriter writer)
                        throws IllegalArgumentException, UncheckedIOException, IOException {
                    if (propInfo.isLongDateFormat) {
                        writer.write(x.getTime());
                    } else {
                        Dates.formatTo(x, propInfo.dateFormat, propInfo.timeZone, writer);
                    }
                }
            });

            propFuncMap.put(java.sql.Date.class, new DateTimeReaderWriter<java.sql.Date>() {
                @Override
                public java.sql.Date read(final PropInfo propInfo, final String strValue) {
                    if (isNullDateText(strValue)) {
                        return null;
                    }

                    if (propInfo.isLongDateFormat) {
                        return new java.sql.Date(Numbers.toLong(strValue));
                    } else {
                        // Both read and write use propInfo.dateTimeFormatter (Locale.US, propInfo.zoneId), keeping
                        // java.time pattern tokens such as 'u' consistent and anchoring civil dates at start-of-day.
                        return new java.sql.Date(
                                java.time.LocalDate.parse(strValue, propInfo.dateTimeFormatter).atStartOfDay(propInfo.zoneId).toInstant().toEpochMilli());
                    }
                }

                /**
                 * @throws DateTimeException if the configured formatter cannot represent the value's temporal fields, or appending its formatted
                 *         text to {@code writer} fails
                 * @throws IOException if writing epoch milliseconds in the long-format branch to {@code writer} fails
                 */
                @Override
                public void write(final PropInfo propInfo, final java.sql.Date x, final CharacterWriter writer) throws DateTimeException, IOException {
                    if (propInfo.isLongDateFormat) {
                        writer.write(x.getTime());
                    } else {
                        propInfo.dateTimeFormatter.formatTo(Instant.ofEpochMilli(x.getTime()), writer);
                    }
                }
            });

            propFuncMap.put(java.sql.Time.class, new DateTimeReaderWriter<java.sql.Time>() {
                @Override
                public java.sql.Time read(final PropInfo propInfo, final String strValue) {
                    if (isNullDateText(strValue)) {
                        return null;
                    }

                    if (propInfo.isLongDateFormat) {
                        return new java.sql.Time(Numbers.toLong(strValue));
                    } else {
                        // Same zone anchoring as the java.sql.Date reader above, on the SQL time epoch date.
                        return new java.sql.Time(java.time.LocalTime.parse(strValue, propInfo.dateTimeFormatter)
                                .atDate(LocalDate.of(1970, 1, 1))
                                .atZone(propInfo.zoneId)
                                .toInstant()
                                .toEpochMilli());
                    }
                }

                /**
                 * @throws DateTimeException if the configured formatter cannot represent the value's temporal fields, or appending its formatted
                 *         text to {@code writer} fails
                 * @throws IOException if writing epoch milliseconds in the long-format branch to {@code writer} fails
                 */
                @Override
                public void write(final PropInfo propInfo, final java.sql.Time x, final CharacterWriter writer) throws DateTimeException, IOException {
                    if (propInfo.isLongDateFormat) {
                        writer.write(x.getTime());
                    } else {
                        propInfo.dateTimeFormatter.formatTo(Instant.ofEpochMilli(x.getTime()), writer);
                    }
                }
            });

            propFuncMap.put(java.time.LocalDateTime.class, new DateTimeReaderWriter<java.time.LocalDateTime>() {
                @Override
                public java.time.LocalDateTime read(final PropInfo propInfo, final String strValue) {
                    if (isNullDateText(strValue)) {
                        return null;
                    }

                    if (propInfo.isLongDateFormat) {
                        // Use the configured zone (mirrors the write path x.atZone(propInfo.zoneId)) instead of
                        // Timestamp.toLocalDateTime(), which would silently apply the JVM-default zone and break
                        // the epoch-millis round-trip whenever a non-default field timeZone is configured.
                        return java.time.LocalDateTime.ofInstant(Instant.ofEpochMilli(Numbers.toLong(strValue)), propInfo.zoneId);
                    } else {
                        return java.time.LocalDateTime.parse(strValue, propInfo.dateTimeFormatter);
                    }
                }

                /**
                 * @throws DateTimeException if the configured formatter cannot represent the value's temporal fields, or appending its formatted
                 *         text to {@code writer} fails
                 * @throws ArithmeticException if the long date format is selected and the value exceeds the epoch-millisecond range
                 * @throws IOException if writing epoch milliseconds to {@code writer} fails
                 */
                @Override
                public void write(final PropInfo propInfo, final java.time.LocalDateTime x, final CharacterWriter writer)
                        throws DateTimeException, ArithmeticException, IOException {
                    if (propInfo.isLongDateFormat) {
                        writer.write(x.atZone(propInfo.zoneId).toInstant().toEpochMilli());
                    } else {
                        propInfo.dateTimeFormatter.formatTo(x, writer);
                    }
                }
            });

            propFuncMap.put(java.time.LocalDate.class, new DateTimeReaderWriter<java.time.LocalDate>() {
                /**
                 * @throws UnsupportedOperationException if the property uses the long date format and the input is not null, empty, or the null literal
                 * @throws DateTimeParseException if non-null, nonempty text other than the null literal cannot be parsed
                 *         as the target type with the property's configured formatter
                 */
                @Override
                public java.time.LocalDate read(final PropInfo propInfo, final String strValue) throws UnsupportedOperationException, DateTimeParseException {
                    if (isNullDateText(strValue)) {
                        return null;
                    }

                    if (propInfo.isLongDateFormat) {
                        throw new UnsupportedOperationException("Date format cannot be 'long' for type java.time.LocalDate");
                    } else {
                        return java.time.LocalDate.parse(strValue, propInfo.dateTimeFormatter);
                    }
                }

                /**
                 * @throws UnsupportedOperationException if the property uses the long date format
                 * @throws DateTimeException if the configured formatter cannot represent the value's temporal fields, or appending its formatted
                 *         text to {@code writer} fails
                 */
                @Override
                public void write(final PropInfo propInfo, final java.time.LocalDate x, final CharacterWriter writer)
                        throws UnsupportedOperationException, DateTimeException {
                    if (propInfo.isLongDateFormat) {
                        throw new UnsupportedOperationException("Date format cannot be 'long' for type java.time.LocalDate");
                    } else {
                        propInfo.dateTimeFormatter.formatTo(x, writer);
                    }
                }
            });

            propFuncMap.put(java.time.LocalTime.class, new DateTimeReaderWriter<java.time.LocalTime>() {
                /**
                 * @throws UnsupportedOperationException if the property uses the long date format and the input is not null, empty, or the null literal
                 * @throws DateTimeParseException if non-null, nonempty text other than the null literal cannot be parsed
                 *         as the target type with the property's configured formatter
                 */
                @Override
                public java.time.LocalTime read(final PropInfo propInfo, final String strValue) throws UnsupportedOperationException, DateTimeParseException {
                    if (isNullDateText(strValue)) {
                        return null;
                    }

                    if (propInfo.isLongDateFormat) {
                        throw new UnsupportedOperationException("Date format cannot be 'long' for type java.time.LocalTime");
                    } else {
                        return java.time.LocalTime.parse(strValue, propInfo.dateTimeFormatter);
                    }
                }

                /**
                 * @throws UnsupportedOperationException if the property uses the long date format
                 * @throws DateTimeException if the configured formatter cannot represent the value's temporal fields, or appending its formatted
                 *         text to {@code writer} fails
                 */
                @Override
                public void write(final PropInfo propInfo, final java.time.LocalTime x, final CharacterWriter writer)
                        throws UnsupportedOperationException, DateTimeException {
                    if (propInfo.isLongDateFormat) {
                        throw new UnsupportedOperationException("Date format cannot be 'long' for type java.time.LocalTime");
                    } else {
                        propInfo.dateTimeFormatter.formatTo(x, writer);
                    }
                }
            });

            propFuncMap.put(java.time.ZonedDateTime.class, new DateTimeReaderWriter<java.time.ZonedDateTime>() {
                @Override
                public java.time.ZonedDateTime read(final PropInfo propInfo, final String strValue) {
                    if (isNullDateText(strValue)) {
                        return null;
                    }

                    if (propInfo.isLongDateFormat) {
                        return ZonedDateTime.ofInstant(Instant.ofEpochMilli(Numbers.toLong(strValue)), propInfo.zoneId);
                    } else {
                        return ZonedDateTime.parse(strValue, propInfo.dateTimeFormatter);
                    }
                }

                /**
                 * @throws DateTimeException if the configured formatter cannot represent the value's temporal fields, or appending its formatted
                 *         text to {@code writer} fails
                 * @throws ArithmeticException if the long date format is selected and the value exceeds the epoch-millisecond range
                 * @throws IOException if writing epoch milliseconds to {@code writer} fails
                 */
                @Override
                public void write(final PropInfo propInfo, final java.time.ZonedDateTime x, final CharacterWriter writer)
                        throws DateTimeException, ArithmeticException, IOException {
                    if (propInfo.isLongDateFormat) {
                        writer.write(x.toInstant().toEpochMilli());
                    } else {
                        propInfo.dateTimeFormatter.formatTo(x, writer);
                    }
                }
            });

            try {
                if (Class.forName("org.joda.time.DateTime") != null) {
                    propFuncMap.put(org.joda.time.DateTime.class, new DateTimeReaderWriter<org.joda.time.DateTime>() {
                        @Override
                        public org.joda.time.DateTime read(final PropInfo propInfo, final String strValue) {
                            if (isNullDateText(strValue)) {
                                return null;
                            }

                            if (propInfo.isLongDateFormat) {
                                final org.joda.time.DateTime dt = new org.joda.time.DateTime(Numbers.toLong(strValue));
                                return dt.getZone().equals(propInfo.jodaDTFH.dtz) ? dt : dt.withZone(propInfo.jodaDTFH.dtz);
                            } else {
                                return propInfo.jodaDTFH.dtf.parseDateTime(strValue);
                            }
                        }

                        @Override
                        public void write(final PropInfo propInfo, final org.joda.time.DateTime x, final CharacterWriter writer) throws IOException {
                            if (propInfo.isLongDateFormat) {
                                writer.write(x.getMillis());
                            } else {
                                propInfo.jodaDTFH.dtf.printTo(writer, x);
                            }
                        }
                    });

                    propFuncMap.put(org.joda.time.MutableDateTime.class, new DateTimeReaderWriter<org.joda.time.MutableDateTime>() {
                        @Override
                        public org.joda.time.MutableDateTime read(final PropInfo propInfo, final String strValue) {
                            if (isNullDateText(strValue)) {
                                return null;
                            }

                            if (propInfo.isLongDateFormat) {
                                final org.joda.time.MutableDateTime dt = new org.joda.time.MutableDateTime(Numbers.toLong(strValue));

                                if (!propInfo.jodaDTFH.dtz.equals(dt.getZone())) {
                                    dt.setZone(propInfo.jodaDTFH.dtz);
                                }

                                return dt;
                            } else {
                                return propInfo.jodaDTFH.dtf.parseMutableDateTime(strValue);
                            }
                        }

                        @Override
                        public void write(final PropInfo propInfo, final org.joda.time.MutableDateTime x, final CharacterWriter writer) throws IOException {
                            if (propInfo.isLongDateFormat) {
                                writer.write(x.getMillis());
                            } else {
                                propInfo.jodaDTFH.dtf.printTo(writer, x);
                            }
                        }
                    });
                }
            } catch (final Throwable e) {
                // ignore.
            }
        }

        /**
         * Reads and converts a string value to the appropriate property type.
         *
         * <p>This method handles parsing of string values according to the property's type
         * and format configuration. It supports:</p>
         * <ul>
         *   <li>Date/time parsing with custom formats or epoch milliseconds</li>
         *   <li>Number parsing with custom formats</li>
         *   <li>General type conversion for other types</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * class Event {
         *     @JsonXmlField(dateFormat = "yyyy-MM-dd", timeZone = "UTC")
         *     public java.util.Date date;
         *
         *     @JsonXmlField(dateFormat = "long")
         *     public java.util.Date createdAt;
         * }
         *
         * BeanInfo beanInfo = ParserUtil.getBeanInfo(Event.class);
         * PropInfo dateProp = beanInfo.getPropInfo("date");
         * java.util.Date date = (java.util.Date) dateProp.readPropValue("2023-12-25");
         *
         * PropInfo longDateProp = beanInfo.getPropInfo("createdAt");
         * java.util.Date date2 = (java.util.Date) longDateProp.readPropValue("1703462400000");
         * }</pre>
         *
         * @param strValue the string value to parse
         * @return the parsed value in the property's JSON/XML type ({@code jsonXmlType}: the property's own type
         *         unless {@code @JsonXmlField(type = ...)} overrides it). A number-format read converts the parsed number
         *         to that type ({@code Integer} for an {@code int}/{@code Integer} property, an exact
         *         {@code BigDecimal}/{@code BigInteger} for those property types, and so on), so the value can
         *         be stored without a further conversion. A {@code null} input returns {@code null} in the
         *         number-format branch and most date-format readers; without formatting it follows
         *         the property type's {@code valueOf} policy (primitive types return their default value).
         *         Every nullable date-format reader also returns {@code null} for empty text
         *         and the literal {@code "null"} (case-insensitive), the same markers the no-format date types
         *         accept. A primitive {@code long} property with the {@code "long"} date
         *         format returns {@code 0L} for those markers, and a {@code String} property - whose reader is
         *         the identity - returns the text it was handed unchanged
         * @throws UnsupportedOperationException if a date format is specified for an unsupported type, or non-null, nonempty text
         *         other than the null literal uses the long date format for a LocalDate or LocalTime property
         * @throws IllegalArgumentException if non-null date text other than an empty string or the null literal cannot be parsed
         *         as epoch milliseconds or by the configured legacy or Joda-Time date format
         * @throws DateTimeException if non-null date text other than an empty string or the null literal cannot be parsed by
         *         the configured java.time formatter or converted to the property's temporal type and time zone
         * @throws ArithmeticException if a parsed SQL date or time cannot be represented as epoch milliseconds
         * @throws ParsingException if a number format is specified and {@code strValue} cannot be parsed
         *         against it in full
         * @throws RuntimeException if the parsed number cannot be converted to the property type (for example
         *         {@code NaN} into a {@code BigDecimal} property, which raises an {@code ArithmeticException})
         */
        public Object readPropValue(final String strValue)
                throws UnsupportedOperationException, IllegalArgumentException, DateTimeException, ArithmeticException, ParsingException, RuntimeException {
            if (hasFormat) {
                if (dateFormat != null) {
                    final Class<?> jsonXmlClass = jsonXmlType.javaType();
                    final DateTimeReaderWriter<?> func = propFuncMap.get(jsonXmlClass);

                    if (func == null) {
                        throw new UnsupportedOperationException("'DateFormat' annotation for field: " + field
                                + " is only supported for types: java.util.Date/Calendar, java.sql.Date/Time/Timestamp, java.time.LocalDateTime/LocalDate/LocalTime/ZonedDateTime, not supported for: "
                                + ClassUtil.getCanonicalClassName(jsonXmlClass));
                    }

                    return func.read(this, strValue);
                } else {
                    // Date-format readers in propFuncMap each null-check strValue. NumberFormat.parse(null)
                    // does not — it NPEs. JSON literal null deserializes to a Java null string here, so
                    // for @JsonXmlField(numberFormat=...) fields with a null source value, return null
                    // instead of NPE'ing.
                    if (strValue == null) {
                        return null;
                    }

                    final ParsePosition position = new ParsePosition(0);
                    final Number result = numberFormatTL.get().parse(strValue, position);

                    if (result == null || position.getIndex() != strValue.length()) {
                        // ParsingException, not a bare RuntimeException: a caller catching the parser's own
                        // failure type must catch this malformed-value failure with it.
                        throw new ParsingException(
                                "Failed to parse complete number value: " + strValue + " with format: " + numberFormat + " at index: " + position.getIndex());
                    }

                    // Hand back the property's JSON/XML type. Leaving the raw Long/Double/BigDecimal to setPropValue
                    // made every formatted int/short/byte/BigDecimal read go through its exception-and-retry
                    // branch (one IllegalArgumentException per value plus a spurious "Failed to set value" warning
                    // every 100). A value that already has the right class (a Double for a Double property, which
                    // also keeps -0.0 intact) is returned as is.
                    return numberTargetClass.isInstance(result) ? result : N.convert(result, jsonXmlType);
                }
            } else {
                return jsonXmlType.valueOf(strValue);
            }
        }

        /**
         * Writes a property value to a character writer with appropriate formatting.
         *
         * <p>This method handles serialization of property values according to their type
         * and format configuration. It supports:</p>
         * <ul>
         *   <li>Date/time formatting with custom patterns or epoch milliseconds</li>
         *   <li>Number formatting with custom patterns</li>
         *   <li>JSON raw value output (unquoted)</li>
         *   <li>Standard type serialization with optional quoting</li>
         * </ul>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * class Event {
         *     @JsonXmlField(dateFormat = "yyyy-MM-dd", timeZone = "UTC")
         *     public java.util.Date date;
         * }
         *
         * PropInfo dateProp = ParserUtil.getBeanInfo(Event.class).getPropInfo("date");
         * com.landawn.abacus.util.BufferedJsonWriter writer =
         *         com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
         * try {
         *     dateProp.writePropValue(writer, new java.util.Date(), new JsonSerConfig());
         *     String jsonValue = writer.toString();
         * } finally {
         *     com.landawn.abacus.util.Objectory.recycle(writer);
         * }
         * }</pre>
         *
         * @param writer the character writer to write to
         * @param x the value to write
         * @param config the serialization configuration
         * @throws UnsupportedOperationException if a date format is specified for an unsupported type, or the long date format is
         *         selected for a LocalDate or LocalTime property
         * @throws IllegalArgumentException if a legacy date pattern, time zone, year or UTC offset cannot be represented by the
         *         selected format, or a number format is applied to a nonnumeric value
         * @throws DateTimeException if a java.time formatter cannot represent the value's temporal fields, or appending its
         *         formatted text to the destination fails
         * @throws ArithmeticException if a LocalDateTime or ZonedDateTime value with the long date format exceeds the
         *         epoch-millisecond range
         * @throws UncheckedIOException if appending a formatted legacy date or calendar value to the destination fails
         * @throws IOException if writing raw or type-serialized text, epoch milliseconds, String or Joda-Time formatted text,
         *         quotation marks or the null literal to {@code writer} fails
         */
        public void writePropValue(final CharacterWriter writer, final Object x, final JsonXmlSerConfig<?> config)
                throws UnsupportedOperationException, IllegalArgumentException, DateTimeException, ArithmeticException, UncheckedIOException, IOException {
            if (hasFormat) {
                if (x == null) {
                    writer.write(NULL_CHAR_ARRAY);
                } else if (dateFormat != null) {
                    final boolean isQuote = (config != null) && (config.getStringQuotation() != 0);
                    final Class<?> jsonXmlClass = jsonXmlType.javaType();

                    @SuppressWarnings("rawtypes")
                    final DateTimeReaderWriter func = propFuncMap.get(jsonXmlClass);

                    if (func == null) {
                        throw new UnsupportedOperationException("'DateFormat' annotation for field: " + field
                                + " is only supported for types: java.util.Date/Calendar, java.sql.Date/Time/Timestamp, java.time.LocalDateTime/LocalDate/LocalTime/ZonedDateTime, not supported for: "
                                + ClassUtil.getCanonicalClassName(jsonXmlClass));
                    }

                    if (isLongDateFormat && !String.class.equals(jsonXmlClass)) {
                        final boolean quoteEpoch = config instanceof JsonSerConfig && isQuote;
                        if (quoteEpoch) {
                            writer.write(config.getStringQuotation());
                        }
                        func.write(this, x, writer);
                        if (quoteEpoch) {
                            writer.write(config.getStringQuotation());
                        }
                    } else if ((config instanceof JsonSerConfig && isQuote) || config instanceof XmlSerConfig) {
                        // Formatters write literal text; their quotes, backslashes and controls must
                        // pass through the same escaping as other JSON strings - and, for XML, their
                        // markup characters must be escaped as entities. Writing the formatted text raw
                        // produced XML this library's own parser rejects: a String property carrying a
                        // dateFormat and the value "a<b>&c" was emitted as <value>a<b>&c</value>, while
                        // the same property without the annotation is correctly written as
                        // <value>a&lt;b&gt;&amp;c</value>.
                        // JSON with stringQuotation == 0 deliberately stays on the raw branch below -
                        // ParserDateFormatTest.quotationModesAndXmlKeepTheirConventions pins that.
                        final BufferedJsonWriter formatted = Objectory.createBufferedJsonWriter();
                        try {
                            func.write(this, x, formatted);
                            final String formattedText = formatted.toString();
                            if (config instanceof XmlSerConfig) {
                                AbstractXmlParser.checkXmlText(formattedText, "Property", name);
                            }
                            STRING_TYPE.serializeTo(writer, formattedText, config);
                        } finally {
                            Objectory.recycle(formatted);
                        }
                    } else {
                        if (isQuote) {
                            writer.write(config.getStringQuotation());
                        }
                        func.write(this, x, writer);
                        if (isQuote) {
                            writer.write(config.getStringQuotation());
                        }
                    }
                } else {
                    final String formatted = numberFormatTL.get().format(x);
                    // Grouping separators, affixes and leading zeroes are legal DecimalFormat output,
                    // but not JSON numbers. Use the normal string writer for quoting and escaping.
                    if (config instanceof JsonSerConfig && !JSON_NUMBER_TOKEN.matcher(formatted).matches()) {
                        STRING_TYPE.serializeTo(writer, formatted, config);
                    } else if (config instanceof XmlSerConfig) {
                        // A pattern affix is literal text (e.g. "'<'0.00" or "'R&D '0"); written raw it made the XML
                        // unreadable, so escape it like the date branch above does and reject non-XML 1.0 characters.
                        AbstractXmlParser.checkXmlText(formatted, "Property", name);
                        writer.writeCharacter(formatted);
                    } else {
                        writer.write(formatted);
                    }
                }
            } else if (isJsonRawValue) {
                if (x == null) {
                    writer.write(NULL_CHAR_ARRAY);
                } else {
                    writer.write(jsonXmlType.stringOf(x));
                }
            } else {
                jsonXmlType.serializeTo(writer, x, config);
            }
        }

        /**
         * Checks if this property has the specified annotation.
         *
         * <p>This method checks for annotations on the field, getter method, and setter method.
         * It provides a unified way to check for property-level annotations regardless of
         * where they are declared.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * if (propInfo.isAnnotationPresent(NotNull.class)) {
         *     // Validate that the property is not null
         * }
         * }</pre>
         *
         * @param annotationClass the annotation class to check for
         * @return {@code true} if the annotation is present, {@code false} otherwise
         */
        public boolean isAnnotationPresent(final Class<? extends Annotation> annotationClass) {
            return annotations.containsKey(annotationClass);
        }

        /**
         * Gets the specified annotation from this property.
         *
         * <p>This method retrieves annotations from the field, getter method, or setter method.
         * If the same annotation is present in multiple places, the value collected last wins,
         * so the precedence order is: setter annotations, then getter annotations, then field annotations.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * JsonXmlField jsonField = propInfo.getAnnotation(JsonXmlField.class);
         * if (jsonField != null) {
         *     String customName = jsonField.name();
         * }
         * }</pre>
         *
         * @param <T> the annotation type
         * @param annotationClass the annotation class to retrieve
         * @return the annotation instance, or {@code null} if not present
         */
        public <T extends Annotation> T getAnnotation(final Class<T> annotationClass) {
            return (T) annotations.get(annotationClass);
        }

        /**
         * Collects all annotations from the field and methods into a single map.
         *
         * @return map of annotation classes to annotation instances
         */
        private Map<Class<? extends Annotation>, Annotation> getAnnotations() {
            final Map<Class<? extends Annotation>, Annotation> annos = new HashMap<>();

            if (field != null && N.notEmpty(field.getAnnotations())) {
                for (final Annotation anno : field.getAnnotations()) {
                    annos.put(anno.annotationType(), anno);
                }
            }

            if (getMethod != null && N.notEmpty(getMethod.getAnnotations())) {
                for (final Annotation anno : getMethod.getAnnotations()) {
                    annos.put(anno.annotationType(), anno);
                }
            }

            if (setMethod != null && N.notEmpty(setMethod.getAnnotations())) {
                for (final Annotation anno : setMethod.getAnnotations()) {
                    annos.put(anno.annotationType(), anno);
                }
            }

            return annos;
        }

        /**
         * Gets the annotated type name for general serialization.
         *
         * @param field the declared field for the property being serialized
         * @param propClass the property class
         * @param jsonXmlConfig the optional JSON/XML serialization configuration
         * @return the type name or {@code null} if not specified
         * @throws IllegalArgumentException if the {@code @Type} or {@code @JsonXmlField} annotation names a type with surrounding whitespace or a type class without a
         *         usable constructor
         */
        @SuppressWarnings("unused")
        private String getAnnoType(final Field field, final Class<?> propClass, final JsonXmlConfig jsonXmlConfig) throws IllegalArgumentException {
            final com.landawn.abacus.annotation.Type typeAnno = getAnnotation(com.landawn.abacus.annotation.Type.class);

            if (typeAnno != null && (typeAnno.scope() == Scope.ALL || typeAnno.scope() == Scope.SERIALIZATION)) {
                final String typeName = getTypeName(typeAnno, propClass);

                if (Strings.isNotEmpty(typeName)) {
                    return typeName;
                }
            }

            final JsonXmlField jsonXmlFieldAnno = getAnnotation(JsonXmlField.class);

            if (jsonXmlFieldAnno != null) {
                if (Strings.isNotEmpty(jsonXmlFieldAnno.type())) {
                    final String rawType = jsonXmlFieldAnno.type();
                    if (!rawType.equals(Strings.strip(rawType))) {
                        throw new IllegalArgumentException("Type name: \"" + rawType + "\" must not start or end with any whitespace for field: " + field);
                    }
                    return rawType;
                } else if (propClass.isEnum()) {
                    return ClassUtil.getCanonicalClassName(propClass) + "(" + getEnumerated(field, jsonXmlConfig).name() + ")";
                }
            }

            if (jsonXmlConfig != null && propClass.isEnum()) {
                return ClassUtil.getCanonicalClassName(propClass) + "(" + getEnumerated(field, jsonXmlConfig).name() + ")";
            }

            return null;
        }

        /**
         * Gets the annotated type name specifically for JSON/XML serialization.
         *
         * @param field the declared field for the property being serialized
         * @param propClass the property class
         * @param jsonXmlConfig the optional JSON/XML serialization configuration
         * @return the type name or {@code null} if not specified
         * @throws IllegalArgumentException if the {@code @Type} or {@code @JsonXmlField} annotation names a type with surrounding whitespace or a type class without a
         *         usable constructor
         */
        @SuppressWarnings("unused")
        private String getJsonXmlAnnoType(final Field field, final Class<?> propClass, final JsonXmlConfig jsonXmlConfig) throws IllegalArgumentException {
            final JsonXmlField jsonXmlFieldAnno = getAnnotation(JsonXmlField.class);

            if (jsonXmlFieldAnno != null) {
                if (Strings.isNotEmpty(jsonXmlFieldAnno.type())) {
                    final String rawType = jsonXmlFieldAnno.type();
                    if (!rawType.equals(Strings.strip(rawType))) {
                        throw new IllegalArgumentException("Type name: \"" + rawType + "\" must not start or end with any whitespace for field: " + field);
                    }
                    return rawType;
                } else if (propClass.isEnum()) {
                    return ClassUtil.getCanonicalClassName(propClass) + "(" + getEnumerated(field, jsonXmlConfig).name() + ")";
                }
            }

            if (jsonXmlConfig != null && propClass.isEnum()) {
                return ClassUtil.getCanonicalClassName(propClass) + "(" + getEnumerated(field, jsonXmlConfig).name() + ")";
            }

            final com.landawn.abacus.annotation.Type typeAnno = getAnnotation(com.landawn.abacus.annotation.Type.class);

            if (typeAnno != null && (typeAnno.scope() == Scope.ALL || typeAnno.scope() == Scope.SERIALIZATION)) {
                final String typeName = getTypeName(typeAnno, propClass);

                if (Strings.isNotEmpty(typeName)) {
                    return typeName;
                }
            }

            return null;
        }

        /**
         * Gets the annotated type name for database operations.
         *
         * @param propClass the property class
         * @return the type name or {@code null} if not specified
         * @throws IllegalArgumentException if the {@code @Type} annotation names a type with surrounding whitespace or a type class without a
         *         usable constructor
         */
        @SuppressWarnings("unused")
        private String getDBAnnoType(final Class<?> propClass) throws IllegalArgumentException {
            final com.landawn.abacus.annotation.Type typeAnno = getAnnotation(com.landawn.abacus.annotation.Type.class);

            if (typeAnno != null && (typeAnno.scope() == Scope.ALL || typeAnno.scope() == Scope.PERSISTENCE)) {
                final String typeName = getTypeName(typeAnno, propClass);

                if (Strings.isNotEmpty(typeName)) {
                    return typeName;
                }
            }

            return null;
        }

        /**
         * @throws IllegalArgumentException if an explicit type name has surrounding whitespace or the type handler lacks a required no-argument constructor
         */
        private String getTypeName(final com.landawn.abacus.annotation.Type typeAnno, final Class<?> propClass) throws IllegalArgumentException {
            @SuppressWarnings("deprecation")
            final Optional<String> typeName = N.firstNonEmpty(typeAnno.value(), typeAnno.name());

            if (typeName.isPresent() && !typeName.get().equals(Strings.strip(typeName.get()))) {
                throw new IllegalArgumentException("Type name: \"" + typeName.get() + "\" must not start or end with any whitespace for field: " + field);
            }

            @SuppressWarnings("rawtypes")
            final Class<? extends Type> typeClass = typeAnno.clazz();

            if (typeClass != null && !typeClass.equals(Type.class)) {
                Type<?> localType = null;
                @SuppressWarnings("rawtypes")
                Constructor<? extends Type> constructor = null;

                if (typeName.isPresent()) {
                    constructor = ClassUtil.getDeclaredConstructor(typeClass, String.class);

                    if (constructor != null) {
                        ClassUtil.setAccessibleQuietly(constructor, true);
                        localType = ClassUtil.invokeConstructor(constructor, typeName.get());
                    } else {
                        constructor = ClassUtil.getDeclaredConstructor(typeClass);

                        if (constructor == null) {
                            throw new IllegalArgumentException("No default constructor found in type class: " + typeClass);
                        }

                        ClassUtil.setAccessibleQuietly(constructor, true);
                        localType = ClassUtil.invokeConstructor(constructor);
                    }
                } else {
                    constructor = ClassUtil.getDeclaredConstructor(typeClass);

                    if (constructor == null) {
                        throw new IllegalArgumentException("No default constructor found in type class: " + typeClass);
                    }

                    ClassUtil.setAccessibleQuietly(constructor, true);
                    localType = ClassUtil.invokeConstructor(constructor);
                }

                try {
                    TypeFactory.registerType(localType);
                } catch (final Exception e) {
                    // ignore.
                }

                return localType.name();
            } else if (typeName.isPresent()) {
                return typeName.get();
            } else if (propClass.isEnum()) {
                return ClassUtil.getCanonicalClassName(propClass) + "(" + (typeAnno.enumerated() == null ? EnumType.NAME.name() : typeAnno.enumerated().name())
                        + ")";
            }

            return null;
        }

        @SuppressWarnings({ "unused", "unchecked" })
        private <T> Type<T> getType(final String annoType, final Field field, final Method getMethod, final Method setMethod, final Class<?> beanClass,
                final Map<TypeVariable<?>, java.lang.reflect.Type> typeParamArgMap) {
            if (Strings.isEmpty(annoType)) {
                java.lang.reflect.Type genericType = field != null ? field.getGenericType()
                        : ((!isByBuilder && setMethod != null) || getMethod == null ? setMethod.getGenericParameterTypes()[0]
                                : getMethod.getGenericReturnType());

                if (genericType instanceof Class<?> cls) {
                    return (Type<T>) Type.of(cls);
                } else if ((genericType instanceof TypeVariable) && typeParamArgMap.containsKey(genericType)) {
                    return getType(genericType, typeParamArgMap);
                } else if (genericType instanceof GenericArrayType genericArrayType) {
                    return getType(genericArrayType, typeParamArgMap);
                } else if (genericType instanceof ParameterizedType parameterizedType) {
                    return getType(parameterizedType, typeParamArgMap);
                } else {
                    final String parameterizedTypeName = field != null ? ClassUtil.getParameterizedTypeNameByField(field)
                            : ClassUtil.getParameterizedTypeNameByMethod(((!isByBuilder && setMethod != null) || getMethod == null) ? setMethod : getMethod);

                    return Type.of(parameterizedTypeName);
                }
            } else {
                Type<T> localType = null;
                RuntimeException lookupFailure = null;

                try {
                    localType = Type.of(annoType);
                } catch (final RuntimeException e) {
                    lookupFailure = e;
                }

                final String pkgName = ClassUtil.getPackageName(beanClass);
                if ((localType == null || containsUnresolvedObjectType(localType, annoType)) && Strings.isNotEmpty(pkgName)) {
                    final StringBuilder sb = new StringBuilder(annoType.length() + pkgName.length() + 1);
                    int start = 0;
                    int parenDepth = 0;

                    for (int i = 0, len = annoType.length(); i < len; i++) {
                        final char ch = annoType.charAt(i);

                        if (ch == '(') {
                            if (parenDepth == 0) {
                                appendQualifiedTypeSegment(sb, pkgName, annoType.substring(start, i));
                            }
                            sb.append(ch);
                            parenDepth++;
                            start = i + 1;
                        } else if (ch == ')') {
                            if (parenDepth > 0) {
                                parenDepth--;
                                sb.append(ch);
                                start = i + 1;
                            } else {
                                appendQualifiedTypeSegment(sb, pkgName, annoType.substring(start, i));
                                sb.append(ch);
                                start = i + 1;
                            }
                        } else if (parenDepth > 0) {
                            sb.append(ch);
                            start = i + 1;
                        } else if (ch == '<' || ch == '>' || ch == ' ' || ch == ',' || ch == '[' || ch == ']') {
                            appendQualifiedTypeSegment(sb, pkgName, annoType.substring(start, i));
                            sb.append(ch);
                            start = i + 1;
                        }
                    }

                    if (start < annoType.length()) {
                        appendQualifiedTypeSegment(sb, pkgName, annoType.substring(start));
                    }

                    localType = Type.of(sb.toString());
                } else if (localType == null && lookupFailure != null) {
                    throw lookupFailure;
                }

                return localType;
            }
        }

        private static void appendQualifiedTypeSegment(final StringBuilder sb, final String pkgName, final String typeSegment) {
            if (!typeSegment.isEmpty() && !"Object".equals(typeSegment) && !"java.lang.Object".equals(typeSegment) && !"?".equals(typeSegment)
                    && !"extends".equals(typeSegment) && !"super".equals(typeSegment)) {
                try {
                    ClassUtil.forName(pkgName + "." + typeSegment);
                    sb.append(pkgName).append('.').append(typeSegment);
                    return;
                } catch (final RuntimeException ignored) {
                    // Not a same-package class; retain original segment.
                }
            }
            sb.append(typeSegment);
        }

        static boolean containsUnresolvedObjectType(final Type<?> type) {
            return containsUnresolvedObjectType(type, null);
        }

        private static boolean containsUnresolvedObjectType(final Type<?> type, final String rawSpell) {
            if (type == null) {
                return false;
            }
            if (type.getClass().equals(ObjectType.class) && type.javaType() == Object.class && !"Object".equals(type.name())
                    && !"java.lang.Object".equals(type.name())) {
                return true;
            }
            final List<Type<?>> parameterTypes = type.parameterTypes();
            if (!parameterTypes.isEmpty()) {
                for (final Type<?> paramType : parameterTypes) {
                    if (containsUnresolvedObjectType(paramType, paramType.name())) {
                        return true;
                    }
                }
            } else if (type instanceof BeanType<?> && rawSpell != null && rawSpell.indexOf('<') >= 0) {
                for (final String arg : TypeAttrParser.parse(rawSpell.trim()).getTypeParameters()) {
                    if (containsUnresolvedObjectType(TypeFactory.getType(arg), arg)) {
                        return true;
                    }
                }
            }
            // Bug fix: for List<T>, Set<T>, arrays, etc. elementType() is the same handler as a parameter type. Visiting
            // it again doubled the work per nesting level (2^depth visits of the same leaf).
            final Type<?> elementType = type.elementType();
            return elementType != null && !containsSame(parameterTypes, elementType) && containsUnresolvedObjectType(elementType, elementType.name());
        }

        private static boolean containsSame(final List<Type<?>> types, final Type<?> type) {
            for (final Type<?> t : types) {
                if (t == type) {
                    return true;
                }
            }
            return false;
        }

        // Keep structural generic metadata when substituting bean property variables. Rendering a
        // name here erases bean component arguments before TypeFactory can preserve them.
        private static java.lang.reflect.Type resolvePropertyType(final java.lang.reflect.Type source,
                final Map<TypeVariable<?>, java.lang.reflect.Type> resolvedVariables) {
            return resolvePropertyType(source, resolvedVariables, new HashSet<>());
        }

        private static java.lang.reflect.Type resolvePropertyType(final java.lang.reflect.Type source,
                final Map<TypeVariable<?>, java.lang.reflect.Type> resolvedVariables, final Set<TypeVariable<?>> resolvingVariables) {
            if (source instanceof TypeVariable<?> variable) {
                final java.lang.reflect.Type resolved = resolvedVariables.get(variable);
                // Per-class binding maps are already fully resolved from the root, so perform single-step substitution
                // and avoid capturing a subtype's unbound variable name against an enclosing owner's binding.
                return (resolved == null || resolved == variable) ? variable : resolved;
            }

            if (source instanceof ParameterizedType parameterizedType) {
                final java.lang.reflect.Type owner = parameterizedType.getOwnerType();
                final java.lang.reflect.Type resolvedOwner = owner == null ? null : resolvePropertyType(owner, resolvedVariables, resolvingVariables);
                final java.lang.reflect.Type[] arguments = parameterizedType.getActualTypeArguments();
                final java.lang.reflect.Type[] resolvedArguments = new java.lang.reflect.Type[arguments.length];
                boolean changed = resolvedOwner != owner;

                for (int i = 0; i < arguments.length; i++) {
                    resolvedArguments[i] = resolvePropertyType(arguments[i], resolvedVariables, resolvingVariables);
                    changed |= resolvedArguments[i] != arguments[i];
                }

                return changed ? new ResolvedParameterizedType(resolvedOwner, parameterizedType.getRawType(), resolvedArguments) : parameterizedType;
            }

            if (source instanceof GenericArrayType arrayType) {
                final java.lang.reflect.Type componentType = arrayType.getGenericComponentType();
                java.lang.reflect.Type resolvedComponentType = resolvePropertyType(componentType, resolvedVariables, resolvingVariables);

                if (resolvedComponentType instanceof WildcardType wildcard) {
                    // Arrays cannot have a WildcardType component in Java; erase to the explicit upper bound, or
                    // fall back to the original TypeVariable's upper bound (or Object) for unbounded/? super wildcards.
                    final java.lang.reflect.Type[] upperBounds = wildcard.getUpperBounds();
                    if (upperBounds.length > 0 && upperBounds[0] != Object.class) {
                        resolvedComponentType = resolvePropertyType(upperBounds[0], resolvedVariables, resolvingVariables);
                    } else if (componentType instanceof TypeVariable<?>) {
                        resolvedComponentType = componentType;
                    } else {
                        resolvedComponentType = Object.class;
                    }
                }

                if (resolvedComponentType instanceof TypeVariable<?> unmappedVar) {
                    // An unmapped TypeVariable inside an array component (e.g., raw NumberBox<T extends Number> with field T[])
                    // must erase to its upper bound rather than Object so the resolved array class matches the JVM field type.
                    final java.lang.reflect.Type[] bounds = unmappedVar.getBounds();
                    if (bounds.length == 0 || !resolvingVariables.add(unmappedVar)) {
                        resolvedComponentType = Object.class;
                    } else {
                        try {
                            resolvedComponentType = rawClassOf(resolvePropertyType(bounds[0], resolvedVariables, resolvingVariables));
                        } finally {
                            resolvingVariables.remove(unmappedVar);
                        }
                    }
                }

                if (resolvedComponentType == componentType) {
                    return arrayType;
                }

                return resolvedComponentType instanceof Class<?> componentClass ? java.lang.reflect.Array.newInstance(componentClass, 0).getClass()
                        : new ResolvedGenericArrayType(resolvedComponentType);
            }

            if (source instanceof WildcardType wildcardType) {
                final java.lang.reflect.Type[] upperBounds = resolvePropertyTypes(wildcardType.getUpperBounds(), resolvedVariables, resolvingVariables);
                final java.lang.reflect.Type[] lowerBounds = resolvePropertyTypes(wildcardType.getLowerBounds(), resolvedVariables, resolvingVariables);

                return Arrays.equals(upperBounds, wildcardType.getUpperBounds()) && Arrays.equals(lowerBounds, wildcardType.getLowerBounds()) ? wildcardType
                        : new ResolvedWildcardType(upperBounds, lowerBounds);
            }

            return source;
        }

        private static Class<?> rawClassOf(final java.lang.reflect.Type type) {
            if (type instanceof Class<?> cls) {
                return cls;
            }
            if (type instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> cls) {
                return cls;
            }
            if (type instanceof GenericArrayType gat) {
                return java.lang.reflect.Array.newInstance(rawClassOf(gat.getGenericComponentType()), 0).getClass();
            }
            if (type instanceof TypeVariable<?> tv) {
                final java.lang.reflect.Type[] bounds = tv.getBounds();
                return bounds.length == 0 ? Object.class : rawClassOf(bounds[0]);
            }
            if (type instanceof WildcardType wt) {
                final java.lang.reflect.Type[] upperBounds = wt.getUpperBounds();
                return upperBounds.length == 0 ? Object.class : rawClassOf(upperBounds[0]);
            }
            return Object.class;
        }

        private static java.lang.reflect.Type[] resolvePropertyTypes(final java.lang.reflect.Type[] sources,
                final Map<TypeVariable<?>, java.lang.reflect.Type> resolvedVariables, final Set<TypeVariable<?>> resolvingVariables) {
            final java.lang.reflect.Type[] result = new java.lang.reflect.Type[sources.length];

            for (int i = 0; i < sources.length; i++) {
                result[i] = resolvePropertyType(sources[i], resolvedVariables, resolvingVariables);
            }

            return result;
        }

        private static final class ResolvedParameterizedType implements ParameterizedType {
            private final java.lang.reflect.Type ownerType;
            private final java.lang.reflect.Type rawType;
            private final java.lang.reflect.Type[] typeArguments;

            ResolvedParameterizedType(final java.lang.reflect.Type ownerType, final java.lang.reflect.Type rawType,
                    final java.lang.reflect.Type[] typeArguments) {
                this.ownerType = ownerType;
                this.rawType = rawType;
                this.typeArguments = typeArguments;
            }

            @Override
            public java.lang.reflect.Type[] getActualTypeArguments() {
                return typeArguments.clone();
            }

            @Override
            public java.lang.reflect.Type getRawType() {
                return rawType;
            }

            @Override
            public java.lang.reflect.Type getOwnerType() {
                return ownerType;
            }

            @Override
            public boolean equals(final Object obj) {
                return obj instanceof ParameterizedType other && Objects.equals(ownerType, other.getOwnerType()) && Objects.equals(rawType, other.getRawType())
                        && Arrays.equals(typeArguments, other.getActualTypeArguments());
            }

            @Override
            public int hashCode() {
                return Arrays.hashCode(typeArguments) ^ Objects.hashCode(ownerType) ^ Objects.hashCode(rawType);
            }

            @Override
            public String getTypeName() {
                final StringBuilder result;

                if (ownerType != null && rawType instanceof Class<?> rawClass) {
                    result = new StringBuilder(ownerType.getTypeName()).append('$').append(rawClass.getSimpleName());
                } else {
                    result = new StringBuilder(rawType.getTypeName());
                }

                if (typeArguments.length == 0) {
                    return result.toString();
                }

                result.append('<');

                for (int i = 0; i < typeArguments.length; i++) {
                    if (i > 0) {
                        result.append(", ");
                    }

                    result.append(typeArguments[i].getTypeName());
                }

                return result.append('>').toString();
            }

            @Override
            public String toString() {
                return getTypeName();
            }
        }

        /**
         * Produced by {@link #resolvePropertyType} when a generic array's component resolves to something other than a
         * {@link Class}, such as the parameterized component {@code List<String>} in {@code List<String>[]}.
         * Preserves the substituted component for reflection and {@link TypeFactory} resolution.
         */
        private static final class ResolvedGenericArrayType implements GenericArrayType {
            private final java.lang.reflect.Type componentType;

            ResolvedGenericArrayType(final java.lang.reflect.Type componentType) {
                this.componentType = componentType;
            }

            @Override
            public java.lang.reflect.Type getGenericComponentType() {
                return componentType;
            }

            @Override
            public boolean equals(final Object obj) {
                return obj instanceof GenericArrayType other && Objects.equals(componentType, other.getGenericComponentType());
            }

            @Override
            public int hashCode() {
                return Objects.hashCode(componentType);
            }

            @Override
            public String getTypeName() {
                return componentType.getTypeName() + "[]";
            }

            @Override
            public String toString() {
                return getTypeName();
            }
        }

        private static final class ResolvedWildcardType implements WildcardType {
            private final java.lang.reflect.Type[] upperBounds;
            private final java.lang.reflect.Type[] lowerBounds;

            ResolvedWildcardType(final java.lang.reflect.Type[] upperBounds, final java.lang.reflect.Type[] lowerBounds) {
                this.upperBounds = upperBounds;
                this.lowerBounds = lowerBounds;
            }

            @Override
            public java.lang.reflect.Type[] getUpperBounds() {
                return upperBounds.clone();
            }

            @Override
            public java.lang.reflect.Type[] getLowerBounds() {
                return lowerBounds.clone();
            }

            @Override
            public boolean equals(final Object obj) {
                return obj instanceof WildcardType other && Arrays.equals(upperBounds, other.getUpperBounds())
                        && Arrays.equals(lowerBounds, other.getLowerBounds());
            }

            @Override
            public int hashCode() {
                return Arrays.hashCode(upperBounds) ^ Arrays.hashCode(lowerBounds);
            }

            @Override
            public String getTypeName() {
                if (lowerBounds.length > 0) {
                    return "? super " + lowerBounds[0].getTypeName();
                }

                return upperBounds.length == 0 || upperBounds[0] == Object.class ? "?" : "? extends " + upperBounds[0].getTypeName();
            }

            @Override
            public String toString() {
                return getTypeName();
            }
        }

        private <T> Type<T> getType(java.lang.reflect.Type genericType, final Map<TypeVariable<?>, java.lang.reflect.Type> typeParamArgMap) {
            return Type.of(resolvePropertyType(genericType, typeParamArgMap));
        }

        /**
         * Returns a hash code value for this PropInfo.
         *
         * <p>The hash code is computed based on the declaring class, property name, and field.
         * Two PropInfo objects with the same declaring class, name, and field will have the same hash code.</p>
         *
         * @return the hash code value
         */
        @Override
        public int hashCode() {
            int h = (declaringClass == null) ? 0 : declaringClass.hashCode();
            h = h * 31 + ((name == null) ? 0 : name.hashCode());
            return h * 31 + ((field == null) ? 0 : field.hashCode());
        }

        /**
         * Compares this PropInfo with another object for equality.
         *
         * <p>Two PropInfo objects are considered equal if they belong to the same declaring class,
         * have the same name, and reference the same field.</p>
         *
         * @param obj the object to compare with
         * @return {@code true} if the objects are equal, {@code false} otherwise
         */
        @Override
        public boolean equals(final Object obj) {
            return this == obj || ((obj instanceof PropInfo other) && N.equals(other.declaringClass, declaringClass) && N.equals(other.name, name)
                    && N.equals(other.field, field));
        }

        /**
         * Returns a string representation of this PropInfo.
         *
         * <p>The string representation is simply the property name, which provides
         * a concise and useful representation for debugging and logging.</p>
         *
         * @return the property name
         */
        @Override
        public String toString() {
            return name;
        }
    }

    // Scoped to one BeanInfo construction: reflectasm caches generated classes, but each get() creates
    // a new accessor and complete method/field metadata arrays. Do not retain another global class cache.
    private static final class ASMAccessors {
        private final Map<Class<?>, com.esotericsoftware.reflectasm.MethodAccess> methods = new HashMap<>();
        private final Map<Class<?>, com.esotericsoftware.reflectasm.FieldAccess> fields = new HashMap<>();

        com.esotericsoftware.reflectasm.MethodAccess methodAccess(final Method method) {
            return method == null ? null : methods.computeIfAbsent(method.getDeclaringClass(), com.esotericsoftware.reflectasm.MethodAccess::get);
        }

        com.esotericsoftware.reflectasm.FieldAccess fieldAccess(final Field field) {
            return field == null ? null : fields.computeIfAbsent(field.getDeclaringClass(), com.esotericsoftware.reflectasm.FieldAccess::get);
        }
    }

    /**
     * A {@link PropInfo} that uses reflectasm-generated accessors where they can reach the selected member,
     * and inherited reflective access otherwise.
     *
     * <p>Instances are created only when reflectasm is available on the classpath and ASM support is
     * enabled for the bean. Behavior is identical to {@code PropInfo}; only the access mechanism differs.
     * In particular the property is accessed field-first exactly as {@code PropInfo} does: a gettable
     * (settable) field is read (written) directly - through a generated {@code FieldAccess} when the field is
     * public and not final, and through the inherited {@code PropInfo} field access otherwise - and the
     * getter/setter is used only when the field cannot be, e.g. under {@link AccessFieldByMethod}. A getter or
     * setter must never be preferred over the field just because the generated accessor is faster: which member
     * is used must not depend on whether reflectasm is present.</p>
     *
     * @see PropInfo
     */
    @SuppressFBWarnings("EQ_DOESNT_OVERRIDE_EQUALS")
    static class ASMPropInfo extends PropInfo { //NOSONAR
        /**
         * Generated accessor for the declaring class of the getter, or {@code null} if there is no getter or the
         * property is read through its field ({@link #isFieldGettable}).
         */
        final com.esotericsoftware.reflectasm.MethodAccess getMethodAccess;
        /**
         * Generated accessor for the declaring class of the setter, or {@code null} if there is no setter or the
         * property is written through its field ({@link #isFieldSettable}).
         */
        final com.esotericsoftware.reflectasm.MethodAccess setMethodAccess;
        /**
         * Generated accessor for the declaring class of the field, or {@code null} if there is no field or the field
         * is not public, is final, or is not directly gettable (the cases where {@link #fieldAccessIndex} is {@code -1}).
         */
        final com.esotericsoftware.reflectasm.FieldAccess fieldAccess;

        /** Index of the getter within {@link #getMethodAccess}, or {@code -1} if unavailable. */
        final int getMethodAccessIndex;
        /** Index of the setter within {@link #setMethodAccess}, or {@code -1} if unavailable. */
        final int setMethodAccessIndex;
        /** Index of the field within {@link #fieldAccess}, or {@code -1} if the field is not public, is final, or is not directly gettable. */
        final int fieldAccessIndex;

        /**
         * Constructs an ASM-backed PropInfo, resolving the reflectasm accessors and their indexes.
         *
         * @param name the name of the property
         * @param field the field object (may be {@code null} for method-only properties)
         * @param getMethod the getter method (may be {@code null} for write-only properties)
         * @param setMethod the setter method (may be {@code null} for read-only properties)
         * @param jsonXmlConfig configuration for JSON/XML processing
         * @param classAnnotations annotations from the declaring class
         * @param fieldOrder the ordinal position of this field
         * @param isImmutableBean whether this property belongs to an immutable bean
         * @param isByBuilder whether this property uses builder pattern
         * @param idPropNames list of property names that are identifiers
         * @param readOnlyIdPropNames list of property names that are read-only identifiers
         * @param typeParamArgMap mapping of type variables to actual types for generic resolution
         * @param asmAccessors accessor instances shared only within this bean metadata construction
         * @throws IllegalArgumentException if the {@code @Type} annotation names a type with surrounding whitespace or a type class without
         *         a usable constructor, the custom name or the column name has surrounding whitespace, or the date or number format is not a
         *         valid pattern
         * @throws UnsupportedOperationException if the long date format is selected for LocalDate or LocalTime
         */
        ASMPropInfo(final String name, final Field field, final Method getMethod, final Method setMethod, final JsonXmlConfig jsonXmlConfig,
                final ImmutableMap<Class<? extends Annotation>, Annotation> classAnnotations, final int fieldOrder, final boolean isImmutableBean,
                final boolean isByBuilder, final List<String> idPropNames, final List<String> readOnlyIdPropNames,
                final Map<TypeVariable<?>, java.lang.reflect.Type> typeParamArgMap, final ASMAccessors asmAccessors)
                throws IllegalArgumentException, UnsupportedOperationException {
            this(name, field, getMethod, setMethod, jsonXmlConfig, classAnnotations, fieldOrder, isImmutableBean, isByBuilder, idPropNames, readOnlyIdPropNames,
                    typeParamArgMap, null, null, asmAccessors);
        }

        ASMPropInfo(final String name, final Field field, final Method getMethod, final Method setMethod, final JsonXmlConfig jsonXmlConfig,
                final ImmutableMap<Class<? extends Annotation>, Annotation> classAnnotations, final int fieldOrder, final boolean isImmutableBean,
                final boolean isByBuilder, final List<String> idPropNames, final List<String> readOnlyIdPropNames,
                final Map<TypeVariable<?>, java.lang.reflect.Type> typeParamArgMap, final TimeZone sharedDefaultTimeZone, final ZoneId sharedDefaultZoneId,
                final ASMAccessors asmAccessors) throws IllegalArgumentException, UnsupportedOperationException {
            super(name, field, getMethod, setMethod, jsonXmlConfig, classAnnotations, fieldOrder, isImmutableBean, isByBuilder, idPropNames,
                    readOnlyIdPropNames, typeParamArgMap, sharedDefaultTimeZone, sharedDefaultZoneId);

            // Field-first, as in PropInfo: an accessor is generated only for a direction that cannot use the field.
            getMethodAccess = isFieldGettable ? null : asmAccessors.methodAccess(getMethod);
            setMethodAccess = isFieldSettable ? null : asmAccessors.methodAccess(setMethod);
            // A FieldAccess is generated only for a field it can serve: one that is gettable, public and not final.
            // Other usable fields are accessed by PropInfo; method-only properties use their getter/setter instead.
            // Neither case requires a generated field accessor to reach the field's declaring class.
            final boolean isFieldAccessible = field != null && isFieldGettable && Modifier.isPublic(field.getModifiers())
                    && !Modifier.isFinal(field.getModifiers());

            fieldAccess = isFieldAccessible ? asmAccessors.fieldAccess(field) : null;

            getMethodAccessIndex = getMethodAccess == null ? -1 : getMethodAccess.getIndex(getMethod.getName(), 0);
            setMethodAccessIndex = setMethodAccess == null ? -1 : setMethodAccess.getIndex(setMethod.getName(), setMethod.getParameterTypes());
            fieldAccessIndex = isFieldAccessible ? fieldAccess.getIndex(field.getName()) : -1;
        }

        /**
         * {@inheritDoc}
         *
         * <p>This override uses reflectasm ({@code FieldAccess}/{@code MethodAccess}) where it can, reading the
         * field first exactly like {@link PropInfo#getPropValue(Object)}: a gettable field that the generated
         * {@code FieldAccess} cannot reach is read through the inherited field access, never through the getter.</p>
         * @throws IndexOutOfBoundsException if this property belongs to an immutable bean, {@code obj} is an {@code Object[]}
         *         constructor-argument buffer, {@code fieldOrder >= 0}, and {@code obj.length <= fieldOrder}
         * @throws RuntimeException if the target is incompatible with this property, or reading its field or invoking its getter
         *         throws an exception
         */
        @SuppressWarnings("unchecked")
        @Override
        public <T> T getPropValue(final Object obj) throws RuntimeException {
            if (isImmutableBean && obj instanceof Object[]) {
                return (T) (fieldOrder >= 0 ? ((Object[]) obj)[fieldOrder] : type.defaultValue());
            }

            if (fieldAccessIndex > -1) {
                return (T) fieldAccess.get(obj, fieldAccessIndex);
            }

            // Field-first (see AccessFieldByMethod): the getter is used only when the field cannot be.
            if (isFieldGettable) {
                return super.getPropValue(obj);
            }

            try {
                // ReflectASM invokes the getter directly without wrapping declared checked exceptions.
                return (T) getMethodAccess.invoke(obj, getMethodAccessIndex);
            } catch (final Exception e) {
                throw ExceptionUtil.toRuntimeException(e, true);
            }
        }

        /**
         * {@inheritDoc}
         *
         * <p>This override uses reflectasm ({@code FieldAccess}/{@code MethodAccess}) where it can, writing the
         * field first exactly like {@link PropInfo#setPropValue(Object, Object)}: a settable field that the generated
         * {@code FieldAccess} cannot reach is written through the inherited field access, never through the setter.</p>
         * @throws UnsupportedOperationException if this property is read-only and cannot accept {@code propValue}
         * @throws RuntimeException if the target cannot accept the property value, conversion to the property type is unsupported,
         *         or accessing the field or invoking its getter or setter throws an exception
         */
        @SuppressFBWarnings
        @Override
        public void setPropValue(final Object obj, Object propValue) throws UnsupportedOperationException, RuntimeException {
            if (isFieldSettable && fieldAccessIndex < 0) {
                // Field-first (see AccessFieldByMethod): a settable field the generated FieldAccess cannot reach is
                // written exactly as PropInfo writes it, not through the setter.
                super.setPropValue(obj, propValue);
                return;
            }

            if (isReadOnlyProperty) {
                throw new UnsupportedOperationException(readOnlyMessage());
            }

            // Same raw-JSON conversion as PropInfo.setPropValue. Without it a non-String value (an enum, say) fell
            // through to N.convert(propValue, type), which is not JSON text: the unquoted ACTIVE instead of
            // "ACTIVE", written verbatim by the raw-value serializer as invalid JSON.
            if (isJsonRawValue && propValue != null && !clazz.isAssignableFrom(propValue.getClass())) {
                propValue = N.toJson(propValue);
            }

            propValue = PropInfo.resolvedGenericValue(this, propValue);

            if (isImmutableBean) {
                if (!isByBuilder) {
                    if (fieldOrder >= 0) {
                        ((Object[]) obj)[fieldOrder] = PropInfo.constructorArgument(this, propValue);
                    }

                    return;
                }

                if (setMethod == null) {
                    // Same as PropInfo.setPropValue: with no setter on the builder the value has nowhere to go, and
                    // the `field.set(obj, ..)` fallback below would write the BEAN's field into the BUILDER instance.
                    return;
                }
            }

            propValue = propValue == null ? type.defaultValue() : propValue;

            // Generated primitive accessors cast to the exact wrapper; unlike reflective Field/Method access,
            // they do not accept widening from another wrapper. Exact boxed values can still try the raw path.
            if (failureCountForSetProp > 100 && propValue != null && !clazz.isInstance(propValue)
                    && (!clazz.isPrimitive() || ClassUtil.wrap(clazz) != propValue.getClass())) {
                // Review 2026-11-28 (owner decision): convert to the Java type (type: @Type first), not jsonXmlType - the two
                // differ only when @Type and @JsonXmlField(type) disagree, and then jsonXmlType names the JSON/XML text type.
                propValue = N.convert(propValue, type);

                try {
                    if (isFieldSettable && fieldAccessIndex > -1) {
                        fieldAccess.set(obj, fieldAccessIndex, propValue);
                    } else if (setMethodAccessIndex > -1) {
                        setMethodAccess.invoke(obj, setMethodAccessIndex, propValue);
                    } else if (canSetFieldByGetMethod) {
                        Beans.setPropValueByGetter(obj, getMethod, propValue);
                    } else {
                        field.set(obj, propValue); //NOSONAR
                    }
                } catch (final Exception e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                }

                // Keep conversion mode until an unconverted assignment succeeds, as in PropInfo above.
            } else {
                try {
                    if (isFieldSettable && fieldAccessIndex > -1) {
                        fieldAccess.set(obj, fieldAccessIndex, propValue);
                    } else if (setMethodAccessIndex > -1) {
                        setMethodAccess.invoke(obj, setMethodAccessIndex, propValue);
                    } else if (canSetFieldByGetMethod) {
                        Beans.setPropValueByGetter(obj, getMethod, propValue);
                    } else {
                        field.set(obj, propValue); //NOSONAR
                    }

                    if (failureCountForSetProp > 0) {
                        //noinspection NonAtomicOperationOnVolatileField
                        failureCountForSetProp--; // NOSONAR
                    }
                } catch (final IllegalAccessException e) {
                    throw ExceptionUtil.toRuntimeException(e, true);
                } catch (final Exception e) {
                    // The value type is not checked before the set above: the set is expected to succeed 99% of the time,
                    // so an up-front check would only slow the common path. It is checked here, after a failure.
                    // Bug fix: when the target is an instance of the declaring class and the value already fits the
                    // property (assignable, the exact wrapper of a primitive, or null for a non-primitive), the failure
                    // cannot be a type mismatch - it is the setter's own exception. It used to be counted as a set
                    // failure (and could log the "Failed to set value" warning) before being rethrown further down;
                    // it is now rethrown at once, without touching the counter, converting or retrying.
                    if (obj != null && (setMethod != null ? setMethod.getDeclaringClass().isInstance(obj) : declaringClass.isInstance(obj))
                            && (propValue == null ? !clazz.isPrimitive()
                                    : (clazz.isInstance(propValue) || (clazz.isPrimitive() && ClassUtil.wrap(clazz) == propValue.getClass())))) {
                        throw ExceptionUtil.toRuntimeException(e, true);
                    }

                    if (failureCountForSetProp < 1000) {
                        //noinspection NonAtomicOperationOnVolatileField
                        failureCountForSetProp++; // NOSONAR
                    }

                    if (logger.isWarnEnabled() && (failureCountForSetProp % 100 == 0)) {
                        logger.warn("Failed to set value for field: {} in class: {} with value type {}", field == null ? name : field.getName(),
                                ClassUtil.getClassName(declaringClass), propValue == null ? "null" : ClassUtil.getClassName(propValue.getClass()));
                    }

                    // Review 2026-11-28 (owner decision): convert to the Java type (type: @Type first), not jsonXmlType - the two
                    // differ only when @Type and @JsonXmlField(type) disagree, and then jsonXmlType names the JSON/XML text type.
                    final Object convertedValue = N.convert(propValue, type);

                    // reflectasm invokes the setter directly, so an exception the setter itself throws lands here too
                    // (the reflective PropInfo path sees it wrapped in InvocationTargetException and rethrows it).
                    // When conversion leaves the value unchanged, the retry could only run the setter a second time.
                    if (convertedValue == propValue) {
                        throw ExceptionUtil.toRuntimeException(e, true);
                    }

                    propValue = convertedValue;

                    try {
                        if (isFieldSettable && fieldAccessIndex > -1) {
                            fieldAccess.set(obj, fieldAccessIndex, propValue);
                        } else if (setMethodAccessIndex > -1) {
                            setMethodAccess.invoke(obj, setMethodAccessIndex, propValue);
                        } else if (canSetFieldByGetMethod) {
                            Beans.setPropValueByGetter(obj, getMethod, propValue);
                        } else {
                            field.set(obj, propValue); //NOSONAR
                        }
                    } catch (final Exception e2) {
                        throw ExceptionUtil.toRuntimeException(e2, true);
                    }
                }
            }
        }
    }

    /**
     * An immutable bundle of pre-rendered JSON fragments for one property name under one naming policy.
     *
     * <p>Serialization writes these {@code char[]} fragments straight to the output buffer, so the
     * quoting, the {@code ": "} separator and the {@code null} literal never have to be concatenated
     * per value. Instances are shared between naming policies that resolve to the same name.</p>
     */
    static class JsonNameTag {
        /** The bare name, e.g. {@code id}. */
        final char[] name;
        /** The bare name followed by {@code ": "}. */
        final char[] nameWithColon;
        /** The bare name followed by {@code ": null"}. */
        final char[] nameNull;
        /** The name wrapped in double quotes, e.g. {@code "id"}. */
        final char[] quotedName;
        /** The quoted name followed by {@code ": "}. */
        final char[] quotedNameWithColon;
        /** The quoted name followed by {@code ": null"}. */
        final char[] quotedNameNull;

        /**
         * Creates a JSON name tag and precomputes common JSON field name variants.
         *
         * <p>This constructor prepares raw and quoted forms of the name, including
         * variants with a trailing colon and {@code null} literal suffixes for fast
         * JSON output formatting.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ParserUtil.JsonNameTag tag = new ParserUtil.JsonNameTag("id");
         * char[] quoted = tag.quotedName; // "\"id\""
         * }</pre>
         *
         * @param name the property name to prepare tag variants for
         */
        public JsonNameTag(final String name) {
            this.name = name.toCharArray();
            nameWithColon = (name + ": ").toCharArray();
            nameNull = (name + ": null").toCharArray();
            final String escapedName = EscapeUtil.escapeJson(name);
            quotedName = ("\"" + escapedName + "\"").toCharArray();
            quotedNameWithColon = ("\"" + escapedName + "\": ").toCharArray();
            quotedNameNull = ("\"" + escapedName + "\": null").toCharArray();
        }

        @Override
        public int hashCode() {
            return (name == null) ? 0 : N.hashCode(name);
        }

        @Override
        public boolean equals(final Object obj) {
            return obj == this || (obj instanceof JsonNameTag && N.equals(((JsonNameTag) obj).name, name));
        }

        @Override
        public String toString() {
            return N.toString(name);
        }
    }

    /**
     * An immutable bundle of pre-rendered XML fragments for one property name under one naming policy.
     *
     * <p>Two element styles are prepared: the {@code ep*} fragments use a generic
     * {@code <bean name="..."/>} or {@code <property name="..."/>} element, while the {@code named*}
     * fragments use the property name as the element name itself. Each style additionally provides a
     * variant carrying a {@code type} attribute and a self-closing {@code isNull="true"} variant.
     * Instances are shared between naming policies that resolve to the same name.</p>
     */
    static class XmlNameTag {
        private static final char[] EP_END_BEAN = "</bean>".toCharArray();
        private static final char[] EP_END_PROPERTY = "</property>".toCharArray();

        private volatile byte validatedNameKinds;

        /** The bare name, e.g. {@code age}. */
        final char[] name;
        /** Generic start tag, e.g. {@code <property name="age">}. */
        final char[] epStart;
        /** Generic start tag including the {@code type} attribute. */
        final char[] epStartWithType;
        /** Generic end tag, e.g. {@code </property>}. */
        final char[] epEnd;
        /** Generic self-closing null element, e.g. {@code <property name="age" isNull="true" />}. */
        final char[] epNull;
        /** Generic self-closing null element including the {@code type} attribute. */
        final char[] epNullWithType;
        /** Name-as-element start tag, e.g. {@code <age>}. */
        final char[] namedStart;
        /** Name-as-element start tag including the {@code type} attribute. */
        final char[] namedStartWithType;
        /** Name-as-element end tag, e.g. {@code </age>}. */
        final char[] namedEnd;
        /** Name-as-element self-closing null element, e.g. {@code <age isNull="true" />}. */
        final char[] namedNull;
        /** Name-as-element self-closing null element including the {@code type} attribute. */
        final char[] namedNullWithType;

        /**
         * Creates an XML name tag and precomputes common XML fragments for the given name.
         *
         * <p>When {@code isBean} is {@code true}, this tag uses {@code <bean name="...">}
         * elements. Otherwise it uses {@code <property name="...">} elements. The
         * {@code *WithType} fragment variants embed {@code typeName} as a {@code type="..."}
         * attribute. Both the name and the type name are escaped for attribute position (see
         * {@link #escapeXmlAttributeValue(String)}); the {@code named*} fragments, which put the name in
         * element-name position where XML has no escaping mechanism, use it verbatim.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ParserUtil.XmlNameTag tag = new ParserUtil.XmlNameTag("age", "int", false);
         * char[] start = tag.namedStart; // "<age>"
         * }</pre>
         *
         * @param name the element/property name to encode
         * @param typeName the type name to include in {@code type} attributes
         * @param isBean whether to use bean-style tags instead of property-style tags
         */
        public XmlNameTag(final String name, final String typeName, final boolean isBean) {
            this.name = name.toCharArray();

            // The name is arbitrary text: @JsonXmlField(name = "..."), @JSONField(name = "...") and
            // @JsonProperty("...") each hand their value straight through. Interpolated verbatim it wrote
            // <property name="a&b">, which no XML reader accepts, and a name holding a tab/newline/carriage
            // return survived parsing but was renamed by attribute-value normalisation, so the property was
            // silently dropped on read. Element-name position (the named* fragments below) has no escaping
            // mechanism at all, so a name that is not a valid XML element name can only be rejected; that
            // check belongs to the writers, which alone know whether the named* or the ep* style is in use.
            final String nameAttr = escapeXmlAttributeValue(name);
            final String typeAttr = escapeXmlAttributeValue(typeName);

            if (isBean) {
                epStart = ("<bean name=\"" + nameAttr + "\">").toCharArray();
                epStartWithType = ("<bean name=\"" + nameAttr + "\" type=\"" + typeAttr + "\">").toCharArray();
                epEnd = EP_END_BEAN;
                epNull = ("<bean name=\"" + nameAttr + "\" isNull=\"true\" />").toCharArray();
                epNullWithType = ("<bean name=\"" + nameAttr + "\" type=\"" + typeAttr + "\" isNull=\"true\" />").toCharArray();
            } else {
                epStart = ("<property name=\"" + nameAttr + "\">").toCharArray();
                epStartWithType = ("<property name=\"" + nameAttr + "\" type=\"" + typeAttr + "\">").toCharArray();
                epEnd = EP_END_PROPERTY;
                epNull = ("<property name=\"" + nameAttr + "\" isNull=\"true\" />").toCharArray();
                epNullWithType = ("<property name=\"" + nameAttr + "\" type=\"" + typeAttr + "\" isNull=\"true\" />").toCharArray();
            }

            namedStart = ("<" + name + ">").toCharArray();
            namedStartWithType = ("<" + name + " type=\"" + typeAttr + "\">").toCharArray();
            namedEnd = ("</" + name + ">").toCharArray();
            namedNull = ("<" + name + " isNull=\"true\" />").toCharArray();
            namedNullWithType = ("<" + name + " type=\"" + typeAttr + "\" isNull=\"true\" />").toCharArray();
        }

        /** Validates a cached name only when the writer will actually emit it, after its exclusion checks. */
        void checkXmlName(final boolean elementName, final String what) {
            final byte mask = (byte) (elementName ? 1 : 2);
            if ((validatedNameKinds & mask) == 0) {
                if (elementName) {
                    AbstractXmlParser.checkXmlElementName(name, what);
                } else {
                    AbstractXmlParser.checkXmlAttributeName(name, what);
                }

                // A racing update can only cause an extra validation, never skip a failed validation.
                validatedNameKinds = (byte) (validatedNameKinds | mask);
            }
        }

        /**
         * Escapes {@code value} so it can be written inside a double-quoted XML attribute, applying the same
         * substitutions {@link BufferedXmlWriter} applies to text: {@code &}, {@code <}, {@code >}, {@code "}
         * and {@code '} become the predefined entities and every character below {@code U+0020}, plus
         * {@code U+007F}, becomes a numeric character reference. The three escapes that matter here are
         * {@code &}, {@code <} and {@code "}, which make the document unreadable, and tab/newline/carriage
         * return, which an XML reader would otherwise normalise to spaces and so rename the property.
         *
         * @param value the attribute text to escape
         * @return {@code value} with the characters above replaced; the same String content when it holds none
         */
        private static String escapeXmlAttributeValue(final String value) {
            boolean needsEscaping = false;
            for (int i = 0, len = value.length(); i < len; i++) {
                final char ch = value.charAt(i);
                if (ch < 32 || ch == 127 || ch == '&' || ch == '<' || ch == '>' || ch == '"' || ch == '\'') {
                    needsEscaping = true;
                    break;
                }
            }

            if (!needsEscaping) {
                return value;
            }

            final BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();

            try {
                writer.writeCharacter(value);

                return writer.toString();
            } catch (final IOException e) {
                // Unreachable: a buffer-backed BufferedXmlWriter never fails.
                throw new java.io.UncheckedIOException(e); //NOSONAR
            } finally {
                Objectory.recycle(writer);
            }
        }

        @Override
        public int hashCode() {
            return (name == null) ? 0 : N.hashCode(name);
        }

        @Override
        public boolean equals(final Object obj) {
            return obj == this || (obj instanceof XmlNameTag && N.equals(((XmlNameTag) obj).name, name));
        }

        @Override
        public String toString() {
            return N.toString(name);
        }
    }

    /**
     * Returns {@code true} for the nullable date text markers accepted by every formatted date reader (legacy,
     * java.time and Joda alike): a {@code null} reference, empty text, or the case-insensitive literal
     * {@code "null"}. These are the same markers the no-format date types treat as {@code null}; blank text
     * such as {@code " "} is deliberately not one of them and is left to the parser to reject.
     */
    private static boolean isNullDateText(final String strValue) {
        return strValue == null || strValue.isEmpty() || "null".equalsIgnoreCase(strValue);
    }

    /**
     * Returns {@code true} for the property types whose {@code numberFormat} reads use exact
     * {@code BigDecimal} parsing: {@code BigDecimal}, {@code BigInteger} and the integral primitives and
     * wrappers. Floating-point targets keep {@code DecimalFormat}'s default parse mode so {@code -0.0} survives,
     * and {@code Number}/{@code Object} targets keep it so the runtime class they receive does not change.
     */
    private static boolean isExactOrIntegralNumberType(final Class<?> targetClass) {
        return targetClass == java.math.BigDecimal.class || targetClass == java.math.BigInteger.class //
                || targetClass == int.class || targetClass == Integer.class //
                || targetClass == long.class || targetClass == Long.class //
                || targetClass == short.class || targetClass == Short.class //
                || targetClass == byte.class || targetClass == Byte.class;
    }

    /**
     * Reads and writes one date/time (or number-like) representation on behalf of a formatted property.
     *
     * <p>One implementation is registered per supported property class in
     * {@code PropInfo.propFuncMap}; {@link PropInfo#readPropValue(String)} and
     * {@link PropInfo#writePropValue(CharacterWriter, Object, JsonXmlSerConfig)} dispatch through it
     * whenever the property declares a date format. Implementations honor the property's
     * {@code dateFormat}, {@code timeZone} and the {@code "long"} epoch-millis marker.</p>
     *
     * @param <T> the value type handled by this reader/writer
     */
    interface DateTimeReaderWriter<T> {
        /**
         * Parses a string value into the target date/time type for the specified property.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * DateTimeReaderWriter<java.util.Date> readerWriter =
         *         (DateTimeReaderWriter<java.util.Date>) PropInfo.propFuncMap.get(java.util.Date.class);
         * java.util.Date value = readerWriter.read(propInfo, "2026-01-01");
         * }</pre>
         *
         * @param propInfo metadata for the target property.
         * @param strValue the source string value to parse.
         * @return the parsed date/time value.
         */
        T read(PropInfo propInfo, String strValue);

        /**
         * Writes a date/time value to the character writer using the property's formatting settings.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * readerWriter.write(propInfo, value, writer);
         * }</pre>
         *
         * @param propInfo metadata for the target property.
         * @param x the date/time value to serialize.
         * @param writer the destination writer.
         * @throws UnsupportedOperationException if the long date format is selected for a LocalDate or LocalTime property
         * @throws IllegalArgumentException if a legacy date pattern, time zone, year or UTC offset cannot be represented by the
         *         selected format, or its formatted branch receives a null writer
         * @throws DateTimeException if a java.time formatter cannot represent the temporal fields, or appending its text fails
         * @throws ArithmeticException if the long-format conversion of LocalDateTime or ZonedDateTime exceeds the epoch-millisecond range
         * @throws UncheckedIOException if writing formatted legacy date or calendar text fails
         * @throws IOException if writing unformatted text, epoch milliseconds or Joda-Time formatted text to the destination fails
         */
        void write(PropInfo propInfo, T x, CharacterWriter writer)
                throws UnsupportedOperationException, IllegalArgumentException, DateTimeException, ArithmeticException, UncheckedIOException, IOException;
    }

    /**
     * Holds the Joda-Time zone and formatter derived from a property's date format and time zone.
     *
     * <p>Kept in a separate class so that the Joda-Time types are only loaded when Joda-Time is
     * actually present on the classpath.</p>
     */
    static class JodaDateTimeFormatterHolder {
        /** The Joda zone corresponding to the property's {@link TimeZone}. */
        final org.joda.time.DateTimeZone dtz;
        /** The formatter for the property's pattern, or {@code null} for the {@code "long"} epoch-millis format. */
        final org.joda.time.format.DateTimeFormatter dtf;

        /**
         * Builds the zone and, unless the format is the {@code "long"} epoch-millis marker, the pattern formatter.
         *
         * @param dateFormat the property's date format pattern, or {@code "long"} for epoch milliseconds
         * @param timeZone the property's time zone
         * @throws IllegalArgumentException if {@code dateFormat} is neither {@code "long"} nor a valid Joda pattern.
         */
        JodaDateTimeFormatterHolder(final String dateFormat, final TimeZone timeZone) throws IllegalArgumentException {
            dtz = org.joda.time.DateTimeZone.forTimeZone(timeZone);
            // "long" means epoch millis (isLongDateFormat); only the zone is needed then and
            // DateTimeFormat.forPattern would reject "long" as a pattern.
            dtf = "long".equalsIgnoreCase(dateFormat) ? null
                    : org.joda.time.format.DateTimeFormat.forPattern(dateFormat).withLocale(java.util.Locale.US).withZone(dtz);
        }
    }

    /**
     * Internal marker for JSON embedded in XML. Value serializers reject present-null Nullable values under
     * this configuration because XML cannot preserve their distinction from empty Nullable values.
     * The marker is retained by {@link JsonSerConfig#copy()} and introduces no additional settings.
     * Scalar wrappers must use the JSON writer overload; the String overload's root-scalar
     * {@code stringOf} shortcut does not consult serialization settings.
     */
    @Internal
    public static final class XmlEmbeddedJsonConfig extends JsonSerConfig {
        /**
         * Creates a new embedded-JSON marker configuration with default JSON serialization settings.
         */
        public XmlEmbeddedJsonConfig() {
        }
    }
}
