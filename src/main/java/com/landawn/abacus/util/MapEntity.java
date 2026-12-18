/*
 * Copyright (c) 2015, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.landawn.abacus.util;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;

/**
 * A map-based entity implementation that stores property values in a HashMap.
 * This class is designed to store the properties' values of an object dynamically,
 * making it useful for scenarios where the structure is not known at compile time.
 *
 * <p>This class supports both simple property names and canonical property names
 * (e.g., "EntityName.propertyName"). When using canonical names, the entity name
 * prefix is automatically handled.</p>
 *
 * <p><strong>Note:</strong> This object is used to store the property values of a single object.
 * It should not be used to set or get property values of another object.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * MapEntity user = new MapEntity("User");
 * user.set("name", "John");
 * user.set("age", 30);
 *
 * String name = user.get("name");            // returns "John"
 * int age = user.get("age", Integer.class);  // returns 30
 * }</pre>
 *
 * @see NameUtil
 * @see java.io.Serializable
 */
@Internal
public final class MapEntity implements Serializable {

    @Serial
    private static final long serialVersionUID = -6595007303962724540L;

    /**
     * The name of this entity, used to identify the type or category of this map-based entity.
     */
    private final String entityName;

    /**
     * The key-value pairs representing the properties and their values for this entity.
     */
    private final Map<String, Object> values;

    /**
     * Constructor for Kryo serialization.
     * Creates a MapEntity with an empty entity name.
     */
    MapEntity() {
        this(Strings.EMPTY);
    }

    /**
     * Constructs a new MapEntity with the specified entity name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity product = new MapEntity("Product");
     * }</pre>
     *
     * @param entityName the name of the entity; if {@code null}, an empty string is used instead
     */
    public MapEntity(final String entityName) {
        this.entityName = entityName == null ? Strings.EMPTY : entityName;
        this.values = new HashMap<>();
    }

    /**
     * Constructs a new MapEntity with the specified entity name and initial properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> props = new HashMap<>();
     * props.put("id", 1);
     * props.put("name", "Widget");
     * MapEntity product = new MapEntity("Product", props);
     * }</pre>
     *
     * @param entityName the name of the entity; if {@code null}, an empty string is used instead
     * @param properties the initial properties to set
     * @throws IllegalArgumentException if {@code properties} is {@code null} or contains a {@code null} property name
     */
    public MapEntity(final String entityName, final Map<String, Object> properties) throws IllegalArgumentException {
        N.checkArgNotNull(properties, cs.properties);

        this.entityName = entityName == null ? Strings.EMPTY : entityName;
        this.values = N.newHashMap(properties.size());

        copyProperties(properties, values);
    }

    /**
     * Returns the entity name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * String name = user.entityName();   // returns "User"
     * }</pre>
     *
     * @return the entity name
     */
    public String entityName() {
        return entityName;
    }

    private String toSimplePropName(final String propName) {
        return NameUtil.simplePropertyName(entityName, propName);
    }

    /**
     * Gets the value of the specified property.
     * Supports both simple property names and canonical names (e.g., "EntityName.propertyName").
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("email", "john@example.com");
     *
     * String email = user.get("email");           // returns "john@example.com"
     * String sameEmail = user.get("User.email");  // returns "john@example.com"
     * }</pre>
     *
     * @param <T> the type of the property value
     * @param propName the property name (can be simple or canonical)
     * @return the property value, or {@code null} if not found
     * @throws IllegalArgumentException if {@code propName} is {@code null}
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    public <T> T get(final String propName) throws IllegalArgumentException {
        N.checkArgNotNull(propName, cs.propName);

        return (T) values.get(toSimplePropName(propName));
    }

    /**
     * Gets the value of the specified property and converts it to the target type.
     * If the property value is {@code null} (or the property is absent), the target type's
     * default value is returned (for example, {@code 0} for primitive types such as
     * {@code int.class}, {@code false} for {@code boolean.class}, {@code null} for most
     * reference types including wrapper types such as {@code Integer.class} and
     * {@code Boolean.class}, and empty instances for types that define one such as
     * {@code Optional}, {@code Nullable}, and {@code Holder}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("age", "25");
     *
     * Integer age = user.get("age", Integer.class);        // returns 25
     * Boolean active = user.get("active", Boolean.class);  // returns null (default for Boolean)
     * }</pre>
     *
     * @param <T> the target type
     * @param propName the property name (can be simple or canonical)
     * @param targetType the class of the target type to convert to
     * @return the property value converted to the target type, or the target type's default value
     *         (which is {@code null} for most reference types, or an empty instance for types such as
     *         {@code Optional}, {@code Nullable}, and {@code Holder}) if the property is absent or {@code null}
     * @throws IllegalArgumentException if {@code propName} is {@code null},
     *         or if {@code targetType} is {@code null}
     * @throws RuntimeException if the stored value cannot be converted to {@code targetType}; the concrete type
     *         is whatever {@link N#convert(Object, Class) N.convert(Object, Class)} raises for that target type, and it is frequently not
     *         an {@link IllegalArgumentException}. For a stored {@code "abc"}, {@code int.class} raises
     *         {@link NumberFormatException}; {@code java.util.Date.class}, {@code UUID.class} and an
     *         {@code enum} raise {@link IllegalArgumentException}; {@code LocalDate.class} raises
     *         {@link java.time.format.DateTimeParseException}; {@code Number.class} raises
     *         {@link UnsupportedOperationException}; and a {@code Map}, bean, {@code Thread} or {@code File}
     *         target raises {@link com.landawn.abacus.exception.ParsingException}. A value that overflows an
     *         integral {@code targetType} raises {@link ArithmeticException}
     * @see #get(String)
     */
    @MayReturnNull
    public <T> T get(final String propName, final Class<? extends T> targetType) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(propName, cs.propName);
        N.checkArgNotNull(targetType, cs.targetType);

