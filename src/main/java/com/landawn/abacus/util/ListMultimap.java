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

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.Internal;

/**
 * A specialized {@link Multimap} implementation that uses {@link List} collections to store multiple values
 * for each key, preserving insertion order and allowing duplicate values. This final class extends the base
 * Multimap to provide list-specific functionality optimized for scenarios where value ordering and duplicates
 * are important.
 *
 * <p>ListMultimap is ideal for use cases where you need to maintain the order in which values were added
 * to each key and allow the same value to be associated with a key multiple times. The underlying list
 * structure provides efficient random access and iteration while preserving temporal relationships.</p>
 *
 * <p><b>Key Characteristics:</b></p>
 * <ul>
 *   <li><b>Duplicate Values:</b> Allows the same value to be added multiple times for the same key</li>
 *   <li><b>Insertion Order:</b> Maintains the order in which values were added to each key</li>
 *   <li><b>List Semantics:</b> Each key maps to a {@link List} of values with index-based access</li>
 *   <li><b>Efficient Access:</b> O(1) positional access with the default {@link java.util.ArrayList} value lists</li>
 *   <li><b>Memory Efficient:</b> Only creates lists when values are actually added to keys</li>
 * </ul>
 *
 * <p><b>IMPORTANT - Design Decisions:</b></p>
 * <ul>
 *   <li>This is a <b>final class</b> that cannot be extended for API stability</li>
 *   <li>Extends {@link Multimap} to inherit common multimap operations</li>
 *   <li>Uses {@link ArrayList} as the default list implementation for optimal performance</li>
 *   <li>Not thread-safe, regardless of the backing Map and List implementations chosen</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Event Processing:</b> Maintaining chronological order of events per entity</li>
 *   <li><b>Log Aggregation:</b> Collecting log entries grouped by source with temporal ordering</li>
 *   <li><b>Task Queuing:</b> Managing task lists per worker or category</li>
 *   <li><b>Data Collection:</b> Gathering survey responses or measurements over time</li>
 *   <li><b>Relationship Modeling:</b> Representing one-to-many relationships with order significance</li>
 *   <li><b>Configuration Management:</b> Storing ordered lists of configuration values per key</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic operations with duplicates and ordering
 * ListMultimap<String, Integer> scores = N.newListMultimap();
 * scores.put("Alice", 85);
 * scores.put("Alice", 92);
 * scores.put("Alice", 85);
 * List<Integer> aliceScores = scores.get("Alice");   // returns [85, 92, 85]
 *
 * // Creating from collections with grouping
 * List<String> words = Arrays.asList("apple", "apricot", "banana", "blueberry");
 * ListMultimap<Character, String> byFirstLetter =
 *     ListMultimap.fromCollection(words, word -> word.charAt(0));
 * // Result: {'a': ["apple", "apricot"], 'b': ["banana", "blueberry"]}
 *
 * // Maintaining chronological order
 * ListMultimap<String, LocalDateTime> userLogins = N.newListMultimap();
 * userLogins.put("john", LocalDateTime.now());
 * userLogins.put("jane", LocalDateTime.now().plusMinutes(5));
 * userLogins.put("john", LocalDateTime.now().plusMinutes(10));
 * // Each user's login times are preserved in chronological order
 *
 * // Filtering and transformations (stream-based)
 * ListMultimap<String, Integer> filtered = N.newListMultimap();
 * scores.stream()
 *     .filter(e -> e.getValue().size() > 2)
 *     .forEach(e -> filtered.putValues(e.getKey(), e.getValue()));
 *
 * ListMultimap<String, Integer> transformed = N.newListMultimap();
 * scores.stream()
 *     .filter(e -> e.getKey().startsWith("A"))
 *     .forEach(e -> transformed.putValues(e.getKey(), e.getValue()));
 *
 * // Conversion to immutable structures
 * ImmutableMap<String, ImmutableList<Integer>> immutable = scores.toImmutableMap();
 * }</pre>
 *
 * <p><b>Factory Methods:</b></p>
 * <ul>
 *   <li>{@link #of(Object, Object)} - Single key-value pair</li>
 *   <li>{@link #fromMap(Map)} - From existing Map</li>
 *   <li>{@link #fromCollection(Collection, Function)} - Grouping by key extractor</li>
 *   <li>{@link #fromCollection(Collection, Function, Function)} - Key and value extractors</li>
 *   <li>{@link #merge(Map, Map)} - Concatenating two maps</li>
 *   <li>{@link #wrap(Map)} - Wrapping existing Map&lt;K, List&lt;E&gt;&gt;</li>
 *   <li>{@link N#newListMultimap()} - Empty instance with default backing</li>
 * </ul>
 *
 * <p><b>List-Specific Operations:</b></p>
 * <ul>
 *   <li>{@link #getFirst(Object)} - First value for a key, or {@code null}</li>
 *   <li>{@link #getFirstOrDefault(Object, Object)} - First value for a key, or a supplied default</li>
 *   <li>{@link #invert()} - Invert keys and values while preserving order</li>
 *   <li>{@link #toImmutableMap()} - Convert to immutable representation</li>
 * </ul>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li>Key lookup: O(1) average time with HashMap backing</li>
 *   <li>Value addition: O(1) amortized time for ArrayList</li>
 *   <li>First value access: O(1) constant time</li>
 *   <li>Iteration: O(n) where n is total number of values</li>
 *   <li>Memory usage: O(k + v) where k is keys and v is total values</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b>
 * ListMultimap is <b>not thread-safe</b>. A concurrent backing map and thread-safe value lists
 * do not make compound operations such as {@link #put(Object, Object)} atomic; two writers can
 * still create competing lists for the same absent key. If any thread mutates an instance, use
 * external synchronization around all accesses to that instance. Thread-safe list implementations
 * can still be useful when callers intentionally expose and access individual value lists.</p>
 * <ul>
 *   <li>Use external synchronization for multimap operations</li>
 *   <li>If value lists escape, apply the list implementation's own synchronization rules as well</li>
 *   <li>Consider using copy-on-write patterns for read-heavy scenarios</li>
 * </ul>
 *
 * <p><b>Comparison with Alternatives:</b></p>
 * <ul>
 *   <li><b>vs {@link SetMultimap}:</b> Allows duplicates and preserves order vs. unique values</li>
 *   <li><b>vs {@code Map<K, List<E>>}:</b> Automatic list creation and multimap-specific operations</li>
 *   <li><b>vs Google Guava ListMultimap:</b> Similar API with additional utility methods</li>
 *   <li><b>vs {@link Multiset}:</b> Key-value structure vs. counting structure</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use appropriate backing implementations based on access patterns</li>
 *   <li>Consider using {@link #toImmutableMap()} for read-only snapshots</li>
 *   <li>Stream-based filtering creates new instances - chain operations efficiently</li>
 *   <li>Use {@link #wrap(Map)} when you already have a suitable Map structure</li>
 *   <li>Prefer {@link ArrayList} for append-heavy workloads; choose another list type only when its specific operations justify the trade-off</li>
 * </ul>
 *
 * <p><b>Memory Considerations:</b></p>
 * <ul>
 *   <li>Absent keys have no allocated value list; clearing a list obtained from {@link #get(Object)}
 *       leaves its key and empty list in the backing map</li>
 *   <li>ArrayList backing provides good memory locality for small lists</li>
 *   <li>If actual value lists are {@link ArrayList} instances and become large and stable, {@link ArrayList#trimToSize()} can release spare capacity</li>
 *   <li>Consider using primitive collections for numeric values to reduce boxing overhead</li>
 * </ul>
 *
 * @param <K> the type of keys maintained by this ListMultimap
 * @param <E> the type of values maintained in the lists associated with each key
 * @see N#newListMultimap()
 * @see N#newListMultimap(Class, Class)
 * @see N#newListMultimap(Supplier, Supplier)
 */
