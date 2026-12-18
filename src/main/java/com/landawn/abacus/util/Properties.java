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

package com.landawn.abacus.util;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

import com.landawn.abacus.annotation.MayReturnNull;

/**
 * A map with typed lookups and fluent property assignment. Keys and values can have
 * any type accepted by the backing map. Typed lookups use {@link N#convert(Object, Class) N.convert(Object, Class)}.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Properties<String, Object> props = new Properties<>();
 * props.set("timeout", 30);
 * props.set("url", "https://example.com");
 *
 * // Runtime conversion using an explicit target class
 * int timeout = props.get("timeout", Integer.class);
 * String url = props.get("url", String.class);
 *
 * // With default values
 * boolean debug = props.getOrDefault("debug", false, Boolean.class);
 * }</pre>
 *
 * <p>This class is backed by a {@code volatile} map reference and the underlying
 * map is a {@link LinkedHashMap} by default, so iteration order reflects insertion order.
 * A refresh can replace that reference atomically. Ordinary operations have the backing
 * map's own concurrency guarantees. Bulk, compute and merge operations target the map
 * in use at the start of the call, even if a callback triggers a refresh.</p>
 *
 * @param <K> the type of keys maintained by this map
 * @param <V> the type of mapped values
 * @see Map
 * @see java.util.Properties
 */
public class Properties<K, V> implements Map<K, V> {

    /**
     * The current non-{@code null} backing map. Replacing this volatile reference is visible across threads,
     * but operations performed on the referenced map have that map's own concurrency guarantees. Subclasses
     * that assign this field directly must preserve the non-{@code null} invariant.
     */
    protected volatile Map<K, V> values;

    /**
     * Constructs an empty Properties instance with a LinkedHashMap as the underlying map.
     * The LinkedHashMap preserves the insertion order of properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.isEmpty();  // returns true (a fresh instance is empty)
     * props.size();     // returns 0
     * props.put("b", 2);
     * props.put("a", 1);
     * props.keySet();              // returns [b, a] (insertion order is preserved, not sorted)
     * }</pre>
     *
     * @see #create(Map)
     */
    public Properties() {
        this(new LinkedHashMap<>());
    }

    /**
     * Constructs a Properties instance backed directly by the specified map, without copying it.
     * Subsequent changes made through either this instance or the supplied map are visible to both.
     *
     * @param valueMap the map to use as the backing storage; must not be {@code null}
     * @throws IllegalArgumentException if {@code valueMap} is {@code null}
     */
    Properties(final Map<K, V> valueMap) throws IllegalArgumentException {
        values = N.checkArgNotNull(valueMap, cs.valueMap);
    }

    /**
     * Creates a new Properties instance from the specified map.
     * The returned Properties object contains a shallow copy of the entries from the input map,
     * stored in a {@link LinkedHashMap} that preserves the iteration order of the source map.
     * The two maps can be modified independently. They share the key and value objects.
     * If the source uses a different notion of key equality, entries with equal keys
     * can collapse into one mapping.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("name", "John");
     * map.put("age", 30);
     * Properties<String, Object> props = Properties.create(map);
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param map the map from which to create the Properties instance
     * @return a new Properties instance containing a copy of the entries from the specified map
     * @throws IllegalArgumentException if the specified map is {@code null}
     */
    public static <K, V> Properties<K, V> create(final Map<? extends K, ? extends V> map) throws IllegalArgumentException {
        N.checkArgNotNull(map, cs.map);

        return new Properties<>(new LinkedHashMap<>(map));
    }

    /**
     * Retrieves the value associated with the specified property name.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("name", "John");
     * Object name = props.get("name");   // returns "John"
     * }</pre>
     *
     * @param propName the name of the property whose associated value is to be returned
     * @return the value associated with the specified property name, or {@code null} if the property is not found
     * @see #get(Object, Class)
     * @see #getOrDefault(Object, Object)
     * @see #getOrDefault(Object, Object, Class)
     */
    @Override
    public V get(final Object propName) {
        return values.get(propName);
    }

