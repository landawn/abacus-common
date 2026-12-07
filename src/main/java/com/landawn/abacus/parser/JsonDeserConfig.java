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

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * Configuration class for JSON deserialization operations.
 *
 * <p>This class extends {@link DeserializationConfig} and provides JSON-specific configuration options
 * for controlling how JSON is parsed into Java objects. It allows fine-grained control over
 * deserialization behavior including handling of null/empty values, Map implementation types,
 * and custom property handlers.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Control over {@code null} and empty value handling during deserialization</li>
 *   <li>Specification of concrete Map implementation types</li>
 *   <li>Custom property handlers for collection processing</li>
 *   <li>Fluent API for easy configuration</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * JsonDeserConfig config = new JsonDeserConfig()
 *     .setIgnoreUnmatchedProperty(true)
 *     .setReadNullToEmpty(true)
 *     .setMapInstanceType(LinkedHashMap.class);
 *
 * Person person = parser.deserialize(jsonString, config, Person.class);
 * }</pre>
 *
 * @see DeserializationConfig
 * @see JsonSerConfig
 */
public class JsonDeserConfig extends DeserializationConfig<JsonDeserConfig> {

    /**
     * Constructs a new JsonDeserConfig with default settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig()
     *     .setIgnoreUnmatchedProperty(true)
     *     .setReadNullToEmpty(true);
     * }</pre>
     *
     */
    public JsonDeserConfig() {
    }

    private boolean ignoreNullOrEmpty = false;

    private boolean readNullToEmpty = false;

    @SuppressWarnings("rawtypes")
    private Class<? extends Map> mapInstanceType = HashMap.class;

    private Map<String, BiConsumer<? super Collection<Object>, ?>> propHandlerMap = null;

    transient boolean hasSynthesizedMapTypes = false;

    transient com.landawn.abacus.type.Type<?> userMapKeyType = null;

    transient com.landawn.abacus.type.Type<?> userMapValueType = null;

    /**
     * Checks whether {@code null} or empty values in the JSON source should be silently ignored
     * (i.e., not assigned to the target bean property) during deserialization.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * boolean ignored = config.isIgnoreNullOrEmpty(); // returns false (default)
     *
     * config.setIgnoreNullOrEmpty(true);
     * boolean enabled = config.isIgnoreNullOrEmpty(); // returns true
     * }</pre>
     *
     * @return {@code true} if {@code null} or empty source values are ignored and the target
     *         property is left unchanged, {@code false} (default) if they are assigned normally
     */
    public boolean isIgnoreNullOrEmpty() {
        return ignoreNullOrEmpty;
    }

    /**
     * Sets whether {@code null} or empty values encountered in the JSON source should be ignored
     * during deserialization. When {@code true}, a JSON {@code null} or an empty value (empty string,
     * array, collection or map, e.g. {@code []} or <code>{}</code> for a {@code List}/{@code Map} property)
     * will not overwrite the corresponding property on the target bean, leaving it at its existing value.
     * It also applies to Map and Collection targets: entries/elements whose value is {@code null}
     * or empty (CharSequence/Array/Collection/Map) are skipped.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * config.setIgnoreNullOrEmpty(true);               // returns this (config)
     * boolean enabled = config.isIgnoreNullOrEmpty();  // returns true
     *
     * config.setIgnoreNullOrEmpty(false);               // returns this (config)
     * boolean disabled = config.isIgnoreNullOrEmpty();  // returns false (default)
     * }</pre>
     *
     * @param ignoreNullOrEmpty {@code true} to skip assigning {@code null} or empty JSON values
     *        to target properties; {@code false} (default) to assign them normally
     * @return {@code this} instance for method chaining
     */
    public JsonDeserConfig setIgnoreNullOrEmpty(final boolean ignoreNullOrEmpty) {
        this.ignoreNullOrEmpty = ignoreNullOrEmpty;

        return this;
    }

    /**
     * Checks whether {@code null} values should be deserialized to empty values
     * (empty CharSequence/Array/Collection/Map) instead of {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * boolean asNull = config.isReadNullToEmpty(); // returns false (default)
     *
     * config.setReadNullToEmpty(true);
     * boolean asEmpty = config.isReadNullToEmpty(); // returns true
     * }</pre>
     *
     * @return {@code true} if {@code null} values are read as empty, {@code false} (default) otherwise
     */
    public boolean isReadNullToEmpty() {
        return readNullToEmpty;
    }