public final class ListMultimap<K, E> extends Multimap<K, E, List<E>> {
    /**
     * Constructs a new instance of ListMultimap backed by a {@link HashMap} with {@link ArrayList} value collections.
     */
    ListMultimap() {
        this(HashMap.class, ArrayList.class);
    }

    /**
     * Constructs a new instance of ListMultimap sized for the given number of keys.
     *
     * @param expectedKeyCount the number of keys the multimap is expected to hold; it is converted to a
     *            backing-map capacity, so no resize happens while that many keys are added.
     * @throws IllegalArgumentException if {@code expectedKeyCount} is negative
     */
    ListMultimap(final int expectedKeyCount) throws IllegalArgumentException {
        this(N.newHashMap(expectedKeyCount), ArrayList.class);
    }

    /**
     * Constructs a new instance of ListMultimap with the specified map type and list type.
     *
     * @param mapType The class of the map to be used as the backing map.
     * @param valueType The class of the list to be used as the value collection.
     * @throws IllegalArgumentException if either type is {@code null} or has no supported construction path, or the map supplier returns a non-empty map
     * @throws NullPointerException if the map supplier returns {@code null}
     */
    @SuppressWarnings("rawtypes")
    ListMultimap(final Class<? extends Map> mapType, final Class<? extends List> valueType) throws IllegalArgumentException, NullPointerException {
        super(mapType, valueType);
    }

    /**
     * Constructs a new instance of ListMultimap with the specified map supplier and list supplier.
     *
     * @param mapSupplier The supplier that provides the map to be used as the backing map.
     * @param valueSupplier The supplier that provides the list to be used as the value collection.
     * @throws IllegalArgumentException if either supplier is {@code null}, or {@code mapSupplier} returns a non-empty map
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}
     */
    ListMultimap(final Supplier<? extends Map<K, List<E>>> mapSupplier, final Supplier<? extends List<E>> valueSupplier)
            throws IllegalArgumentException, NullPointerException {
        super(mapSupplier, valueSupplier);
    }

    /**
     * Constructs a new instance of ListMultimap with the specified map and list type.
     * This constructor allows the user to specify a custom map and list type for the backing map and value collections respectively.
     *
     * @param valueMap The map to be used as the backing map.
     * @param valueType The class of the list to be used as the value collection.
     * @throws IllegalArgumentException if {@code valueType} is {@code null} or has no supported collection construction path
     */
    @Internal
    @SuppressWarnings("rawtypes")
    ListMultimap(final Map<K, List<E>> valueMap, final Class<? extends List> valueType) throws IllegalArgumentException {
        super(valueMap, valueTypeToSupplier(valueType));
    }

    /**
     * Constructs a new instance of ListMultimap with the specified map and list supplier.
     * This constructor allows the user to specify a custom map and list supplier for the backing map and value collections respectively.
     *
     * @param valueMap The map to be used as the backing map.
     * @param valueSupplier The supplier that provides the list to be used as the value collection.
     */
    @Internal
    ListMultimap(final Map<K, List<E>> valueMap, final Supplier<? extends List<E>> valueSupplier) {
        super(valueMap, valueSupplier);
    }

