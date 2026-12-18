/*
 * Copyright (C) 2016 HaiYang Li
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

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import com.landawn.abacus.annotation.Beta;

/**
 * An immutable implementation of the {@link Map} interface.
 * Its mappings cannot be modified through the {@code ImmutableMap} API.
 * All mutating operations ({@code put}, {@code remove}, {@code clear}, etc.) throw {@link UnsupportedOperationException}.
 *
 * <p>Instances created via {@link #wrap(Map)} are read-only live views: changes made directly to the
 * supplied backing map remain visible. Wrapping does not add synchronization, so concurrent access has
 * the same safety requirements as the backing map. Use {@link #copyOf(Map)} for independent storage.</p>
 *
 * <p>This class provides several static factory methods for creating instances:</p>
 * <ul>
 * <li>{@link #empty()} - returns an empty immutable map</li>
 * <li>{@link #of(Object, Object)} (and arity-overloads up to ten key-value pairs) - creates maps with specific key-value pairs</li>
 * <li>{@link #copyOf(Map)} - creates a defensive copy from another map</li>
 * <li>{@link #wrap(Map)} - wraps an existing map (changes to the underlying map will be reflected)</li>
 * <li>{@link #builder()} - provides a builder for constructing immutable maps</li>
 * </ul>
 *
 * <p>{@link #copyOf(Map)} preserves the source map's entry iteration order, and the {@code of(...)}
 * factories and {@link #builder()} preserve the order in which the entries were supplied.</p>
 *
 * <p><b>Note:</b> unlike {@link Map#of(Object, Object)}, which throws {@link IllegalArgumentException} on
 * duplicate keys, the {@code of(...)} factory methods here accept duplicate keys and keep the last value
 * supplied for each key (last-value-wins).</p>
 *
 * <p><b>Note:</b> also unlike {@link Map#of(Object, Object)}, {@code null} keys and {@code null} values are
 * permitted by the {@code of(...)} factories, by {@link #copyOf(Map)} and by the default
 * {@link #builder()}. A builder created by {@link #builder(Map)} retains that map's restrictions.
 * {@link #get(Object)} returning {@code null} is therefore not proof that a key is absent;
 * use {@link #containsKey(Object)} to tell the two apart. (The sorted subtype and the separate
 * bidirectional map are stricter: {@link ImmutableSortedMap} rejects a {@code null} key under natural
 * ordering, and {@link ImmutableBiMap} - which is not an {@code ImmutableMap} - rejects {@code null} keys and
 * values outright.)</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create an immutable map with specific entries
 * ImmutableMap<String, Integer> map = ImmutableMap.of(
 *     "one", 1,
 *     "two", 2,
 *     "three", 3
 * );
 *
 * // Create from a builder
 * ImmutableMap<String, String> built = ImmutableMap.<String, String>builder()
 *     .put("key1", "value1")
 *     .put("key2", "value2")
 *     .build();
 * }</pre>
 *
 * @param <K> the type of keys maintained by this map
 * @param <V> the type of mapped values
 * @see Map
 * @see Immutable
 */
@com.landawn.abacus.annotation.Immutable
@SuppressWarnings("java:S2160")
public class ImmutableMap<K, V> extends AbstractImmutableMap<K, V> {

    // Collections.emptyMap()'s view spliterators report only SIZED|SUBSIZED, dropping the DISTINCT that
    // Set.spliterator() promises for keySet()/entrySet() and the ORDERED that every ImmutableMap built by
    // of(...)/copyOf(...)/a no-argument builder() reports - they all back onto a LinkedHashMap, whereas a
    // wrap(aHashMap) view reports no ORDERED at all; an operator that intersects characteristics
    // (Stream.concat) then yields an unordered stream, making a later findFirst() on a parallel stream
    // non-deterministic. A second, deliberate consequence: an unmodifiable LinkedHashMap also makes every
    // mutator on this singleton's keySet()/values()/entrySet() throw UnsupportedOperationException, as
    // AbstractImmutableMap.keySet()/values()/entrySet() already promise and every non-empty ImmutableMap
    // already did - Collections.emptyMap()'s views silently no-op'd or answered false instead. Both halves
    // are pinned by ImmutableMapTest; do NOT "simplify" this to Map.of() either: its get(null) and
    // containsKey(null) throw NullPointerException, which this empty map must not.
    @SuppressWarnings("rawtypes")
    private static final ImmutableMap EMPTY = new ImmutableMap(Collections.unmodifiableMap(new LinkedHashMap<>(0)), true, true);

