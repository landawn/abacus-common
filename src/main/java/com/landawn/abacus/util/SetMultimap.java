/*
 * Copyright (C) 2017 HaiYang Li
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

import java.util.AbstractCollection;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.Internal;

/**
 * A {@link Multimap} implementation that uses {@link Set} as the value collection type, ensuring
 * that duplicate values for the same key are automatically eliminated.
 *
 * <p>The default backing map is {@link HashMap} and the default value collection is {@link HashSet},
 * giving O(1) average-time key lookup and value membership tests with no guaranteed ordering.
 * Alternative backing implementations (e.g., {@link java.util.TreeMap}/{@link java.util.TreeSet}
 * for sorted order, {@link java.util.LinkedHashMap}/{@link java.util.LinkedHashSet} for
 * insertion order) can be specified via the appropriate constructor or factory method.</p>
 *
 * <p>This class is <b>not thread-safe</b>. Concurrent access requires external synchronization;
 * merely supplying thread-safe map and set implementations is insufficient because multimap
 * updates can span multiple operations.</p>
 *
 * <p><b>Typical use cases:</b></p>
 * <ul>
 *   <li>Many-to-many relationships where duplicate associations are meaningless</li>
 *   <li>Tag/permission systems associating entities with unique sets of labels</li>
 *   <li>Graph adjacency lists with unique neighbor sets</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * SetMultimap<String, String> userRoles = N.newSetMultimap();
 * userRoles.put("alice", "admin");
 * userRoles.put("alice", "user");
 * userRoles.put("alice", "admin");
 * Set<String> roles = userRoles.get("alice");   // returns {"admin", "user"}
 *
 * // Build from a collection
 * List<String> words = Arrays.asList("apple", "apricot", "banana");
 * SetMultimap<Character, String> byFirstChar =
 *     SetMultimap.fromCollection(words, s -> s.charAt(0));
 * // {'a' -> {"apple", "apricot"}, 'b' -> {"banana"}}
 *
 * // Invert mapping
 * SetMultimap<String, String> inverted = userRoles.invert();
 * }</pre>
 *
 * <p><b>Factory methods:</b></p>
 * <ul>
 *   <li>{@link #of(Object, Object)} - single key-value pair</li>
 *   <li>{@link #fromMap(Map)} - from an existing {@link Map}</li>
 *   <li>{@link #fromCollection(Collection, Function)} - group by key extractor</li>
 *   <li>{@link #fromCollection(Collection, Function, Function)} - key and value extractors</li>
 *   <li>{@link #merge(Map, Map)} / {@link #merge(Map, Map, Map)} / {@link #merge(Collection)} - merge maps</li>
 *   <li>{@link #wrap(Map)} - wrap an existing {@code Map<K, Set<E>>} without copying</li>
 *   <li>{@link N#newSetMultimap() N.newSetMultimap()} - empty instance with default backing</li>
 * </ul>
 *
 * @param <K> the type of keys maintained by this multimap
 * @param <E> the type of values held in the sets associated with each key
 * @see Multimap
 * @see ListMultimap
 * @see N#newSetMultimap() N.newSetMultimap()
 * @see N#newSetMultimap(Class, Class) N.newSetMultimap(Class, Class)
 * @see N#newSetMultimap(Supplier, Supplier) N.newSetMultimap(Supplier, Supplier)
 */
public final class SetMultimap<K, E> extends Multimap<K, E, Set<E>> {
    /**
     * Constructs a new instance of SetMultimap with the default initial capacity.
     */
    SetMultimap() {
        this(HashMap.class, HashSet.class);
    }

    /**
     * Constructs a new instance of SetMultimap sized for the given number of keys.
     *
     * @param expectedKeyCount the number of keys the multimap is expected to hold; it is converted to a
     *            backing-map capacity, so no resize happens while that many keys are added.
     * @throws IllegalArgumentException if {@code expectedKeyCount} is negative
     */
    SetMultimap(final int expectedKeyCount) throws IllegalArgumentException {
        this(N.newHashMap(expectedKeyCount), HashSet.class);
    }

    /**
     * Constructs a new instance of SetMultimap with the specified map type and set type.
     *
     * @param mapType The class of the map to be used as the backing map.
     * @param valueType The class of the set to be used as the value collection.
     * @throws IllegalArgumentException if either type is {@code null} or has no supported construction path, or the map supplier returns a non-empty map
     * @throws NullPointerException if the map supplier returns {@code null}
     */
    @SuppressWarnings("rawtypes")
    SetMultimap(final Class<? extends Map> mapType, final Class<? extends Set> valueType) throws IllegalArgumentException, NullPointerException {
        super(mapType, valueType);
    }

    /**
     * Constructs a new instance of SetMultimap with the specified map supplier and set supplier.
     *
     * @param mapSupplier a factory for fresh empty maps that permit equal, mutable sets at different keys
     * @param valueSupplier a factory for a fresh empty set for each key
     * @throws IllegalArgumentException if either supplier is {@code null}, or {@code mapSupplier} returns a non-empty map
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}
     */
    SetMultimap(final Supplier<? extends Map<K, Set<E>>> mapSupplier, final Supplier<? extends Set<E>> valueSupplier)
            throws IllegalArgumentException, NullPointerException {
        super(mapSupplier, valueSupplier);
    }

    /**
     * Constructs a new instance of SetMultimap with the specified map and set type.
     * This constructor allows the user to specify a custom map and set type for the backing map and value collections respectively.
     *
     * @param valueMap The map to be used as the backing map.
     * @param valueType The class of the set to be used as the value collection.
     * @throws IllegalArgumentException if {@code valueType} is {@code null} or has no supported collection construction path
     */
    @Internal
    @SuppressWarnings({ "rawtypes", "unchecked" })
    SetMultimap(final Map<K, Set<E>> valueMap, final Class<? extends Set> valueType) throws IllegalArgumentException {
        super(valueMap, valueTypeToSupplier(valueType));
    }

    /**
     * Constructs a new instance of SetMultimap with the specified map and set supplier.
     * This constructor allows the user to specify a custom map and set supplier for the backing map and value collections respectively.
     *
     * @param valueMap The map to be used as the backing map.
     * @param valueSupplier The supplier that provides the set to be used as the value collection.
     */
    @Internal
    SetMultimap(final Map<K, Set<E>> valueMap, final Supplier<? extends Set<E>> valueSupplier) {
        super(valueMap, valueSupplier);
    }