    /**
     * Creates a new instance of ListMultimap with one key-value pair.
     *
     * <p>This is a convenient factory method for creating a ListMultimap with a single entry.
     * The returned ListMultimap is mutable and backed by a HashMap and ArrayList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> mm = ListMultimap.of("key", 100);
     * mm.get("key");  // returns [100]
     * mm.get("x");    // returns null (absent key)
     * mm.keyCount();  // returns 1 (number of keys)
     * }</pre>
     *
     * @param <K> the type of the key
     * @param <E> the type of the value
     * @param k1 the key of the key-value pair
     * @param v1 the value of the key-value pair
     * @return a new instance of ListMultimap with the specified key-value pair
     * @see #of(Object, Object, Object, Object)
     * @see #of(Object, Object, Object, Object, Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> ListMultimap<K, E> of(final K k1, final E v1) {
        final ListMultimap<K, E> map = new ListMultimap<>(1);

        map.put(k1, v1);

        return map;
    }

    /**
     * Creates a new instance of ListMultimap with two key-value pairs.
     *
     * <p>This is a convenient factory method for creating a ListMultimap with two entries.
     * If both keys are the same, both values will be added to the list associated with that key.
     * The returned ListMultimap is mutable and backed by a HashMap and ArrayList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> mm = ListMultimap.of("a", 1, "b", 2);
     * mm.get("a");  // returns [1]
     * mm.get("b");  // returns [2]
     *
     * // With duplicate keys, both values are kept in order
     * ListMultimap<String, Integer> mm2 = ListMultimap.of("a", 1, "a", 2);
     * mm2.get("a");  // returns [1, 2] (duplicates preserved, ordered)
     * mm2.get("x");  // returns null (absent key)
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param k1 the first key of the key-value pairs
     * @param v1 the first value of the key-value pairs
     * @param k2 the second key of the key-value pairs
     * @param v2 the second value of the key-value pairs
     * @return a new instance of ListMultimap with the specified key-value pairs
     * @see #of(Object, Object)
     * @see #of(Object, Object, Object, Object, Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> ListMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2) {
        final ListMultimap<K, E> map = new ListMultimap<>(2);

        map.put(k1, v1);
        map.put(k2, v2);

        return map;
    }

    /**
     * Creates a new instance of ListMultimap with three key-value pairs.
     *
     * <p>This is a convenient factory method for creating a ListMultimap with three entries.
     * If multiple keys are the same, all corresponding values will be added to the list associated with that key.
     * The returned ListMultimap is mutable and backed by a HashMap and ArrayList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> mm = ListMultimap.of("a", 1, "b", 2, "c", 3);
     * mm.get("a");  // returns [1]
     * mm.get("c");  // returns [3]
     *
     * // Repeated keys accumulate values in insertion order
     * ListMultimap<String, Integer> mm2 = ListMultimap.of("a", 1, "a", 2, "b", 3);
     * mm2.get("a");  // returns [1, 2]
     * mm2.get("x");  // returns null (absent key)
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
     * @return a new instance of ListMultimap with the specified key-value pairs
     * @see #of(Object, Object)
     * @see #of(Object, Object, Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> ListMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2, final K k3, final E v3) {
        final ListMultimap<K, E> map = new ListMultimap<>(3);

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);

        return map;
    }

    /**
     * Creates a new instance of ListMultimap with four key-value pairs.
     *
     * <p>This is a convenient factory method for creating a ListMultimap with four entries.
     * If multiple keys are the same, all corresponding values will be added to the list associated with that key.
     * The returned ListMultimap is mutable and backed by a HashMap and ArrayList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> mm = ListMultimap.of("a", 1, "b", 2, "c", 3, "d", 4);
     * mm.get("a");    // returns [1]
     * mm.get("d");    // returns [4]
     * mm.keyCount();  // returns 4 (number of keys)
     *
     * // Repeated keys accumulate values; duplicates are kept
     * ListMultimap<String, Integer> mm2 = ListMultimap.of("a", 1, "a", 1, "b", 2, "c", 3);
     * mm2.get("a");  // returns [1, 1] (duplicates preserved)
     * mm2.get("x");  // returns null (absent key)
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
     * @return a new instance of ListMultimap with the specified key-value pairs
     * @see #of(Object, Object, Object, Object, Object, Object)
     * @see #of(Object, Object, Object, Object, Object, Object, Object, Object, Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> ListMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2, final K k3, final E v3, final K k4, final E v4) {
        final ListMultimap<K, E> map = new ListMultimap<>(4);

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);

        return map;
    }

    /**
     * Creates a new instance of ListMultimap with five key-value pairs.
     *
     * <p>This is a convenient factory method for creating a ListMultimap with five entries.
     * If multiple keys are the same, all corresponding values will be added to the list associated with that key.
     * The returned ListMultimap is mutable and backed by a HashMap and ArrayList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> mm = ListMultimap.of("a", 1, "b", 2, "c", 3, "d", 4, "e", 5);
     * mm.get("a");    // returns [1]
     * mm.get("e");    // returns [5]
     * mm.keyCount();  // returns 5 (number of keys)
     *
     * // Repeated keys accumulate values in insertion order
     * ListMultimap<String, Integer> mm2 = ListMultimap.of("a", 1, "b", 2, "c", 3, "d", 4, "a", 5);
     * mm2.get("a");  // returns [1, 5]
     * mm2.get("x");  // returns null (absent key)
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
     * @return a new instance of ListMultimap with the specified key-value pairs
     * @see #of(Object, Object, Object, Object, Object, Object, Object, Object)
     * @see #of(Object, Object, Object, Object, Object, Object, Object, Object, Object, Object, Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> ListMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2, final K k3, final E v3, final K k4, final E v4, final K k5,
            final E v5) {
        final ListMultimap<K, E> map = new ListMultimap<>(5);

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);

        return map;
    }

    /**
     * Creates a new instance of ListMultimap with six key-value pairs.
     *
     * <p>This is a convenient factory method for creating a ListMultimap with six entries.
     * If multiple keys are the same, all corresponding values will be added to the list associated with that key.
     * The returned ListMultimap is mutable and backed by a HashMap and ArrayList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> mm = ListMultimap.of("a", 1, "b", 2, "c", 3, "d", 4, "e", 5, "f", 6);
     * mm.get("a");    // returns [1]
     * mm.get("f");    // returns [6]
     * mm.keyCount();  // returns 6 (number of keys)
     *
     * // Repeated keys accumulate values in insertion order
     * ListMultimap<String, Integer> mm2 = ListMultimap.of("a", 1, "b", 2, "c", 3, "d", 4, "e", 5, "a", 6);
     * mm2.get("a");  // returns [1, 6]
     * mm2.get("x");  // returns null (absent key)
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
     * @return a new instance of ListMultimap with the specified key-value pairs
     * @see #of(Object, Object, Object, Object, Object, Object, Object, Object, Object, Object)
     * @see #of(Object, Object, Object, Object, Object, Object, Object, Object, Object, Object, Object, Object, Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> ListMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2, final K k3, final E v3, final K k4, final E v4, final K k5,
            final E v5, final K k6, final E v6) {
        final ListMultimap<K, E> map = new ListMultimap<>(6);

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);

        return map;
    }

    /**
     * Creates a new instance of ListMultimap with seven key-value pairs.
     *
     * <p>This is a convenient factory method for creating a ListMultimap with seven entries.
     * If multiple keys are the same, all corresponding values will be added to the list associated with that key.
     * The returned ListMultimap is mutable and backed by a HashMap and ArrayList.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> mm = ListMultimap.of("a", 1, "b", 2, "c", 3, "d", 4, "e", 5, "f", 6, "g", 7);
     * mm.get("a");    // returns [1]
     * mm.get("g");    // returns [7]
     * mm.keyCount();  // returns 7 (number of keys)
     *
     * // Repeated keys accumulate values in insertion order
     * ListMultimap<String, Integer> mm2 = ListMultimap.of("a", 1, "b", 2, "c", 3, "d", 4, "e", 5, "f", 6, "a", 7);
     * mm2.get("a");  // returns [1, 7]
     * mm2.get("x");  // returns null (absent key)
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
     * @return a new instance of ListMultimap with the specified key-value pairs
     * @see #of(Object, Object, Object, Object, Object, Object, Object, Object, Object, Object, Object, Object)
     * @see #fromMap(Map)
     */
    public static <K, E> ListMultimap<K, E> of(final K k1, final E v1, final K k2, final E v2, final K k3, final E v3, final K k4, final E v4, final K k5,
            final E v5, final K k6, final E v6, final K k7, final E v7) {
        final ListMultimap<K, E> map = new ListMultimap<>(7);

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
     * Creates a new instance of ListMultimap with the key-value pairs from the specified map.
     *
     * <p>This method converts a regular Map into a ListMultimap where each key is associated with a list containing a single value.
     * The returned ListMultimap uses a compatible independent backing map. Common concrete map types are preserved
     * (for example, a LinkedHashMap source retains insertion order), sorted-map comparators are preserved, and an
     * uninstantiable runtime type (a wrapper or an anonymous map class, for example) falls back to an IdentityHashMap,
     * WeakHashMap or ConcurrentHashMap for a map of that family, and to a LinkedHashMap otherwise. A {@link BiMap} source also yields a
     * LinkedHashMap, because a BiMap backing map would require the value lists of different keys to be unequal.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("one", 1);
     * map.put("two", 2);
     * ListMultimap<String, Integer> mm = ListMultimap.fromMap(map);
     * mm.get("one");  // returns [1] (each value wrapped in a single-element list)
     * mm.get("two");  // returns [2]
     * mm.get("x");    // returns null (absent key)
     *
     * // null or empty source yields an empty multimap
     * ListMultimap.fromMap(null).isEmpty();             // returns true
     * ListMultimap.fromMap(new HashMap<>()).isEmpty();  // returns true
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param map The map containing the key-value pairs to be added to the new ListMultimap, may be {@code null} or empty
     * @return a new instance of ListMultimap with the key-value pairs from the specified map (or an empty multimap if the map is {@code null} or empty)
     * @see #of(Object, Object)
     * @see #fromCollection(Collection, Function)
     */
    public static <K, E> ListMultimap<K, E> fromMap(final Map<? extends K, ? extends E> map) {
        return fromMap(map, N.size(map));
    }

    // fromMap(map) for a caller that puts the keys of further maps into the result afterwards (the merge methods).
    // maxKeyCount must bound ALL the keys the result receives: a mirrored map class whose int constructor is not a
    // known capacity gets it as that argument (see Maps.newTargetMap(Map, int, int)), and an LRU-style class reads it
    // as its eviction cap - sized for the first map only, it evicted that map's keys while the later maps were merged.
    private static <K, E> ListMultimap<K, E> fromMap(final Map<? extends K, ? extends E> map, final int maxKeyCount) {
        // A BiMap template is not mirrored: this multimap's backing-map values are the value lists, and a BiMap
        // requires its values to be unique, so a second key receiving an equal list (e.g. [1]) would be rejected.
        //noinspection rawtypes
        final ListMultimap<K, E> multimap = new ListMultimap<>(
                map instanceof BiMap ? N.newLinkedHashMap(map.size()) : Maps.newTargetMap(map, N.size(map), maxKeyCount), ArrayList.class);

        if (N.notEmpty(map)) {
            multimap.putAll(map);
        }

        return multimap;
    }

    // The number of entries of all the maps, saturated at Integer.MAX_VALUE: an upper bound of a merge result's keys.
    private static int totalSize(final Map<?, ?> a, final Map<?, ?> b, final Map<?, ?> c) {
        return (int) Math.min((long) N.size(a) + N.size(b) + N.size(c), Integer.MAX_VALUE);
    }

    /**
     * Creates a new instance of ListMultimap from a given collection and a key mapper function.
     *
     * <p>This method groups elements from the collection by keys generated from the keyExtractor function.
     * Elements sharing the same key are grouped into a list associated with that key.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = Arrays.asList("apple", "banana", "apricot", "blueberry");
     * ListMultimap<Character, String> mm = ListMultimap.fromCollection(words, s -> s.charAt(0));
     * mm.get('a');  // returns ["apple", "apricot"] (grouped by first letter, ordered)
     * mm.get('b');  // returns ["banana", "blueberry"]
     * mm.get('z');  // returns null (absent key)
     *
     * // null collection yields an empty multimap
     * ListMultimap.fromCollection((List<String>) null, s -> s.charAt(0)).isEmpty();   // returns true
     *
     * // null keyExtractor throws
     * ListMultimap.fromCollection(words, null);                                       // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of the elements in the collection
     * @param <K> the type of the keys in the ListMultimap
     * @param c the collection of elements to be added to the ListMultimap, may be {@code null} or empty
     * @param keyExtractor the function to generate keys for the ListMultimap
     * @return a new instance of ListMultimap with keys and values from the specified collection
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see #fromCollection(Collection, Function, Function)
     * @see #fromMap(Map)
     */
    public static <T, K> ListMultimap<K, T> fromCollection(final Collection<? extends T> c, final Function<? super T, ? extends K> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        // A large input can form very few groups; let the key table grow with distinct keys.
        final ListMultimap<K, T> multimap = N.newListMultimap(Math.min(N.size(c), 16));

        if (N.notEmpty(c)) {
            for (final T e : c) {
                multimap.put(keyExtractor.apply(e), e);
            }
        }

        return multimap;
    }

    /**
     * Creates a new instance of ListMultimap from a given collection, a key mapper function, and a value extractor function.
     *
     * <p>This method transforms elements from the collection into key-value pairs using the provided extractor functions.
     * Elements that map to the same key are grouped into a list associated with that key.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = Arrays.asList("apple", "banana", "avocado");
     * // group by first letter, mapping each word to its length
     * ListMultimap<Character, Integer> mm =
     *     ListMultimap.fromCollection(words, s -> s.charAt(0), String::length);
     * mm.get('a');  // returns [5, 7] (lengths of "apple" and "avocado", ordered)
     * mm.get('b');  // returns [6] (length of "banana")
     * mm.get('z');  // returns null (absent key)
     *
     * // null collection yields an empty multimap
     * ListMultimap.fromCollection((List<String>) null, s -> s.charAt(0), String::length).isEmpty();   // returns true
     *
     * // null valueExtractor throws
     * ListMultimap.fromCollection(words, s -> s.charAt(0), null);                                     // throws IllegalArgumentException
     * }</pre>
     *
     * @param <T> the type of the elements in the collection
     * @param <K> the type of the keys in the ListMultimap
     * @param <E> the type of the values in the ListMultimap
     * @param c the collection of elements to be added to the ListMultimap, may be {@code null} or empty
     * @param keyExtractor the function to generate keys for the ListMultimap
     * @param valueExtractor the function to extract values for the ListMultimap
     * @return a new instance of ListMultimap with keys and values from the specified collection
     * @throws IllegalArgumentException if any of {@code keyExtractor}, {@code valueExtractor} is {@code null}.
     * @see #fromCollection(Collection, Function)
     * @see #fromMap(Map)
     */
    public static <T, K, E> ListMultimap<K, E> fromCollection(final Collection<? extends T> c, final Function<? super T, ? extends K> keyExtractor,
            final Function<? super T, ? extends E> valueExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        // A large input can form very few groups; let the key table grow with distinct keys.
        final ListMultimap<K, E> multimap = N.newListMultimap(Math.min(N.size(c), 16));

        if (N.notEmpty(c)) {
            for (final T e : c) {
                multimap.put(keyExtractor.apply(e), valueExtractor.apply(e));
            }
        }

        return multimap;
    }

    /**
     * Creates a new instance of ListMultimap by merging the key-value pairs from two specified maps.
     *
     * <p>This method combines entries from two maps into a single ListMultimap. If the same key appears in both maps,
     * both values will be added to the list associated with that key in the order they appear (first from map a, then from map b).
     * Null maps are treated as empty maps.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map1 = Map.of("a", 1, "b", 2);
     * Map<String, Integer> map2 = Map.of("b", 3, "c", 4);
     * ListMultimap<String, Integer> mm = ListMultimap.merge(map1, map2);
     * mm.get("a");  // returns [1]
     * mm.get("b");  // returns [2, 3] (shared key: value from a then b)
     * mm.get("c");  // returns [4]
     *
     * // a null map is treated as empty
     * ListMultimap<String, Integer> r = ListMultimap.merge(null, map2);
     * r.get("b");  // returns [3] (only entries from map2)
     * r.get("a");  // returns null (absent key)
     *
     * // both null yields an empty multimap
     * ListMultimap.merge((Map<String, Integer>) null, (Map<String, Integer>) null).isEmpty();   // returns true
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param a the first map containing the key-value pairs to be added to the new ListMultimap, may be {@code null}
     * @param b the second map containing the key-value pairs to be added to the new ListMultimap, may be {@code null}
     * @return a new instance of ListMultimap with the key-value pairs from the specified maps, or an empty ListMultimap if both maps are {@code null}
     * @see #merge(Map, Map, Map)
     * @see #merge(Collection)
     */
    public static <K, E> ListMultimap<K, E> merge(final Map<? extends K, ? extends E> a, final Map<? extends K, ? extends E> b) {
        if (a == null) {
            return b == null ? N.newListMultimap() : fromMap(b);
        } else {
            final ListMultimap<K, E> res = fromMap(a, totalSize(a, b, null));
            res.putAll(b);
            return res;
        }
    }

    /**
     * Creates a new instance of ListMultimap by merging the key-value pairs from three specified maps.
     *
     * <p>This method combines entries from three maps into a single ListMultimap. If the same key appears in multiple maps,
     * all corresponding values will be added to the list associated with that key in the order they appear (first from map a, then b, then c).
     * Null maps are treated as empty maps.</p>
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
     * Map<String, Integer> map3 = Map.of("a", 3);
     * ListMultimap<String, Integer> mm = ListMultimap.merge(map1, map2, map3);
     * mm.get("a");  // returns [1, 3] (shared key: value from a then c, in order)
     * mm.get("b");  // returns [2]
     * mm.get("x");  // returns null (absent key)
     *
     * // null maps are treated as empty (the third argument needs a cast, per the note above)
     * ListMultimap<String, Integer> r =
     *     ListMultimap.merge((Map<String, Integer>) null, map2, (Map<String, Integer>) null);
     * r.get("b");           // returns [2]
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param a the first map containing the key-value pairs to be added to the new ListMultimap, may be {@code null}
     * @param b the second map containing the key-value pairs to be added to the new ListMultimap, may be {@code null}
     * @param c the third map containing the key-value pairs to be added to the new ListMultimap, may be {@code null}
     * @return a new instance of ListMultimap with the key-value pairs from the specified maps, or an empty ListMultimap if all maps are {@code null}
     * @see #merge(Map, Map)
     * @see #merge(Collection)
     */
    public static <K, E> ListMultimap<K, E> merge(final Map<? extends K, ? extends E> a, final Map<? extends K, ? extends E> b,
            final Map<? extends K, ? extends E> c) {
        if (a == null) {
            if (b == null) {
                return c == null ? N.newListMultimap() : fromMap(c);
            } else {
                final ListMultimap<K, E> res = fromMap(b, totalSize(b, c, null));
                res.putAll(c);
                return res;
            }
        } else {
            final ListMultimap<K, E> res = fromMap(a, totalSize(a, b, c));
            res.putAll(b);
            res.putAll(c);
            return res;
        }
    }

    /**
     * Creates a new instance of ListMultimap by merging the key-value pairs from a collection of maps.
     *
     * <p>This method combines entries from all maps in the collection into a single ListMultimap.
     * If the same key appears in multiple maps, all corresponding values will be added to the list
     * associated with that key in the order they are encountered. Null maps in the collection are treated as empty maps.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Map<String, Integer>> maps = Arrays.asList(
     *     Map.of("a", 1, "b", 2),
     *     Map.of("a", 3, "c", 4)
     * );
     * ListMultimap<String, Integer> mm = ListMultimap.merge(maps);
     * mm.get("a");  // returns [1, 3] (shared key: values in encounter order)
     * mm.get("b");  // returns [2]
     * mm.get("c");  // returns [4]
     * mm.get("x");  // returns null (absent key)
     *
     * // null or empty collection yields an empty multimap
     * ListMultimap.merge((List<Map<String, Integer>>) null).isEmpty();   // returns true
     * }</pre>
     *
     * @param <K> the type of the keys
     * @param <E> the type of the values
     * @param c the collection of maps whose key-value pairs are to be merged; may be {@code null}, empty, or contain {@code null} elements.
     *          The first non-null map is copied into a new map of its type (see {@link #fromMap(Map)}); subsequent maps are merged into the new multimap via {@code putAll}.
     * @return a new instance of ListMultimap with the key-value pairs from all maps in the collection,
     *         or an empty ListMultimap if the collection is {@code null}, empty, or contains only {@code null} maps
     * @see #merge(Map, Map)
     * @see #merge(Map, Map, Map)
     */
    public static <K, E> ListMultimap<K, E> merge(final Collection<? extends Map<? extends K, ? extends E>> c) {
        if (N.isEmpty(c)) {
            return N.newListMultimap();
        }

        long total = 0;

        for (final Map<? extends K, ? extends E> m : c) {
            total += N.size(m);
        }

        final Iterator<? extends Map<? extends K, ? extends E>> iter = c.iterator();

        // Skip leading null maps and take the backing-map kind from the first non-null map. Previously the first
        // element, null or not, was passed straight to fromMap(..), so with a leading null map the backing-map kind
        // was derived from that null template instead of from the first real map.
        while (iter.hasNext()) {
            final Map<? extends K, ? extends E> first = iter.next();

            if (first != null) {
                final ListMultimap<K, E> res = fromMap(first, (int) Math.min(total, Integer.MAX_VALUE));

                while (iter.hasNext()) {
                    res.putAll(iter.next());
                }

                return res;
            }
        }

        return N.newListMultimap();
    }

    /**
     * Rejects a backing map that holds a {@code null} or empty value collection, naming the offending key.
     *
     * @param map the map about to be wrapped
     * @throws IllegalArgumentException if any value is {@code null} or empty
     */
    private static void checkNoNullOrEmptyValue(final Map<?, ? extends List<?>> map) throws IllegalArgumentException {
        for (final Map.Entry<?, ? extends List<?>> entry : map.entrySet()) {
            if (N.isEmpty(entry.getValue())) {
                throw new IllegalArgumentException(
                        "The specified map contains a null or empty value for key: " + N.toString(entry.getKey()) + ". Map size: " + map.size());
            }
        }
    }

    /**
     * Wraps the provided map into a ListMultimap. Changes to the specified map will be reflected in the ListMultimap and vice versa.
     *
     * <p>This method creates a view of the provided map as a ListMultimap. The map must contain {@code non-null}, non-empty list values.
     * Any modifications made to the returned ListMultimap will be reflected in the underlying map and vice versa.
     * The value type is automatically detected from the first list in the map, or defaults to ArrayList if the map is empty.
     * If that runtime list type cannot create empty instances (for example the fixed-size list returned by
     * {@link java.util.Arrays#asList(Object...)}), new keys use {@link ArrayList}; existing keys remain backed by their
     * original lists and therefore retain those lists' mutation restrictions.
     * The map's declared value type must be {@code List<E>}, since new keys can receive different
     * list implementations. For a map declared with a subtype such as {@code LinkedList<E>}, use
     * {@link #wrap(Map, Supplier) wrap(map, LinkedList::new)} to preserve its value type.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, List<Integer>> map = new HashMap<>();
     * map.put("a", new ArrayList<>(Arrays.asList(1, 2)));
     * map.put("b", new ArrayList<>(Arrays.asList(3, 4)));
     * ListMultimap<String, Integer> mm = ListMultimap.wrap(map);
     * mm.put("a", 5);  // writes through to the backing map
     * mm.get("a");     // returns [1, 2, 5]
     * map.get("a");    // returns [1, 2, 5] (same backing list)
     *
     * // null map throws
     * ListMultimap.wrap((Map<String, List<Integer>>) null);   // throws IllegalArgumentException
     *
     * // a null or empty list value throws
     * Map<String, List<Integer>> bad = new HashMap<>();
     * bad.put("x", new ArrayList<>());
     * ListMultimap.wrap(bad);   // throws IllegalArgumentException (empty value)
     * }</pre>
     *
     * <p><b>Note:</b> this empty-value rule is stricter than the invariant the class itself maintains, and it
     * only holds at the moment of wrapping. A key mapped to an empty list is reachable afterwards - by
     * emptying a list obtained from {@link #get(Object)}, or through the wrapped map, which stays externally
     * mutable - and {@link #copy()} reproduces such a key faithfully. The check exists to catch a malformed
     * map up front, not to guarantee the state can never occur.</p>
     *
     * <p><b>WARNING:</b> each key of {@code map} must map to its own list - never the same list instance as
     * another key, nor a view of another key's list (for example {@code subList} or {@code Collections.unmodifiableList(list)}).
     * Sharing is not detected and is not supported, also when it is introduced later through the wrapped
     * map; see the {@link Multimap} class javadoc.</p>
     *
     * @param <K> the type of the keys in the map
     * @param <E> the type of the elements in the list
     * @param map The map to be wrapped into a ListMultimap, must not be {@code null}
     * @return a new instance of ListMultimap backed by the provided map
     * @throws IllegalArgumentException if {@code map} is {@code null}, or if any value in the map is {@code null} or
     *         an empty list.
     * @see #wrap(Map, Supplier)
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Beta
    public static <K, E> ListMultimap<K, E> wrap(final Map<K, List<E>> map) throws IllegalArgumentException {
        N.checkArgNotNull(map, cs.map);
        checkNoNullOrEmptyValue(map);

        final Class<? extends List> valueType = map.isEmpty() ? ArrayList.class : map.values().iterator().next().getClass();
        Supplier<? extends List<E>> valueSupplier;

        if (valueType == ArrayList.class || valueType == LinkedList.class) {
            valueSupplier = valueTypeToSupplier(valueType);
        } else if (valueType.isAnonymousClass()) {
            valueSupplier = ArrayList::new;
        } else {
            try {
                final Supplier<? extends List<E>> candidate = valueTypeToSupplier(valueType);
                final List<E> probe = candidate.get();
                // As in SetMultimap.wrap: a probe class that cannot add (e.g. a read-only AbstractList subclass with a
                // no-arg constructor) would fail on the first put for a new key, so fall back to ArrayList for it too.
                valueSupplier = probe != null && probe.isEmpty() && supportsAdd(probe) ? candidate : ArrayList::new;
            } catch (final RuntimeException ex) {
                // Some legitimate List implementations (Arrays.asList/subList/wrapper views/anonymous or
                // uninstantiable member classes) cannot create empty instances. They are still valid existing
                // values in a wrapped map; use ArrayList only for value collections created for new keys.
                valueSupplier = ArrayList::new;
            }
        }

        return new ListMultimap<>(map, valueSupplier);
    }

    // probe: a new, empty, throwaway instance of the candidate value class; it may be modified here.
    @SuppressWarnings("unchecked")
    private static boolean supportsAdd(final List<?> probe) {
        final Class<?> listClass = probe.getClass();

        try {
            final Class<?> addDeclarer = listClass.getMethod("add", Object.class).getDeclaringClass();

            if (addDeclarer != java.util.AbstractCollection.class && addDeclarer != java.util.AbstractList.class) {
                return true;
            }

            if (addDeclarer != java.util.AbstractList.class) {
                return false;
            }

            // AbstractList.add(E) delegates to add(int, E), which throws UnsupportedOperationException unless overridden.
            final Class<?> addAtDeclarer = listClass.getMethod("add", int.class, Object.class).getDeclaringClass();

            if (addAtDeclarer == java.util.AbstractList.class) {
                return false;
            }

            // Fixes a read-only AbstractSequentialList subclass being kept as the value type: its inherited add(int, E)
            // adds through listIterator(index).add(e), so whether it can add depends on the subclass's iterator, which
            // reflection cannot tell. Ask the throwaway probe instead; only UnsupportedOperationException - what the
            // first put for a new key would throw - means "cannot add". Any other exception (e.g. a null-hostile list
            // rejecting the null probe element) still counts as add support. Lists that override add(int, E) themselves,
            // such as LinkedList, are not probed.
            if (addAtDeclarer == java.util.AbstractSequentialList.class) {
                try {
                    ((List<Object>) probe).listIterator(0).add(null);
                } catch (final UnsupportedOperationException ex) {
                    return false;
                } catch (final RuntimeException ex) {
                    return true;
                }
            }

            return true;
        } catch (final NoSuchMethodException ex) {
            return false;
        }
    }

    /**
     * Wraps the provided map into a ListMultimap with a custom list supplier. Changes to the specified map will be reflected in the ListMultimap and vice versa.
     *
     * <p>This method creates a view of the provided map as a ListMultimap with a custom value supplier.
     * Any modifications made to the returned ListMultimap will be reflected in the underlying map and vice versa.
     * The value supplier is used to create new list instances when adding entries to new keys. Like {@link #wrap(Map)},
     * the map must not contain {@code null} or empty list values; an empty map (i.e. one with no entries) is allowed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, List<Integer>> map = new HashMap<>();
     * map.put("a", new LinkedList<>(Arrays.asList(1, 2)));
     * ListMultimap<String, Integer> mm = ListMultimap.wrap(map, LinkedList::new);
     * mm.put("b", 3);  // new keys use the supplier-created LinkedList
     * mm.get("b");     // returns [3]
     * map.get("b");    // returns [3] (a LinkedList, written through)
     *
     * // an empty map (no entries) is allowed
     * ListMultimap<String, Integer> mm2 =
     *     ListMultimap.wrap(new HashMap<String, List<Integer>>(), ArrayList::new);
     * mm2.isEmpty();        // returns true
     * }</pre>
     *
     * <p><b>WARNING:</b> each key of {@code map} must map to its own list - never the same list instance as
     * another key, nor a view of another key's list (for example {@code subList} or {@code Collections.unmodifiableList(list)}).
     * Sharing is not detected and is not supported, also when it is introduced later through the wrapped
     * map; see the {@link Multimap} class javadoc. {@code valueSupplier} must likewise return a new, empty list
     * on every call.</p>
     *
     * @param <K> the type of the keys in the map
     * @param <E> the type of the elements in the list
     * @param <V> the type of the list
     * @param map The map to be wrapped into a ListMultimap, must not be {@code null}
     * @param valueSupplier the supplier that creates a new list for each newly added key; must not be {@code null}
     * @return a new instance of ListMultimap backed by the provided map
     * @throws IllegalArgumentException if {@code map} or {@code valueSupplier} is {@code null}, or if any value in
     *         the map is {@code null} or an empty list.
     * @see #wrap(Map)
     */
    @SuppressWarnings("unchecked")
    @Beta
    public static <K, E, V extends List<E>> ListMultimap<K, E> wrap(final Map<K, V> map, final Supplier<? extends V> valueSupplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(map, cs.map);
        checkNoNullOrEmptyValue(map);
        N.checkArgNotNull(valueSupplier, cs.valueSupplier);

        return new ListMultimap<>((Map<K, List<E>>) map, valueSupplier);
    }

    /**
     * Returns the first value for the given key, or {@code null} if no value is found.
     *
     * <p>This method returns the first element from the list associated with the specified key.
     * It is O(1) for the default {@link ArrayList} value lists; the exact complexity depends on
     * the custom list implementation, if any. If the key is not present or the list is empty,
     * {@code null} is returned.</p>
     *
     * <p><b>A {@code null} result is ambiguous:</b> it means the key is absent, <i>or</i> its list is empty,
     * <i>or</i> its first element is itself {@code null}. Use {@link #containsKey(Object)} or
     * {@link #get(Object)} when the three cases must be told apart.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = ListMultimap.of("a", 1);
     * multimap.put("a", 2);
     * multimap.getFirst("a");  // returns 1
     * multimap.getFirst("b");  // returns null (absent key)
     *
     * ListMultimap<String, Integer> withNull = N.newListMultimap();
     * withNull.put("n", null);
     * withNull.getFirst("n");   // returns null (present key whose first value is null)
     * }</pre>
     *
     * @param key the key whose associated value is to be returned
     * @return the first value associated with the specified key, or {@code null} if the key has no associated
     *         values or its first value is {@code null}
     * @see #getFirstOrDefault(Object, Object)
     */
    public E getFirst(final Object key) {
        //noinspection SuspiciousMethodCalls
        final List<E> values = backingMap.get(key);

        return N.isEmpty(values) ? null : values.get(0);
    }

    /**
     * Returns the first value for the given key, or {@code defaultValue} if no value is found.
     *
     * <p>This method returns the first element from the list associated with the specified key.
     * It is O(1) for the default {@link ArrayList} value lists; the exact complexity depends on
     * the custom list implementation, if any. If the key is not present or the list is empty,
     * the provided default value is returned instead.</p>
     *
     * <p>The default applies only when the key has <i>no</i> values. As with
     * {@link java.util.Map#getOrDefault(Object, Object)}, a key that is present with a {@code null} first
     * value yields {@code null}, not {@code defaultValue} - a stored {@code null} is a value, not an
     * absence.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = ListMultimap.of("a", 1);
     * multimap.getFirstOrDefault("a", 99);  // returns 1
     * multimap.getFirstOrDefault("b", 99);  // returns 99 (absent key)
     *
     * ListMultimap<String, Integer> withNull = N.newListMultimap();
     * withNull.put("n", null);
     * withNull.getFirstOrDefault("n", 99);   // returns null, NOT 99 (the stored first value is null)
     * }</pre>
     *
     * @param key the key whose associated value is to be returned
     * @param defaultValue the default value to return if the key has no associated values
     * @return the first value associated with the specified key (which may itself be {@code null}), or
     *         {@code defaultValue} if the key has no associated values
     * @see #getFirst(Object)
     */
    public E getFirstOrDefault(final Object key, final E defaultValue) {
        //noinspection SuspiciousMethodCalls
        final List<E> values = backingMap.get(key);

        return N.isEmpty(values) ? defaultValue : values.get(0);
    }

    /**
     * Inverts the ListMultimap, swapping keys with values.
     *
     * <p>The verb <i>invert</i> denotes a copy-producing transformation: the returned
     * {@code ListMultimap} is independent of this one. In contrast, {@link BiMap#inverse()}
     * returns a live view backed by the same mappings.</p>
     *
     * <p>This method creates a new ListMultimap where each value from the original multimap becomes a key,
     * and the associated original key becomes a value in the new multimap. If multiple keys in the original
     * multimap share the same value, that value will be associated with multiple keys in the inverted multimap.
     * Values within each original list are processed in list order. Original keys are processed in the backing
     * map's iteration order, which is unspecified for an unordered map such as {@link HashMap}. The inverted value
     * lists are new {@link ArrayList} instances; a custom value-list supplier from this multimap is not reused,
     * because it may enforce the original value type rather than the inverted value type.</p>
     *
     * <p>The returned multimap's backing map is a {@link HashMap} when this multimap's backing map is exactly a
     * {@code HashMap}, and otherwise a {@link java.util.LinkedHashMap} that preserves this multimap's encounter
     * order. The original backing class - sorted, identity, concurrent, weak or custom - is never mirrored,
     * because its key handling (a comparator, reference equivalence, thread safety, weak keys) applies to the
     * original keys, not to the inverted ones: a sorted multimap does <i>not</i> invert into a sorted one, and a
     * {@link java.util.concurrent.ConcurrentHashMap}-backed one does <i>not</i> invert into a concurrent one -
     * unlike {@link #copy()}, which reuses this multimap's map supplier, or the kind of its backing map when it
     * has no map supplier. Nor is a {@link BiMap}, whose
     * value-uniqueness would reject two inverted keys with equal value lists.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> mm = N.newLinkedListMultimap();
     * mm.put("a", 1);
     * mm.put("a", 2);
     * mm.put("b", 1);
     * ListMultimap<Integer, String> inverted = mm.invert();
     * inverted.get(1);  // returns ["a", "b"] (keys that mapped to 1)
     * inverted.get(2);  // returns ["a"]
     * inverted.get(9);  // returns null (absent key)
     *
     * // inverting an empty multimap yields an empty multimap
     * ListMultimap<String, Integer> empty = N.newListMultimap();
     * empty.invert().isEmpty();   // returns true
     * }</pre>
     *
     * @return a new instance of ListMultimap where the original keys are now values and the original values are now keys
     * @see #copy()
     * @see #toImmutableMap()
     */
    public ListMultimap<E, K> invert() {
        // A BiMap backing map is not mirrored (as in fromMap): the inverted multimap's backing-map values are the
        // new key lists, and a BiMap rejects a second inverted key whose list is equal (e.g. [a] for values 1 and 2).
        //noinspection rawtypes
        final ListMultimap<E, K> result = new ListMultimap<>(
                backingMap instanceof BiMap ? N.newLinkedHashMap(backingMap.size()) : Maps.newOrderingMap(backingMap), ArrayList::new);

        if (!backingMap.isEmpty()) {
            for (final Map.Entry<K, List<E>> entry : backingMap.entrySet()) {
                final List<E> c = entry.getValue();

                if (N.notEmpty(c)) {
                    for (final E e : c) {
                        result.put(e, entry.getKey());
                    }
                }
            }
        }

        return result;
    }

    /**
     * Returns a new ListMultimap and copies all key-value pairs from this ListMultimap to the new one.
     *
     * <p>This method creates a copy of the ListMultimap, including all keys and their associated values.
     * The value lists are newly created, but the value elements themselves are shared by reference (shallow copy).
     * The new ListMultimap uses the same value supplier as the original, and the same map supplier when this
     * multimap was created with one. A multimap built over an existing map (by {@link #wrap(Map)},
     * {@link #fromMap(Map)} or {@code of(..)}, for example) has no map supplier; its copy gets a compatible
     * empty map of the same kind, with the same fallbacks as {@link #fromMap(Map)} (including falling back to
     * {@link java.util.LinkedHashMap} for a wrapped {@link BiMap} or a runtime map type that cannot be
     * instantiated).</p>
     *
     * <p>Every key of this ListMultimap appears in the copy, including a key whose value list is empty
     * (which normal mutators never leave behind, but a caller can create by emptying a list obtained from
     * {@link #get(Object)}), so such a key never makes {@code copy().equals(this)} false.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> original = ListMultimap.of("a", 1, "b", 2);
     * ListMultimap<String, Integer> copy = original.copy();
     * copy.get("a");      // returns [1]
     * copy.put("c", 3);   // mutating the copy does not affect the original
     * copy.get("c");      // returns [3]
     * original.get("c");  // returns null (absent key; original unchanged)
     * }</pre>
     *
     * @return a new ListMultimap containing all the key-value pairs of this ListMultimap
     * @throws IllegalArgumentException if the map supplier returns a non-empty map or this multimap's own backing map,
     *         a stored value list is {@code null}, or the value supplier returns a non-empty list or a list already in use
     *         (by this multimap or by an earlier key of the copy)
     * @throws NullPointerException if the map supplier or the value supplier returns {@code null}
     * @throws UnsupportedOperationException if a supplied map or list does not support the mutations needed to copy entries
     * @see #invert()
     * @see #toImmutableMap()
     */
    @Override
    public ListMultimap<K, E> copy() throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        // Mirror BiMap as LinkedHashMap when no explicit mapSupplier was supplied: BiMap enforces value uniqueness
        // only on put, so two keys whose value lists later became equal or empty would make a BiMap copy fail.
        final ListMultimap<K, E> copy = mapSupplier == null
                ? new ListMultimap<>(backingMap instanceof BiMap ? N.newLinkedHashMap(backingMap.size()) : Maps.newTargetMap(backingMap), valueSupplier)
                : new ListMultimap<>(mapSupplier, valueSupplier);

        copyInto(copy);

        return copy;
    }

