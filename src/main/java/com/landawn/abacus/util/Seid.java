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

import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.TreeMap;

import com.landawn.abacus.annotation.Immutable;
import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;

/**
 * Identifies an entity by its name and one or more properties. Properties are kept in natural
 * name order. Array-valued IDs are compared and hashed by content.
 *
 * <p>The first property determines the entity name when none is supplied. Only an immediate
 * matching prefix is stripped. With entity {@code User}, both {@code User.id} and {@code id}
 * address the same property, while {@code Order.id} and {@code User.home.id} stay unchanged.
 * If multiple names resolve to one property, the last value in encounter order wins.</p>
 *
 * <p>Property values are held by reference. Avoid mutating an identifier or its values while it
 * is a member of a set or a key in a map.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Single property ID
 * Seid userId = Seid.of("User.id", 123);
 *
 * // Multiple property ID
 * Seid compositeId = Seid.of("Order.customerId", 456, "Order.orderId", 789);
 *
 * // Create from entity object
 * record User(int id, String name) {}
 * User user = new User(123, "John");
 * Seid entityId = Seid.create(user);
 *
 * // Retrieve values
 * int id = userId.getInt("id");
 * Integer customerId = compositeId.get("customerId");
 * }</pre>
 *
 * @see EntityId
 */
public class Seid implements EntityId {

    private final String entityName;

    // Only the naturally ordered TreeMap is mutable. Empty and single-property maps
    // can be shared by copies since an update always replaces them.
    private Map<String, Object> values = Collections.emptyMap();

    /**
     * No-argument constructor required by Kryo serialization.
     * Not intended for direct use.
     */
    protected Seid() {
        entityName = Strings.EMPTY;
    }

    /**
     * Creates a new Seid with the specified entity name.
     * This constructor is deprecated and for internal use only.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = new Seid("User");
     * String name = seid.entityName();  // returns "User"
     * boolean empty = seid.isEmpty();   // returns true
     * int size = seid.size();           // returns 0
     * }</pre>
     *
     * @param entityName the name of the entity
     * @deprecated for internal use only
     */
    @Deprecated
    @Internal
    public Seid(final String entityName) {
        this.entityName = entityName == null ? Strings.EMPTY : entityName;
    }

    /**
     * Creates a new Seid with a single property-value pair.
     * The entity name is automatically extracted from the property name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid userId = new Seid("User.id", 123);
     * // Entity name will be "User", property name will be "id"
     * }</pre>
     *
     * @param propName the property name (can be canonical like "Entity.property" or simple like "property")
     * @param propValue the property value
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     */
    public Seid(final String propName, final Object propValue) throws IllegalArgumentException {
        this(NameUtil.getParentName(N.checkArgNotNull(propName, cs.propName)));
        values = Collections.singletonMap(toSimplePropName(propName), propValue);
    }

    /**
     * Creates a new Seid from a map of property names to values.
     * The entity name is derived from the parent portion of the first property name in the map's iteration order
     * (or an empty string if that name has no parent prefix).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> props = new LinkedHashMap<>();
     * props.put("User.id", 123);
     * props.put("User.version", 1);
     * Seid seid = new Seid(props);
     * }</pre>
     *
     * @param nameValues a map of property names to their values
     * @throws IllegalArgumentException if {@code nameValues} is {@code null} or empty, or contains a {@code null}
     *         property name.
     */
    public Seid(final Map<String, Object> nameValues) throws IllegalArgumentException {
        final Iterator<Entry<String, Object>> entries = N.checkArgNotEmpty(nameValues, cs.nameValues).entrySet().iterator();
        final Entry<String, Object> first = entries.next();
        final String name = N.checkArgNotNull(first.getKey(), cs.propName);
        entityName = NameUtil.getParentName(name);
        // Infer the name and visit the values in the same pass. Constructors must not
        // call either overridable set method before a subclass has initialized its fields.
        putProperties(name, first.getValue(), entries);
    }