    /**
     * Creates a new instance of SetMultimap with one key-value pair.
     *
     * <p>This is a convenient factory method for creating a SetMultimap with a single entry.
     * The returned SetMultimap is mutable and backed by a HashMap and HashSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> mm = SetMultimap.of("key1", 100);
     * mm.get("key1");    // returns [100]
     * mm.get("absent");  // returns null (absent key)
     *
     * SetMultimap<String, String> nullVal = SetMultimap.of("k", null);
     * nullVal.get("k");                                  // returns [null] (null value stored)
     * }</pre>
     *
     * @param <K> the type of the key
     * @param <E> the type of the value
     * @param k1 the key of the key-value pair
     * @param v1 the value of the key-value pair
     * @return a new instance of SetMultimap with the specified key-value pair
     * @see #of(Object, Object, Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> SetMultimap<K, E> of(final K k1, final E v1) {
        final SetMultimap<K, E> map = new SetMultimap<>(1);

        map.put(k1, v1);

        return map;
    }

    /**
     * Creates a new instance of SetMultimap with two key-value pairs.
     *
     * <p>This is a convenient factory method for creating a SetMultimap with two entries.
     * If both keys are the same, only unique values will be added to the set associated with that key.
     * Duplicate values will be ignored due to Set semantics.
     * The returned SetMultimap is mutable and backed by a HashMap and HashSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> mm = SetMultimap.of("a", 1, "b", 2);
     * mm.get("a");  // returns [1]
     * mm.get("b");  // returns [2]
     * mm.get("x");  // returns null (absent key)
     *
     * SetMultimap<String, Integer> same = SetMultimap.of("a", 1, "a", 2);
     * same.get("a");                                     // contains 1 and 2 (same key merged; set order is unspecified)
     *
     * SetMultimap<String, Integer> dup = SetMultimap.of("a", 1, "a", 1);
     * dup.get("a");                                      // returns [1] (duplicate removed)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param k1 the first key of the key-value pairs
     * @param v1 the first value of the key-value pairs
     * @param k2 the second key of the key-value pairs
     * @param v2 the second value of the key-value pairs
     * @return a new instance of SetMultimap with the specified key-value pairs
     * @see #of(Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> SetMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2) {
        final SetMultimap<K, E> map = new SetMultimap<>(2);

        map.put(k1, v1);
        map.put(k2, v2);

        return map;
    }

    /**
     * Creates a new instance of SetMultimap with three key-value pairs.
     *
     * <p>This is a convenient factory method for creating a SetMultimap with three entries.
     * If multiple keys are the same, only unique values will be added to the set associated with that key.
     * Duplicate values will be ignored due to Set semantics.
     * The returned SetMultimap is mutable and backed by a HashMap and HashSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> mm = SetMultimap.of("a", 1, "b", 2, "c", 3);
     * mm.keyCount();  // returns 3 (number of keys)
     * mm.get("a");    // returns [1]
     * mm.get("z");    // returns null (absent key)
     *
     * SetMultimap<String, Integer> dup = SetMultimap.of("a", 1, "a", 1, "a", 2);
     * dup.get("a");                                      // contains 1 and 2 (duplicate removed; set order is unspecified)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param k1 the first key of the key-value pairs
     * @param v1 the first value of the key-value pairs
     * @param k2 the second key of the key-value pairs
     * @param v2 the second value of the key-value pairs
     * @param k3 the third key of the key-value pairs
     * @param v3 the third value of the key-value pairs
     * @return a new instance of SetMultimap with the specified key-value pairs
     * @see #of(Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> SetMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2, final K k3, final E v3) {
        final SetMultimap<K, E> map = new SetMultimap<>(3);

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);

        return map;
    }

    /**
     * Creates a new instance of SetMultimap with four key-value pairs.
     *
     * <p>This is a convenient factory method for creating a SetMultimap with four entries.
     * If multiple keys are the same, only unique values will be added to the set associated with that key.
     * Duplicate values will be ignored due to Set semantics.
     * The returned SetMultimap is mutable and backed by a HashMap and HashSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> mm = SetMultimap.of("a", 1, "b", 2, "c", 3, "d", 4);
     * mm.keyCount();  // returns 4 (number of keys)
     * mm.get("d");    // returns [4]
     * mm.get("z");    // returns null (absent key)
     *
     * SetMultimap<String, Integer> dup = SetMultimap.of("a", 1, "a", 2, "a", 1, "b", 5);
     * dup.get("a");                                      // contains 1 and 2 (duplicate removed; set order is unspecified)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param k1 the first key of the key-value pairs
     * @param v1 the first value of the key-value pairs
     * @param k2 the second key of the key-value pairs
     * @param v2 the second value of the key-value pairs
     * @param k3 the third key of the key-value pairs
     * @param v3 the third value of the key-value pairs
     * @param k4 the fourth key of the key-value pairs
     * @param v4 the fourth value of the key-value pairs
     * @return a new instance of SetMultimap with the specified key-value pairs
     * @see #of(Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> SetMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2, final K k3, final E v3, final K k4, final E v4) {
        final SetMultimap<K, E> map = new SetMultimap<>(4);

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);

        return map;
    }

    /**
     * Creates a new instance of SetMultimap with five key-value pairs.
     *
     * <p>This is a convenient factory method for creating a SetMultimap with five entries.
     * If multiple keys are the same, only unique values will be added to the set associated with that key.
     * Duplicate values will be ignored due to Set semantics.
     * The returned SetMultimap is mutable and backed by a HashMap and HashSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> mm = SetMultimap.of("a", 1, "b", 2, "c", 3, "d", 4, "e", 5);
     * mm.keyCount();  // returns 5 (number of keys)
     * mm.get("e");    // returns [5]
     * mm.get("z");    // returns null (absent key)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param k1 the first key of the key-value pairs
     * @param v1 the first value of the key-value pairs
     * @param k2 the second key of the key-value pairs
     * @param v2 the second value of the key-value pairs
     * @param k3 the third key of the key-value pairs
     * @param v3 the third value of the key-value pairs
     * @param k4 the fourth key of the key-value pairs
     * @param v4 the fourth value of the key-value pairs
     * @param k5 the fifth key of the key-value pairs
     * @param v5 the fifth value of the key-value pairs
     * @return a new instance of SetMultimap with the specified key-value pairs
     * @see #of(Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> SetMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2, final K k3, final E v3, final K k4, final E v4, final K k5,
            final E v5) {
        final SetMultimap<K, E> map = new SetMultimap<>(5);

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);

        return map;
    }

    /**
     * Creates a new instance of SetMultimap with six key-value pairs.
     *
     * <p>This is a convenient factory method for creating a SetMultimap with six entries.
     * If multiple keys are the same, only unique values will be added to the set associated with that key.
     * Duplicate values will be ignored due to Set semantics.
     * The returned SetMultimap is mutable and backed by a HashMap and HashSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> mm = SetMultimap.of("a", 1, "b", 2, "c", 3, "d", 4, "e", 5, "f", 6);
     * mm.keyCount();  // returns 6 (number of keys)
     * mm.get("f");    // returns [6]
     * mm.get("z");    // returns null (absent key)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param k1 the first key of the key-value pairs
     * @param v1 the first value of the key-value pairs
     * @param k2 the second key of the key-value pairs
     * @param v2 the second value of the key-value pairs
     * @param k3 the third key of the key-value pairs
     * @param v3 the third value of the key-value pairs
     * @param k4 the fourth key of the key-value pairs
     * @param v4 the fourth value of the key-value pairs
     * @param k5 the fifth key of the key-value pairs
     * @param v5 the fifth value of the key-value pairs
     * @param k6 the sixth key of the key-value pairs
     * @param v6 the sixth value of the key-value pairs
     * @return a new instance of SetMultimap with the specified key-value pairs
     * @see #of(Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> SetMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2, final K k3, final E v3, final K k4, final E v4, final K k5,
            final E v5, final K k6, final E v6) {
        final SetMultimap<K, E> map = new SetMultimap<>(6);

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);

        return map;
    }

    /**
     * Creates a new instance of SetMultimap with seven key-value pairs.
     *
     * <p>This is a convenient factory method for creating a SetMultimap with seven entries.
     * If multiple keys are the same, only unique values will be added to the set associated with that key.
     * Duplicate values will be ignored due to Set semantics.
     * The returned SetMultimap is mutable and backed by a HashMap and HashSet.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> mm = SetMultimap.of("a", 1, "b", 2, "c", 3, "d", 4, "e", 5, "f", 6, "g", 7);
     * mm.keyCount();  // returns 7 (number of keys)
     * mm.get("g");    // returns [7]
     * mm.get("z");    // returns null (absent key)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param k1 the first key of the key-value pairs
     * @param v1 the first value of the key-value pairs
     * @param k2 the second key of the key-value pairs
     * @param v2 the second value of the key-value pairs
     * @param k3 the third key of the key-value pairs
     * @param v3 the third value of the key-value pairs
     * @param k4 the fourth key of the key-value pairs
     * @param v4 the fourth value of the key-value pairs
     * @param k5 the fifth key of the key-value pairs
     * @param v5 the fifth value of the key-value pairs
     * @param k6 the sixth key of the key-value pairs
     * @param v6 the sixth value of the key-value pairs
     * @param k7 the seventh key of the key-value pairs
     * @param v7 the seventh value of the key-value pairs
     * @return a new instance of SetMultimap with the specified key-value pairs
     * @see #of(Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> SetMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2, final K k3, final E v3, final K k4, final E v4, final K k5,
            final E v5, final K k6, final E v6, final K k7, final E v7) {
        final SetMultimap<K, E> map = new SetMultimap<>(7);

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);
        map.put(k7, v7);

        return map;
    }

    /**
     * Creates a new instance of SetMultimap from a regular map by converting each key-value pair
     * into a key with a single-element set containing the value.
     *
     * <p>The returned SetMultimap attempts to use the input map's implementation for its backing
     * storage (and preserves a sorted map's comparator). When that implementation cannot be instantiated (an
     * anonymous map class, for one), it falls back to the matching JDK map family where one is known
     * ({@code IdentityHashMap}, {@code WeakHashMap} or {@code ConcurrentHashMap}) and otherwise to a
     * {@link java.util.LinkedHashMap} that keeps the input map's encounter order.
     * A {@link BiMap} source follows the key rules in {@link Multimap#toMap()} and permits equal
     * value sets. Value collections use {@link HashSet}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = Map.of("a", 1, "b", 2);
     * SetMultimap<String, Integer> mm = SetMultimap.fromMap(map);
     * mm.get("a");  // returns [1]
     * mm.get("b");  // returns [2]
     * mm.get("x");  // returns null (absent key)
     *
     * SetMultimap<String, Integer> empty = SetMultimap.fromMap(null);
     * empty.isEmpty();                                   // returns true (null map -> empty)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param map The map containing the key-value pairs to be added to the new SetMultimap, may be {@code null} or empty
     * @return a new instance of SetMultimap with the key-value pairs from the specified map
     * @throws IllegalArgumentException if the new backing map cannot retain all distinct source keys
     */
    public static <K, E> SetMultimap<K, E> fromMap(final Map<? extends K, ? extends E> map) throws IllegalArgumentException {
        return fromMap(map, 0);
    }