    /**
     * Retrieves the value associated with the specified property name and converts it to the specified target type.
     * This method helps avoid {@code NullPointerException} for primitive types if the target property is {@code null} or not set.
     * Conversion behavior, including closure of consumed resource-backed values, is defined by
     * {@link N#convert(Object, Class) N.convert(Object, Class)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("age", "25");
     * props.put("active", true);
     *
     * int age = props.get("age", Integer.class);            // returns 25
     * boolean active = props.get("active", Boolean.class);  // returns true
     * Double salary = props.get("salary", Double.class);    // returns null (default of Double wrapper)
     * int count = props.get("count", int.class);            // returns 0 (default of primitive int)
     * }</pre>
     *
     * @param <T> the type to which the value should be converted
     * @param propName the name of the property whose associated value is to be returned
     * @param targetType the class of the type to which the value should be converted
     * @return the value associated with the specified property name, converted to the specified target type;
     *         if the property is not found or its value is {@code null}, returns the default value of {@code targetType}
     *         (e.g. {@code 0} for primitive numeric types, {@code false} for {@code boolean}, {@code null} for most reference types)
     * @throws IllegalArgumentException if {@code targetType} is {@code null} or the stored value cannot be converted to it
     * @throws NumberFormatException if the stored value is a string that cannot be parsed to the target numeric type
     * @throws ArithmeticException if a numeric value overflows the requested integer type
     * @throws RuntimeException if the converter for a non-{@code null} stored value throws a runtime exception
     * @see N#convert(Object, Class) N.convert(Object, Class)
     * @see #get(Object)
     * @see #getOrDefault(Object, Object)
     * @see #getOrDefault(Object, Object, Class)
     */
    @MayReturnNull
    public <T> T get(final Object propName, final Class<? extends T> targetType)
            throws IllegalArgumentException, NumberFormatException, ArithmeticException, RuntimeException {
        N.checkArgNotNull(targetType, cs.targetType);

        //noinspection SuspiciousMethodCalls
        return N.convert(values.get(propName), targetType);
    }

    /**
     * Retrieves the value associated with the specified property name, or returns the default value
     * if the property is not found. In accordance with {@link Map#getOrDefault(Object, Object)}, a
     * present mapping to {@code null} returns {@code null}, not the default value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, String> props = new Properties<>();
     * props.put("host", "localhost");
     *
     * String host = props.getOrDefault("host", "0.0.0.0");  // returns "localhost"
     * String port = props.getOrDefault("port", "8080");     // returns "8080"
     * }</pre>
     *
     * @param propName the name of the property whose associated value is to be returned
     * @param defaultValue the value to be returned if the specified property is not found
     * @return the value associated with the specified property name, or {@code defaultValue} if the
     *         property is not found
     * @see #get(Object)
     * @see #get(Object, Class)
     * @see #getOrDefault(Object, Object, Class)
     */
    @Override
    public V getOrDefault(final Object propName, final V defaultValue) {
        return values.getOrDefault(propName, defaultValue);
    }

    /**
     * Converts a non-null value to the requested type. Both an absent key and an explicit
     * {@code null} mapping return the supplied default unchanged. The two-argument
     * {@link #getOrDefault(Object, Object)} preserves an explicit {@code null} mapping.
     * Converts the value to the specified target type using {@link N#convert(Object, Class) N.convert(Object, Class)}; that method's
     * resource-ownership rules apply to consumed resource-backed values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("timeout", "30");
     *
     * int timeout = props.getOrDefault("timeout", 60, Integer.class);     // returns 30
     * boolean debug = props.getOrDefault("debug", false, Boolean.class);  // returns false
     * }</pre>
     *
     * @param <T> the type to which the value should be converted
     * @param propName the name of the property whose associated value is to be returned
     * @param defaultValue the value to be returned (unconverted) if the specified property name is not found or its value is {@code null}
     * @param targetType the class of the type to which a found, non-{@code null} value should be converted
     * @return the value associated with the specified property name, converted to the specified target type;
     *         or {@code defaultValue} (returned as-is, without conversion) if the property is not found or its value is {@code null}
     * @throws IllegalArgumentException if {@code targetType} is {@code null},
     *         or the value cannot be converted to that type
     * @throws NumberFormatException if a found value is a string that cannot be parsed to the target numeric type
     * @throws ArithmeticException if a found numeric value overflows the requested integer type
     * @throws RuntimeException if the converter for a present value throws a runtime exception
     * @see N#convert(Object, Class) N.convert(Object, Class)
     * @see #get(Object)
     * @see #get(Object, Class)
     * @see #getOrDefault(Object, Object)
     */
    @MayReturnNull
    public <T> T getOrDefault(final Object propName, final T defaultValue, final Class<? extends T> targetType)
            throws IllegalArgumentException, NumberFormatException, ArithmeticException, RuntimeException {
        N.checkArgNotNull(targetType, cs.targetType);
        @SuppressWarnings("SuspiciousMethodCalls")
        final Object result = values.get(propName);

        if (result == null) {
            return defaultValue;
        }

        return N.convert(result, targetType);
    }