    /**
     * Creates a new Seid with the specified entity name.
     * This factory method is deprecated and for internal use only.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("Account");
     * String name = seid.entityName();  // returns "Account"
     * boolean empty = seid.isEmpty();   // returns true
     * }</pre>
     *
     * @param entityName the name of the entity
     * @return a new Seid instance
     * @deprecated for internal use only
     */
    @Deprecated
    @Internal
    public static Seid of(final String entityName) {
        return new Seid(entityName);
    }

    /**
     * Creates a new Seid with a single property-value pair.
     * This is a convenient factory method alternative to the constructor.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid userId = Seid.of("User.id", 123);
     * }</pre>
     *
     * @param propName the property name (can be canonical like "Entity.property" or simple like "property")
     * @param propValue the property value
     * @return a new Seid instance
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     */
    public static Seid of(final String propName, final Object propValue) throws IllegalArgumentException {
        return new Seid(propName, propValue);
    }

    /**
     * Creates a new Seid with two property-value pairs.
     * This is useful for composite keys with exactly two components.
     * The entity name is derived from {@code propName1}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid compositeId = Seid.of("Order.customerId", 123, "Order.orderId", 456);
     * }</pre>
     *
     * @param propName1 the first property name
     * @param propValue1 the first property value
     * @param propName2 the second property name
     * @param propValue2 the second property value
     * @return a new Seid instance
     * @throws IllegalArgumentException if {@code propName1} or {@code propName2} is {@code null}.
     */
    public static Seid of(final String propName1, final Object propValue1, final String propName2, final Object propValue2) throws IllegalArgumentException {
        final Seid result = new Seid(propName1, propValue1);
        result.set(propName2, propValue2);
        return result;
    }

    /**
     * Creates a new Seid with three property-value pairs.
     * This is useful for composite keys with exactly three components.
     * The entity name is derived from {@code propName1}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid compositeId = Seid.of("Entity.prop1", val1, "Entity.prop2", val2, "Entity.prop3", val3);
     * }</pre>
     *
     * @param propName1 the first property name
     * @param propValue1 the first property value
     * @param propName2 the second property name
     * @param propValue2 the second property value
     * @param propName3 the third property name
     * @param propValue3 the third property value
     * @return a new Seid instance
     * @throws IllegalArgumentException if any of {@code propName1}, {@code propName2} or {@code propName3} is
     *         {@code null}.
     */
    public static Seid of(final String propName1, final Object propValue1, final String propName2, final Object propValue2, final String propName3,
            final Object propValue3) throws IllegalArgumentException {
        final Seid result = new Seid(propName1, propValue1);
        result.set(propName2, propValue2);
        result.set(propName3, propValue3);
        return result;
    }

    /**
     * Creates a new Seid from a map of property names to values.
     * The entity name is derived from the parent portion of the first property name in the map's iteration order
     * (or an empty string if that name has no parent prefix).
     * This is an alternative factory method to the constructor.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> props = Map.of("User.id", 123, "User.version", 1);
     * Seid seid = Seid.create(props);
     * }</pre>
     *
     * @param nameValues a map of property names to their values
     * @return a new Seid instance
     * @throws IllegalArgumentException if {@code nameValues} is {@code null} or empty, or contains a {@code null}
     *         property name.
     */
    public static Seid create(final Map<String, Object> nameValues) throws IllegalArgumentException {
        return new Seid(nameValues);
    }

    /**
     * Creates a new Seid from an entity object by extracting its ID properties.
     * The entity class must declare at least one id property: a property annotated as an id (for example
     * {@code @Id}, {@code @ReadOnlyId}, or a JPA {@code @Id}), or - when no property is annotated - a property
     * named {@code id} whose declared type is {@code int}, {@code Integer}, {@code long}, {@code Long},
     * {@code String}, {@code java.sql.Timestamp} or {@code java.util.UUID}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record User(@com.landawn.abacus.annotation.Id Long id, String name) {}
     *
     * User user = new User(123L, "John");
     * Seid userId = Seid.create(user);   // will contain id=123
     * }</pre>
     *
     * @param entity the entity object to extract ID from; must not be {@code null}
     * @return a new Seid containing the entity's ID properties
     * @throws IllegalArgumentException if {@code entity} is {@code null}, if the entity's class is not a bean class
     *         (see {@link Beans#isBeanClass(Class)}), or if no ID properties are defined in the entity class.
     * @throws RuntimeException if an ID property value cannot be read from {@code entity}; a getter or field-access
     *         failure is propagated as an unchecked exception.
     */
    public static Seid create(final Object entity) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(entity, cs.entity);