    // The superclass keeps an unmodifiable facade. Keep the borrowed map's identity private so a
    // builder can recognize a view over its own storage without walking or copying the entries.
    private final Map<? extends K, ? extends V> borrowedBacking;

    /**
     * Constructs an immutable view over the supplied backing map.
     *
     * @param map the backing map
     * @throws NullPointerException if {@code map} is {@code null}
     */
    ImmutableMap(final Map<? extends K, ? extends V> map) throws NullPointerException {
        this(map, false, false);
    }

    /**
     * Constructs an immutable view over the supplied backing map.
     *
     * @param map the backing map
     * @param isUnmodifiable {@code true} if {@code map} is already an unmodifiable view
     * @param ownsBacking {@code true} only if no other modifiable reference to {@code map} survives this call
     * @throws NullPointerException if {@code map} is {@code null}
     */
    ImmutableMap(final Map<? extends K, ? extends V> map, final boolean isUnmodifiable, final boolean ownsBacking) throws NullPointerException {
        super(map, isUnmodifiable, ownsBacking);
        borrowedBacking = ownsBacking ? null : map;
    }

    /**
     * Returns an empty ImmutableMap. This method always returns the same cached instance,
     * making it memory efficient for representing empty maps.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, Integer> emptyMap = ImmutableMap.empty();
     * System.out.println(emptyMap.size());   // returns 0
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @return an empty {@code ImmutableMap} instance.
     */
    public static <K, V> ImmutableMap<K, V> empty() {
        return EMPTY;
    }

    /**
     * Returns an ImmutableMap containing a single key-value mapping.
     * The returned map is immutable and will have a size of 1.
     * The iteration order is guaranteed to match the order of insertion.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, Integer> singleEntry = ImmutableMap.of("count", 42);
     * System.out.println(singleEntry.get("count"));   // returns 42
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @param k1 the first key.
     * @param v1 the first value.
     * @return an ImmutableMap containing only the specified key-value pair.
     */
    public static <K, V> ImmutableMap<K, V> of(final K k1, final V v1) {
        final Map<K, V> map = N.newLinkedHashMap(1);
        map.put(k1, v1);
        return new ImmutableMap<>(map, false, true);
    }

    /**
     * Returns an ImmutableMap containing up to two key-value mappings.
     * The returned map is immutable and will have a size of 2 (or fewer if duplicate keys are supplied).
     * The iteration order is guaranteed to match the order of insertion.
     * If the same key is provided more than once, the later value overwrites the earlier one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, String> map = ImmutableMap.of(
     *     "first", "John",
     *     "last", "Doe"
     * );
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @param k1 the first key.
     * @param v1 the first value.
     * @param k2 the second key.
     * @param v2 the second value.
     * @return an ImmutableMap containing the specified key-value pairs.
     */
    public static <K, V> ImmutableMap<K, V> of(final K k1, final V v1, final K k2, final V v2) {
        final Map<K, V> map = N.newLinkedHashMap(2);
        map.put(k1, v1);
        map.put(k2, v2);
        return new ImmutableMap<>(map, false, true);
    }