    /**
     * Sets the specified property name to the specified property value.
     * This method is a fluent alternative to {@link #put(Object, Object)} that returns the Properties instance
     * for method chaining.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<String, Object>()
     *     .set("host", "localhost")
     *     .set("port", 8080)
     *     .set("debug", true);
     * }</pre>
     *
     * @param propName the name of the property to be set
     * @param propValue the value to be set for the specified property name
     * @return the current Properties instance with the updated property
     * @see #put(Object, Object)
     */
    public Properties<K, V> set(final K propName, final V propValue) {
        put(propName, propValue);

        return this;
    }

    /**
     * Associates the specified value with the specified key in this map.
     * If the map previously contained a mapping for the key, the old value is replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Integer> props = new Properties<>();
     * props.put("count", 10);
     * Integer old = props.put("count", 20);   // returns 10
     * }</pre>
     *
     * @param propName the key with which the specified value is to be associated
     * @param propValue the value to be associated with the specified key
     * @return the previous value associated with the specified key, or {@code null} if there was no mapping for the key
     * @see #set(Object, Object)
     */
    @Override
    public V put(final K propName, final V propValue) {
        return values.put(propName, propValue);
    }

    /**
     * Copies all the mappings from the specified map to this map.
     * These mappings will replace any mappings that this map had for any of the keys currently in the specified map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props1 = new Properties<>();
     * props1.put("a", 1);
     *
     * Map<String, Object> map = new HashMap<>();
     * map.put("b", 2);
     * map.put("c", 3);
     *
     * props1.putAll(map);   // props1 now contains: a=1, b=2, c=3
     * }</pre>
     *
     * @param m the mappings to be stored in this map
     */
    @Override
    public void putAll(final Map<? extends K, ? extends V> m) {
        values.putAll(m);
    }

    /**
     * Associates the specified value with the specified key in this map only if the key is not already
     * associated with a non-{@code null} value.
     *
     * <p>Note: a key that is present but mapped to {@code null} is treated as absent, so
     * {@code propValue} replaces that {@code null} mapping.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, String> props = new Properties<>();
     * props.put("name", "John");
     *
     * String v1 = props.putIfAbsent("name", "Jane");  // returns "John", doesn't change value
     * String v2 = props.putIfAbsent("age", "30");     // returns null, adds age=30
     * }</pre>
     *
     * @param propName the key with which the specified value is to be associated
     * @param propValue the value to be associated with the specified key
     * @return the existing value associated with the specified key, or {@code null} if there was no
     *         non-{@code null} mapping for the key (in which case {@code propValue} is inserted)
     */
    @Override
    public V putIfAbsent(final K propName, final V propValue) {
        return values.putIfAbsent(propName, propValue);
    }

    /**
     * Removes the mapping for the specified key from this map if present.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("temp", "value");
     * Object removed = props.remove("temp");   // returns "value"
     * }</pre>
     *
     * @param propName key whose mapping is to be removed from the map
     * @return the previous value associated with key, or {@code null} if there was no mapping for key
     */
    @Override
    public V remove(final Object propName) {
        return values.remove(propName);
    }

    /**
     * Removes the entry for the specified key only if it is currently
     * mapped to the specified value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, String> props = new Properties<>();
     * props.put("status", "active");
     *
     * boolean removed1 = props.remove("status", "inactive");  // returns false
     * boolean removed2 = props.remove("status", "active");    // returns true
     * }</pre>
     *
     * @param propName key with which the specified value is associated
     * @param propValue value expected to be associated with the specified key
     * @return {@code true} if the value was removed
     */
    @Override
    public boolean remove(final Object propName, final Object propValue) {
        return values.remove(propName, propValue);
    }

    /**
     * Replaces the entry for the specified key only if it is
     * currently mapped to some value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Integer> props = new Properties<>();
     * props.put("version", 1);
     *
     * Integer old = props.replace("version", 2);   // returns 1
     * Integer none = props.replace("missing", 3);  // returns null, no change
     * }</pre>
     *
     * @param propName key with which the specified value is associated
     * @param propValue value to be associated with the specified key
     * @return the previous value associated with the specified key, or
     *         {@code null} if there was no mapping for the key
     */
    @Override
    public V replace(final K propName, final V propValue) {
        return values.replace(propName, propValue);
    }