    private static <K, E> SetMultimap<K, E> fromMap(final Map<? extends K, ? extends E> map, final int maxKeyCount) {
        final Map<K, Set<E>> groups = singletonGroups(map, maxKeyCount, () -> N.newHashSet(1));
        return new SetMultimap<>(groups, Suppliers.ofSet());
    }

    /**
     * Creates a new instance of SetMultimap from a collection by grouping elements by keys extracted using the provided function.
     * Each element is mapped to a key, and all elements with the same key are collected into a set.
     *
     * <p>This method is useful for grouping objects by a specific property or attribute.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = List.of("apple", "ant", "banana", "bear");
     * SetMultimap<Character, String> mm = SetMultimap.fromCollection(words, s -> s.charAt(0));
     * mm.get('a');  // contains "apple" and "ant" (set order is unspecified)
     * mm.get('b');  // contains "banana" and "bear" (set order is unspecified)
     * mm.get('z');  // returns null (absent key)
     *
     * SetMultimap<Character, String> empty = SetMultimap.fromCollection(null, s -> s.charAt(0));
     * empty.isEmpty();                           // returns true (null collection -> empty)
     *
     * SetMultimap.fromCollection(words, null);   // throws IllegalArgumentException (null keyExtractor)
     * }</pre>
     *
     * @param <T> the type of the elements in the collection
     * @param <K> the type of the keys in the SetMultimap
     * @param c the collection of elements to be added to the SetMultimap, may be {@code null} or empty
     * @param keyExtractor the function to extract keys from elements
     * @return a new instance of SetMultimap with keys extracted from elements and values being the elements themselves
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T, K> SetMultimap<K, T> fromCollection(final Collection<? extends T> c, final Function<? super T, ? extends K> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        // A large input can form very few groups; let the key table grow with distinct keys.
        final int size = N.size(c);
        final SetMultimap<K, T> multimap = N.newSetMultimap(Math.min(size, 16));

        if (size > 0) {
            for (final T e : c) {
                multimap.put(keyExtractor.apply(e), e);
            }
        }

        return multimap;
    }

    /**
     * Creates a new instance of SetMultimap from a collection by extracting both keys and values using the provided functions.
     * Elements with the same key will have their extracted values collected into a set, with duplicates automatically eliminated.
     *
     * <p>This method is useful for creating a multimap from a collection of objects by transforming them into
     * different key-value pairs. The keyExtractor determines how elements are grouped, while the valueExtractor
     * transforms elements into the values that will be stored in the multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = List.of("apple", "ant", "banana");
     * SetMultimap<Character, Integer> mm =
     *     SetMultimap.fromCollection(words, s -> s.charAt(0), String::length);
     * mm.get('a');  // contains 3 and 5 (apple=5, ant=3; set order is unspecified)
     * mm.get('b');  // returns [6] (banana=6)
     * mm.get('z');  // returns null (absent key)
     *
     * // duplicate extracted values under the same key are deduplicated
     * SetMultimap<Integer, Integer> dup =
     *     SetMultimap.fromCollection(List.of("xy", "zw"), String::length, String::length);
     * dup.get(2);                                                // returns [2] (both length 2, deduped)
     *
     * SetMultimap.fromCollection(words, null, String::length);   // throws IllegalArgumentException (null keyExtractor)
     * }</pre>
     *
     * @param <T> the type of the elements in the collection
     * @param <K> the type of the keys in the SetMultimap
     * @param <E> the type of the values in the SetMultimap
     * @param c the collection of elements to be transformed, may be {@code null} or empty
     * @param keyExtractor the function to extract keys from elements
     * @param valueExtractor the function to extract values from elements
     * @return a new instance of SetMultimap with extracted keys and values from the specified collection
     * @throws IllegalArgumentException if any of {@code keyExtractor}, {@code valueExtractor} is {@code null}.
     */
    public static <T, K, E> SetMultimap<K, E> fromCollection(final Collection<? extends T> c, final Function<? super T, ? extends K> keyExtractor,
            final Function<? super T, ? extends E> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        // A large input can form very few groups; let the key table grow with distinct keys.
        final int size = N.size(c);
        final SetMultimap<K, E> multimap = N.newSetMultimap(Math.min(size, 16));

        if (size > 0) {
            for (final T e : c) {
                multimap.put(keyExtractor.apply(e), valueExtractor.apply(e));
            }
        }

        return multimap;
    }