    /**
     * Returns an ImmutableMap containing up to three key-value mappings.
     * The returned map is immutable and will have a size of 3 (or fewer if duplicate keys are supplied).
     * The iteration order is guaranteed to match the order of insertion.
     * If duplicate keys are provided, the later value overwrites the earlier one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, Integer> scores = ImmutableMap.of(
     *     "Alice", 95,
     *     "Bob", 87,
     *     "Charlie", 92
     * );
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @param k1 the first key.
     * @param v1 the first value.
     * @param k2 the second key.
     * @param v2 the second value.
     * @param k3 the third key.
     * @param v3 the third value.
     * @return an ImmutableMap containing the specified key-value pairs.
     */
    public static <K, V> ImmutableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3) {
        final Map<K, V> map = N.newLinkedHashMap(3);
        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        return new ImmutableMap<>(map, false, true);
    }

    /**
     * Returns an ImmutableMap containing up to four key-value mappings.
     * The returned map is immutable and will have a size of 4 (or fewer if duplicate keys are supplied).
     * The iteration order is guaranteed to match the order of insertion.
     * If duplicate keys are provided, the later value overwrites the earlier one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, Integer> quarters = ImmutableMap.of(
     *     "Q1", 1, "Q2", 2, "Q3", 3, "Q4", 4
     * );
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @param k1 the first key.
     * @param v1 the first value.
     * @param k2 the second key.
     * @param v2 the second value.
     * @param k3 the third key.
     * @param v3 the third value.
     * @param k4 the fourth key.
     * @param v4 the fourth value.
     * @return an ImmutableMap containing the specified key-value pairs.
     */
    public static <K, V> ImmutableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3, final K k4, final V v4) {
        final Map<K, V> map = N.newLinkedHashMap(4);
        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        return new ImmutableMap<>(map, false, true);
    }

    /**
     * Returns an ImmutableMap containing up to five key-value mappings.
     * The returned map is immutable and will have a size of 5 (or fewer if duplicate keys are supplied).
     * The iteration order is guaranteed to match the order of insertion.
     * If duplicate keys are provided, the later value overwrites the earlier one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, String> weekdays = ImmutableMap.of(
     *     "Mon", "Monday", "Tue", "Tuesday", "Wed", "Wednesday",
     *     "Thu", "Thursday", "Fri", "Friday"
     * );
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @param k1 the first key.
     * @param v1 the first value.
     * @param k2 the second key.
     * @param v2 the second value.
     * @param k3 the third key.
     * @param v3 the third value.
     * @param k4 the fourth key.
     * @param v4 the fourth value.
     * @param k5 the fifth key.
     * @param v5 the fifth value.
     * @return an ImmutableMap containing the specified key-value pairs.
     */
    public static <K, V> ImmutableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3, final K k4, final V v4, final K k5,
            final V v5) {
        final Map<K, V> map = N.newLinkedHashMap(5);
        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        return new ImmutableMap<>(map, false, true);
    }

    /**
     * Returns an ImmutableMap containing up to six key-value mappings.
     * The returned map is immutable and will have a size of 6 (or fewer if duplicate keys are supplied).
     * The iteration order is guaranteed to match the order of insertion.
     * If duplicate keys are provided, the later value overwrites the earlier one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<Integer, String> numbers = ImmutableMap.of(
     *     1, "one", 2, "two", 3, "three",
     *     4, "four", 5, "five", 6, "six"
     * );
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @param k1 the first key.
     * @param v1 the first value.
     * @param k2 the second key.
     * @param v2 the second value.
     * @param k3 the third key.
     * @param v3 the third value.
     * @param k4 the fourth key.
     * @param v4 the fourth value.
     * @param k5 the fifth key.
     * @param v5 the fifth value.
     * @param k6 the sixth key.
     * @param v6 the sixth value.
     * @return an ImmutableMap containing the specified key-value pairs.
     */
    public static <K, V> ImmutableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3, final K k4, final V v4, final K k5,
            final V v5, final K k6, final V v6) {
        final Map<K, V> map = N.newLinkedHashMap(6);
        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);
        return new ImmutableMap<>(map, false, true);
    }

    /**
     * Returns an ImmutableMap containing up to seven key-value mappings.
     * The returned map is immutable and will have a size of 7 (or fewer if duplicate keys are supplied).
     * The iteration order is guaranteed to match the order of insertion.
     * If duplicate keys are provided, the later value overwrites the earlier one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, String> weekDays = ImmutableMap.of(
     *     "Mon", "Monday", "Tue", "Tuesday", "Wed", "Wednesday",
     *     "Thu", "Thursday", "Fri", "Friday", "Sat", "Saturday",
     *     "Sun", "Sunday"
     * );
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @param k1 the first key.
     * @param v1 the first value.
     * @param k2 the second key.
     * @param v2 the second value.
     * @param k3 the third key.
     * @param v3 the third value.
     * @param k4 the fourth key.
     * @param v4 the fourth value.
     * @param k5 the fifth key.
     * @param v5 the fifth value.
     * @param k6 the sixth key.
     * @param v6 the sixth value.
     * @param k7 the seventh key.
     * @param v7 the seventh value.
     * @return an ImmutableMap containing the specified key-value pairs.
     */
    public static <K, V> ImmutableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3, final K k4, final V v4, final K k5,
            final V v5, final K k6, final V v6, final K k7, final V v7) {
        final Map<K, V> map = N.newLinkedHashMap(7);
        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);
        map.put(k7, v7);
        return new ImmutableMap<>(map, false, true);
    }

    /**
     * Returns an ImmutableMap containing up to eight key-value mappings.
     * The returned map is immutable and will have a size of 8 (or fewer if duplicate keys are supplied).
     * The iteration order is guaranteed to match the order of insertion.
     * If duplicate keys are provided, the later value overwrites the earlier one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, Double> constants = ImmutableMap.of(
     *     "pi", 3.14159, "e", 2.71828, "phi", 1.61803, "sqrt2", 1.41421,
     *     "sqrt3", 1.73205, "sqrt5", 2.23607, "ln2", 0.69315, "ln10", 2.30259
     * );
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @param k1 the first key.
     * @param v1 the first value.
     * @param k2 the second key.
     * @param v2 the second value.
     * @param k3 the third key.
     * @param v3 the third value.
     * @param k4 the fourth key.
     * @param v4 the fourth value.
     * @param k5 the fifth key.
     * @param v5 the fifth value.
     * @param k6 the sixth key.
     * @param v6 the sixth value.
     * @param k7 the seventh key.
     * @param v7 the seventh value.
     * @param k8 the eighth key.
     * @param v8 the eighth value.
     * @return an ImmutableMap containing the specified key-value pairs.
     */
    public static <K, V> ImmutableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3, final K k4, final V v4, final K k5,
            final V v5, final K k6, final V v6, final K k7, final V v7, final K k8, final V v8) {
        final Map<K, V> map = N.newLinkedHashMap(8);
        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);
        map.put(k7, v7);
        map.put(k8, v8);
        return new ImmutableMap<>(map, false, true);
    }

    /**
     * Returns an ImmutableMap containing up to nine key-value mappings.
     * The returned map is immutable and will have a size of 9 (or fewer if duplicate keys are supplied).
     * The iteration order is guaranteed to match the order of insertion.
     * If duplicate keys are provided, the later value overwrites the earlier one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<Integer, String> digits = ImmutableMap.of(
     *     1, "one", 2, "two", 3, "three", 4, "four", 5, "five",
     *     6, "six", 7, "seven", 8, "eight", 9, "nine"
     * );
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @param k1 the first key.
     * @param v1 the first value.
     * @param k2 the second key.
     * @param v2 the second value.
     * @param k3 the third key.
     * @param v3 the third value.
     * @param k4 the fourth key.
     * @param v4 the fourth value.
     * @param k5 the fifth key.
     * @param v5 the fifth value.
     * @param k6 the sixth key.
     * @param v6 the sixth value.
     * @param k7 the seventh key.
     * @param v7 the seventh value.
     * @param k8 the eighth key.
     * @param v8 the eighth value.
     * @param k9 the ninth key.
     * @param v9 the ninth value.
     * @return an ImmutableMap containing the specified key-value pairs.
     */
    public static <K, V> ImmutableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3, final K k4, final V v4, final K k5,
            final V v5, final K k6, final V v6, final K k7, final V v7, final K k8, final V v8, final K k9, final V v9) {
        final Map<K, V> map = N.newLinkedHashMap(9);
        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);
        map.put(k7, v7);
        map.put(k8, v8);
        map.put(k9, v9);
        return new ImmutableMap<>(map, false, true);
    }

    /**
     * Returns an ImmutableMap containing up to ten key-value mappings.
     * The returned map is immutable and will have a size of 10 (or fewer if duplicate keys are supplied).
     * The iteration order is guaranteed to match the order of insertion.
     * If duplicate keys are provided, the later value overwrites the earlier one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<Integer, String> digits = ImmutableMap.of(
     *     1, "one", 2, "two", 3, "three", 4, "four", 5, "five",
     *     6, "six", 7, "seven", 8, "eight", 9, "nine", 10, "ten"
     * );
     * }</pre>
     *
     * @param <K> the type of keys.
     * @param <V> the type of values.
     * @param k1 the first key.
     * @param v1 the first value.
     * @param k2 the second key.
     * @param v2 the second value.
     * @param k3 the third key.
     * @param v3 the third value.
     * @param k4 the fourth key.
     * @param v4 the fourth value.
     * @param k5 the fifth key.
     * @param v5 the fifth value.
     * @param k6 the sixth key.
     * @param v6 the sixth value.
     * @param k7 the seventh key.
     * @param v7 the seventh value.
     * @param k8 the eighth key.
     * @param v8 the eighth value.
     * @param k9 the ninth key.
     * @param v9 the ninth value.
     * @param k10 the tenth key.
     * @param v10 the tenth value.
     * @return an ImmutableMap containing the specified key-value pairs.
     */
    public static <K, V> ImmutableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3, final K k4, final V v4, final K k5,
            final V v5, final K k6, final V v6, final K k7, final V v7, final K k8, final V v8, final K k9, final V v9, final K k10, final V v10) {
        final Map<K, V> map = N.newLinkedHashMap(10);
        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);
        map.put(k7, v7);
        map.put(k8, v8);
        map.put(k9, v9);
        map.put(k10, v10);
        return new ImmutableMap<>(map, false, true);
    }

    /**
     * Returns an ImmutableMap containing all mappings from the provided map.
     * If the map is {@code null} or empty, an empty ImmutableMap is returned.
     * Otherwise, a new ImmutableMap is created with a defensive copy of the map's entries.
     *
     * <p>The source map's entry iteration order is always preserved, whatever the source's concrete type -
     * including an ordered source presented through a wrapper such as
     * {@code Collections.unmodifiableMap(aLinkedHashMap)}, whose concrete class reveals nothing about its
     * ordering.</p>
     *
     * <p><b>Note:</b> only the entries and their order are copied, never the source's key-comparison rule.
     * The copy is a {@link LinkedHashMap}, so its keys are compared with {@code equals}/{@code hashCode}. A
     * source that uses some other rule - a {@link java.util.SortedMap} with a {@link java.util.Comparator},
     * or an {@link java.util.IdentityHashMap} - therefore yields a copy that can answer
     * {@link #containsKey(Object)} and {@link #get(Object)} differently from the source. If several source
     * keys compare equal in the copy, the first such key keeps its position and the last value wins. Use
     * {@link ImmutableSortedMap#copyOf(Map)} to keep a comparator.</p>
     *
     * <p>The copy is skipped only when {@code map} is a <i>plain</i> {@code ImmutableMap} that already owns
     * its backing storage - that is, one produced by this class's own {@code of(...)}, {@code copyOf(...)},
     * {@link #empty()}, or a consumed no-argument {@link #builder()}. An {@code ImmutableMap} produced by
     * {@link #wrap(Map)} or {@link #builder(Map)} is a live view over storage its creator may still modify,
     * so it is copied like any other map; and a
     * subtype that compares keys by some other rule - {@link ImmutableSortedMap} or
     * {@link ImmutableNavigableMap} with a {@link java.util.Comparator} - is likewise copied, so that the
     * key-comparison rule stated above is dropped whatever the source's ownership.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> mutable = new HashMap<>();
     * mutable.put("a", 1);
     * mutable.put("b", 2);
     * ImmutableMap<String, Integer> immutable = ImmutableMap.copyOf(mutable);
     * mutable.put("c", 3);                   // Does not affect immutable
     * System.out.println(immutable.size());  // still prints 2
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param <V> the type of values in the map.
     * @param map the map whose mappings are to be placed in the {@code ImmutableMap}.
     * @return an {@code ImmutableMap} containing all mappings from the source map, in the source's entry
     *         iteration order; the same instance if it is already a plain {@code ImmutableMap} that owns its
     *         backing storage; or an empty instance if {@code map} is {@code null} or empty.
     * @see #wrap(Map)
     */
    public static <K, V> ImmutableMap<K, V> copyOf(final Map<? extends K, ? extends V> map) {
        // The exact class, not `instanceof`: ImmutableSortedMap (and through it ImmutableNavigableMap) is an
        // ImmutableMap, so an `instanceof` test would hand a comparator-keyed source straight back and silently
        // keep its key-comparison rule - exactly what the copy documented above is supposed to drop. Whether
        // get/containsKey answered by equals or by a comparator would then depend on the invisible ownsBacking
        // flag of the argument. ImmutableMap's own of(...)/copyOf(...)/empty() and consumed no-argument
        // builders produce the equals-keyed, order-preserving, owning instances a copy can be skipped for.
        if (map != null && map.getClass() == ImmutableMap.class && ((ImmutableMap<K, V>) map).ownsBacking) {
            return (ImmutableMap<K, V>) map;
        } else if (N.isEmpty(map)) {
            return empty();
        } else if (map.getClass() == ImmutableMap.class) {
            // The builder or caller still owns this map. Copy just the key and value references
            // from entries of an ordinary JDK backing, avoiding a read-only wrapper per entry.
            final Map<? extends K, ? extends V> source = ((ImmutableMap<? extends K, ? extends V>) map).borrowedBacking;

            if (source != null && (source.getClass() == HashMap.class || source.getClass() == LinkedHashMap.class)) {
                final Map<K, V> copy = LinkedHashMap.newLinkedHashMap(source.size());

                for (final Map.Entry<? extends K, ? extends V> entry : source.entrySet()) {
                    copy.put(entry.getKey(), entry.getValue());
                }

                return new ImmutableMap<>(copy, false, true);
            }
        }

        return new ImmutableMap<>(N.newLinkedHashMap(map), false, true);
    }

    /**
     * Wraps the provided map into an ImmutableMap without copying the entries.
     * If the provided map is already an ImmutableMap, it is returned directly.
     * If the map is {@code null}, an empty ImmutableMap is returned.
     *
     * <p><b>Warning:</b> This method does not create a defensive copy. Changes to the
     * underlying Map will be reflected in the returned ImmutableMap, which
     * violates the immutability contract. For a truly independent immutable copy, use
     * {@link #copyOf(Map)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> mutable = new HashMap<>();
     * mutable.put("a", 1);
     * ImmutableMap<String, Integer> wrapped = ImmutableMap.wrap(mutable);
     * mutable.put("b", 2);                 // This change IS visible in wrapped!
     * System.out.println(wrapped.size());  // prints 2
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param <V> the type of values in the map.
     * @param map the map to be wrapped into an {@code ImmutableMap}.
     * @return an {@code ImmutableMap} view backed by the provided map, or the same instance if it is already an {@code ImmutableMap}, or an empty instance if {@code map} is {@code null}.
     * @see #copyOf(Map)
     */
    @Beta
    public static <K, V> ImmutableMap<K, V> wrap(final Map<? extends K, ? extends V> map) {
        if (map instanceof ImmutableMap) {
            return (ImmutableMap<K, V>) map;
        } else if (map == null) {
            return empty();
        } else {
            return new ImmutableMap<>(map, false, false);
        }
    }

    /**
     * Creates a new Builder for constructing an ImmutableMap.
     * The builder allows adding key-value pairs one by one and then creating an immutable map.
     * This is useful when the number of entries is not known at compile time.
     * The builder uses a LinkedHashMap internally, so insertion order is preserved.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableMap<String, Integer> map = ImmutableMap.<String, Integer>builder()
     *     .put("one", 1)
     *     .put("two", 2)
     *     .put("three", 3)
     *     .build();
     * }</pre>
     *
     * <p>The builder uses its own private storage, so the map returned by {@link Builder#build()} is an
     * independent, stable value once the builder has been consumed.</p>
     *
     * @param <K> the type of keys to be maintained by the map.
     * @param <V> the type of mapped values.
     * @return a new Builder instance for creating an ImmutableMap.
     */
    public static <K, V> Builder<K, V> builder() {
        return new Builder<>();
    }

    /**
     * Creates a new Builder for constructing an ImmutableMap using the provided map as storage.
     * The builder will add entries to the provided map and then create an immutable view of it.
     * This allows reusing an existing map instance as the backing storage.
     * Note that the provided map should not be modified outside the builder after this call.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> backing = new LinkedHashMap<>();
     * ImmutableMap<String, Integer> map = ImmutableMap.builder(backing)
     *     .put("one", 1)
     *     .put("two", 2)
     *     .build();
     * }</pre>
     *
     * <p><b>Warning:</b> the caller keeps a reference to {@code backedMap}, so the map returned by
     * {@link Builder#build()} is a live view over storage the caller can still modify. It is treated as
     * such: {@link #copyOf(Map)} will copy it rather than return it unchanged. Use the no-arg
     * {@link #builder()} when an independent value is wanted.</p>
     *
     * @param <K> the type of keys to be maintained by the map.
     * @param <V> the type of mapped values.
     * @param backedMap the map to be used as the backing storage for the Builder.
     * @return a new Builder instance that will use the provided map.
     * @throws IllegalArgumentException if {@code backedMap} is {@code null}.
     */
    public static <K, V> Builder<K, V> builder(final Map<K, V> backedMap) throws IllegalArgumentException {
        N.checkArgNotNull(backedMap, cs.backedMap);

        return new Builder<>(backedMap);
    }

    /**
     * A builder for creating ImmutableMap instances.
     * The builder pattern allows for flexible construction of immutable maps,
     * especially useful when entries are added conditionally or in loops.
     *
     * <p>The builder is not thread-safe and should not be used concurrently
     * from multiple threads without external synchronization.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> otherMap = Map.of("three", 3);
     * ImmutableMap<String, Integer> map = ImmutableMap.<String, Integer>builder()
     *     .put("one", 1)
     *     .put("two", 2)
     *     .putAll(otherMap)
     *     .build();
     * }</pre>
     *
     * @param <K> the type of keys in the map being built.
     * @param <V> the type of values in the map being built.
     */
    public static final class Builder<K, V> extends ImmutableCollection.BuilderSupport {
        private final Map<K, V> map;

        /** Whether {@link #map} is the builder's own storage, unreachable to any caller. */
        private final boolean ownsStorage;

        Builder() {
            map = new LinkedHashMap<>();
            ownsStorage = true;
        }

        Builder(final Map<K, V> backedMap) {
            map = backedMap;
            ownsStorage = false;
        }

        /**
         * Associates the specified value with the specified key in the map being built.
         * If the map previously contained a mapping for the key, the old value is replaced.
         * The default builder permits null keys and values. A builder created by
         * {@link ImmutableMap#builder(Map)} retains the supplied map's restrictions.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * builder.put("key", "value")
         *        .put("another", "data");
         * }</pre>
         *
         * @param key the key with which the specified value is to be associated.
         * @param value the value to be associated with the specified key.
         * @return this builder instance for method chaining.
         * @throws IllegalStateException if this builder is already being modified or has been consumed by {@link #build()}.
         */
        public Builder<K, V> put(final K key, final V value) throws IllegalStateException {
            beginMutation();

            try {
                map.put(key, value);
            } finally {
                endMutation();
            }

            return this;
        }

        /**
         * Copies all of the mappings from the specified map to the map being built.
         * The effect of this call is equivalent to calling put(k, v) on this builder
         * for each mapping from key k to value v in the specified map.
         * A {@code null} or empty source, the builder's own backing map, or an {@link ImmutableMap}
         * directly wrapping that backing map has no effect. Other sources must remain unchanged
         * during the copy.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, Integer> existing = Map.of("a", 1, "b", 2);
         * builder.putAll(existing)
         *        .put("c", 3);
         * }</pre>
         *
         * @param m the map whose mappings are to be added, may be {@code null} or empty.
         * @return this builder instance for method chaining.
         * @throws IllegalStateException if this builder is already being modified or has been consumed by {@link #build()}.
         */
        public Builder<K, V> putAll(final Map<? extends K, ? extends V> m) throws IllegalStateException {
            beginMutation();

            try {
                // An access-ordered LinkedHashMap reorders keys on put, invalidating its own iterator.
                if (m != map && !(m instanceof ImmutableMap<?, ?> view && view.borrowedBacking == map) && N.notEmpty(m)) {
                    map.putAll(m);
                }
            } finally {
                endMutation();
            }

            return this;
        }

        /**
         * Builds and returns an ImmutableMap containing all entries added to this builder.
         * The returned map is backed by the builder's storage rather than by a copy, so this method
         * consumes the builder: any subsequent {@code put}/{@code putAll} call throws
         * {@link IllegalStateException}. {@code build()} itself may be called more than once and returns
         * an equal map each time.
         *
         * <p>The returned map is immutable and will throw UnsupportedOperationException
         * for any modification attempts. The iteration order depends on the type of map
         * used internally by the builder. When the builder was created by {@link ImmutableMap#builder()}
         * its storage is private and the result is an independent value; when it was created by
         * {@link ImmutableMap#builder(Map)} the caller can still modify the map it supplied, so the result
         * stays a live view and {@link ImmutableMap#copyOf(Map)} will copy it.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ImmutableMap<String, Integer> map = builder.build();
         * // builder.put("more", 1);   // throws IllegalStateException
         * }</pre>
         *
         * @return a new ImmutableMap containing all added entries.
         * @throws IllegalStateException if called while this builder is being modified.
         */
        public ImmutableMap<K, V> build() {
            markBuilt();

            return new ImmutableMap<>(map, false, ownsStorage);
        }
    }
}