    /**
     * Replaces the entry for the specified key only if currently
     * mapped to the specified value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, String> props = new Properties<>();
     * props.put("status", "draft");
     *
     * boolean replaced1 = props.replace("status", "published", "approved");  // returns false
     * boolean replaced2 = props.replace("status", "draft", "published");     // returns true
     * }</pre>
     *
     * @param propName key with which the specified value is associated
     * @param oldPropValue value expected to be associated with the specified key
     * @param newPropValue value to be associated with the specified key
     * @return {@code true} if the value was replaced
     */
    @Override
    public boolean replace(final K propName, final V oldPropValue, final V newPropValue) {
        return values.replace(propName, oldPropValue, newPropValue);
    }

    /**
     * Performs the given action for each entry in this map until all entries have been processed
     * or the action throws an exception.
     *
     * <p>This method delegates directly to the backing map captured at the start of the call,
     * preserving that map's synchronization and concurrency guarantees even if a callback triggers
     * a refresh.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("host", "localhost");
     * props.put("port", 8080);
     * props.forEach((k, v) -> System.out.println(k + "=" + v));
     * }</pre>
     *
     * @param action the action to be performed for each entry
     * @throws NullPointerException if {@code action} is {@code null}
     */
    @Override
    public void forEach(final BiConsumer<? super K, ? super V> action) {
        // Iterating the entry set directly would bypass a synchronized map's callback lock.
        values.forEach(action);
    }

    /**
     * Replaces each entry's value with the result of invoking the given function on that entry
     * until all entries have been processed or the function throws an exception.
     *
     * <p>This method delegates directly to the backing map captured at the start of the call,
     * preserving that map's synchronization and concurrency guarantees and ensuring a refresh
     * triggered during the callback does not retarget the writes.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Integer> props = new Properties<>();
     * props.put("a", 1);
     * props.put("b", 2);
     * props.replaceAll((k, v) -> v * 10);   // a=10, b=20
     * }</pre>
     *
     * @param function the function to apply to each entry
     * @throws NullPointerException if {@code function} is {@code null}
     */
    @Override
    public void replaceAll(final BiFunction<? super K, ? super V, ? extends V> function) {
        values.replaceAll(function);
    }

    /**
     * If the specified key is not already associated with a value (or is mapped to {@code null}),
     * attempts to compute its value using the given mapping function and enters it into this map
     * unless {@code null}.
     *
     * <p>This method delegates directly to the backing map captured at the start of the call,
     * preserving that map's synchronization and atomicity guarantees and ensuring a refresh
     * triggered during the callback does not retarget the write.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Integer> props = new Properties<>();
     * int port = props.computeIfAbsent("port", k -> 8080);   // returns 8080
     * }</pre>
     *
     * @param key key with which the specified value is to be associated
     * @param mappingFunction the mapping function to compute a value
     * @return the current (existing or computed) value associated with the specified key,
     *         or {@code null} if the computed value is {@code null}
     * @throws NullPointerException if {@code mappingFunction} is {@code null}
     */
    @Override
    public V computeIfAbsent(final K key, final Function<? super K, ? extends V> mappingFunction) {
        // Map's default implementations could read from one map and write into another after a refresh.
        return values.computeIfAbsent(key, mappingFunction);
    }

    /**
     * If the value for the specified key is present and non-{@code null}, attempts to compute a
     * new mapping given the key and its current mapped value, removing the entry if the computed
     * value is {@code null}.
     *
     * <p>This method delegates directly to the backing map captured at the start of the call,
     * preserving that map's synchronization and atomicity guarantees and ensuring a refresh
     * triggered during the callback does not retarget the write.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Integer> props = new Properties<>();
     * props.put("retries", 2);
     * Integer updated = props.computeIfPresent("retries", (k, v) -> v + 1);   // returns 3
     * }</pre>
     *
     * @param key key with which the specified value is to be associated
     * @param remappingFunction the remapping function to compute a value
     * @return the new value associated with the specified key, or {@code null} if none
     * @throws NullPointerException if {@code remappingFunction} is {@code null}
     */
    @Override
    public V computeIfPresent(final K key, final BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        return values.computeIfPresent(key, remappingFunction);
    }

