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

import java.util.Map;
import java.util.NavigableMap;
import java.util.SortedMap;
import java.util.TreeMap;

import com.landawn.abacus.annotation.Beta;

/**
 * An immutable implementation of the {@link NavigableMap} interface.
 * This class extends {@link ImmutableSortedMap} and provides additional navigation methods
 * for accessing entries based on their ordering.
 *
 * <p>A {@code NavigableMap} extends {@code SortedMap} with navigation methods returning the closest
 * matches for given search targets. Methods like {@link #lowerEntry}, {@link #floorEntry},
 * {@link #ceilingEntry}, and {@link #higherEntry} return Map.Entry objects associated
 * with keys respectively less than, less than or equal, greater than or equal, and
 * greater than a given key, returning {@code null} if there is no such key.</p>
 *
 * <p>All mutating operations throw {@link UnsupportedOperationException}. The map maintains
 * elements in sorted order according to their natural ordering or by a Comparator provided
 * at creation time. Instances created via {@code of(...)} or {@link #copyOf(Map)} own independent
 * backing storage, whereas {@link #wrap(NavigableMap)} creates a read-only live view whose contents
 * reflect subsequent mutations to the wrapped map.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
 *     1, "one", 2, "two", 3, "three", 4, "four"
 * );
 *
 * System.out.println(map.floorEntry(3));    // prints 3=three
 * System.out.println(map.higherKey(2));     // prints 3
 * System.out.println(map.descendingMap());  // prints {4=four, 3=three, 2=two, 1=one}
 * }</pre>
 *
 * <p>The natural-order {@code of(...)} factories require {@code K extends Comparable<? super K>}.
 * {@link #copyOf(Map)} and {@link #wrap(NavigableMap)} remain unbounded so a {@link java.util.Comparator}
 * can order keys that are not comparable. Because this class extends {@link ImmutableSortedMap} (and
 * therefore {@link ImmutableMap}), a call written as {@code ImmutableNavigableMap.of(nonComparableKey, value)}
 * whose result is not demanded as an {@code ImmutableNavigableMap} can still resolve to
 * {@link ImmutableMap#of(Object, Object)} and return an unsorted map.</p>
 *
 * @param <K> the key type
 * @param <V> the value type
 * @see ImmutableSortedMap
 * @see NavigableMap
 */
@com.landawn.abacus.annotation.Immutable
@SuppressWarnings("java:S2160")
public class ImmutableNavigableMap<K, V> extends ImmutableSortedMap<K, V> implements NavigableMap<K, V> {

    @SuppressWarnings("rawtypes")
    private static final ImmutableNavigableMap EMPTY = new ImmutableNavigableMap(N.emptyNavigableMap(), true);

    private final NavigableMap<K, V> navigableMap;

    /**
     * Constructs an {@code ImmutableNavigableMap} backed by the given navigable map.
     * The provided map is retained as live backing storage; external changes to it are
     * reflected in this read-only view. Use {@link #copyOf(Map)} for independent storage.
     *
     * @param navigableMap the navigable map to back this immutable map
     * @throws NullPointerException if {@code navigableMap} is {@code null}
     */
    ImmutableNavigableMap(final NavigableMap<? extends K, ? extends V> navigableMap) throws NullPointerException {
        this(navigableMap, false);
    }

    /**
     * Constructs an {@code ImmutableNavigableMap} backed by the given navigable map.
     *
     * @param navigableMap the navigable map to back this immutable map
     * @param ownsBacking {@code true} only if no other modifiable reference to {@code navigableMap}
     *        survives this call; see {@link AbstractImmutableMap#ownsBacking}.
     * @throws NullPointerException if {@code navigableMap} is {@code null}
     */
    ImmutableNavigableMap(final NavigableMap<? extends K, ? extends V> navigableMap, final boolean ownsBacking) throws NullPointerException {
        super(navigableMap, ownsBacking);
        this.navigableMap = (NavigableMap<K, V>) navigableMap;
    }

    /**
     * Returns an empty ImmutableNavigableMap. This method always returns the same cached instance,
     * making it memory efficient for representing empty navigable maps.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<String, Integer> emptyMap = ImmutableNavigableMap.empty();
     * System.out.println(emptyMap.size());   // prints 0
     * }</pre>
     *
     * @param <K> the type of the keys in the ImmutableNavigableMap
     * @param <V> the type of the values in the ImmutableNavigableMap
     * @return an empty ImmutableNavigableMap
     */
    public static <K, V> ImmutableNavigableMap<K, V> empty() {
        return EMPTY;
    }

    /**
     * Returns an ImmutableNavigableMap containing the provided key-value pair.
     * The key must implement Comparable to determine its natural ordering.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<String, Integer> map = ImmutableNavigableMap.of("count", 42);
     * System.out.println(map.firstKey());   // prints "count"
     * }</pre>
     *
     * @param <K> the key type; must extend {@code Comparable<? super K>}
     * @param <V> the type of the value in the ImmutableNavigableMap
     * @param k1 the key to be included in the ImmutableNavigableMap
     * @param v1 the value to be associated with the key
     * @return an ImmutableNavigableMap containing the provided key-value pair
     * @throws NullPointerException if {@code k1} is {@code null}
     * @throws ClassCastException if {@code k1} cannot be compared with itself in natural order
     */
    public static <K extends Comparable<? super K>, V> ImmutableNavigableMap<K, V> of(final K k1, final V v1) throws NullPointerException, ClassCastException {
        final NavigableMap<K, V> map = new TreeMap<>();

        map.put(k1, v1);

        return new ImmutableNavigableMap<>(map, true);
    }

    /**
     * Returns an ImmutableNavigableMap containing the provided key-value pairs.
     * The keys must implement Comparable to determine their natural ordering.
     * If duplicate keys are provided, the last value for a key wins.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     2, "two", 1, "one"
     * );
     * System.out.println(map);   // prints {1=one, 2=two}
     * }</pre>
     *
     * @param <K> the key type; must extend {@code Comparable<? super K>}
     * @param <V> the type of the values in the ImmutableNavigableMap
     * @param k1 the first key to be included in the ImmutableNavigableMap
     * @param v1 the value to be associated with the first key
     * @param k2 the second key to be included in the ImmutableNavigableMap
     * @param v2 the value to be associated with the second key
     * @return an ImmutableNavigableMap containing the provided key-value pairs
     * @throws NullPointerException if any key is {@code null}
     * @throws ClassCastException if the keys are not mutually comparable
     */
    public static <K extends Comparable<? super K>, V> ImmutableNavigableMap<K, V> of(final K k1, final V v1, final K k2, final V v2)
            throws NullPointerException, ClassCastException {
        final NavigableMap<K, V> map = new TreeMap<>();

        map.put(k1, v1);
        map.put(k2, v2);

        return new ImmutableNavigableMap<>(map, true);
    }