    /**
     * Creates a new instance of SetMultimap by merging the key-value pairs from two specified maps.
     *
     * <p>If the same key appears in both maps, both values will be added to the resulting set for that key.
     * Since this is a SetMultimap, duplicate values for the same key will be automatically eliminated.
     * Null maps are treated as empty maps. The first non-null map supplies the key comparison rules
     * as described in {@link #fromMap(Map)}. Later entries are grouped using the resulting map's rules.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map1 = Map.of("a", 1, "b", 2);
     * Map<String, Integer> map2 = Map.of("c", 3, "a", 4);
     * SetMultimap<String, Integer> mm = SetMultimap.merge(map1, map2);
     * mm.get("a");  // contains 1 and 4 (shared key merged; set order is unspecified)
     * mm.get("b");  // returns [2]
     * mm.get("c");  // returns [3]
     *
     * SetMultimap<String, Integer> nulls = SetMultimap.merge((Map<String, Integer>) null, (Map<String, Integer>) null);
     * nulls.isEmpty();                                   // returns true (both null -> empty)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param a the first map containing the key-value pairs to be added to the new SetMultimap, may be {@code null}
     * @param b the second map containing the key-value pairs to be added to the new SetMultimap, may be {@code null}
     * @return a new instance of SetMultimap with the key-value pairs from the specified maps
     * @throws IllegalArgumentException if the new backing map cannot retain all distinct keys of the first non-null map
     */
    public static <K, E> SetMultimap<K, E> merge(final Map<? extends K, ? extends E> a, final Map<? extends K, ? extends E> b) throws IllegalArgumentException {
        if (a == null) {
            return b == null ? N.newSetMultimap() : fromMap(b);
        } else {
            final SetMultimap<K, E> res = fromMap(a, mergeBound(a, b, null));
            res.putAll(b);
            return res;
        }
    }

    /**
     * Creates a new instance of SetMultimap by merging the key-value pairs from three specified maps.
     *
     * <p>If the same key appears in multiple maps, all unique values will be added to the resulting set for that key.
     * Since this is a SetMultimap, duplicate values for the same key will be automatically eliminated.
     * Null maps are treated as empty maps. The first non-null map supplies the key comparison rules
     * as described in {@link #fromMap(Map)}. Later entries are grouped using the resulting map's rules.</p>
     *
     * <p><b>Note:</b> a bare {@code null} literal cannot be passed for {@code c}: the inherited instance method
     * {@link Multimap#merge(Object, Object, java.util.function.BiFunction)} is also applicable to a
     * three-argument call whose last argument is {@code null}, so such a call is ambiguous and does not compile.
     * Pass a typed expression or a cast instead, as in {@code merge(a, b, (Map<K, E>) null)}. Arguments
     * {@code a} and {@code b} accept a bare {@code null} literal.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map1 = Map.of("a", 1);
     * Map<String, Integer> map2 = Map.of("b", 2);
     * Map<String, Integer> map3 = Map.of("a", 9);
     * SetMultimap<String, Integer> mm = SetMultimap.merge(map1, map2, map3);
     * mm.get("a");  // contains 1 and 9 (shared key merged; set order is unspecified)
     * mm.get("b");  // returns [2]
     * mm.get("c");  // returns null (absent key)
     *
     * SetMultimap<String, Integer> empty = SetMultimap.merge(
     *         (Map<String, Integer>) null, (Map<String, Integer>) null, (Map<String, Integer>) null);
     * empty.isEmpty();                                   // returns true (all null -> empty)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param a the first map containing the key-value pairs to be added to the new SetMultimap, may be {@code null}
     * @param b the second map containing the key-value pairs to be added to the new SetMultimap, may be {@code null}
     * @param c the third map containing the key-value pairs to be added to the new SetMultimap, may be {@code null}
     * @return a new instance of SetMultimap with the key-value pairs from the specified maps
     * @throws IllegalArgumentException if the new backing map cannot retain all distinct keys of the first non-null map
     */
    public static <K, E> SetMultimap<K, E> merge(final Map<? extends K, ? extends E> a, final Map<? extends K, ? extends E> b,
            final Map<? extends K, ? extends E> c) throws IllegalArgumentException {
        if (a == null) {
            return merge(b, c);
        } else {
            final SetMultimap<K, E> res = fromMap(a, mergeBound(a, b, c));
            res.putAll(b);
            res.putAll(c);
            return res;
        }
    }