    /**
     * Attempts to compute a mapping for the specified key and its current mapped value
     * (or {@code null} if there is no current mapping), removing the entry if the computed
     * value is {@code null}.
     *
     * <p>This method delegates directly to the backing map captured at the start of the call,
     * preserving that map's synchronization and atomicity guarantees and ensuring a refresh
     * triggered during the callback does not retarget the write.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Integer> props = new Properties<>();
     * Integer count = props.compute("hits", (k, v) -> v == null ? 1 : v + 1);   // returns 1
     * }</pre>
     *
     * @param key key with which the specified value is to be associated
     * @param remappingFunction the remapping function to compute a value
     * @return the new value associated with the specified key, or {@code null} if none
     * @throws NullPointerException if {@code remappingFunction} is {@code null}
     */
    @Override
    public V compute(final K key, final BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        return values.compute(key, remappingFunction);
    }

    /**
     * If the specified key is not already associated with a value or is associated with {@code null},
     * associates it with the given non-{@code null} value; otherwise replaces the associated value
     * with the results of the given remapping function, or removes it if the result is {@code null}.
     *
     * <p>This method delegates directly to the backing map captured at the start of the call,
     * preserving that map's synchronization and atomicity guarantees and ensuring a refresh
     * triggered during the callback does not retarget the write.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Integer> props = new Properties<>();
     * props.put("hits", 1);
     * Integer total = props.merge("hits", 2, Integer::sum);   // returns 3
     * }</pre>
     *
     * @param key key with which the resulting value is to be associated
     * @param value the non-{@code null} value to be merged with the existing value associated with the key
     *        or, if no existing value or a {@code null} value is associated with the key, to be associated with the key
     * @param remappingFunction the remapping function to recompute a value if present
     * @return the new value associated with the specified key, or {@code null} if no value is associated with the key
     * @throws NullPointerException if {@code value} or {@code remappingFunction} is {@code null}
     */
    @Override
    public V merge(final K key, final V value, final BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        return values.merge(key, value, remappingFunction);
    }

    /**
     * Returns {@code true} if this map contains a mapping for the specified key.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("name", "John");
     *
     * boolean hasName = props.containsKey("name");  // returns true
     * boolean hasAge = props.containsKey("age");    // returns false
     * }</pre>
     *
     * @param key key whose presence in this map is to be tested
     * @return {@code true} if this map contains a mapping for the specified key
     */
    @Override
    public boolean containsKey(final Object key) {
        return values.containsKey(key);
    }

    /**
     * Returns {@code true} if this map maps one or more keys to the specified value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, String> props = new Properties<>();
     * props.put("host", "localhost");
     * props.put("backup", "localhost");
     *
     * boolean hasLocalhost = props.containsValue("localhost");   // returns true
     * }</pre>
     *
     * @param value value whose presence in this map is to be tested
     * @return {@code true} if this map maps one or more keys to the specified value
     */
    @Override
    public boolean containsValue(final Object value) {
        return values.containsValue(value);
    }

    /**
     * Returns a Set view of the keys contained in this map.
     * The set is backed by the current underlying map, so ordinary map modifications are reflected
     * in the set, and vice-versa. If the backing map reference is atomically replaced (for example,
     * during an auto-refresh reload by {@link PropertiesUtil}), previously obtained views continue
     * to refer to the prior map snapshot.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("name", "John");
     * props.put("age", 30);
     * Set<String> keys = props.keySet();   // iteration order is [name, age]
     * }</pre>
     *
     * @return a set view of the keys contained in this map
     */
    @Override
    public Set<K> keySet() {
        return values.keySet();
    }

    /**
     * Returns a Collection view of the values contained in this map.
     * The collection is backed by the current underlying map, so ordinary map modifications are reflected
     * in the collection, and vice-versa. If the backing map reference is atomically replaced (for example,
     * during an auto-refresh reload by {@link PropertiesUtil}), previously obtained views continue
     * to refer to the prior map snapshot.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Integer> props = new Properties<>();
     * props.put("a", 1);
     * props.put("b", 2);
     * Collection<Integer> vals = props.values();   // returns [1, 2]
     * }</pre>
     *
     * @return a collection view of the values contained in this map
     */
    @Override
    public Collection<V> values() {
        return values.values();
    }

    /**
     * Returns a Set view of the mappings contained in this map.
     * The set is backed by the current underlying map, so ordinary map modifications are reflected
     * in the set, and vice-versa. If the backing map reference is atomically replaced (for example,
     * during an auto-refresh reload by {@link PropertiesUtil}), previously obtained views continue
     * to refer to the prior map snapshot.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("x", 10);
     * props.put("y", 20);
     * for (Map.Entry<String, Object> entry : props.entrySet()) {
     *     System.out.println(entry.getKey() + "=" + entry.getValue());
     * }
     * }</pre>
     *
     * @return a set view of the mappings contained in this map
     */
    @Override
    public Set<Map.Entry<K, V>> entrySet() {
        return values.entrySet();
    }