        return N.convert(values.get(toSimplePropName(propName)), targetType);
    }

    /**
     * Sets the value of the specified property.
     * Supports both simple property names and canonical names (e.g., "EntityName.propertyName").
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("name", "John")
     *     .set("age", 30)
     *     .set("User.email", "john@example.com");   // canonical name
     * }</pre>
     *
     * @param propName the property name (can be simple or canonical)
     * @param propValue the property value to set
     * @return this MapEntity instance for method chaining
     * @throws IllegalArgumentException if {@code propName} is {@code null}
     */
    public MapEntity set(final String propName, final Object propValue) throws IllegalArgumentException {
        N.checkArgNotNull(propName, cs.propName);

        values.put(toSimplePropName(propName), propValue);

        return this;
    }

    /**
     * Sets multiple properties from the provided map.
     * Each entry in the map will be set as a property.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> props = new HashMap<>();
     * props.put("name", "John");
     * props.put("age", 30);
     *
     * MapEntity user = new MapEntity("User");
     * user.set(props);
     * }</pre>
     *
     * <p>Names are normalized in iteration order. If multiple names refer to the same property, the last
     * value wins. A live view of {@link #props()} is accepted. Invalid names leave the entity unchanged.</p>
     *
     * @param nameValues a map of property names to values
     * @throws IllegalArgumentException if {@code nameValues} is {@code null} or contains a {@code null} property name
     * @see #set(String, Object)
     */
    public void set(final Map<String, Object> nameValues) throws IllegalArgumentException {
        N.checkArgNotNull(nameValues, cs.nameValues);

        // A view may alias values even when the maps differ by identity. Snapshot normalized
        // mappings before writing so a later entry cannot be overwritten before it is read.
        final Map<String, Object> updates = N.newHashMap(nameValues.size());
        copyProperties(nameValues, updates);
        values.putAll(updates);
    }

    private void copyProperties(final Map<String, Object> source, final Map<String, Object> target) {
        for (final Map.Entry<String, Object> entry : source.entrySet()) {
            target.put(toSimplePropName(N.checkArgNotNull(entry.getKey(), cs.propName)), entry.getValue());
        }
    }

    /**
     * Removes the specified property from this entity.
     * Supports both simple property names and canonical names (e.g., "EntityName.propertyName").
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("tempData", "temp");
     * Object removed = user.remove("tempData");   // returns "temp"
     * }</pre>
     *
     * @param propName the property name to remove (can be simple or canonical)
     * @return the previous value associated with the property, or {@code null} if there was no mapping
     * @throws IllegalArgumentException if {@code propName} is {@code null}
     */
    @SuppressWarnings("UnusedReturnValue")
    @MayReturnNull
    public Object remove(final String propName) throws IllegalArgumentException {
        N.checkArgNotNull(propName, cs.propName);

        return values.remove(toSimplePropName(propName));
    }

    /**
     * Removes all specified properties from this entity.
     * Property names may be simple or canonical (e.g., "EntityName.propertyName").
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("temp1", "value1").set("temp2", "value2");
     * user.removeAll(Arrays.asList("temp1", "temp2"));
     * }</pre>
     *
     * <p>Names are removed in iteration order. If a name is null, earlier removals are retained.
     * A live view such as {@link #keySet()} is supported. Repeated names from
     * {@link java.util.Collections#nCopies(int, Object)} and {@link Multiset} are handled without
     * allocating a snapshot entry for every occurrence.</p>
     *
     * @param propNames a collection of property names to remove
     * @throws IllegalArgumentException if {@code propNames} is {@code null} or contains a {@code null} property name
     * @throws IllegalStateException if the total occurrences of a multiset exceed the array snapshot limit
     * @see #remove(String)
     */
    public void removeAll(final Collection<String> propNames) throws IllegalArgumentException { // NOSONAR
        N.checkArgNotNull(propNames, cs.propNames);

        final Collection<String> source = N.occurrenceSource(propNames);
        if (source instanceof Multiset<String> multiset) {
            // Preserve the original snapshot size check before removing any properties.
            multiset.checkedArraySize();
        }

        // Snapshot before mutating a backed view. Removing the same key again has no effect.
        for (final Object propName : N.setElements(source).toArray()) {
            remove((String) propName);
        }
    }

    /**
     * Checks if this entity contains a property with the specified name.
     * Supports both simple property names and canonical names (e.g., "EntityName.propertyName").
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("email", "john@example.com");
     *
     * boolean hasEmail = user.containsKey("email");  // returns true
     * boolean hasPhone = user.containsKey("phone");  // returns false
     * }</pre>
     *
     * @param propName the property name to check (can be simple or canonical)
     * @return {@code true} if this entity contains the specified property, {@code false} otherwise
     * @throws IllegalArgumentException if {@code propName} is {@code null}
     */
    public boolean containsKey(final String propName) throws IllegalArgumentException {
        N.checkArgNotNull(propName, cs.propName);

        return values.containsKey(toSimplePropName(propName));
    }

    /**
     * Returns a set of all property names that have been set in this entity.
     * It contains the stored names, including any literal keys inserted through {@link #props()}.
     *
     * <p>The returned set is backed by the internal map, so changes to the entity
     * are reflected in the set, and removals from the set remove the corresponding
     * properties from this entity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("name", "John").set("age", 30);
     *
     * Set<String> keys = user.keySet();   // contains "name" and "age" (no guaranteed order)
     * }</pre>
     *
     * @return a set of property names
     */
    public Set<String> keySet() {
        return values.keySet();
    }

    /**
     * Returns a set view of all property entries in this entity.
     * Each entry contains a property name and its corresponding value.
     *
     * <p>The returned set is backed by the internal map, so changes to the entity
     * are reflected in the set, and changes made through the set (such as removing
     * entries) are reflected in this entity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("name", "John").set("age", 30);
     *
     * for (Map.Entry<String, Object> entry : user.entrySet()) {
     *     System.out.println(entry.getKey() + ": " + entry.getValue());
     * }
     * }</pre>
     *
     * @return a set view of the property entries
     */
    public Set<Map.Entry<String, Object>> entrySet() {
        return values.entrySet();
    }

    /**
     * Returns the underlying map containing all properties.
     * The returned map is the actual internal storage, so modifications to it
     * will affect this MapEntity. Direct writes bypass name validation and normalization.
     * For example, a literal key {@code User.id} added here is distinct from {@code id},
     * even when the entity name is {@code User}. Use {@link #set(String, Object)} for canonical names.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("name", "John");
     *
     * Map<String, Object> props = user.props();
     * props.put("age", 30);   // This modifies the MapEntity
     * }</pre>
     *
     * @return the internal map of properties
     */
    public Map<String, Object> props() {
        return values;
    }

    /**
     * Returns the number of properties in this entity.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("name", "John").set("age", 30);
     * int count = user.size();   // returns 2
     * }</pre>
     *
     * @return the number of properties
     */
    public int size() {
        return values.size();
    }

    /**
     * Checks if this entity has no properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * boolean empty = user.isEmpty();   // returns true
     *
     * user.set("name", "John");
     * empty = user.isEmpty();   // returns false
     * }</pre>
     *
     * @return {@code true} if this entity has no properties, {@code false} otherwise
     */
    public boolean isEmpty() {
        return values.isEmpty();
    }

    /**
     * Creates a copy of this MapEntity with the same entity name and properties.
     * The copy is a shallow copy - the property values themselves are not cloned.
     * Property keys, including literal keys inserted through {@link #props()}, are preserved without normalization.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity original = new MapEntity("User");
     * original.set("name", "John").set("age", 30);
     *
     * MapEntity copy = original.copy();
     * copy.set("age", 31);   // Doesn't affect original
     * }</pre>
     *
     * @return a new MapEntity instance with the same entity name and properties
     */
    public MapEntity copy() {
        final MapEntity copy = new MapEntity(entityName);
        // The live property map can contain literal keys that set/constructors would normalize or reject.
        copy.values.putAll(values);
        return copy;
    }

    /**
     * Returns a hash code value for this MapEntity.
     * The hash code is based on both the entity name and the properties.
     *
     * @return a hash code value for this object
     */
    @Override
    public int hashCode() {
        int h = 17;
        h = (h * 31) + N.hashCode(entityName);
        return (h * 31) + N.hashCode(values);
    }

    /**
     * Compares this MapEntity to the specified object for equality.
     * Two MapEntity objects are equal if they have the same entity name
     * and contain the same properties with equal values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user1 = new MapEntity("User");
     * user1.set("name", "John");
     *
     * MapEntity user2 = new MapEntity("User");
     * user2.set("name", "John");
     *
     * boolean equal = user1.equals(user2);   // returns true
     * }</pre>
     *
     * @param obj the object to compare with
     * @return {@code true} if this object is equal to the specified object, {@code false} otherwise
     */
    @SuppressFBWarnings
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (obj instanceof MapEntity other) {
            return N.equals(entityName, other.entityName) && N.equals(values, other.values);
        }

        return false;
    }

    /**
     * Returns a string representation of this MapEntity.
     * Uses the format of the underlying properties map. A property that refers directly to this
     * entity is rendered as {@code (this MapEntity)}. Indirect cycles are not detected.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = new MapEntity("User");
     * user.set("name", "John").set("age", 30);
     * String str = user.toString();   // returns e.g. "{name=John, age=30}" (property order is not guaranteed)
     * }</pre>
     *
     * @return a string representation of this object
     */
    @Override
    public String toString() {
        if (values.isEmpty()) {
            return "{}";
        }

        // Map.toString() recognizes a reference to the map itself, but cannot recognize its owner.
        final StringBuilder result = new StringBuilder("{");
        for (final Map.Entry<String, Object> entry : values.entrySet()) {
            if (result.length() > 1) {
                result.append(", ");
            }

            final Object value = entry.getValue();
            result.append(entry.getKey()).append('=').append(value == this ? "(this MapEntity)" : value == values ? "(this Map)" : value);
        }

        return result.append('}').toString();
    }

    /**
     * Creates a builder for constructing MapEntity instances.
     * The builder provides a fluent API for setting properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity user = MapEntity.builder("User")
     *     .put("name", "John")
     *     .put("age", 30)
     *     .put("email", "john@example.com")
     *     .build();
     * }</pre>
     *
     * @param entityName the name of the entity; if {@code null}, an empty string is used instead
     * @return a new MapEntityBuilder instance
     * @see MapEntityBuilder
     */
    public static MapEntityBuilder builder(final String entityName) {
        return new MapEntityBuilder(entityName);
    }

    /**
     * A builder class for constructing MapEntity instances with a fluent API.
     * This builder allows chaining multiple property settings before building
     * the final MapEntity instance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * MapEntity product = MapEntity.builder("Product")
     *     .put("id", 123)
     *     .put("name", "Widget")
     *     .put("price", 19.99)
     *     .build();
     * }</pre>
     */
    public static class MapEntityBuilder {
        private final MapEntity mapEntity;

        /**
         * Constructs a new builder for the specified entity name.
         *
         * @param entityName the name of the entity; if {@code null}, an empty string is used instead
         */
        MapEntityBuilder(final String entityName) {
            mapEntity = new MapEntity(entityName);
        }

        /**
         * Adds a property to the entity being built.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * builder.put("name", "John")
         *        .put("age", 30);
         * }</pre>
         *
         * @param propName the name of the property to set
         * @param propVal the value to associate with the property
         * @return this builder instance for method chaining
         * @throws IllegalArgumentException if {@code propName} is {@code null}
         */
        public MapEntityBuilder put(final String propName, final Object propVal) throws IllegalArgumentException {
            mapEntity.set(propName, propVal);

            return this;
        }

        /**
         * Builds and returns an independent {@code MapEntity} snapshot of the properties accumulated so far.
         * Subsequent {@link #put(String, Object)} calls on this builder do not affect previously built instances.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapEntity entity = builder.build();
         * }</pre>
         *
         * @return a new {@code MapEntity} instance containing the accumulated properties
         */
        public MapEntity build() {
            return mapEntity.copy();
        }
    }
}