    /**
     * Sets whether to deserialize {@code null} values to empty CharSequence/Array/Collection/Map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * config.setReadNullToEmpty(true);               // returns this (config)
     * boolean asEmpty = config.isReadNullToEmpty();  // returns true
     *
     * config.setReadNullToEmpty(false);             // returns this (config)
     * boolean asNull = config.isReadNullToEmpty();  // returns false (default)
     * }</pre>
     *
     * @param readNullToEmpty {@code true} to read {@code null} as empty, {@code false} otherwise
     * @return {@code this} instance for method chaining
     */
    public JsonDeserConfig setReadNullToEmpty(final boolean readNullToEmpty) {
        this.readNullToEmpty = readNullToEmpty;

        return this;
    }

    /**
     * Gets the Map implementation class to use when deserializing to Map instances.
     *
     * <p>This returns the concrete Map class that will be instantiated when the deserializer
     * needs to create a Map instance. The default implementation is {@link HashMap}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * Class<?> type = config.getMapInstanceType(); // returns HashMap.class (default)
     *
     * config.setMapInstanceType(java.util.LinkedHashMap.class);
     * Class<?> updated = config.getMapInstanceType(); // returns LinkedHashMap.class
     * }</pre>
     *
     * @return the Map implementation class
     * @see #setMapInstanceType(Class)
     */
    @SuppressWarnings("rawtypes")
    public Class<? extends Map> getMapInstanceType() {
        return mapInstanceType;
    }

    /**
     * Sets the Map implementation class to use when deserializing to Map instances.
     *
     * <p>This allows control over the concrete Map type created during deserialization.
     * Common use cases include:</p>
     * <ul>
     *   <li>Using {@link java.util.LinkedHashMap} to preserve insertion order</li>
     *   <li>Using {@link java.util.TreeMap} for sorted keys</li>
     *   <li>Using {@link java.util.concurrent.ConcurrentHashMap} for thread-safe operations</li>
     * </ul>
     *
     * <p><b>Scope:</b> the setting is used wherever the declared target type is the {@code Map}
     * <i>interface</i> - the root target {@code Map.class}, {@code Map}-typed bean properties, and nested
     * map values/elements whose declared type is {@code Map}. A concrete declared type (root
     * {@code HashMap.class}, a {@code TreeMap}-typed property) is instantiated as declared and this
     * setting is ignored for it.</p>
     *
     * <p><b>Argument validation:</b> only {@code null} and classes not assignable to {@link Map} are rejected here. An interface or abstract class is
     * accepted and resolved at deserialization time by {@link com.landawn.abacus.util.Suppliers#ofMap(Class)}
     * (e.g. {@code Map}/{@code AbstractMap} -> {@code HashMap}, {@code SortedMap} -> {@code TreeMap},
     * {@code EnumMap} -> {@code HashMap}); an unsupported abstract class fails when the first map is created,
     * not in this setter. A named concrete class needs a registered supplier or a supported reflective construction path.
     * An anonymous implementation is rejected when a map is created, even if a supplier is registered for it; use a named
     * implementation instead. This setting does not recreate an existing output passed to {@code parseInto}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * config.setMapInstanceType(LinkedHashMap.class);
     * // Maps will be created as LinkedHashMap to preserve insertion order
     *
     * config.setMapInstanceType(TreeMap.class);
     * // Maps will be created as TreeMap for sorted keys
     * parser.deserialize(json, config, Map.class);      // -> TreeMap
     * parser.deserialize(json, config, HashMap.class);  // -> HashMap (declared concrete type wins)
     * }</pre>
     *
     * @param mapInstanceType the Map implementation class to use (must not be {@code null} and must be assignable to {@link Map}); interfaces/abstract classes are resolved by {@code Suppliers.ofMap} at deserialization time
     * @return {@code this} instance for method chaining
     * @throws IllegalArgumentException if {@code mapInstanceType} is {@code null} or not assignable to {@link Map}.
     */
    @SuppressWarnings("rawtypes")
    public JsonDeserConfig setMapInstanceType(final Class<? extends Map> mapInstanceType) throws IllegalArgumentException {
        N.checkArgNotNull(mapInstanceType, cs.mapInstanceType);
        N.checkArgument(Map.class.isAssignableFrom(mapInstanceType), "'mapInstanceType' must be assignable to Map: %s", mapInstanceType);

        this.mapInstanceType = mapInstanceType;

        return this;
    }