    /**
     * Converts the current ListMultimap into an ImmutableMap.
     *
     * <p>Each key-value pair in the ListMultimap is transformed into a key-ImmutableList pair in the ImmutableMap.
     * The ImmutableList contains all the values associated with the key in the ListMultimap.
     * The returned ImmutableMap cannot be modified after creation, and attempts to modify it will throw UnsupportedOperationException.
     * If the backing map maintains a defined iteration order (e.g., LinkedHashMap or TreeMap), that
     * order is preserved in the returned map. A {@link BiMap} backing map is not mirrored (the result uses a
     * {@code LinkedHashMap}), because two keys' value lists can become equal after the keys were added, which a
     * {@code BiMap} would reject.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> mm = ListMultimap.of("a", 1, "a", 2, "b", 3);
     * ImmutableMap<String, ImmutableList<Integer>> immutable = mm.toImmutableMap();
     * immutable.get("a");                       // returns ImmutableList [1, 2]
     * immutable.get("b");                       // returns ImmutableList [3]
     * immutable.get("x");                       // returns null (absent key)
     * immutable.put("c", ImmutableList.of(9));  // throws UnsupportedOperationException (immutable)
     * }</pre>
     *
     * @return an ImmutableMap where each key is associated with an ImmutableList of values from the original ListMultimap
     * @throws IllegalArgumentException if a stored value list is {@code null}
     * @see #toImmutableMap(IntFunction)
     * @see #copy()
     */
    public ImmutableMap<K, ImmutableList<E>> toImmutableMap() throws IllegalArgumentException {
        // A BiMap checks value uniqueness only when a key is added: lists later made equal in place (a=[1] and b=[1]
        // after putValues("a", [1, 3]), put("b", 1), removeEntry("a", 3)) would make a BiMap copy throw.
        final Map<K, ImmutableList<E>> map = backingMap instanceof BiMap ? N.newLinkedHashMap(backingMap.size()) : Maps.newTargetMap(backingMap);

        for (final Map.Entry<K, List<E>> entry : backingMap.entrySet()) {
            // Bug fix: a null value collection (possible only in a corrupted backing map) used to be copied as an empty
            // immutable collection, silently dropping the corruption; it is now rejected with IllegalArgumentException.
            final List<E> source = N.checkArgNotNull(entry.getValue(), "the backing map contains a null value collection");
            map.put(entry.getKey(), ImmutableList.copyOf(source));
        }

        return ImmutableMap.wrap(map);
    }