    /**
     * Returns {@code true} if this map contains no key-value mappings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * boolean empty1 = props.isEmpty();   // returns true
     *
     * props.put("key", "value");
     * boolean empty2 = props.isEmpty();   // returns false
     * }</pre>
     *
     * @return {@code true} if this map contains no key-value mappings
     */
    @Override
    public boolean isEmpty() {
        return values.isEmpty();
    }

    /**
     * Returns the number of key-value mappings in this map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("a", 1);
     * props.put("b", 2);
     * int count = props.size();   // returns 2
     * }</pre>
     *
     * @return the number of key-value mappings in this map
     */
    @Override
    public int size() {
        return values.size();
    }

    /**
     * Removes all of the mappings from this map.
     * The map will be empty after this call returns.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("a", 1);
     * props.clear();
     * boolean empty = props.isEmpty();   // returns true
     * }</pre>
     */
    @Override
    public void clear() {
        values.clear();
    }

    /**
     * Creates a shallow copy of this Properties instance.
     * The returned instance has its own {@link LinkedHashMap}, regardless of the backing
     * map of this instance. Both maps share the same key and value objects. Changes to
     * those objects remain visible through both maps.
     *
     * <p><b>Subclasses:</b> the result is always a plain {@code Properties}, never the runtime type of
     * this instance, and subclass state declared outside the map is not carried over. A subclass that
     * needs a copy of its own type must override this method.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> original = new Properties<>();
     * original.put("key", "value");
     *
     * Properties<String, Object> copy = original.copy();
     * copy.put("key2", "value2");   // doesn't affect original
     * }</pre>
     *
     * @return a new Properties instance containing a shallow copy of this instance's mappings
     */
    public Properties<K, V> copy() {
        return new Properties<>(new LinkedHashMap<>(values));
    }

    /**
     * Returns the map-compatible hash code for this Properties object.
     * The hash code is computed from the underlying key-value mappings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("key", "value");
     * int hash = props.hashCode();
     * }</pre>
     *
     * @return the hash code of this instance's key-value mappings
     */
    @Override
    public int hashCode() {
        return values.hashCode();
    }

    /**
     * Compares the specified object with this Properties for equality.
     * Returns {@code true} if the given object is a {@link Map} with the same key-value mappings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props1 = new Properties<>();
     * props1.put("key", "value");
     *
     * Map<String, Object> props2 = new java.util.HashMap<>();
     * props2.put("key", "value");
     *
     * boolean same = props1.equals(props2);   // returns true
     * }</pre>
     *
     * @param obj the object to be compared for equality with this Properties
     * @return {@code true} if the specified object is a {@link Map} with the same key-value mappings
     */
    @Override
    public boolean equals(final Object obj) {
        return this == obj || (obj instanceof Map<?, ?> && values.equals(obj));
    }

    /**
     * Returns a string representation of this Properties object.
     * Entries follow iteration order. Direct self-references use {@code (this Map)}; indirect cycles are not detected.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Properties<String, Object> props = new Properties<>();
     * props.put("name", "John");
     * props.put("age", 30);
     * String str = props.toString();   // returns "{name=John, age=30}"
     * }</pre>
     *
     * @return a string representation of this Properties object
     */
    @Override
    public String toString() {
        final StringBuilder text = Objectory.createStringBuilder();

        try {
            text.append('{');
            // Delegate traversal to values.forEach so a synchronized backing map holds its mutex
            // for the whole render, while still reading each live entry's key and value once.
            values.forEach((key, value) -> {
                if (text.length() > 1) {
                    text.append(", ");
                }

                text.append(key == this ? "(this Map)" : key).append('=').append(value == this ? "(this Map)" : value);
            });
            return text.append('}').toString();
        } finally {
            Objectory.recycle(text);
        }
    }

    /**
     * Resets the internal map with new values.
     * This is an internal method used for auto-refresh functionality. The supplied map becomes the backing
     * map directly; existing collection views continue to refer to the previous map.
     *
     * @param newValues the new map to use as the internal storage
     * @throws IllegalArgumentException if {@code newValues} is {@code null}
     */
    void reset(final Map<K, V> newValues) throws IllegalArgumentException {
        values = N.checkArgNotNull(newValues, cs.newValues);
    }
}