    /**
     * Sets a custom handler for processing collection property values during deserialization.
     *
     * <p>This method allows you to register a custom handler that will be invoked for each
     * element being added to a collection property during deserialization. This is particularly
     * useful for:</p>
     * <ul>
     *   <li>Processing large collections efficiently</li>
     *   <li>Applying custom transformation or validation logic</li>
     *   <li>Filtering elements before adding them to the collection</li>
     *   <li>Implementing custom collection population strategies</li>
     * </ul>
     *
     * <p>The handler receives two parameters:</p>
     * <ol>
     *   <li>The collection being populated</li>
     *   <li>The current element to be added</li>
     * </ol>
     *
     * <p>The handler <i>replaces</i> the default {@code collection.add(element)}: the parser does not add the
     * element itself, so a handler that wants to keep an element must add it to the collection (as the
     * examples below do).</p>
     *
     * <p>The handler is looked up by the immediate property or map-key name under which the JSON
     * array appears; for bean properties, the resolved Java property name is a fallback when the JSON name has
     * no handler. Dotted paths are not resolved.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * config.setPropHandler("items", (collection, element) -> {
     *     // Custom processing for each element
     *     if (element != null && isValid(element)) {
     *         collection.add(processElement(element));
     *     }
     * });
     *
     * // Matched by the local property name, at any nesting depth
     * config.setPropHandler("model", (collection, model) -> {
     *     collection.add(model.toString().toUpperCase());
     * });
     * }</pre>
     *
     * @param propName the local property or map-key name under which the JSON array appears (dotted paths are not resolved)
     * @param handler the handler invoked for each element of a JSON array property (first parameter is the Collection being populated, second is the current element)
     * @return {@code this} instance for method chaining
     * @throws IllegalArgumentException if {@code propName} is {@code null} or empty, or {@code handler} is {@code null}.
     */
    public JsonDeserConfig setPropHandler(final String propName, final BiConsumer<? super Collection<Object>, ?> handler) throws IllegalArgumentException {
        N.checkArgNotEmpty(propName, cs.propName);
        N.checkArgNotNull(handler, cs.handler);

        if (propHandlerMap == null) {
            propHandlerMap = newConfigMap();
        }

        propHandlerMap.put(propName, handler);

        return this;
    }

    /**
     * Gets the property handler for the specified property name.
     *
     * <p>Returns the custom handler that was previously registered for the given property name
     * using {@link #setPropHandler(String, BiConsumer)}. If no handler has been registered
     * for the property, this method returns {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * BiConsumer<? super Collection<Object>, ?> handler = config.getPropHandler("items"); // returns null (none registered)
     *
     * config.setPropHandler("items", (collection, element) -> collection.add(element));
     * BiConsumer<? super Collection<Object>, ?> registered = config.getPropHandler("items"); // returns the registered handler (non-null)
     * }</pre>
     *
     * @param propName the property name (must not be empty)
     * @return the handler for the property, or {@code null} if not set
     * @throws IllegalArgumentException if {@code propName} is {@code null} or empty.
     * @see #setPropHandler(String, BiConsumer)
     */
    @MayReturnNull
    public BiConsumer<? super Collection<Object>, ?> getPropHandler(final String propName) throws IllegalArgumentException { //NOSONAR
        N.checkArgNotEmpty(propName, cs.propName);

        if (propHandlerMap == null) {
            return null;
        }

        return propHandlerMap.get(propName);
    }

    /**
     * Reports whether literal property names are needed to look up registered collection handlers.
     *
     * @return {@code true} when this configuration contains at least one property handler
     */
    boolean hasPropHandlers() {
        return N.notEmpty(propHandlerMap);
    }

    /**
     * Calculates the hash code for this configuration object.
     *
     * <p>The hash code is computed based on all configuration settings including:</p>
     * <ul>
     *   <li>Ignored property names</li>
     *   <li>Ignore unmatched property setting</li>
     *   <li>Ignore {@code null} or empty setting</li>
     *   <li>Read {@code null} to empty setting</li>
     *   <li>Element, map key, and map value types</li>
     *   <li>Map instance type</li>
     *   <li>Property handlers</li>
     * </ul>
     *
     * @return the hash code value for this object
     */
    @Override
    public int hashCode() {
        int h = 17;
        h = 31 * h + N.hashCode(getIgnoredPropNames());
        h = 31 * h + N.hashCode(ignoreUnmatchedProperty);
        h = 31 * h + N.hashCode(ignoreNullOrEmpty);
        h = 31 * h + N.hashCode(readNullToEmpty);
        h = 31 * h + N.hashCode(elementType);
        h = 31 * h + N.hashCode(mapKeyType);
        h = 31 * h + N.hashCode(mapValueType);
        h = 31 * h + N.hashCode(valueTypeMap);
        h = 31 * h + N.hashCode(beanTypeForValueTypes());
        h = 31 * h + N.hashCode(mapInstanceType);
        return 31 * h + N.hashCode(propHandlerMap);
    }