    /**
     * Converts the current ListMultimap into an ImmutableMap using a provided map supplier.
     *
     * <p>Each key-value pair in the ListMultimap is transformed into a key-ImmutableList pair in the ImmutableMap.
     * The ImmutableList contains all the values associated with the key in the ListMultimap.
     * This method allows control over the underlying map implementation used for the ImmutableMap, enabling
     * customization of characteristics like ordering, capacity, or load factor.
     * The supplier must return a non-null map that is dedicated to the returned immutable view. Existing entries
     * in that map are retained unless replaced by a key from this multimap. Because the supplied map becomes the
     * view's backing storage, mutating it through a separately retained reference would be reflected in the
     * returned object.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> mm = ListMultimap.of("a", 1, "a", 2, "b", 3);
     * // use LinkedHashMap to preserve insertion order in the result
     * ImmutableMap<String, ImmutableList<Integer>> immutable =
     *     mm.toImmutableMap(LinkedHashMap::new);
     * immutable.get("a");  // returns ImmutableList [1, 2]
     * immutable.get("b");  // returns ImmutableList [3]
     * immutable.get("x");  // returns null (absent key)
     *
     * // the supplier receives the number of keys; build a sized HashMap
     * ImmutableMap<String, ImmutableList<Integer>> sized =
     *     mm.toImmutableMap(size -> new HashMap<>(size * 2));   // size == 2 (number of keys)
     * }</pre>
     *
     * @param mapSupplier the supplier function that provides a non-null {@link Map} instance; the integer argument passed to it is
     *                    the number of keys in this multimap (i.e., {@code backingMap.size()})
     * @return an ImmutableMap where each key is associated with an ImmutableList of values from the original ListMultimap
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or a stored value list is {@code null}
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}, or a stored key is {@code null} and the
     *         supplied map rejects null-key insertion
     * @throws ClassCastException if a stored key cannot be compared or inserted into the supplied map
     * @throws UnsupportedOperationException if entries are copied and the supplied map does not support insertion
     * @see #toImmutableMap()
     */
    public ImmutableMap<K, ImmutableList<E>> toImmutableMap(final IntFunction<? extends Map<K, ImmutableList<E>>> mapSupplier)
            throws IllegalArgumentException, NullPointerException, ClassCastException, UnsupportedOperationException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        final Map<K, ImmutableList<E>> map = N.requireNonNull(mapSupplier.apply(backingMap.size()), "mapSupplier returned null");

        for (final Map.Entry<K, List<E>> entry : backingMap.entrySet()) {
            // Bug fix: a null value collection (possible only in a corrupted backing map) used to be copied as an empty
            // immutable collection, silently dropping the corruption; it is now rejected with IllegalArgumentException.
            final List<E> source = N.checkArgNotNull(entry.getValue(), "the backing map contains a null value collection");
            map.put(entry.getKey(), ImmutableList.copyOf(source));
        }

        return ImmutableMap.wrap(map);
    }
}