    /**
     * Creates a new instance of SetMultimap by merging the key-value pairs from a collection of maps.
     *
     * <p>If the same key appears in multiple maps within the collection, all unique values will be added to the
     * resulting set for that key. Since this is a SetMultimap, duplicate values for the same key will be
     * automatically eliminated. Null maps in the collection are treated as empty maps. If the collection is
     * {@code null}, empty, or contains only {@code null} maps, an empty SetMultimap is returned.</p>
     *
     * <p>For a nonempty {@code Collections.nCopies(n, map)} input, including one wrapped by
     * {@link ImmutableCollection#wrap(Collection)}, the entries are read once, even for a lazy map view.
     * Each resulting set contains just the captured value for its key.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Map<String, Integer>> maps = List.of(
     *     Map.of("a", 1, "b", 2),
     *     Map.of("c", 3),
     *     Map.of("a", 4)
     * );
     * SetMultimap<String, Integer> mm = SetMultimap.merge(maps);
     * mm.get("a");  // contains 1 and 4 (shared key merged; set order is unspecified)
     * mm.get("b");  // returns [2]
     * mm.get("c");  // returns [3]
     *
     * SetMultimap<String, Integer> empty = SetMultimap.merge((List<Map<String, Integer>>) null);
     * empty.isEmpty();                                   // returns true (null collection -> empty)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param c the collection of maps whose key-value pairs are to be merged; may be {@code null}, empty, or contain {@code null} elements.
     *          The first non-null map is copied as in {@link #fromMap(Map)}. Later entries are grouped using the resulting map's key comparison rules.
     * @return a new instance of SetMultimap with the key-value pairs from all maps in the collection,
     *         or an empty SetMultimap if the collection is {@code null}, empty, or contains only {@code null} maps
     * @throws IllegalArgumentException if the new backing map cannot retain all distinct keys of the first non-null map
     * @see #merge(Map, Map)
     * @see #merge(Map, Map, Map)
     */
    public static <K, E> SetMultimap<K, E> merge(final Collection<? extends Map<? extends K, ? extends E>> c) throws IllegalArgumentException {
        return mergeMaps(c, SetMultimap::<K, E> fromMap);
    }

    /**
     * Rejects a map that holds a {@code null} or empty value, naming the offending key rather than rendering
     * the whole map into the exception message (which, for a large map, produced an unusable message and
     * copied its entire contents into it).
     *
     * @param map the map about to be wrapped
     * @throws IllegalArgumentException if any value is {@code null} or empty.
     */
    private static void checkNoNullOrEmptyValue(final Map<?, ? extends Set<?>> map) throws IllegalArgumentException {
        for (final Map.Entry<?, ? extends Set<?>> entry : map.entrySet()) {
            if (N.isEmpty(entry.getValue())) {
                throw new IllegalArgumentException(
                        "The specified map contains a null or empty value for key: " + N.toString(entry.getKey()) + ". Map size: " + map.size());
            }
        }
    }