    /**
     * Returns an ImmutableNavigableMap containing the provided key-value pairs.
     * The keys must implement Comparable to determine their natural ordering.
     * If duplicate keys are provided, the last value for a key wins.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(3, "c", 1, "a", 2, "b");
     * map.firstKey();     // returns 1
     * map.lastKey();      // returns 3
     * map.floorEntry(2);  // returns 2=b
     * }</pre>
     *
     * @param <K> the key type; must extend {@code Comparable<? super K>}
     * @param <V> the type of the values in the ImmutableNavigableMap
     * @param k1 the first key to be included in the ImmutableNavigableMap
     * @param v1 the value to be associated with the first key
     * @param k2 the second key to be included in the ImmutableNavigableMap
     * @param v2 the value to be associated with the second key
     * @param k3 the third key to be included in the ImmutableNavigableMap
     * @param v3 the value to be associated with the third key
     * @return an ImmutableNavigableMap containing the provided key-value pairs
     * @throws NullPointerException if any key is {@code null}
     * @throws ClassCastException if the keys are not mutually comparable
     */
    public static <K extends Comparable<? super K>, V> ImmutableNavigableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3)
            throws NullPointerException, ClassCastException {
        final NavigableMap<K, V> map = new TreeMap<>();

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);

        return new ImmutableNavigableMap<>(map, true);
    }

    /**
     * Returns an ImmutableNavigableMap containing the provided key-value pairs.
     * The keys must implement Comparable to determine their natural ordering.
     * If duplicate keys are provided, the last value for a key wins.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(1, "a", 2, "b", 3, "c", 4, "d");
     * map.size();         // returns 4
     * map.ceilingKey(3);  // returns 3
     * map.higherKey(4);   // returns null
     * }</pre>
     *
     * @param <K> the key type; must extend {@code Comparable<? super K>}
     * @param <V> the type of the values in the ImmutableNavigableMap
     * @param k1 the first key to be included in the ImmutableNavigableMap
     * @param v1 the value to be associated with the first key
     * @param k2 the second key to be included in the ImmutableNavigableMap
     * @param v2 the value to be associated with the second key
     * @param k3 the third key to be included in the ImmutableNavigableMap
     * @param v3 the value to be associated with the third key
     * @param k4 the fourth key to be included in the ImmutableNavigableMap
     * @param v4 the value to be associated with the fourth key
     * @return an ImmutableNavigableMap containing the provided key-value pairs
     * @throws NullPointerException if any key is {@code null}
     * @throws ClassCastException if the keys are not mutually comparable
     */
    public static <K extends Comparable<? super K>, V> ImmutableNavigableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3,
            final K k4, final V v4) throws NullPointerException, ClassCastException {
        final NavigableMap<K, V> map = new TreeMap<>();

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);

        return new ImmutableNavigableMap<>(map, true);
    }

    /**
     * Returns an ImmutableNavigableMap containing the provided key-value pairs.
     * The keys must implement Comparable to determine their natural ordering.
     * If duplicate keys are provided, the last value for a key wins.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(1, "a", 2, "b", 3, "c", 4, "d", 5, "e");
     * map.lowerKey(3);  // returns 2
     * map.lastEntry();  // returns 5=e
     * map.lowerKey(1);  // returns null
     * }</pre>
     *
     * @param <K> the key type; must extend {@code Comparable<? super K>}
     * @param <V> the type of the values in the ImmutableNavigableMap
     * @param k1 the first key to be included in the ImmutableNavigableMap
     * @param v1 the value to be associated with the first key
     * @param k2 the second key to be included in the ImmutableNavigableMap
     * @param v2 the value to be associated with the second key
     * @param k3 the third key to be included in the ImmutableNavigableMap
     * @param v3 the value to be associated with the third key
     * @param k4 the fourth key to be included in the ImmutableNavigableMap
     * @param v4 the value to be associated with the fourth key
     * @param k5 the fifth key to be included in the ImmutableNavigableMap
     * @param v5 the value to be associated with the fifth key
     * @return an ImmutableNavigableMap containing the provided key-value pairs
     * @throws NullPointerException if any key is {@code null}
     * @throws ClassCastException if the keys are not mutually comparable
     */
    public static <K extends Comparable<? super K>, V> ImmutableNavigableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3,
            final K k4, final V v4, final K k5, final V v5) throws NullPointerException, ClassCastException {
        final NavigableMap<K, V> map = new TreeMap<>();

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);

        return new ImmutableNavigableMap<>(map, true);
    }

    /**
     * Returns an ImmutableNavigableMap containing the provided key-value pairs.
     * The keys must implement Comparable to determine their natural ordering.
     * If duplicate keys are provided, the last value for a key wins.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "a", 2, "b", 3, "c", 4, "d", 5, "e", 6, "f");
     * map.floorKey(4);     // returns 4
     * map.higherEntry(5);  // returns 6=f
     * map.ceilingKey(7);   // returns null
     * }</pre>
     *
     * @param <K> the key type; must extend {@code Comparable<? super K>}
     * @param <V> the type of the values in the ImmutableNavigableMap
     * @param k1 the first key to be included in the ImmutableNavigableMap
     * @param v1 the value to be associated with the first key
     * @param k2 the second key to be included in the ImmutableNavigableMap
     * @param v2 the value to be associated with the second key
     * @param k3 the third key to be included in the ImmutableNavigableMap
     * @param v3 the value to be associated with the third key
     * @param k4 the fourth key to be included in the ImmutableNavigableMap
     * @param v4 the value to be associated with the fourth key
     * @param k5 the fifth key to be included in the ImmutableNavigableMap
     * @param v5 the value to be associated with the fifth key
     * @param k6 the sixth key to be included in the ImmutableNavigableMap
     * @param v6 the value to be associated with the sixth key
     * @return an ImmutableNavigableMap containing the provided key-value pairs
     * @throws NullPointerException if any key is {@code null}
     * @throws ClassCastException if the keys are not mutually comparable
     */
    public static <K extends Comparable<? super K>, V> ImmutableNavigableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3,
            final K k4, final V v4, final K k5, final V v5, final K k6, final V v6) throws NullPointerException, ClassCastException {
        final NavigableMap<K, V> map = new TreeMap<>();

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);

        return new ImmutableNavigableMap<>(map, true);
    }

    /**
     * Returns an ImmutableNavigableMap containing the provided key-value pairs.
     * The keys must implement Comparable to determine their natural ordering.
     * If duplicate keys are provided, the last value for a key wins.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "a", 2, "b", 3, "c", 4, "d", 5, "e", 6, "f", 7, "g");
     * map.firstKey();     // returns 1
     * map.lowerEntry(7);  // returns 6=f
     * map.higherKey(7);   // returns null
     * }</pre>
     *
     * @param <K> the key type; must extend {@code Comparable<? super K>}
     * @param <V> the type of the values in the ImmutableNavigableMap
     * @param k1 the first key to be included in the ImmutableNavigableMap
     * @param v1 the value to be associated with the first key
     * @param k2 the second key to be included in the ImmutableNavigableMap
     * @param v2 the value to be associated with the second key
     * @param k3 the third key to be included in the ImmutableNavigableMap
     * @param v3 the value to be associated with the third key
     * @param k4 the fourth key to be included in the ImmutableNavigableMap
     * @param v4 the value to be associated with the fourth key
     * @param k5 the fifth key to be included in the ImmutableNavigableMap
     * @param v5 the value to be associated with the fifth key
     * @param k6 the sixth key to be included in the ImmutableNavigableMap
     * @param v6 the value to be associated with the sixth key
     * @param k7 the seventh key to be included in the ImmutableNavigableMap
     * @param v7 the value to be associated with the seventh key
     * @return an ImmutableNavigableMap containing the provided key-value pairs
     * @throws NullPointerException if any key is {@code null}
     * @throws ClassCastException if the keys are not mutually comparable
     */
    public static <K extends Comparable<? super K>, V> ImmutableNavigableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3,
            final K k4, final V v4, final K k5, final V v5, final K k6, final V v6, final K k7, final V v7) throws NullPointerException, ClassCastException {
        final NavigableMap<K, V> map = new TreeMap<>();

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);
        map.put(k7, v7);

        return new ImmutableNavigableMap<>(map, true);
    }

    /**
     * Returns an ImmutableNavigableMap containing the provided key-value pairs.
     * The keys must implement Comparable to determine their natural ordering.
     * If duplicate keys are provided, the last value for a key wins.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "a", 2, "b", 3, "c", 4, "d", 5, "e", 6, "f", 7, "g", 8, "h");
     * map.size();         // returns 8
     * map.floorEntry(8);  // returns 8=h
     * map.ceilingKey(9);  // returns null
     * }</pre>
     *
     * @param <K> the key type; must extend {@code Comparable<? super K>}
     * @param <V> the type of the values in the ImmutableNavigableMap
     * @param k1 the first key to be included in the ImmutableNavigableMap
     * @param v1 the value to be associated with the first key
     * @param k2 the second key to be included in the ImmutableNavigableMap
     * @param v2 the value to be associated with the second key
     * @param k3 the third key to be included in the ImmutableNavigableMap
     * @param v3 the value to be associated with the third key
     * @param k4 the fourth key to be included in the ImmutableNavigableMap
     * @param v4 the value to be associated with the fourth key
     * @param k5 the fifth key to be included in the ImmutableNavigableMap
     * @param v5 the value to be associated with the fifth key
     * @param k6 the sixth key to be included in the ImmutableNavigableMap
     * @param v6 the value to be associated with the sixth key
     * @param k7 the seventh key to be included in the ImmutableNavigableMap
     * @param v7 the value to be associated with the seventh key
     * @param k8 the eighth key to be included in the ImmutableNavigableMap
     * @param v8 the value to be associated with the eighth key
     * @return an ImmutableNavigableMap containing the provided key-value pairs
     * @throws NullPointerException if any key is {@code null}
     * @throws ClassCastException if the keys are not mutually comparable
     */
    public static <K extends Comparable<? super K>, V> ImmutableNavigableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3,
            final K k4, final V v4, final K k5, final V v5, final K k6, final V v6, final K k7, final V v7, final K k8, final V v8)
            throws NullPointerException, ClassCastException {
        final NavigableMap<K, V> map = new TreeMap<>();

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);
        map.put(k7, v7);
        map.put(k8, v8);

        return new ImmutableNavigableMap<>(map, true);
    }

    /**
     * Returns an ImmutableNavigableMap containing the provided key-value pairs.
     * The keys must implement Comparable to determine their natural ordering.
     * If duplicate keys are provided, the last value for a key wins.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "a", 2, "b", 3, "c", 4, "d", 5, "e", 6, "f", 7, "g", 8, "h", 9, "i");
     * map.lastKey();     // returns 9
     * map.lowerKey(5);   // returns 4
     * map.higherKey(9);  // returns null
     * }</pre>
     *
     * @param <K> the key type; must extend {@code Comparable<? super K>}
     * @param <V> the type of the values in the ImmutableNavigableMap
     * @param k1 the first key to be included in the ImmutableNavigableMap
     * @param v1 the value to be associated with the first key
     * @param k2 the second key to be included in the ImmutableNavigableMap
     * @param v2 the value to be associated with the second key
     * @param k3 the third key to be included in the ImmutableNavigableMap
     * @param v3 the value to be associated with the third key
     * @param k4 the fourth key to be included in the ImmutableNavigableMap
     * @param v4 the value to be associated with the fourth key
     * @param k5 the fifth key to be included in the ImmutableNavigableMap
     * @param v5 the value to be associated with the fifth key
     * @param k6 the sixth key to be included in the ImmutableNavigableMap
     * @param v6 the value to be associated with the sixth key
     * @param k7 the seventh key to be included in the ImmutableNavigableMap
     * @param v7 the value to be associated with the seventh key
     * @param k8 the eighth key to be included in the ImmutableNavigableMap
     * @param v8 the value to be associated with the eighth key
     * @param k9 the ninth key to be included in the ImmutableNavigableMap
     * @param v9 the value to be associated with the ninth key
     * @return an ImmutableNavigableMap containing the provided key-value pairs
     * @throws NullPointerException if any key is {@code null}
     * @throws ClassCastException if the keys are not mutually comparable
     */
    public static <K extends Comparable<? super K>, V> ImmutableNavigableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3,
            final K k4, final V v4, final K k5, final V v5, final K k6, final V v6, final K k7, final V v7, final K k8, final V v8, final K k9, final V v9)
            throws NullPointerException, ClassCastException {
        final NavigableMap<K, V> map = new TreeMap<>();

        map.put(k1, v1);
        map.put(k2, v2);
        map.put(k3, v3);
        map.put(k4, v4);
        map.put(k5, v5);
        map.put(k6, v6);
        map.put(k7, v7);
        map.put(k8, v8);
        map.put(k9, v9);

        return new ImmutableNavigableMap<>(map, true);
    }

    /**
     * Returns an ImmutableNavigableMap containing the provided key-value pairs.
     * The keys must implement Comparable to determine their natural ordering.
     * If duplicate keys are provided, the last value for a key wins.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "a", 2, "b", 3, "c", 4, "d", 5, "e", 6, "f", 7, "g", 8, "h", 9, "i", 10, "j");
     * map.size();          // returns 10
     * map.ceilingKey(10);  // returns 10
     * map.higherKey(10);   // returns null
     * }</pre>
     *
     * @param <K> the key type; must extend {@code Comparable<? super K>}
     * @param <V> the type of the values in the ImmutableNavigableMap
     * @param k1 the first key to be included in the ImmutableNavigableMap
     * @param v1 the value to be associated with the first key
     * @param k2 the second key to be included in the ImmutableNavigableMap
     * @param v2 the value to be associated with the second key
     * @param k3 the third key to be included in the ImmutableNavigableMap
     * @param v3 the value to be associated with the third key
     * @param k4 the fourth key to be included in the ImmutableNavigableMap
     * @param v4 the value to be associated with the fourth key
     * @param k5 the fifth key to be included in the ImmutableNavigableMap
     * @param v5 the value to be associated with the fifth key
     * @param k6 the sixth key to be included in the ImmutableNavigableMap
     * @param v6 the value to be associated with the sixth key
     * @param k7 the seventh key to be included in the ImmutableNavigableMap
     * @param v7 the value to be associated with the seventh key
     * @param k8 the eighth key to be included in the ImmutableNavigableMap
     * @param v8 the value to be associated with the eighth key
     * @param k9 the ninth key to be included in the ImmutableNavigableMap
     * @param v9 the value to be associated with the ninth key
     * @param k10 the tenth key to be included in the ImmutableNavigableMap
     * @param v10 the value to be associated with the tenth key
     * @return an ImmutableNavigableMap containing the provided key-value pairs
     * @throws NullPointerException if any key is {@code null}
     * @throws ClassCastException if the keys are not mutually comparable
     */
    public static <K extends Comparable<? super K>, V> ImmutableNavigableMap<K, V> of(final K k1, final V v1, final K k2, final V v2, final K k3, final V v3,
            final K k4, final V v4, final K k5, final V v5, final K k6, final V v6, final K k7, final V v7, final K k8, final V v8, final K k9, final V v9,
            final K k10, final V v10) throws NullPointerException, ClassCastException {
        final NavigableMap<K, V> map = new TreeMap<>();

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

        return new ImmutableNavigableMap<>(map, true);
    }

    /**
     * Returns an ImmutableNavigableMap containing the same mappings as the provided Map.
     * If the provided Map is already an instance of ImmutableNavigableMap that owns its backing storage
     * (one produced by {@code of(...)}, {@code copyOf(...)} or {@link #empty()}), it is directly returned;
     * a {@link #wrap(NavigableMap)}-created view is copied like any other map.
     * If the provided Map is {@code null}, empty and not a {@link SortedMap}, or an empty natural-order
     * {@link SortedMap}, the shared empty ImmutableNavigableMap is returned.
     * Otherwise, a new ImmutableNavigableMap is created with the elements of the provided Map.
     *
     * <p>If the source is a {@link SortedMap}, the returned map uses the same {@link java.util.Comparator}
     * (or natural ordering) as the source, even when the source is empty. Empty non-sorted sources and empty
     * natural-order {@code SortedMap} sources return the shared empty map. Otherwise, the entries are
     * inserted into a new {@link TreeMap} using the natural ordering of the keys.</p>
     *
     * <p><b>Note:</b> a returned same instance is independent of further <i>modification</i>, not of the
     * source's <i>memory</i>. This holds for every derived view of an owning map, not just a range:
     * {@code subMap}/{@code headMap}/{@code tailMap}/{@code reversed}/{@code descendingMap} all own their
     * backing storage too, so they are returned unchanged - and, like every {@code SortedMap} sub-view, each
     * keeps the whole parent map reachable. The {@code navigableKeySet}/{@code descendingKeySet} views carry
     * the same retention into {@link ImmutableNavigableSet#copyOf(java.util.Collection)}, where the retained
     * parent is this whole map, its values included. Wrap the view in a fresh map
     * ({@code copyOf(new TreeMap<>(view))}) when a small view of a large map must stop retaining it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> mutable = new HashMap<>();
     * mutable.put("b", 2);
     * mutable.put("a", 1);
     * ImmutableNavigableMap<String, Integer> immutable = ImmutableNavigableMap.copyOf(mutable);
     * mutable.put("c", 3);            // does not affect immutable
     * System.out.println(immutable);  // prints {a=1, b=2}
     * }</pre>
     *
     * @param <K> the type of keys in the Map
     * @param <V> the type of values in the Map
     * @param map the Map whose mappings are to be placed in the {@code ImmutableNavigableMap}
     * @return an {@code ImmutableNavigableMap} containing the same mappings as the provided map, or the
     *         same instance if it is already an {@code ImmutableNavigableMap} that owns its backing storage.
     *         The comparator of a {@code SortedMap} source is retained even when the source is empty; a
     *         {@code null} or empty non-sorted source, or an empty {@code SortedMap} with natural ordering,
     *         returns the shared empty instance.
     * @throws NullPointerException if the map contains a {@code null} key and natural ordering is used
     * @throws ClassCastException if the keys are not mutually comparable (when the source map is not a {@code SortedMap})
     * @see #wrap(NavigableMap)
     */
    public static <K, V> ImmutableNavigableMap<K, V> copyOf(final Map<? extends K, ? extends V> map) throws NullPointerException, ClassCastException {
        if (map instanceof ImmutableNavigableMap && ((ImmutableNavigableMap<K, V>) map).ownsBacking) {
            return (ImmutableNavigableMap<K, V>) map;
        } else if (map instanceof SortedMap sortedMap) {
            // An empty natural-order source shares the empty instance, as ImmutableNavigableSet.copyOf does; a comparator
            // is still retained by a fresh copy (review 2026-11-26 nit I5e).
            return sortedMap.isEmpty() && sortedMap.comparator() == null ? empty() : new ImmutableNavigableMap<>(new TreeMap<>(sortedMap), true);
        } else if (N.isEmpty(map)) {
            return empty();
        } else {
            return new ImmutableNavigableMap<>(new TreeMap<>(map), true);
        }
    }

    /**
     * Returns an ImmutableNavigableMap that is backed by the provided NavigableMap.
     * Changes to the specified NavigableMap will be reflected in the ImmutableNavigableMap.
     * If the provided NavigableMap is already an instance of ImmutableNavigableMap, it is directly returned.
     * If the NavigableMap is {@code null}, an empty ImmutableNavigableMap is returned.
     * Otherwise, returns a new ImmutableNavigableMap backed by the provided NavigableMap.
     *
     * <p><b>Warning:</b> This method does not create a defensive copy. Changes to the underlying
     * NavigableMap will be visible through the returned ImmutableNavigableMap, which violates the
     * immutability contract. Use {@link #copyOf(Map)} for a truly independent immutable copy.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * NavigableMap<Integer, String> mutable = new TreeMap<>();
     * ImmutableNavigableMap<Integer, String> wrapped = ImmutableNavigableMap.wrap(mutable);
     * mutable.put(1, "one");   // this change is visible in wrapped!
     * }</pre>
     *
     * @param <K> the type of keys in the NavigableMap
     * @param <V> the type of values in the NavigableMap
     * @param navigableMap the NavigableMap to be used as the base for the {@code ImmutableNavigableMap}
     * @return an {@code ImmutableNavigableMap} backed by the provided NavigableMap, or the same instance if it is already an {@code ImmutableNavigableMap}, or an empty instance if {@code navigableMap} is {@code null}
     * @see #copyOf(Map)
     */
    @Beta
    public static <K, V> ImmutableNavigableMap<K, V> wrap(final NavigableMap<? extends K, ? extends V> navigableMap) {
        if (navigableMap instanceof ImmutableNavigableMap) {
            return (ImmutableNavigableMap<K, V>) navigableMap;
        } else if (navigableMap == null) {
            return empty();
        } else {
            return new ImmutableNavigableMap<>(navigableMap);
        }
    }

    /**
     * This method is deprecated and will throw an UnsupportedOperationException if used.
     * Use {@link #wrap(NavigableMap)} for NavigableMap or {@link ImmutableSortedMap#wrap(SortedMap)}
     * for regular SortedMaps.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SortedMap<Integer, String> sorted = new TreeMap<>();
     * ImmutableNavigableMap.wrap(sorted);   // throws UnsupportedOperationException
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param sortedMap ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated throws {@code UnsupportedOperationException}
     */
    @Deprecated
    public static <K, V> ImmutableSortedMap<K, V> wrap(final SortedMap<? extends K, ? extends V> sortedMap) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    private static <K, V> ImmutableEntry<K, V> toImmutableEntry(final Entry<K, V> entry) {
        return entry == null ? null : (entry instanceof ImmutableEntry<K, V> ie ? ie : ImmutableEntry.copyOf(entry));
    }

    /**
     * Returns a key-value mapping associated with the greatest key strictly less than the given key,
     * or {@code null} if there is no such key. The returned entry is immutable and does not support
     * the {@code setValue} operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five"
     * );
     * System.out.println(map.lowerEntry(3));  // prints 1=one
     * System.out.println(map.lowerEntry(4));  // prints 3=three
     * System.out.println(map.lowerEntry(1));  // prints null
     * }</pre>
     *
     * @param key the reference key whose immediate predecessor entry is requested
     * @return an entry with the greatest key less than {@code key}, or {@code null} if there is no such key
     * @throws NullPointerException if {@code key} is {@code null} and this map's comparator does not permit {@code null} keys
     * @throws ClassCastException if the specified key cannot be compared with the keys currently in the map
     */
    @Override
    public ImmutableEntry<K, V> lowerEntry(final K key) throws NullPointerException, ClassCastException {
        return toImmutableEntry(navigableMap.lowerEntry(key));
    }

    /**
     * Returns the greatest key strictly less than the given key, or {@code null} if there is no such key.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five"
     * );
     * System.out.println(map.lowerKey(3));  // prints 1
     * System.out.println(map.lowerKey(4));  // prints 3
     * System.out.println(map.lowerKey(1));  // prints null
     * }</pre>
     *
     * @param key the reference key whose immediate predecessor key is requested
     * @return the greatest key less than {@code key}, or {@code null} if there is no such key
     * @throws NullPointerException if {@code key} is {@code null} and this map's comparator does not permit {@code null} keys
     * @throws ClassCastException if the specified key cannot be compared with the keys currently in the map
     */
    @Override
    public K lowerKey(final K key) throws NullPointerException, ClassCastException {
        return navigableMap.lowerKey(key);
    }

    /**
     * Returns a key-value mapping associated with the greatest key less than or equal to the given key,
     * or {@code null} if there is no such key. The returned entry is immutable and does not support
     * the {@code setValue} operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five"
     * );
     * System.out.println(map.floorEntry(3));  // prints 3=three
     * System.out.println(map.floorEntry(4));  // prints 3=three
     * System.out.println(map.floorEntry(0));  // prints null
     * }</pre>
     *
     * @param key the reference key whose floor entry is requested
     * @return an entry with the greatest key less than or equal to {@code key}, or {@code null} if there is no such key
     * @throws NullPointerException if {@code key} is {@code null} and this map's comparator does not permit {@code null} keys
     * @throws ClassCastException if the specified key cannot be compared with the keys currently in the map
     */
    @Override
    public ImmutableEntry<K, V> floorEntry(final K key) throws NullPointerException, ClassCastException {
        return toImmutableEntry(navigableMap.floorEntry(key));
    }

    /**
     * Returns the greatest key less than or equal to the given key, or {@code null} if there is no such key.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five"
     * );
     * System.out.println(map.floorKey(3));  // prints 3
     * System.out.println(map.floorKey(4));  // prints 3
     * System.out.println(map.floorKey(0));  // prints null
     * }</pre>
     *
     * @param key the reference key whose floor key is requested
     * @return the greatest key less than or equal to {@code key}, or {@code null} if there is no such key
     * @throws NullPointerException if {@code key} is {@code null} and this map's comparator does not permit {@code null} keys
     * @throws ClassCastException if the specified key cannot be compared with the keys currently in the map
     */
    @Override
    public K floorKey(final K key) throws NullPointerException, ClassCastException {
        return navigableMap.floorKey(key);
    }

    /**
     * Returns a key-value mapping associated with the least key greater than or equal to the given key,
     * or {@code null} if there is no such key. The returned entry is immutable and does not support
     * the {@code setValue} operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five"
     * );
     * System.out.println(map.ceilingEntry(3));  // prints 3=three
     * System.out.println(map.ceilingEntry(4));  // prints 5=five
     * System.out.println(map.ceilingEntry(6));  // prints null
     * }</pre>
     *
     * @param key the reference key whose ceiling entry is requested
     * @return an entry with the least key greater than or equal to {@code key}, or {@code null} if there is no such key
     * @throws NullPointerException if {@code key} is {@code null} and this map's comparator does not permit {@code null} keys
     * @throws ClassCastException if the specified key cannot be compared with the keys currently in the map
     */
    @Override
    public ImmutableEntry<K, V> ceilingEntry(final K key) throws NullPointerException, ClassCastException {
        return toImmutableEntry(navigableMap.ceilingEntry(key));
    }

    /**
     * Returns the least key greater than or equal to the given key, or {@code null} if there is no such key.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five"
     * );
     * System.out.println(map.ceilingKey(3));  // prints 3
     * System.out.println(map.ceilingKey(4));  // prints 5
     * System.out.println(map.ceilingKey(6));  // prints null
     * }</pre>
     *
     * @param key the reference key whose ceiling key is requested
     * @return the least key greater than or equal to {@code key}, or {@code null} if there is no such key
     * @throws NullPointerException if {@code key} is {@code null} and this map's comparator does not permit {@code null} keys
     * @throws ClassCastException if the specified key cannot be compared with the keys currently in the map
     */
    @Override
    public K ceilingKey(final K key) throws NullPointerException, ClassCastException {
        return navigableMap.ceilingKey(key);
    }

    /**
     * Returns a key-value mapping associated with the least key strictly greater than the given key,
     * or {@code null} if there is no such key. The returned entry is immutable and does not support
     * the {@code setValue} operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five"
     * );
     * System.out.println(map.higherEntry(3));  // prints 5=five
     * System.out.println(map.higherEntry(4));  // prints 5=five
     * System.out.println(map.higherEntry(5));  // prints null
     * }</pre>
     *
     * @param key the reference key whose immediate successor entry is requested
     * @return an entry with the least key greater than {@code key}, or {@code null} if there is no such key
     * @throws NullPointerException if {@code key} is {@code null} and this map's comparator does not permit {@code null} keys
     * @throws ClassCastException if the specified key cannot be compared with the keys currently in the map
     */
    @Override
    public ImmutableEntry<K, V> higherEntry(final K key) throws NullPointerException, ClassCastException {
        return toImmutableEntry(navigableMap.higherEntry(key));
    }

    /**
     * Returns the least key strictly greater than the given key, or {@code null} if there is no such key.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five"
     * );
     * System.out.println(map.higherKey(3));  // prints 5
     * System.out.println(map.higherKey(4));  // prints 5
     * System.out.println(map.higherKey(5));  // prints null
     * }</pre>
     *
     * @param key the reference key whose immediate successor key is requested
     * @return the least key greater than {@code key}, or {@code null} if there is no such key
     * @throws NullPointerException if {@code key} is {@code null} and this map's comparator does not permit {@code null} keys
     * @throws ClassCastException if the specified key cannot be compared with the keys currently in the map
     */
    @Override
    public K higherKey(final K key) throws NullPointerException, ClassCastException {
        return navigableMap.higherKey(key);
    }

    /**
     * Returns a key-value mapping associated with the least key in this map, or {@code null} if the map is empty.
     * The returned entry is immutable and does not support the {@code setValue} operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     3, "three", 1, "one", 2, "two"
     * );
     * System.out.println(map.firstEntry());   // prints 1=one
     * }</pre>
     *
     * @return an entry with the least key, or {@code null} if this map is empty
     */
    @Override
    public ImmutableEntry<K, V> firstEntry() {
        return toImmutableEntry(navigableMap.firstEntry());
    }

    /**
     * Returns a key-value mapping associated with the greatest key in this map, or {@code null} if the map is empty.
     * The returned entry is immutable and does not support the {@code setValue} operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     3, "three", 1, "one", 2, "two"
     * );
     * System.out.println(map.lastEntry());   // prints 3=three
     * }</pre>
     *
     * @return an entry with the greatest key, or {@code null} if this map is empty
     */
    @Override
    public ImmutableEntry<K, V> lastEntry() {
        return toImmutableEntry(navigableMap.lastEntry());
    }

    /**
     * This operation is not supported by ImmutableNavigableMap.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableNavigableMap does not support modification operations
     */
    @Deprecated
    @Override
    public Map.Entry<K, V> pollFirstEntry() throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * This operation is not supported by ImmutableNavigableMap.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableNavigableMap does not support modification operations
     */
    @Deprecated
    @Override
    public Map.Entry<K, V> pollLastEntry() throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Returns a reverse order view of the mappings contained in this map.
     * The descending map is backed by this map, so it remains immutable.
     * The returned map has an ordering equivalent to {@code Collections.reverseOrder(comparator())}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 2, "two", 3, "three"
     * );
     * ImmutableNavigableMap<Integer, String> descending = map.descendingMap();
     * System.out.println(descending);   // prints {3=three, 2=two, 1=one}
     * }</pre>
     *
     * @return a reverse order view of this map
     */
    @Override
    public ImmutableNavigableMap<K, V> descendingMap() {
        // A range/derived view is a window onto this instance's own backing storage, so it is exactly
        // as stable as this instance is: an owning parent yields an owning view, a wrap()-backed one a live view.
        return new ImmutableNavigableMap<>(navigableMap.descendingMap(), ownsBacking);
    }

    /**
     * Returns an immutable view of this map with its mappings in reverse key order, equivalent to
     * {@link #descendingMap()} and returning the same narrowed type.
     *
     * <p>Required as a covariant re-override: {@link java.util.NavigableMap#reversed()} narrows the return
     * type of {@link java.util.SortedMap#reversed()}, so {@link ImmutableSortedMap#reversed()} alone would
     * not satisfy it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(1, "one", 2, "two", 3, "three");
     * ImmutableNavigableMap<Integer, String> reversed = map.reversed();
     * System.out.println(reversed);   // prints {3=three, 2=two, 1=one}
     * }</pre>
     *
     * @return a reverse order view of this map
     */
    @Override
    public ImmutableNavigableMap<K, V> reversed() {
        return descendingMap();
    }

    /**
     * Returns an immutable navigable set view of the keys contained in this map.
     * The set's iterator returns the keys in ascending order.
     * The set is backed by this immutable map and is itself effectively immutable.
     *
     * <p>The returned set supports all of the navigable set operations, such as
     * {@code lower}, {@code floor}, {@code ceiling}, {@code higher}, etc., allowing
     * navigation operations on the keys without requiring individual map lookups.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five"
     * );
     * ImmutableNavigableSet<Integer> keySet = map.navigableKeySet();
     * System.out.println(keySet);                  // prints [1, 3, 5]
     * System.out.println(keySet.lower(3));         // prints 1
     * System.out.println(keySet.ceiling(2));       // prints 3
     * System.out.println(keySet.descendingSet());  // prints [5, 3, 1]
     * }</pre>
     *
     * @return an immutable navigable set view of the keys in this map
     */
    @Override
    public ImmutableNavigableSet<K> navigableKeySet() {
        // A range/derived view is a window onto this instance's own backing storage, so it is exactly
        // as stable as this instance is: an owning parent yields an owning view, a wrap()-backed one a live view.
        return new ImmutableNavigableSet<>(navigableMap.navigableKeySet(), ownsBacking);
    }

    /**
     * Returns an immutable navigable set view of the keys contained in this map in descending order.
     * The set's iterator returns the keys in descending order.
     * The set is backed by this immutable map and is itself effectively immutable.
     *
     * <p>The returned set supports all of the navigable set operations, providing
     * descending order navigation of the keys without requiring individual map lookups.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five"
     * );
     * ImmutableNavigableSet<Integer> descKeys = map.descendingKeySet();
     * System.out.println(descKeys);          // prints [5, 3, 1]
     * System.out.println(descKeys.first());  // prints 5
     * System.out.println(descKeys.last());   // prints 1
     * }</pre>
     *
     * @return an immutable navigable set view of the keys in this map in descending order
     */
    @Override
    public ImmutableNavigableSet<K> descendingKeySet() {
        // A range/derived view is a window onto this instance's own backing storage, so it is exactly
        // as stable as this instance is: an owning parent yields an owning view, a wrap()-backed one a live view.
        return new ImmutableNavigableSet<>(navigableMap.descendingKeySet(), ownsBacking);
    }

    /**
     * Returns an immutable view of the portion of this map whose keys range from {@code fromKey} to
     * {@code toKey}. If {@code fromKey} and {@code toKey} are equal, the returned map is empty
     * unless {@code fromInclusive} and {@code toInclusive} are both {@code true}. The returned map is
     * backed by this map. Since this map is immutable, the returned view is also immutable.
     *
     * <p>This method throws an {@code IllegalArgumentException} if the starting key is greater
     * than the ending key according to this map's ordering.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five", 7, "seven", 9, "nine"
     * );
     *
     * // inclusive-inclusive sub-map: [3, 7]
     * ImmutableNavigableMap<Integer, String> subMap1 = map.subMap(3, true, 7, true);
     * System.out.println(subMap1);   // prints {3=three, 5=five, 7=seven}
     *
     * // exclusive-exclusive sub-map: (3, 7)
     * ImmutableNavigableMap<Integer, String> subMap2 = map.subMap(3, false, 7, false);
     * System.out.println(subMap2);   // prints {5=five}
     * }</pre>
     *
     * @param fromKey low endpoint of the keys in the returned map
     * @param fromInclusive {@code true} if the low endpoint is to be included in the returned view
     * @param toKey high endpoint of the keys in the returned map
     * @param toInclusive {@code true} if the high endpoint is to be included in the returned view
     * @return an immutable view of the portion of this map whose keys range from {@code fromKey} to {@code toKey}
     * @throws NullPointerException if an endpoint is null and the backing map rejects null endpoints
     * @throws ClassCastException if the endpoints cannot be compared with each other, or an endpoint cannot be compared with a backing range bound
     *         using the configured comparator or natural ordering
     * @throws IllegalArgumentException if {@code fromKey} is greater than {@code toKey}; or if this map itself has a restricted range, and an
     *         endpoint lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableMap<K, V> subMap(final K fromKey, final boolean fromInclusive, final K toKey, final boolean toInclusive)
            throws NullPointerException, ClassCastException, IllegalArgumentException {
        // A range/derived view is a window onto this instance's own backing storage, so it is exactly
        // as stable as this instance is: an owning parent yields an owning view, a wrap()-backed one a live view.
        return new ImmutableNavigableMap<>(navigableMap.subMap(fromKey, fromInclusive, toKey, toInclusive), ownsBacking);
    }

    /**
     * Returns an immutable view of the portion of this map whose keys are less than (or equal to,
     * if {@code inclusive} is true) {@code toKey}. The returned map is backed by this map.
     * Since this map is immutable, the returned view is also immutable.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five", 7, "seven"
     * );
     *
     * // all entries with keys less than or equal to 5
     * ImmutableNavigableMap<Integer, String> headMap1 = map.headMap(5, true);
     * System.out.println(headMap1);   // prints {1=one, 3=three, 5=five}
     *
     * // all entries with keys less than 5
     * ImmutableNavigableMap<Integer, String> headMap2 = map.headMap(5, false);
     * System.out.println(headMap2);   // prints {1=one, 3=three}
     * }</pre>
     *
     * @param toKey high endpoint of the keys in the returned map
     * @param inclusive {@code true} if the high endpoint is to be included in the returned view
     * @return an immutable view of the portion of this map whose keys are less than (or equal to,
     *         if {@code inclusive} is true) {@code toKey}
     * @throws NullPointerException if {@code toKey} is null and the backing map rejects null endpoints
     * @throws ClassCastException if the endpoint is incompatible with the ordering, or cannot be compared with a backing range bound
     * @throws IllegalArgumentException if this map itself has a restricted range, and {@code toKey} lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableMap<K, V> headMap(final K toKey, final boolean inclusive)
            throws NullPointerException, ClassCastException, IllegalArgumentException {
        // A range/derived view is a window onto this instance's own backing storage, so it is exactly
        // as stable as this instance is: an owning parent yields an owning view, a wrap()-backed one a live view.
        return new ImmutableNavigableMap<>(navigableMap.headMap(toKey, inclusive), ownsBacking);
    }

    /**
     * Returns an immutable view of the portion of this map whose keys are greater than (or equal to,
     * if {@code inclusive} is true) {@code fromKey}. The returned map is backed by this map.
     * Since this map is immutable, the returned view is also immutable.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 3, "three", 5, "five", 7, "seven"
     * );
     *
     * // all entries with keys greater than or equal to 3
     * ImmutableNavigableMap<Integer, String> tailMap1 = map.tailMap(3, true);
     * System.out.println(tailMap1);   // prints {3=three, 5=five, 7=seven}
     *
     * // all entries with keys greater than 3
     * ImmutableNavigableMap<Integer, String> tailMap2 = map.tailMap(3, false);
     * System.out.println(tailMap2);   // prints {5=five, 7=seven}
     * }</pre>
     *
     * @param fromKey low endpoint of the keys in the returned map
     * @param inclusive {@code true} if the low endpoint is to be included in the returned view
     * @return an immutable view of the portion of this map whose keys are greater than (or equal to,
     *         if {@code inclusive} is true) {@code fromKey}
     * @throws NullPointerException if {@code fromKey} is null and the backing map rejects null endpoints
     * @throws ClassCastException if the endpoint is incompatible with the ordering, or cannot be compared with a backing range bound
     * @throws IllegalArgumentException if this map itself has a restricted range, and {@code fromKey} lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableMap<K, V> tailMap(final K fromKey, final boolean inclusive)
            throws NullPointerException, ClassCastException, IllegalArgumentException {
        // A range/derived view is a window onto this instance's own backing storage, so it is exactly
        // as stable as this instance is: an owning parent yields an owning view, a wrap()-backed one a live view.
        return new ImmutableNavigableMap<>(navigableMap.tailMap(fromKey, inclusive), ownsBacking);
    }

    /**
     * Returns an immutable view of the portion of this map whose keys range from {@code fromKey},
     * inclusive, to {@code toKey}, exclusive. Equivalent to
     * {@code subMap(fromKey, true, toKey, false)}.
     *
     * <p>This override narrows the return type of {@link ImmutableSortedMap#subMap(Object, Object)} so that
     * a range of a navigable map stays navigable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<Integer, String> map = ImmutableNavigableMap.of(
     *     1, "one", 2, "two", 3, "three", 4, "four"
     * );
     * ImmutableNavigableMap<Integer, String> sub = map.subMap(2, 4);
     * System.out.println(sub);             // prints {2=two, 3=three}
     * System.out.println(sub.firstKey());  // prints 2
     * }</pre>
     *
     * @param fromKey low endpoint (inclusive) of the keys in the returned map
     * @param toKey high endpoint (exclusive) of the keys in the returned map
     * @return an immutable navigable view of the portion of this map whose keys range from
     *         {@code fromKey}, inclusive, to {@code toKey}, exclusive
     * @throws NullPointerException if an endpoint is null and the backing map rejects null endpoints
     * @throws ClassCastException if the endpoints cannot be compared with each other, or an endpoint cannot be compared with a backing range bound
     *         using the configured comparator or natural ordering
     * @throws IllegalArgumentException if {@code fromKey} is greater than {@code toKey}; or if this map itself has a restricted range, and an
     *         endpoint lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableMap<K, V> subMap(final K fromKey, final K toKey) throws NullPointerException, ClassCastException, IllegalArgumentException {
        return subMap(fromKey, true, toKey, false);
    }

    /**
     * Returns an immutable view of the portion of this map whose keys are strictly less than
     * {@code toKey}. Equivalent to {@code headMap(toKey, false)}.
     *
     * <p>This override narrows the return type of {@link ImmutableSortedMap#headMap(Object)} so that
     * a range of a navigable map stays navigable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<String, Integer> map = ImmutableNavigableMap.of("a", 1, "b", 2, "c", 3);
     * System.out.println(map.headMap("c"));   // prints {a=1, b=2}
     * }</pre>
     *
     * @param toKey high endpoint (exclusive) of the keys in the returned map
     * @return an immutable navigable view of the portion of this map whose keys are strictly less than {@code toKey}
     * @throws NullPointerException if {@code toKey} is null and the backing map rejects null endpoints
     * @throws ClassCastException if the endpoint is incompatible with the ordering, or cannot be compared with a backing range bound
     * @throws IllegalArgumentException if this map itself has a restricted range, and {@code toKey} lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableMap<K, V> headMap(final K toKey) throws NullPointerException, ClassCastException, IllegalArgumentException {
        return headMap(toKey, false);
    }

    /**
     * Returns an immutable view of the portion of this map whose keys are greater than or equal to
     * {@code fromKey}. Equivalent to {@code tailMap(fromKey, true)}.
     *
     * <p>This override narrows the return type of {@link ImmutableSortedMap#tailMap(Object)} so that
     * a range of a navigable map stays navigable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableMap<String, Integer> map = ImmutableNavigableMap.of("a", 1, "b", 2, "c", 3);
     * System.out.println(map.tailMap("b"));   // prints {b=2, c=3}
     * }</pre>
     *
     * @param fromKey low endpoint (inclusive) of the keys in the returned map
     * @return an immutable navigable view of the portion of this map whose keys are greater than or equal
     *         to {@code fromKey}
     * @throws NullPointerException if {@code fromKey} is null and the backing map rejects null endpoints
     * @throws ClassCastException if the endpoint is incompatible with the ordering, or cannot be compared with a backing range bound
     * @throws IllegalArgumentException if this map itself has a restricted range, and {@code fromKey} lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableMap<K, V> tailMap(final K fromKey) throws NullPointerException, ClassCastException, IllegalArgumentException {
        return tailMap(fromKey, true);
    }

    /**
     * This method is deprecated and will always throw an {@link UnsupportedOperationException}.
     *
     * <p>{@code ImmutableMap.builder()} is a static method reachable through this subclass's name, where
     * {@code ImmutableNavigableMap.builder().build()} would silently produce an unsorted {@link ImmutableMap}.
     * Build entries into a {@link java.util.TreeMap} and pass it to {@link #copyOf(Map)}, or use an
     * {@code of(...)} factory.</p>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated use {@link #copyOf(Map)} over a {@link java.util.TreeMap}, or an {@code of(...)} factory.
     */
    @Deprecated
    public static <K, V> ImmutableMap.Builder<K, V> builder() throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * This method is deprecated and will always throw an {@link UnsupportedOperationException}.
     *
     * <p>See {@link #builder()}: the inherited {@code ImmutableMap.builder(Map)} would silently produce an
     * unsorted {@link ImmutableMap}.</p>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param backedMap ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated use {@link #copyOf(Map)} over a {@link java.util.TreeMap}.
     */
    @Deprecated
    public static <K, V> ImmutableMap.Builder<K, V> builder(final Map<K, V> backedMap) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Compares the specified object with this map for equality.
     * Returns {@code true} if the given object is also a map and the two maps represent the same mappings,
     * as defined by {@link Map#equals(Object)}.
     *
     * @param obj the object to be compared for equality with this map
     * @return {@code true} if the specified object is equal to this map
     */
    @Override
    public boolean equals(final Object obj) {
        return super.equals(obj);
    }

    /**
     * Returns the hash code value for this map, as defined by {@link Map#hashCode()}.
     *
     * @return the hash code value for this map
     */
    @Override
    public int hashCode() {
        return super.hashCode();
    }
}