        final Class<?> cls = entity.getClass();
        final List<PropInfo> properties = ParserUtil.getBeanInfo(cls).idPropInfoList;

        if (properties.isEmpty()) {
            throw new IllegalArgumentException("No id property defined in class: " + ClassUtil.getCanonicalClassName(cls));
        }

        final Seid seid = new Seid(ClassUtil.getSimpleClassName(cls));
        for (final PropInfo property : properties) {
            seid.set(property.name, property.getPropValue(entity));
        }
        return seid;
    }

    /**
     * Creates a new Seid from an entity object using specified property names as IDs.
     * This allows custom selection of which properties to use as identifiers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record User(Long id, String email, String name) {}
     * User user = new User(123L, "john@example.com", "John");
     * Seid emailId = Seid.create(user, Arrays.asList("email"));
     * }</pre>
     *
     * @param entity the entity object to extract values from; must not be {@code null}
     * @param idPropNames the property names or recognized aliases to read. Values are stored under
     *        their Java property names. The collection must not be {@code null} or empty
     * @return a new Seid containing the specified properties and their values from the entity
     * @throws IllegalArgumentException if {@code entity} is {@code null}, {@code idPropNames} is {@code null}
     *         or empty, the entity's class is not a bean class (see {@link Beans#isBeanClass(Class)}),
     *         {@code idPropNames} contains {@code null}, or a named property does not exist on the entity type.
     * @throws RuntimeException if a named property value cannot be read from {@code entity}; a getter or
     *         field-access failure is propagated as an unchecked exception.
     */
    public static Seid create(final Object entity, final Collection<String> idPropNames) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(entity, cs.entity);

        if (N.isEmpty(idPropNames)) {
            throw new IllegalArgumentException("Id property names cannot be null or empty");
        }

        final Class<?> cls = entity.getClass();
        final BeanInfo entityInfo = ParserUtil.getBeanInfo(cls);
        final Seid seid = Seid.of(ClassUtil.getSimpleClassName(cls));

        for (final String idPropName : idPropNames) {
            final PropInfo propInfo = entityInfo.getPropInfo(idPropName);

            if (propInfo == null) {
                throw new IllegalArgumentException("No property named '" + idPropName + "' found in class: " + ClassUtil.getCanonicalClassName(cls));
            }

            // Store the Java property name even when the caller used an alias or different casing.
            seid.set(propInfo.name, propInfo.getPropValue(entity));
        }

        return seid;
    }

    /**
     * Returns the entity name associated with this Seid.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid userId = Seid.of("User.id", 123);
     * String entityName = userId.entityName();   // returns "User"
     * }</pre>
     *
     * @return the entity name
     */
    @Override
    public String entityName() {
        return entityName;
    }

    private String toSimplePropName(final String propName) {
        return NameUtil.simplePropertyName(entityName, propName);
    }

    /**
     * Gets the value of the specified property.
     * Supports both simple property names and canonical names.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User.id", 123);
     * Integer id = seid.get("id");        // returns 123
     * Integer id2 = seid.get("User.id");  // also returns 123
     * }</pre>
     *
     * @param <T> the expected type of the property value
     * @param propName the property name
     * @return the property value, or {@code null} if not found
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     */
    @MayReturnNull
    @SuppressWarnings("unchecked")
    @Override
    public <T> T get(final String propName) throws IllegalArgumentException {
        final String checkedPropName = N.checkArgNotNull(propName, cs.propName);

        if (values.isEmpty()) {
            return null;
        }

        return (T) values.get(toSimplePropName(checkedPropName));
    }

    /**
     * Gets the value of the specified property as an int.
     * If the stored value is a {@link Number}, its {@code intValue()} is returned;
     * otherwise the value is converted via type-conversion. Returns {@code 0} if
     * the property is absent or its value is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User.age", "25");
     * int age = seid.getInt("age");   // returns 25 (converted from String)
     * }</pre>
     *
     * @param propName the property name
     * @return the property value as an int, or {@code 0} if the property is absent or {@code null}
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     * @throws RuntimeException if the stored value cannot be converted to the requested numeric type.
     */
    @Override
    public int getInt(final String propName) throws IllegalArgumentException, RuntimeException {
        final Object value = get(propName);
        return value instanceof Number ? ((Number) value).intValue() : N.convert(value, int.class);
    }

    /**
     * Gets the value of the specified property as a long.
     * If the stored value is a {@link Number}, its {@code longValue()} is returned;
     * otherwise the value is converted via type-conversion. Returns {@code 0L} if
     * the property is absent or its value is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User.id", 123);
     * long id = seid.getLong("id");   // returns 123L
     * }</pre>
     *
     * @param propName the property name
     * @return the property value as a long, or {@code 0L} if the property is absent or {@code null}
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     * @throws RuntimeException if the stored value cannot be converted to the requested numeric type.
     */
    @Override
    public long getLong(final String propName) throws IllegalArgumentException, RuntimeException {
        final Object value = get(propName);
        return value instanceof Number ? ((Number) value).longValue() : N.convert(value, long.class);
    }

    /**
     * Gets the value of the specified property, converting it to the target type if necessary.
     * If the property is absent or its value is {@code null}, the target type's default value
     * is returned: {@code 0} for primitive types such as {@code int.class}, {@code false} for
     * {@code boolean.class}, an empty container for optional/holder types such as {@code Optional.class},
     * {@code Nullable.class}, or {@code Holder.class}, and {@code null} for other reference types
     * including wrapper types such as {@code Integer.class}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User.active", "true");
     * Boolean active = seid.get("active", Boolean.class);   // returns Boolean.TRUE
     * }</pre>
     *
     * @param <T> the target type
     * @param propName the property name
     * @param targetType the class of the target type
     * @return the property value converted to the target type, or the target type's default value
     *         (typically {@code null} for non-container reference types) if the property is absent or its value is {@code null}
     * @throws IllegalArgumentException if {@code propName} or {@code targetType} is {@code null}.
     * @throws RuntimeException if the stored value cannot be converted to {@code targetType}.
     */
    @MayReturnNull
    @Override
    public <T> T get(final String propName, final Class<? extends T> targetType) throws IllegalArgumentException, RuntimeException {
        final Object propValue = get(propName);
        N.checkArgNotNull(targetType, cs.targetType);

        return N.convert(propValue, targetType);
    }

    /**
     * Sets a property value in this Seid.
     * This method is deprecated and for internal use only.
     * Supports both simple and canonical property names.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User");
     * seid.set("User.id", 123);              // canonical name stored as "id"
     * Integer id = seid.get("id");           // returns 123
     * seid.set("name", "John").get("name");  // returns "John" (chaining returns this)
     * seid.set("id", 456);                   // overwrites existing value
     * Integer newId = seid.get("id");        // returns 456
     * }</pre>
     *
     * @param propName the property name
     * @param propValue the property value
     * @return this Seid instance for method chaining
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     * @deprecated for internal use only
     */
    @Deprecated
    @Internal
    public Seid set(final String propName, final Object propValue) throws IllegalArgumentException {
        putProperty(toSimplePropName(N.checkArgNotNull(propName, cs.propName)), propValue);
        return this;
    }

    private void putProperty(final String simplePropName, final Object propValue) {
        if (values.isEmpty() || (values.size() == 1 && values.containsKey(simplePropName))) {
            values = Collections.singletonMap(simplePropName, propValue);
        } else if (values instanceof TreeMap) {
            values.put(simplePropName, propValue);
        } else {
            // A lambda comparator would give Kryo a hidden class that another JVM cannot load.
            final Map<String, Object> newValues = new TreeMap<>(values);
            newValues.put(simplePropName, propValue);
            values = newValues;
        }
    }

    /**
     * Sets multiple property values in this Seid.
     * Names with an immediate matching entity prefix are stored under the simple name.
     * If names resolve to the same property, the last entry in encounter order wins.
     * This method is deprecated and for internal use only.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User");
     * Map<String, Object> props = new HashMap<>();
     * props.put("User.id", 123);   // canonical name stored as "id"
     * props.put("name", "John");
     * seid.set(props);
     * Integer id = seid.get("id");           // returns 123
     * String name = seid.get("name");        // returns "John"
     * int size = seid.size();                // returns 2
     * seid.set((Map<String, Object>) null);  // null map is ignored, size stays 2
     * }</pre>
     *
     * <p>The update is atomic with respect to validation: if any property name is invalid,
     * this identifier is left unchanged.</p>
     *
     * @param nameValues a map of property names (simple or canonical) to their values; ignored if {@code null} or empty
     * @throws IllegalArgumentException if the map contains a {@code null} property name.
     * @deprecated for internal use only
     */
    @Deprecated
    @Internal
    public void set(final Map<String, Object> nameValues) throws IllegalArgumentException {
        if (nameValues == null || nameValues == values) {
            return;
        }

        final Iterator<Entry<String, Object>> entries = nameValues.entrySet().iterator();
        if (entries.hasNext()) {
            final Entry<String, Object> first = entries.next();
            putProperties(N.checkArgNotNull(first.getKey(), cs.propName), first.getValue(), entries);
        }
    }

    private void putProperties(final String firstName, final Object firstValue, final Iterator<Entry<String, Object>> remaining) {
        final String firstKey = toSimplePropName(firstName);
        if (!remaining.hasNext()) {
            putProperty(firstKey, firstValue);
            return;
        }

        // Publish only after every key has been validated. The input can also be a view of this ID.
        final TreeMap<String, Object> newValues = new TreeMap<>(values);
        newValues.put(firstKey, firstValue);

        while (remaining.hasNext()) {
            final Entry<String, Object> entry = remaining.next();
            newValues.put(toSimplePropName(N.checkArgNotNull(entry.getKey(), cs.propName)), entry.getValue());
        }

        if (newValues.size() == 1) {
            final Entry<String, Object> only = newValues.firstEntry();
            values = Collections.singletonMap(only.getKey(), only.getValue());
        } else {
            values = newValues;
        }
    }

    /**
     * Checks if this Seid contains the specified property.
     * Supports both simple and canonical property names.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User.id", 123);
     * boolean hasId = seid.containsKey("id");                // returns true
     * boolean hasIdCanonical = seid.containsKey("User.id");  // also returns true
     * }</pre>
     *
     * @param propName the property name to check
     * @return {@code true} if the property exists, {@code false} otherwise
     * @throws IllegalArgumentException if {@code propName} is {@code null}.
     */
    @Override
    public boolean containsKey(final String propName) throws IllegalArgumentException {
        final String checkedPropName = N.checkArgNotNull(propName, cs.propName);

        if (values.isEmpty()) {
            return false;
        }

        return values.containsKey(toSimplePropName(checkedPropName));
    }

    /**
     * Returns an unmodifiable set view of the property names in this Seid.
     *
     * <p>The view is backed by the internal map in use when this method is invoked.
     * A later internal mutation may either update that map or replace it, so a previously
     * returned view is not guaranteed to reflect subsequent changes. Call this method again
     * after mutating the identifier when a current view is required.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User.id", 123, "User.name", "John");
     * Set<String> keys = seid.keySet();   // contains ["id", "name"]
     * }</pre>
     *
     * @return an unmodifiable set view of the property names
     */
    @Override
    public Set<String> keySet() {
        return values.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(values.keySet());
    }

    /**
     * Returns an unmodifiable set view of the property entries in this Seid.
     * Each entry contains a simple property name and its corresponding value.
     * Neither the set nor its entries can be used to mutate this identifier.
     *
     * <p>As with {@link #keySet()}, the view is backed by the internal map in use when this
     * method is invoked and is not guaranteed to reflect later identifier mutations.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User.id", 123);
     * for (Map.Entry<String, Object> entry : seid.entrySet()) {
     *     System.out.println(entry.getKey() + " = " + entry.getValue());
     * }
     * }</pre>
     *
     * @return an unmodifiable set view of read-only property entries
     */
    @Override
    public Set<Entry<String, Object>> entrySet() {
        return values.isEmpty() ? Collections.emptySet() : Collections.unmodifiableMap(values).entrySet();
    }

    /**
     * Returns the number of properties in this Seid.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User.id", 123, "User.version", 1);
     * int count = seid.size();   // returns 2
     * }</pre>
     *
     * @return the number of properties
     */
    @Override
    public int size() {
        return values.size();
    }

    /**
     * Checks if this Seid contains no properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User");
     * boolean empty = seid.isEmpty();   // returns true
     * }</pre>
     *
     * @return {@code true} if this Seid contains no properties, {@code false} otherwise
     */
    @Override
    public boolean isEmpty() {
        return values.isEmpty();
    }

    /**
     * Removes all properties from this Seid.
     * This method is deprecated and for internal use only.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User.id", 123);
     * boolean before = seid.isEmpty();   // returns false
     * seid.clear();
     * boolean after = seid.isEmpty();  // returns true
     * int size = seid.size();          // returns 0
     * }</pre>
     *
     * @deprecated for internal use only
     */
    @Deprecated
    @Internal
    public void clear() {
        values = Collections.emptyMap();

    }

    /**
     * Creates a copy of this Seid.
     * The copy contains the same entity name and all property-value pairs.
     * This method is deprecated and for internal use only.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid original = Seid.of("User.id", 123, "User.name", "John");
     * Seid copy = original.copy();
     * boolean equal = original.equals(copy);  // returns true
     * boolean same = (original == copy);      // returns false (distinct instances)
     * copy.set("id", 999);                    // mutating the copy
     * Integer origId = original.get("id");    // returns 123 (original unaffected)
     * }</pre>
     *
     * @return a copy of this Seid
     * @deprecated for internal use only
     */
    @Deprecated
    @Internal
    public Seid copy() {
        final Seid copy = new Seid(entityName);
        copy.values = values instanceof TreeMap<String, Object> sorted ? new TreeMap<>(sorted) : values;
        return copy;
    }

    /**
     * Checks if this Seid is equal to another object.
     * Two Seids are equal if the other object is also a {@code Seid} with the same
     * entity name and identical property-value pairs.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid1 = Seid.of("User.id", 123);
     * Seid seid2 = Seid.of("User.id", 123);
     * boolean equal = seid1.equals(seid2);   // returns true
     * }</pre>
     *
     * <p>Property values are compared <i>deeply</i>: an array-valued id property (for example a
     * {@code byte[]} key) compares by content, not by reference the way {@link java.util.Map#equals(Object)}
     * would.</p>
     *
     * @param obj the object to compare with
     * @return {@code true} if {@code obj} is a {@code Seid} with the same entity name and the same
     *         property name/value pairs (compared by value and type), {@code false} otherwise
     */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        // Compare structurally (entity name + property map) rather than by toString(): the rendered
        // string is ambiguous - a single value containing ", "/"=" collides with a two-property id,
        // and 123 renders identically to "123" despite being a different value.
        // The entries are walked in the shape of AbstractMap.equals but with N.deepEquals, because
        // Map.equals compares an array-valued property by reference, contradicting the contract above.
        if (!(obj instanceof final Seid other) || !entityName.equals(other.entityName) || values.size() != other.values.size()) {
            return false;
        }

        for (final Entry<String, Object> entry : values.entrySet()) {
            final String propName = entry.getKey();
            final Object propValue = entry.getValue();

            if (propValue == null) {
                if (other.values.get(propName) != null || !other.values.containsKey(propName)) {
                    return false;
                }
            } else if (!N.deepEquals(propValue, other.values.get(propName))) {
                return false;
            }
        }

        return true;
    }

    /**
     * Returns a hash code value for this Seid, derived from its entity name and property name/value pairs
     * (consistent with {@link #equals(Object)}).
     *
     * <p>Array-valued properties contribute their <i>content</i> hash, mirroring the deep comparison
     * performed by {@link #equals(Object)}.</p>
     *
     * @return a hash code value
     */
    @Override
    public int hashCode() {
        // Same shape as Map.hashCode() (an order-independent sum of entry hashes) but with
        // N.deepHashCode, so that it stays consistent with the deep equals(Object) above.
        int valuesHash = 0;

        for (final Entry<String, Object> entry : values.entrySet()) {
            valuesHash += entry.getKey().hashCode() ^ N.deepHashCode(entry.getValue());
        }

        return 31 * entityName.hashCode() + valuesHash;
    }

    /**
     * Returns a string representation of this Seid using the current property values on each call.
     * The format is: "EntityName: {prop1=value1, prop2=value2, ...}"
     * Properties are sorted by name. A property that refers directly to this identifier is
     * rendered as {@code (this Seid)}. Indirect cycles are not detected.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Seid seid = Seid.of("User.id", 123, "User.name", "John");
     * String str = seid.toString();   // returns "User: {id=123, name=John}"
     * }</pre>
     *
     * @return a string representation of this Seid
     */
    @Override
    public String toString() {
        // Values are shallow references and may mutate without going through this identifier.
        switch (values.size()) {
            case 0:
                return entityName + ": {}";

            case 1: {
                final Entry<String, Object> entry = values.entrySet().iterator().next();
                return entityName + ": {" + entry.getKey() + "=" + propertyString(entry.getValue()) + "}";
            }

            case 2: {
                final Iterator<Entry<String, Object>> it = values.entrySet().iterator();
                final Entry<String, Object> first = it.next();
                final Entry<String, Object> second = it.next();
                return entityName + ": {" + first.getKey() + "=" + propertyString(first.getValue()) + Strings.ELEMENT_SEPARATOR + second.getKey() + "="
                        + propertyString(second.getValue()) + "}";
            }

            default: {
                final StringBuilder sb = Objectory.createStringBuilder();

                try {
                    sb.append(entityName).append(": {");
                    boolean first = true;

                    for (final Entry<String, Object> entry : values.entrySet()) {
                        if (!first) {
                            sb.append(Strings.ELEMENT_SEPARATOR_CHAR_ARRAY);
                        }
                        first = false;
                        sb.append(entry.getKey()).append('=').append(propertyString(entry.getValue()));
                    }

                    return sb.append('}').toString();
                } finally {
                    Objectory.recycle(sb);
                }
            }
        }
    }

    private String propertyString(final Object value) {
        return value == this ? "(this Seid)" : N.stringOf(value);
    }

    /**
     * Returns the ID field names declared on the specified class.
     * The names are the bean's id properties: those annotated as ids, or, when no property is annotated, a
     * property named {@code id} whose declared type is one of the recognised id types (see
     * {@link #create(Object)}).
     * This method is for internal use only.
     *
     * @param targetClass the class whose ID field names are to be retrieved; must not be {@code null}
     * @return an immutable list of ID field names; empty if no ID properties are defined
     * @deprecated for internal use only
     */
    @Deprecated
    @Internal
    @Immutable
    static List<String> getIdFieldNames(final Class<?> targetClass) {
        return ParserUtil.getBeanInfo(targetClass).idPropNameList;
    }
}