    /**
     * Wraps an existing map into a SetMultimap without copying its contents. Changes to the wrapped map
     * will be reflected in the SetMultimap and vice versa, as they share the same underlying storage.
     *
     * <p><strong>Important:</strong> The provided map must not contain {@code null} or empty values.
     * Every value must be a {@code non-null}, non-empty {@link Set} instance. This constraint is
     * validated at wrap time.</p>
     *
     * <p>This method is useful when you want to treat an existing {@code Map<K, Set<E>>} as a SetMultimap
     * without creating a copy.
     * The map's declared value type must be {@code Set<E>}, since new keys can receive different
     * set implementations. For a map declared with a subtype such as {@code TreeSet<E>}, use
     * {@link #wrap(Map, Supplier) wrap(map, TreeSet::new)} to preserve its value type.</p>
     *
     * <p>Value sets for <i>new</i> keys are created from the runtime type of the first existing value
     * ({@link HashSet} when the map is empty), via a no-argument construction path. State such as a
     * {@link java.util.TreeSet}'s comparator is therefore <b>not</b> carried over to new keys; use
     * {@link #wrap(Map, Supplier)} when new value sets must be created with specific state.</p>
     *
     * <p>If that runtime set type cannot create empty instances at all - as for
     * {@link java.util.Set#of(Object...) Set.of(...)}, {@link java.util.Collections#singleton(Object)} or
     * {@link java.util.Collections#unmodifiableSet(java.util.Set)} - new keys fall back to {@link HashSet}
     * rather than the wrap being rejected, matching {@link ListMultimap#wrap(Map)}. Existing keys always
     * keep their original set instances, and therefore keep those sets' own mutation restrictions: adding
     * a value to a key whose set is immutable still fails.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Set<Integer>> map = new HashMap<>();
     * map.put("a", new HashSet<>(List.of(1, 2)));
     * SetMultimap<String, Integer> mm = SetMultimap.wrap(map);
     * mm.get("a");     // contains 1 and 2 (HashSet order is unspecified)
     * mm.put("a", 3);  // returns true; also mutates the wrapped map
     * map.get("a");    // contains 1, 2, and 3 (backing map changed; order is unspecified)
     *
     * SetMultimap.wrap((Map<String, Set<Integer>>) null);   // throws IllegalArgumentException (null map)
     *
     * Map<String, Set<Integer>> bad = new HashMap<>();
     * bad.put("x", new HashSet<>());  // empty value not allowed
     * SetMultimap.wrap(bad);          // throws IllegalArgumentException (empty value)
     * }</pre>
     *
     * <p><b>Note:</b> this empty-value rule is stricter than the invariant the class itself maintains, and it
     * only holds at the moment of wrapping. A key mapped to an empty set is reachable afterwards - by
     * emptying a set obtained from {@link #get(Object)}, or through the wrapped map, which stays externally
     * mutable - and {@link #copy()} reproduces such a key faithfully. The check exists to catch a malformed
     * map up front, not to guarantee the state can never occur.</p>
     *
     * <p><b>WARNING:</b> each key of {@code map} must map to its own set - never the same set instance as
     * another key, nor a view of another key's set (for example {@code Collections.unmodifiableSet(set)}).
     * Sharing is not detected and is not supported, also when it is introduced later through the wrapped
     * map; see the {@link Multimap} class javadoc.</p>
     *
     * @param <K> the type of the keys in the map
     * @param <E> the type of the elements in the set
     * @param map the map to be wrapped into a SetMultimap; must not be {@code null} and must not contain {@code null} or empty values
     * @return a SetMultimap instance backed by the provided map
     * @throws IllegalArgumentException if the provided map is {@code null} or contains a {@code null} or empty value.
     * @see #wrap(Map, Supplier)
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Beta
    public static <K, E> SetMultimap<K, E> wrap(final Map<K, Set<E>> map) throws IllegalArgumentException {
        N.checkArgNotNull(map, cs.map);
        checkNoNullOrEmptyValue(map);

        final Class<? extends Set> valueType = map.isEmpty() ? HashSet.class : map.values().iterator().next().getClass();
        final Supplier<? extends Set<E>> valueSupplier = resolveWrappedSetSupplier(valueType);

        return new SetMultimap<>(map, valueSupplier);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <E> Supplier<? extends Set<E>> resolveWrappedSetSupplier(final Class<? extends Set> valueType) {
        if (valueType == HashSet.class) {
            return Suppliers.ofSet();
        } else if (valueType == LinkedHashSet.class) {
            return Suppliers.ofLinkedHashSet();
        } else if (valueType == TreeSet.class) {
            return Suppliers.ofTreeSet();
        } else if (valueType == ConcurrentSkipListSet.class) {
            return ConcurrentSkipListSet::new;
        } else if (valueType == IdentityHashSet.class) {
            return IdentityHashSet::new;
        } else if (valueType.isAnonymousClass()) {
            return Suppliers.ofSet();
        }

        try {
            final Supplier<? extends Set<E>> candidate = valueTypeToSupplier(valueType);
            final Set<E> probe = candidate.get();

            if (probe == null || !probe.isEmpty() || !supportsAdd(probe.getClass())) {
                return Suppliers.ofSet();
            }

            return candidate;
        } catch (final RuntimeException ex) {
            // Mirrors ListMultimap.wrap(Map): some legitimate Set implementations (Set.of/singleton/
            // unmodifiable views) cannot create mutable empty instances. They are still valid existing values in a
            // wrapped map; use HashSet only for value collections created for subsequently added keys.
            return Suppliers.ofSet();
        }
    }

    private static boolean supportsAdd(final Class<?> setClass) {
        try {
            return setClass.getMethod("add", Object.class).getDeclaringClass() != AbstractCollection.class;
        } catch (final NoSuchMethodException ex) {
            return false;
        }
    }

    /**
     * Wraps an existing map into a SetMultimap with a custom set supplier. Changes to the wrapped map
     * will be reflected in the SetMultimap and vice versa, as they share the same underlying storage.
     *
     * <p>The provided value supplier will be used to create new sets when new keys are added to the multimap.
     * Existing map values must be {@code non-null}, non-empty {@link Set} instances.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, TreeSet<Integer>> map = new HashMap<>();
     * SetMultimap<String, Integer> mm = SetMultimap.wrap(map, TreeSet::new);
     * mm.put("a", 3);                 // returns true; creates a TreeSet for key "a"
     * mm.put("a", 1);                 // returns true; added to the same TreeSet
     * mm.get("a");                    // returns [1, 3] (TreeSet keeps values sorted)
     * mm.get("a").iterator().next();  // returns 1 (smallest, sorted order)
     *
     * SetMultimap.wrap((Map<String, TreeSet<Integer>>) null, TreeSet::new);   // throws IllegalArgumentException (null map)
     *
     * Map<String, TreeSet<Integer>> bad = new HashMap<>();
     * bad.put("x", new TreeSet<>());        // empty value not allowed
     * SetMultimap.wrap(bad, TreeSet::new);  // throws IllegalArgumentException (empty value)
     * }</pre>
     *
     * <p><b>WARNING:</b> each key of {@code map} must map to its own set - never the same set instance as
     * another key, nor a view of another key's set (for example {@code Collections.unmodifiableSet(set)}).
     * Sharing is not detected and is not supported, also when it is introduced later through the wrapped
     * map; see the {@link Multimap} class javadoc. {@code valueSupplier} must likewise return a new, empty set
     * on every call.</p>
     *
     * @param <K> the type of the keys in the map
     * @param <E> the type of the elements in the set
     * @param <V> the type of the value set, which must extend {@code Set<E>}
     * @param map the map to be wrapped into a SetMultimap; must not be {@code null} and must not contain {@code null} or empty values
     * @param valueSupplier the supplier that provides the set to be used as the value collection
     * @return a SetMultimap instance backed by the provided map
     * @throws IllegalArgumentException if the provided map is {@code null}, contains a {@code null} or empty value,
     *         or if {@code valueSupplier} is {@code null}.
     * @see #wrap(Map)
     */
    @SuppressWarnings("unchecked")
    @Beta
    public static <K, E, V extends Set<E>> SetMultimap<K, E> wrap(final Map<K, V> map, final Supplier<? extends V> valueSupplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(map, cs.map);
        checkNoNullOrEmptyValue(map);
        N.checkArgNotNull(valueSupplier, cs.valueSupplier);

        return new SetMultimap<>((Map<K, Set<E>>) map, valueSupplier);
    }

    /**
     * Creates a new SetMultimap with inverted key-value relationships. Each value in the original multimap
     * becomes a key in the result, and each original key becomes a value associated with that new key.
     *
     * <p>The result is independent of this multimap. Each new {@link LinkedHashSet}
     * preserves the original keys' encounter order and combines keys that are equal
     * according to {@link Object#equals(Object)}, even if the source uses identity.
     * The original value-set supplier may require a comparator for a different type,
     * so it does not create the inverted sets.</p>
     *
     * <p>A plain {@link HashMap} backing map yields a {@code HashMap}. All other inputs
     * use a {@link java.util.LinkedHashMap} ordered by the first encounter of each value.
     * Inverted keys use ordinary equality, independent of the source key comparator or
     * identity rules. Different inverted keys may have equal sets of original keys.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> original = SetMultimap.of("a", 1, "a", 2, "b", 1);
     * // original: {"a" -> [1, 2], "b" -> [1]}
     * SetMultimap<Integer, String> inverted = original.invert();
     * inverted.get(1);  // contains "a" and "b" in their encounter order
     * inverted.get(2);  // returns ["a"]
     * inverted.get(9);  // returns null (absent key)
     *
     * SetMultimap<String, Integer> empty = SetMultimap.fromMap(null);
     * empty.invert().isEmpty();                          // returns true (empty -> empty)
     * }</pre>
     *
     * @return a new SetMultimap where each original value is mapped to the set of keys that contained it;
     *         an empty SetMultimap if this multimap is empty
     * @see #copy()
     */
    public SetMultimap<E, K> invert() {
        return invertInto(new SetMultimap<>(Maps.newGroupingMap(backingMap), Suppliers.ofLinkedHashSet()));
    }

