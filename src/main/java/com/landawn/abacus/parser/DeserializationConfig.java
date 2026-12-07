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

import java.lang.reflect.ParameterizedType;
import java.util.Map;

import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * Abstract base configuration class for deserialization operations.
 * This class provides common configuration options for controlling how data is deserialized
 * into Java objects across different formats (JSON, XML, etc.).
 *
 * <p>The configuration supports method chaining for easy setup:</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * JsonDeserConfig config = new JsonDeserConfig()
 *     .setIgnoreUnmatchedProperty(true)
 *     .setElementType(Person.class)
 *     .setMapKeyType(String.class)
 *     .setMapValueType(Integer.class);
 * }</pre>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Control whether unmatched properties should be ignored or cause errors</li>
 *   <li>Specify type information for collections, arrays, and maps</li>
 *   <li>Configure value types for specific properties by name</li>
 *   <li>Set type information using bean classes for complex deserialization</li>
 * </ul>
 *
 * <p><b>Property-Name Matching:</b></p>
 * <p>Type lookups during deserialization use the immediate property or map-key name at each
 * nesting level. Register the local name (e.g. {@code "city"}) to affect any property or key
 * with that name, at any depth. For example:</p>
 * <pre>{@code
 * config.setValueType("city", String.class);   // applies to a property/key named "city" at any level
 * config.setValueType("model", String.class);  // applies to a property/key named "model" at any level
 * config.setValueType("items", List.class);    // applies to a property/key named "items"
 * config.setValueType("settings", Map.class);  // applies to a property/key named "settings"
 * }</pre>
 *
 * <p>For JSON bean properties, a configured JSON name takes precedence over the resolved Java property name;
 * the Java name is used as a fallback when the JSON spelling has no configured type.</p>
 *
 * <p>Dotted keys such as {@code "address.city"} are matched only as literal key strings by
 * {@link #getValueType(String)}; they are not resolved as paths. They can match an actual property
 * or map key containing a dot, but do not select a nested property by its path.</p>
 *
 * @param <C> the concrete configuration type for method chaining
 * @see JsonDeserConfig
 * @see XmlDeserConfig
 */
public abstract class DeserializationConfig<C extends DeserializationConfig<C>> extends ParserConfig<C> {

    /**
     * Constructs a new {@code DeserializationConfig}.
     */
    protected DeserializationConfig() {
    }

    /** Whether to ignore properties in the source data that don't have corresponding fields in the target class. */
    boolean ignoreUnmatchedProperty = true;

    /** The element type for collection and array deserialization. */
    Type<?> elementType;

    /** The key type for map deserialization. */
    Type<?> mapKeyType;

    /** The value type for map deserialization. */
    Type<?> mapValueType;

    /** Map of property names to their respective types for fine-grained deserialization control. */
    Map<String, Type<?>> valueTypeMap;

    /** Bean information used to resolve value types based on property names. */
    BeanInfo beanInfoForValueTypes;

    /**
     * Checks if unmatched properties should be ignored during deserialization.
     * When set to {@code true} (default), properties in the source data that don't match
     * any property in the target class will be silently ignored. When {@code false},
     * unmatched properties will cause an exception to be thrown.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * boolean ignored = config.isIgnoreUnmatchedProperty();  // returns true (default)
     *
     * config.setIgnoreUnmatchedProperty(false);
     * boolean strict = config.isIgnoreUnmatchedProperty();   // returns false
     * }</pre>
     *
     * @return {@code true} if unmatched properties are ignored, {@code false} otherwise
     */
    public boolean isIgnoreUnmatchedProperty() {
        return ignoreUnmatchedProperty;
    }

    /**
     * Sets whether unmatched properties should be ignored during deserialization.
     * This is useful when deserializing data that may contain extra fields not
     * present in the target class.
     *
     * <p>When set to {@code false}, the parser will throw a
     * {@link com.landawn.abacus.exception.ParsingException} (e.g. {@code "Unknown property: zzz"}) when
     * encountering properties in the source data that don't have corresponding fields in the target class.
     * This applies to the JSON parser, the Abacus and standard XML parsers (not JAXB), and the Avro parser.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // JSON: {"name": "John", "age": 30, "unknownField": "value"}
     * // Target class only has name and age properties
     * config.setIgnoreUnmatchedProperty(true);   // unknownField is ignored
     * config.setIgnoreUnmatchedProperty(false);  // unknownField is rejected, causing an exception
     * }</pre>
     *
     * @param ignoreUnmatchedProperty {@code true} to ignore unmatched properties, {@code false} to throw a {@code ParsingException}
     * @return this configuration instance for method chaining
     */
    public C setIgnoreUnmatchedProperty(final boolean ignoreUnmatchedProperty) {
        this.ignoreUnmatchedProperty = ignoreUnmatchedProperty;

        return (C) this;
    }

    /**
     * Gets the element type for collection and array deserialization.
     * This type is used when deserializing JSON arrays or XML sequences
     * to determine the type of elements in the collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * Type<Object> none = config.getElementType();  // returns null (not set)
     *
     * config.setElementType(String.class);
     * Type<String> type = config.getElementType();  // returns the String type
     * String typeName = type.name();                // returns "String"
     * }</pre>
     *
     * @param <T> the element type
     * @return the configured element type, or {@code null} if not set
     */
    public <T> Type<T> getElementType() {
        return (Type<T>) elementType;
    }

    /**
     * Sets the element type for collection and array deserialization using a Class.
     * This is used when deserializing to collections or arrays to specify
     * the type of elements they contain.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // For deserializing JSON array to List<Person>
     * config.setElementType(Person.class);
     * List<Person> people = parser.deserialize(jsonArray, config, List.class);
     * }</pre>
     *
     * @param elementClass the class of collection/array elements
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if the supplied class is {@code null}.
     */
    public C setElementType(final Class<?> elementClass) throws IllegalArgumentException {
        return setElementType(Type.of(elementClass));
    }

    /**
     * Sets the element type for collection and array deserialization using a Type.
     * This allows for more complex type specifications including generic types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // For complex generic types
     * Type<List<String>> listType = Type.of("List<String>");
     * config.setElementType(listType);
     * }</pre>
     *
     * @param type the type of collection/array elements; may be {@code null} to clear the configured type
     * @return this configuration instance for method chaining
     */
    public C setElementType(final Type<?> type) {
        elementType = type;

        return (C) this;
    }

    /**
     * Sets the element type for collection and array deserialization using a type name string.
     * The type name can be a simple class name or a complex generic type expression.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * config.setElementType("Person");
     * config.setElementType("List<String>");
     * config.setElementType("Map<String, Integer>");
     * }</pre>
     *
     * @param type the type name string
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if the type name is {@code null}, blank, or structurally invalid.
     */
    public C setElementType(final String type) throws IllegalArgumentException {
        return setElementType(Type.of(type));
    }

    /**
     * Gets the key type for map deserialization.
     * This type is used when deserializing to Map instances to determine
     * the type of keys in the map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * Type<Object> none = config.getMapKeyType();  // returns null (not set)
     *
     * config.setMapKeyType(String.class);
     * Type<String> keyType = config.getMapKeyType();  // returns the String key type
     * String typeName = keyType.name();               // returns "String"
     * }</pre>
     *
     * @param <T> the key type
     * @return the configured map key type, or {@code null} if not set
     */
    public <T> Type<T> getMapKeyType() {
        return (Type<T>) mapKeyType;
    }

    /**
     * Sets the key type for map deserialization using a Class.
     * This is used when deserializing to Map instances to specify
     * the type of keys they contain.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // For deserializing to Map<Long, String>
     * config.setMapKeyType(Long.class);
     * config.setMapValueType(String.class);
     * }</pre>
     *
     * @param targetClass the class of map keys
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if the supplied class is {@code null}.
     */
    public C setMapKeyType(final Class<?> targetClass) throws IllegalArgumentException {
        return setMapKeyType(Type.of(targetClass));
    }

    /**
     * Sets the key type for map deserialization using a Type.
     * This allows for more complex key type specifications.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * Type<Long> longType = Type.of(Long.class);
     * config.setMapKeyType(longType);               // returns this (config) for chaining
     * String name = config.getMapKeyType().name();  // returns "Long"
     * }</pre>
     *
     * @param keyType the type of map keys; may be {@code null} to clear the configured type
     * @return this configuration instance for method chaining
     */
    public C setMapKeyType(final Type<?> keyType) {
        mapKeyType = keyType;

        return (C) this;
    }

    /**
     * Sets the key type for map deserialization using a type name string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * config.setMapKeyType("String");
     * config.setMapKeyType("Integer");
     * }</pre>
     *
     * @param keyType the key type name string
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if the type name is {@code null}, blank, or structurally invalid.
     */
    public C setMapKeyType(final String keyType) throws IllegalArgumentException {
        return setMapKeyType(Type.of(keyType));
    }

    /**
     * Gets the value type for map deserialization.
     * This type is used when deserializing to Map instances to determine
     * the type of values in the map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * Type<Object> none = config.getMapValueType();  // returns null (not set)
     *
     * config.setMapValueType(Integer.class);
     * Type<Integer> valueType = config.getMapValueType();  // returns the Integer value type
     * String typeName = valueType.name();                  // returns "Integer"
     * }</pre>
     *
     * @param <T> the value type
     * @return the configured map value type, or {@code null} if not set
     */
    public <T> Type<T> getMapValueType() {
        return (Type<T>) mapValueType;
    }

    /**
     * Sets the value type for map deserialization using a Class.
     * This is used when deserializing to Map instances to specify
     * the type of values they contain.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // For deserializing to Map<String, Person>
     * config.setMapKeyType(String.class);
     * config.setMapValueType(Person.class);
     * Map<String, Person> people = parser.deserialize(json, config, Map.class);
     * }</pre>
     *
     * @param targetClass the class of map values
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if the supplied class is {@code null}.
     */
    public C setMapValueType(final Class<?> targetClass) throws IllegalArgumentException {
        return setMapValueType(Type.of(targetClass));
    }

    /**
     * Sets the value type for map deserialization using a Type.
     * This allows for more complex value type specifications including generics.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * Type<Integer> intType = Type.of(Integer.class);
     * config.setMapValueType(intType);                // returns this (config) for chaining
     * String name = config.getMapValueType().name();  // returns "Integer"
     * }</pre>
     *
     * @param valueType the type of map values; may be {@code null} to clear the configured type
     * @return this configuration instance for method chaining
     */
    public C setMapValueType(final Type<?> valueType) {
        mapValueType = valueType;

        return (C) this;
    }

    /**
     * Sets the value type for map deserialization using a type name string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * config.setMapValueType("Person");
     * config.setMapValueType("List<String>");
     * }</pre>
     *
     * @param valueType the value type name string
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if the type name is {@code null}, blank, or structurally invalid.
     */
    public C setMapValueType(final String valueType) throws IllegalArgumentException {
        return setMapValueType(Type.of(valueType));
    }

    /**
     * Checks if any value types have been configured.
     * Returns {@code true} if either individual value types have been set for specific properties
     * or a bean class has been set for value type information.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig config = new JsonDeserConfig();
     * boolean empty = config.hasValueTypes();  // returns false (none configured)
     *
     * config.setValueType("address", String.class);
     * boolean configured = config.hasValueTypes();  // returns true
     * }</pre>
     *
     * @return {@code true} if value types are configured, {@code false} otherwise
     */
    public boolean hasValueTypes() {
        return beanInfoForValueTypes != null || N.notEmpty(valueTypeMap);
    }

    /**
     * Gets the value type for a specific property by its key name.
     * This is used during deserialization to determine the correct type
     * for nested properties.
     *
     * <p>An explicit entry configured via {@link #setValueType} or {@link #setValueTypes} takes precedence over
     * property metadata configured via {@link #setValueTypesByBeanClass(java.lang.reflect.Type)}. When resolved
     * from bean metadata, a JSON/XML-specific property type ({@code @JsonXmlField(type = ...)}) takes precedence
     * over the property's declared Java type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<Address> addressType = config.getValueType("address");
     * Type<String> cityType = config.getValueType("city"); // matched as a literal key, not a nested path
     * }</pre>
     *
     * @param <T> the value type
     * @param keyName the property/key name as it appears at its nesting level during deserialization (dotted paths are matched only as literal key strings) - see class documentation
     * @return the type for the specified property, or {@code null} if not configured
     */
    public <T> Type<T> getValueType(final String keyName) {
        return getValueType(keyName, null);
    }

    /**
     * Gets the value type for a specific property by its key name with a default type.
     * If no type is configured for the specified property, returns the default type.
     *
     * <p>An explicit entry configured via {@link #setValueType} or {@link #setValueTypes} takes precedence over
     * property metadata configured via {@link #setValueTypesByBeanClass(java.lang.reflect.Type)}. When resolved
     * from bean metadata, a JSON/XML-specific property type ({@code @JsonXmlField(type = ...)}) takes precedence
     * over the property's declared Java type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<String> stringType = Type.of(String.class);
     * Type<?> type = config.getValueType("unknownProp", stringType);
     * // Returns stringType if "unknownProp" is not configured
     * }</pre>
     *
     * @param <T> the value type
     * @param keyName the property/key name as it appears at its nesting level during deserialization (dotted paths are matched only as literal key strings) - see class documentation;
     *        may be {@code null} (an unquoted JSON {@code null} map key), which never matches a configured type
     * @param defaultType the type to return if no type is configured for the property
     * @return the type for the specified property, or {@code defaultType} if not configured
     */
    public <T> Type<T> getValueType(final String keyName, final Type<T> defaultType) {
        Type<T> ret = null;

        // A null key never matches a configured type, and a value-type map supplied through setValueTypes (Map.of,
        // a TreeMap) may reject a null lookup with a NullPointerException, so it is not asked.
        if (valueTypeMap != null && keyName != null) {
            ret = (Type<T>) valueTypeMap.get(keyName);
        }

        // A null key (an unquoted JSON null map key) never names a bean property; BeanInfo.getPropInfo(null)
        // would reject it with an IllegalArgumentException about an argument the caller never passed.
        if (ret == null && beanInfoForValueTypes != null && keyName != null) {
            final PropInfo propInfo = beanInfoForValueTypes.getPropInfo(keyName);

            if (propInfo != null) {
                // Bug fix: this used to return propInfo.type, the property's general type, which ignores a type
                // configured for JSON/XML only (@JsonXmlField(type = ...)). The readers that ask here are the JSON/XML
                // ones, so the value was read with a different type than the property itself reads and writes with.
                // jsonXmlType equals type when no JSON/XML-specific type is declared.
                ret = (Type<T>) (propInfo.jsonXmlType != null ? propInfo.jsonXmlType : propInfo.type);
            }
        }

        return ret == null ? defaultType : ret;
    }

    /**
     * Sets the value type for a specific property using a Class.
     * This allows fine-grained control over deserialization of nested properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * config.setValueType("address", Address.class);
     * config.setValueType("phoneNumbers", List.class);
     * config.setValueType("tags", Set.class); // matched as a literal key, not a nested path
     * }</pre>
     *
     * @param keyName the property/key name as it appears at its nesting level during deserialization (dotted paths are matched only as literal key strings) - see class documentation; must not be {@code null} (the empty string is a legal key: it matches the empty JSON map key {@code ""})
     * @param typeClass the class to use for deserializing this property
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if {@code keyName} is {@code null} or {@code typeClass} is {@code null}.
     * @throws UnsupportedOperationException if the previously supplied value-type map does not support replacing or adding the entry.
     */
    public C setValueType(final String keyName, final Class<?> typeClass) throws IllegalArgumentException, UnsupportedOperationException {
        return setValueType(keyName, Type.of(typeClass));
    }

    /**
     * Sets the value type for a specific property using a Type.
     * This allows for complex type specifications including generics.
     *
     * <p>The empty string is a legal key (it matches the empty JSON map key {@code ""}); {@code null} is not.
     * A {@code null} type is rejected as well, so that a configured key always resolves to a type - as it
     * already was for the {@link #setValueType(String, Class)} and {@link #setValueType(String, String)}
     * overloads, which reject it inside {@code Type.of(..)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Type<List<String>> listType = Type.of("List<String>");
     * config.setValueType("tags", listType);
     * }</pre>
     *
     * @param keyName the property/key name as it appears at its nesting level during deserialization (dotted paths are matched only as literal key strings) - see class documentation; must not be {@code null}
     * @param type the type to use for deserializing this property; must not be {@code null}
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if {@code keyName} or {@code type} is {@code null}.
     * @throws UnsupportedOperationException if the previously supplied value-type map does not support replacing or adding the entry.
     */
    public C setValueType(final String keyName, final Type<?> type) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(keyName, cs.keyName);
        N.checkArgNotNull(type, cs.type);

        if (valueTypeMap == null) {
            valueTypeMap = newConfigMap();
        }

        valueTypeMap.put(keyName, type);

        return (C) this;
    }

    /**
     * Sets the value type for a specific property using a type name string.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * config.setValueType("items", "List<Product>");
     * config.setValueType("metadata", "Map<String, Object>");
     * }</pre>
     *
     * @param keyName the property/key name as it appears at its nesting level during deserialization (dotted paths are matched only as literal key strings) - see class documentation; must not be {@code null} (the empty string is a legal key: it matches the empty JSON map key {@code ""})
     * @param typeName the type name string
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if {@code typeName} is null, blank, or structurally invalid, or {@code keyName} is null.
     * @throws UnsupportedOperationException if the previously supplied value-type map does not support replacing or adding the entry.
     */
    public C setValueType(final String keyName, final String typeName) throws IllegalArgumentException, UnsupportedOperationException {
        return setValueType(keyName, Type.of(typeName));
    }

    /**
     * Sets multiple value types at once using a map.
     * This is useful when configuring types for many properties at once. The given map
     * replaces any previously configured value types (it is stored by reference, not copied).
     *
     * <p>Its entries are validated the same way as {@link #setValueType(String, Type)}: neither a
     * {@code null} key (which no deserialized key could ever match) nor a {@code null} type is accepted.
     * Because the map is stored by reference, entries put into it <i>after</i> this call are not
     * validated; pass a map the caller does not keep mutating, or use {@link #setValueType(String, Type)}.
     * A {@code null} map clears the value types.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> types = new HashMap<>();
     * types.put("address", Type.of(Address.class));
     * types.put("items", Type.of("List<Item>"));
     * config.setValueTypes(types);
     * }</pre>
     *
     * @param valueTypes map of property names to their types; may be {@code null} to clear the value types
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if {@code valueTypes} contains a {@code null} key or a {@code null} type.
     */
    public C setValueTypes(final Map<String, Type<?>> valueTypes) throws IllegalArgumentException {
        if (valueTypes != null) {
            for (final Map.Entry<String, Type<?>> entry : valueTypes.entrySet()) {
                if (entry.getKey() == null) {
                    throw new IllegalArgumentException("The value type map must not contain a null key");
                }

                if (entry.getValue() == null) {
                    throw new IllegalArgumentException("The value type map must not contain a null type. Key: \"" + entry.getKey() + "\"");
                }
            }
        }

        valueTypeMap = valueTypes;

        return (C) this;
    }

    /**
     * Sets value types by analyzing a bean type.
     * This method extracts property type information from all properties of the specified
     * bean type and uses it for deserialization type resolution.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // If Person class has properties: name (String), age (int), address (Address)
     * config.setValueTypesByBeanClass(Person.class);
     * // Now "name", "age", and "address" resolve to their effective JSON/XML property types
     * // (@JsonXmlField(type = ...) when present, otherwise their declared property types),
     * // unless overridden explicitly via setValueType / setValueTypes
     * }</pre>
     *
     * @param beanType the bean type to extract property type information from - a bean {@link Class} or a {@link ParameterizedType} whose raw type is a bean class; may be {@code null} to clear the setting
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if the specified type is not a valid bean type (a non-bean class such as {@code String} or {@code List<String>}, or a {@link java.lang.reflect.GenericArrayType}, {@link java.lang.reflect.WildcardType} or {@link java.lang.reflect.TypeVariable}).
     */
    public C setValueTypesByBeanClass(final java.lang.reflect.Type beanType) throws IllegalArgumentException {
        if (beanType == null) {
            beanInfoForValueTypes = null;
        } else {
            // ParserUtil.getBeanInfo(Type) casts anything that is not a ParameterizedType to Class, which turns a
            // GenericArrayType/WildcardType/TypeVariable into a ClassCastException instead of the documented IAE.
            if (!(beanType instanceof Class || beanType instanceof ParameterizedType)) {
                throw new IllegalArgumentException("Not a bean type: " + beanType + " (" + beanType.getClass().getSimpleName()
                        + "). Only a bean class or a parameterized bean type is supported");
            }

            beanInfoForValueTypes = ParserUtil.getBeanInfo(beanType);
        }

        return (C) this;
    }

    /**
     * Creates a copy of this configuration.
     *
     * <p>In addition to the shallow copy made by {@link ParserConfig#copy()}, the value-type map is copied,
     * so {@link #setValueType(String, Type)} on the copy never affects the original (and vice versa),
     * regardless of whether the original already had value types when it was copied. The bean info set by
     * {@link #setValueTypesByBeanClass(java.lang.reflect.Type)} is immutable and shared. The ignored-property
     * map is copied by {@link ParserConfig#copy()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonDeserConfig original = new JsonDeserConfig().setValueType("x", String.class);
     * JsonDeserConfig copy = original.copy().setValueType("y", Integer.class);
     * original.getValueType("y");   // returns null - the original is untouched
     * }</pre>
     *
     * @return a copy of this configuration with its own value-type map
     */
    @Override
    public C copy() {
        final C copy = super.copy();

        if (valueTypeMap != null) {
            copy.valueTypeMap = copyConfigMap(valueTypeMap);
        }

        return copy;
    }

    // BeanInfo equality identifies the raw class; configurations must also distinguish its generic
    // arguments because Box<String> and Box<Integer> produce different values for the same property.
    final java.lang.reflect.Type beanTypeForValueTypes() {
        return beanInfoForValueTypes == null ? null : beanInfoForValueTypes.javaType;
    }

    /**
     * Calculates the hash code for this configuration object.
     * The hash code is based on all configuration settings.
     *
     * @return the hash code value for this object
     */
    @Override
    public int hashCode() {
        int h = 17;
        h = 31 * h + N.hashCode(getIgnoredPropNames());
        h = 31 * h + N.hashCode(ignoreUnmatchedProperty);
        h = 31 * h + N.hashCode(elementType);
        h = 31 * h + N.hashCode(mapKeyType);
        h = 31 * h + N.hashCode(mapValueType);
        h = 31 * h + N.hashCode(valueTypeMap);
        return 31 * h + N.hashCode(beanTypeForValueTypes());
    }

    /**
     * Compares this configuration with another object for equality.
     * Two configurations are considered equal if all their settings match.
     *
     * @param obj the object to compare with
     * @return {@code true} if the objects are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        // Require exact same class to keep equals symmetric: cross-subclass comparisons must be rejected
        // here too, or xml.equals(json) could be true through this base method while json.equals(xml) is
        // false (JsonDeserConfig overrides equals), violating the Object.equals contract. The overriding
        // subclasses apply the same exact-class rule.
        if (obj == null || obj.getClass() != getClass()) {
            return false;
        }

        final DeserializationConfig<C> other = (DeserializationConfig<C>) obj;

        return N.equals(getIgnoredPropNames(), other.getIgnoredPropNames()) && N.equals(ignoreUnmatchedProperty, other.ignoreUnmatchedProperty)
                && N.equals(elementType, other.elementType) && N.equals(mapKeyType, other.mapKeyType) && N.equals(mapValueType, other.mapValueType)
                && N.equals(valueTypeMap, other.valueTypeMap) && N.equals(beanTypeForValueTypes(), other.beanTypeForValueTypes());
    }

    /**
     * Returns a string representation of this configuration object.
     * The string contains all configuration settings in a readable format; the {@code beanInfoForValueTypes=} entry
     * uses the backing field name while printing the registered bean {@link java.lang.reflect.Type} rather than the
     * full {@code BeanInfo} descriptor.
     *
     * @return a string representation of this configuration
     */
    @Override
    public String toString() {
        return "{ignoredPropNames=" + N.toString(getIgnoredPropNames()) + ", ignoreUnmatchedProperty=" + N.toString(ignoreUnmatchedProperty) + ", elementType="
                + N.toString(elementType) + ", mapKeyType=" + N.toString(mapKeyType) + ", mapValueType=" + N.toString(mapValueType) + ", valueTypeMap="
                + N.toString(valueTypeMap) + ", beanInfoForValueTypes=" + N.toString(beanTypeForValueTypes()) + "}";
    }
}