    /**
     * Compares this configuration with another object for equality.
     *
     * <p>Two JsonDeserConfig objects are considered equal if they are of exactly the same class and all
     * their settings match, including:</p>
     * <ul>
     *   <li>All inherited settings from {@link DeserializationConfig}</li>
     *   <li>ignoreNullOrEmpty setting</li>
     *   <li>readNullToEmpty setting</li>
     *   <li>mapInstanceType</li>
     *   <li>All registered property handlers</li>
     * </ul>
     *
     * @param obj the object to compare with
     * @return {@code true} if the objects are equal, {@code false} otherwise
     */
    @SuppressFBWarnings
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        // Require exact same class to keep equals symmetric, the same rule DeserializationConfig#equals
        // applies: a subclass narrowing equality with its own `instanceof <OwnType>` test would otherwise be
        // equal to a plain JsonDeserConfig in one direction only. Mirrors JsonSerConfig/XmlSerConfig.
        if (obj != null && obj.getClass() == getClass()) {
            final JsonDeserConfig other = (JsonDeserConfig) obj;

            return ignoreUnmatchedProperty == other.ignoreUnmatchedProperty //NOSONAR
                    && ignoreNullOrEmpty == other.ignoreNullOrEmpty && readNullToEmpty == other.readNullToEmpty
                    && N.equals(mapInstanceType, other.mapInstanceType) && N.equals(elementType, other.elementType) && N.equals(mapKeyType, other.mapKeyType)
                    && N.equals(mapValueType, other.mapValueType) && N.equals(beanTypeForValueTypes(), other.beanTypeForValueTypes())
                    && N.equals(getIgnoredPropNames(), other.getIgnoredPropNames()) && N.equals(valueTypeMap, other.valueTypeMap)
                    && N.equals(propHandlerMap, other.propHandlerMap);
        }

        return false;
    }

    /**
     * Returns a string representation of this configuration object.
     *
     * <p>The string representation includes all configuration settings in a human-readable
     * format, showing the current values of all properties. This is useful for debugging
     * and logging purposes. The {@code beanInfoForValueTypes=} entry identifies the configured bean type.</p>
     *
     * @return a string representation of this configuration
     */
    @Override
    public String toString() {
        return "{ignoredPropNames=" + N.toString(getIgnoredPropNames()) + ", ignoreUnmatchedProperty=" + N.toString(ignoreUnmatchedProperty)
                + ", ignoreNullOrEmpty=" + N.toString(ignoreNullOrEmpty) + ", readNullToEmpty=" + N.toString(readNullToEmpty) + ", elementType="
                + N.toString(elementType) + ", mapKeyType=" + N.toString(mapKeyType) + ", mapValueType=" + N.toString(mapValueType) + ", valueTypeMap="
                + N.toString(valueTypeMap) + ", beanInfoForValueTypes=" + N.toString(beanTypeForValueTypes()) + ", mapInstanceType="
                + N.toString(mapInstanceType) + ", propHandlerMap=" + N.toString(propHandlerMap) + "}";
    }

    /**
     * Creates a copy of this configuration.
     *
     * <p>In addition to the value-type map copied by {@link DeserializationConfig#copy()}, the
     * property-handler map is copied as well, so {@link #setPropHandler(String, BiConsumer)} on the copy
     * never affects the original (and vice versa). The handler instances themselves are shared. The
     * ignored-property map is copied by {@link ParserConfig#copy()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig original = new JsonDeserConfig().setPropHandler("items", (c, e) -> c.add(e));
     * JsonDeserConfig copy = original.copy().setPropHandler("tags", (c, e) -> c.add(e));
     * original.getPropHandler("tags");   // returns null - the original is untouched
     * }</pre>
     *
     * @return a copy of this configuration with its own property-handler map
     */
    @Override
    public JsonDeserConfig copy() {
        final JsonDeserConfig copy = super.copy();

        if (propHandlerMap != null) {
            copy.propHandlerMap = copyConfigMap(propHandlerMap);
        }

        return copy;
    }

    /**
     * Creates a new instance of JsonDeserConfig with default settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = JsonDeserConfig.create()
     *     .setMapInstanceType(java.util.LinkedHashMap.class)
     *     .setIgnoreNullOrEmpty(true);
     * }</pre>
     *
     * @return a new JsonDeserConfig instance
     */
    public static JsonDeserConfig create() {
        return new JsonDeserConfig();
    }

}