    /**
     * Creates a copy of this SetMultimap. The returned multimap contains all key-value pairs from the original,
     * but uses new set instances for value collections.
     *
     * <p>Existing sorted sets retain their comparators in independent {@link java.util.TreeSet}s;
     * enum sets, library identity sets and exact HashSet/LinkedHashSet instances retain their known
     * membership and ordering policies. Sorted subset bounds and concurrent implementation types
     * are not retained. Other sets use the original set supplier, which must preserve their contents.
     * The original suppliers are retained for future new keys.</p>
     *
     * <p>The new SetMultimap uses the same map supplier as the original when this multimap was created with one.
     * A multimap built over an existing map (by {@link #wrap(Map)}, {@link #fromMap(Map)} or {@code of(..)}, for
     * example) has no map supplier; its copy gets a compatible empty map of the same kind, with the same fallbacks
     * as {@link #fromMap(Map)}.</p>
     *
     * <p>Structural modifications to the returned multimap will not affect the original and vice versa.
     * Keys and individual values are shared references, so changes to those objects remain visible through both multimaps.
     *
     * <p>Every key of this SetMultimap appears in the copy, including a key whose value set is empty
     * (which normal mutators never leave behind, but a caller can create by emptying a set obtained from
     * {@link #get(Object)}). Unknown equivalence policies cannot be inferred: detected loss of distinct
     * elements is rejected, but equal cardinality alone cannot guarantee every membership operation
     * or equality comparison has identical semantics.</p>
     *
     * <p>{@link #toMap()} and {@link #toMap(IntFunction)} copy each value set by this same policy.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> original = SetMultimap.of("a", 1, "b", 2);
     * SetMultimap<String, Integer> copy = original.copy();
     * copy.get("a");      // returns [1]
     * copy.put("c", 3);   // returns true; mutates copy only
     * copy.get("c");      // returns [3]
     * original.get("c");  // returns null (original unaffected)
     * }</pre>
     *
     * @return a new SetMultimap containing all the key-value pairs of this SetMultimap
     * @throws IllegalArgumentException if the map supplier returns a non-empty map or this
     *         multimap's own backing map, a backing value set is {@code null}, the value supplier returns
     *         a non-empty set or a set already in use, or copying loses distinct keys or elements
     * @throws NullPointerException if the map supplier or the value supplier returns {@code null}
     * @throws UnsupportedOperationException if a supplied map or set does not support the mutations needed to copy entries
     * @see #putValues(Multimap)
     */
    @Override
    public SetMultimap<K, E> copy() throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        final SetMultimap<K, E> copy = mapSupplier == null ? new SetMultimap<>(Maps.newTargetMapForNewValues(backingMap), valueSupplier)
                : new SetMultimap<>(mapSupplier, valueSupplier);

        copyInto(copy);

        return copy;
    }

    @Override
    boolean needsCopyIndex() {
        if (!super.needsCopyIndex()) {
            return false;
        }

        // If every set has a direct copy, no supplier can return an alias.
        // Mixed collections must reserve even the sets copied by constructors.
        for (final Set<E> source : backingMap.values()) {
            if (source == null || copyKind(source) == CopyKind.SUPPLIED) {
                return true;
            }
        }

        return false;
    }

    private enum CopyKind {
        SORTED, ENUM, IDENTITY, HASH, LINKED_HASH, SUPPLIED
    }

    private static CopyKind copyKind(final Set<?> source) {
        if (source.getClass() == HashSet.class) {
            return CopyKind.HASH;
        } else if (source.getClass() == LinkedHashSet.class) {
            return CopyKind.LINKED_HASH;
        } else if (source instanceof java.util.SortedSet) {
            return CopyKind.SORTED;
        } else if (source instanceof java.util.EnumSet) {
            return CopyKind.ENUM;
        } else if (source instanceof IdentityHashSet) {
            return CopyKind.IDENTITY;
        }

        return CopyKind.SUPPLIED;
    }

    /**
     * The per-set copy policy shared by {@link #copy()}, {@link #toMap()} and {@link #toMap(IntFunction)} (and used by
     * {@link #toImmutableMap()} for the sets an {@code equals}-based copy cannot reproduce): a sorted
     * set keeps its comparator in a new {@link java.util.TreeSet}; an {@link java.util.EnumSet}, an
     * {@link IdentityHashSet} and an exact {@link HashSet}/{@link LinkedHashSet} keep their own type (without calling
     * the value supplier); any other set is filled from the value supplier. A copy that holds fewer elements than its
     * source (the supplied set merged distinct elements) is rejected.
     *
     * @param source the value set to copy; never {@code null}
     * @param seen every value set of this multimap and every copy made so far, by identity; read only when the value
     *        supplier is called. May be {@code null} for a known fresh factory or a constructor copy.
     * @return the copy; never {@code null}
     * @throws IllegalArgumentException if the value supplier returns a non-empty set or a set already
     *         in use, or the copy loses distinct source elements
     * @throws NullPointerException if the value supplier returns {@code null}
     */
    @SuppressWarnings("unchecked")
    @Override
    Set<E> copyValueCollection(final Set<E> source, final Map<Set<E>, Boolean> seen) throws IllegalArgumentException, NullPointerException {
        final Set<E> values = switch (copyKind(source)) {
            case SORTED -> new TreeSet<>((java.util.SortedSet<E>) source);
            case ENUM -> (Set<E>) ((java.util.EnumSet<?>) source).clone();
            case IDENTITY -> new IdentityHashSet<>(source);
            case LINKED_HASH -> {
                if (source.size() == 1) {
                    final Set<E> copy = new LinkedHashSet<>(2);
                    copy.add(((LinkedHashSet<E>) source).getFirst());
                    yield copy;
                }
                final Set<E> copy = LinkedHashSet.newLinkedHashSet(source.size());
                copy.addAll(source);
                yield copy;
            }
            case HASH -> {
                final Set<E> copy = HashSet.newHashSet(source.size());
                copy.addAll(source);
                yield copy;
            }
            case SUPPLIED -> fillNewValueCollection(source, seen);
        };

        if (values.size() != source.size()) {
            throw new IllegalArgumentException("Set copy loses distinct source elements");
        }

        return values;
    }

    /**
     * Converts this SetMultimap into an immutable map where each key is associated with an immutable set of values.
     *
     * <p>This method attempts to create a new map using the backing map's implementation (and
     * preserves a sorted map's comparator). When that implementation cannot be recreated (an anonymous map class, for
     * one), it falls back to the matching JDK map family where one is known ({@code IdentityHashMap},
     * {@code WeakHashMap} or {@code ConcurrentHashMap}) and otherwise to a {@link java.util.LinkedHashMap} that keeps
     * the backing map's encounter order. Each value set becomes an {@link ImmutableSet} and the result is
     * wrapped in an {@link ImmutableMap}. For a {@link BiMap}, the snapshot follows the key rules in
     * {@link Multimap#toMap()} and permits equal value sets.</p>
     *
     * <p>Each value set is copied in its iteration order into a set that compares elements with {@code equals}, except
     * that, as in {@link #copy()}, a sorted set keeps its comparator and an {@link IdentityHashSet} keeps reference
     * membership. Any other set holding elements that such a copy would merge is copied through the value supplier,
     * which must keep them apart.
     * The returned map and its value sets reject structural changes. Keys and individual values are not deep-copied.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> map = SetMultimap.of("a", 1, "a", 2, "b", 3);
     * ImmutableMap<String, ImmutableSet<Integer>> immutable = map.toImmutableMap();
     * immutable.get("a");        // contains 1 and 2 (source set order is unspecified)
     * immutable.get("b");        // returns [3]
     * immutable.get("z");        // returns null (absent key)
     * immutable.put("c", null);  // throws UnsupportedOperationException (immutable)
     * }</pre>
     *
     * @return an {@link ImmutableMap} where each key from this multimap is associated with an
     *         {@link ImmutableSet} containing all values that were associated with that key;
     *         an empty map if this multimap is empty
     * @throws IllegalArgumentException if a stored value set is {@code null}, or a value set cannot be copied
     *         independently or the copy loses distinct keys or elements
     * @throws NullPointerException if the value supplier returns {@code null}
     * @throws UnsupportedOperationException if a supplied value set cannot be filled
     * @see #toImmutableMap(IntFunction)
     */
    @SuppressWarnings("unchecked")
    public ImmutableMap<K, ImmutableSet<E>> toImmutableMap() throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        final Map<K, ImmutableSet<E>> map = Maps.newTargetMapForNewValues(backingMap);

        return copyIntoImmutableMap(map);
    }

    /**
     * Converts this SetMultimap into an immutable map using a custom map supplier.
     * Each key is associated with an immutable set of values.
     *
     * <p>The provided map supplier allows you to control the type of the underlying map in the returned ImmutableMap
     * (e.g., use a TreeMap for sorted keys, or a LinkedHashMap for insertion order). The map becomes the backing storage for the result.
     * Existing entries remain unless a copied key replaces them. Changes through any retained
     * reference to the supplied map remain visible through the result. A failed copy may leave
     * the supplied map partially updated.</p>
     *
     * <p>Each value set is copied in its iteration order into a set that compares elements with {@code equals}, except
     * that, as in {@link #copy()}, a sorted set keeps its comparator and an {@link IdentityHashSet} keeps reference
     * membership. Any other set holding elements that such a copy would merge is copied through the value supplier,
     * which must keep them apart.
     * The returned map and its value sets reject structural changes. Keys and individual values are not deep-copied.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> map = SetMultimap.of("b", 2, "a", 1);
     * ImmutableMap<String, ImmutableSet<Integer>> sorted =
     *     map.toImmutableMap(size -> new TreeMap<>());
     * sorted.keySet();  // returns ["a", "b"] (sorted by TreeMap)
     * sorted.get("a");  // returns [1]
     * sorted.get("z");  // returns null (absent key)
     * }</pre>
     *
     * @param mapSupplier a function that creates a new map instance given an initial capacity;
     *                    the function receives the number of keys in this multimap as its argument
     *                    and must not return {@code null}
     * @return an {@link ImmutableMap} where each key from this multimap is associated with an
     *         {@link ImmutableSet} containing all values that were associated with that key
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null} or returns this multimap's backing map, a stored value set is {@code null},
     *         or a value set cannot be copied independently or the copy loses distinct keys or elements
     * @throws NullPointerException if {@code mapSupplier} or the value supplier returns {@code null}, or a stored key is {@code null} and the
     *         supplied map rejects null-key insertion
     * @throws ClassCastException if a stored key cannot be compared or inserted into the supplied map
     * @throws UnsupportedOperationException if entries are copied and the supplied map does not support insertion,
     *         or a supplied value set cannot be filled
     * @see #toImmutableMap()
     */
    public ImmutableMap<K, ImmutableSet<E>> toImmutableMap(final IntFunction<? extends Map<K, ImmutableSet<E>>> mapSupplier)
            throws IllegalArgumentException, NullPointerException, ClassCastException, UnsupportedOperationException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        final Map<K, ImmutableSet<E>> map = N.requireNonNull(mapSupplier.apply(backingMap.size()), "mapSupplier returned null");

        return copyIntoImmutableMap(map);
    }

    private ImmutableMap<K, ImmutableSet<E>> copyIntoImmutableMap(final Map<K, ImmutableSet<E>> map) {
        final CopyTarget<K, ImmutableSet<E>> destination = copyTarget(map);

        Map<Set<E>, Boolean> seen = null;

        for (final Map.Entry<K, Set<E>> entry : backingMap.entrySet()) {
            // Bug fix: a null value collection (possible only in a corrupted backing map) used to be copied as an empty
            // immutable collection, silently dropping the corruption; it is now rejected with IllegalArgumentException.
            final Set<E> source = N.checkArgNotNull(entry.getValue(), "the backing map contains a null value collection");
            // ImmutableSet.copyOf keeps the encounter order but compares with equals: exact for an equals-based set, but a
            // sorted or identity set would lose its membership rule and any elements that rule holds apart. Those sets, and
            // any other set the equals-based copy shrinks, get an independent copy by the copy() policy, wrapped.
            ImmutableSet<E> values = source instanceof java.util.SortedSet || source instanceof IdentityHashSet ? null : ImmutableSet.copyOf(source);

            if (values == null || values.size() != source.size()) {
                if (values == null) {
                    // A sorted or identity set: copyValueCollection rebuilds it with its own constructor, never with the value
                    // supplier, so it does not read `seen` (which may still be null); and a later supplier call cannot hand
                    // back this copy, reachable only through its unmodifiable wrapper, so it is not registered. Indexing
                    // every source and identity-hashing every fresh copy here about doubled the cost of such a snapshot.
                    values = ImmutableSet.wrap(copyValueCollection(source, seen));
                } else {
                    if (seen == null) {
                        // Reserve every source before the value supplier is first called: none may be handed back as a copy.
                        seen = new IdentityHashMap<>((int) Math.min(2L * backingMap.size(), Integer.MAX_VALUE));

                        for (final Set<E> value : backingMap.values()) {
                            seen.put(value, Boolean.TRUE);
                        }
                    }

                    final Set<E> copy = copyValueCollection(source, seen);
                    seen.put(copy, Boolean.TRUE);
                    values = ImmutableSet.wrap(copy);
                }
            }

            // An opaque prefilled map needs distinct references even for cached empty snapshots.
            if (destination.needsFreshValues() && (values == source || values.isEmpty())) {
                values = new ImmutableSet<>((Set<E>) values.coll, true, values.ownsBacking);
            }
            destination.put(entry.getKey(), values);
        }

        destination.verify();
        return ImmutableMap.wrap(map);
    }
}
