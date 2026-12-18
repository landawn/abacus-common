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

import java.util.AbstractCollection;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Map.Entry;
import java.util.NavigableSet;
import java.util.RandomAccess;
import java.util.Set;
import java.util.SortedSet;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.util.If.OrElse;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.EntryStream;
import com.landawn.abacus.util.stream.Stream;

/**
 * Associates each key with a collection of values. Use {@link ListMultimap}
 * to keep duplicates and {@link SetMultimap} to store distinct values. An absent
 * key has no collection, so {@link #get(Object)} returns {@code null}.
 *
 * <p>A custom backing map must allow different keys to hold equal collections
 * and must tolerate changes to their contents. A {@link BiMap} cannot satisfy
 * either requirement. It enforces value uniqueness and indexes each collection
 * by its contents, which can change as elements are added or removed.</p>
 *
 * <p>Use {@link N#newListMultimap() N.newListMultimap()} for a hash map of array lists and
 * {@link N#newSetMultimap() N.newSetMultimap()} for a hash map of hash sets. To choose other implementations,
 * pass factories to {@link N#newMultimap(Supplier, Supplier) N.newMultimap}. The backing map controls
 * key lookup and iteration order. Each value collection controls duplicates, membership
 * and the order of the values for its key.</p>
 *
 * <p><b>Keys and values.</b> {@link #keyCount()} counts keys. {@link #totalValueCount()}
 * counts key-element pairs, including duplicates. The iterator visits one entry per key.
 * Use {@link #entryStream()} or {@link #forEachKeyValue(BiConsumer)} to visit individual pairs.</p>
 *
 * <p>Removing a key's last value through this class removes the key. A live collection
 * obtained through {@link #get(Object)}, {@link #valueCollections()}, {@link #iterator()}
 * or {@link #stream()} can also be changed directly. Clearing it leaves a key mapped to
 * an empty collection. See {@link #get(Object)} for how this affects other methods.</p>
 *
 * <p><b>Factories and ownership.</b> A value supplier must provide a fresh, empty collection
 * for each key. Every operation that needs a new collection rejects a {@code null} result
 * with {@link NullPointerException}. Copying operations also reject a nonempty collection or
 * one already in use with {@link IllegalArgumentException}.</p>
 *
 * <p>When using {@link ListMultimap#wrap(Map)} or {@link SetMultimap#wrap(Map)}, give each
 * key independent storage. Two views of the same list, or two lists sharing one array,
 * can make a write to one key affect another. Such sharing is unsupported and can leave
 * empty mappings behind.</p>
 *
 * <p><b>Mutability and concurrency.</b> Keep the multimap and its inputs stable while a
 * method is running, including any live views, except for explicitly supported changes
 * such as a direct self-reference or a remapping callback updating its value collection.
 * Some methods take snapshots for specific operations. Other methods read their inputs
 * directly. Synchronize all accesses externally if any thread can modify the multimap.
 * Even with concurrent backing collections, two writers can both observe a missing key
 * and overwrite each other's new collection.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Creating different types of multimaps
 * ListMultimap<String, Integer> listMultimap = N.newListMultimap();
 * SetMultimap<String, String> setMultimap = N.newSetMultimap();
 *
 * // Basic operations
 * listMultimap.put("scores", 85);
 * listMultimap.put("scores", 92);
 * listMultimap.put("scores", 78);
 * List<Integer> scores = listMultimap.get("scores");   // returns [85, 92, 78]
 *
 * // Bulk operations
 * listMultimap.putValues("grades", Arrays.asList(90, 85, 88));
 * listMultimap.removeValues("scores", Arrays.asList(78, 92));
 *
 * // Functional operations
 * listMultimap.stream()
 *     .filter(entry -> entry.getValue().size() > 1)
 *     .forEach(entry -> System.out.println(entry.getKey() + ": " + entry.getValue()));
 *
 * // Conversion operations
 * Map<String, List<Integer>> map = listMultimap.toMap();
 * Multiset<String> keyFrequency = listMultimap.toMultiset();
 *
 * // Statistical analysis
 * int totalValues = listMultimap.totalValueCount();
 * boolean hasData = !listMultimap.isEmpty();
 * }</pre>
 *
 * <p><b>For Guava users.</b> Here {@code get(key)} returns {@code null} for an absent key.
 * Guava's multimap size corresponds to {@link #totalValueCount()}. The deprecated
 * {@link #size()} method here reports {@link #keyCount()}.</p>
 *
 * <table>
 *   <caption>Choosing between Map, BiMap, Multimap, and Multiset</caption>
 *   <tr>
 *     <th>Type</th>
 *     <th>Models</th>
 *     <th>Example contents</th>
 *     <th>Use when</th>
 *   </tr>
 *   <tr>
 *     <td>{@link java.util.Map} (helpers in {@link Maps})</td>
 *     <td>one key &rarr; one value</td>
 *     <td>{@code {a=1, b=2}}</td>
 *     <td>each key has exactly one value</td>
 *   </tr>
 *   <tr>
 *     <td>{@link BiMap}</td>
 *     <td>one key &harr; one value (both sides unique; invertible)</td>
 *     <td>{@code {a=1, b=2}} with inverse {@code {1=a, 2=b}}</td>
 *     <td>you must look up by value as well as by key, and values are unique</td>
 *   </tr>
 *   <tr>
 *     <td>{@code Multimap} ({@link ListMultimap} / {@link SetMultimap})</td>
 *     <td>one key &rarr; many values</td>
 *     <td>{@code {a=[1, 2], b=[3]}}</td>
 *     <td>a key may hold several values (avoids hand-rolling {@code Map<K, List<V>>})</td>
 *   </tr>
 *   <tr>
 *     <td>{@link Multiset}</td>
 *     <td>element &rarr; occurrence count</td>
 *     <td>{@code {a x 2, b x 1}}</td>
 *     <td>counting occurrences / frequencies (a {@code Map<E, Integer>} done right)</td>
 *   </tr>
 * </table>
 *
 * <p><b>Attribution:</b>
 * This class may include code adapted from Apache Commons Lang, Google Guava, and other
 * open source projects under the Apache License 2.0. Methods from these libraries may have been
 * modified for consistency, performance optimization, and null-safety enhancement.</p>
 *
 * @param <K> the type of keys maintained by this multimap
 * @param <E> the type of individual elements stored in the value collections
 * @param <V> the type of collection used to store values (must extend Collection&lt;E&gt;)
 *
 * @see N#newMultimap(Supplier, Supplier) N.newMultimap(Supplier, Supplier)
 * @see N#newListMultimap() N.newListMultimap()
 * @see N#newListMultimap(Class, Class) N.newListMultimap(Class, Class)
 * @see N#newListMultimap(Supplier, Supplier) N.newListMultimap(Supplier, Supplier)
 * @see N#newSetMultimap() N.newSetMultimap()
 * @see N#newSetMultimap(Class, Class) N.newSetMultimap(Class, Class)
 * @see N#newSetMultimap(Supplier, Supplier) N.newSetMultimap(Supplier, Supplier)
 * @see ListMultimap
 * @see SetMultimap
 * @see Map
 * @see Collection
 * @see Stream
 * @see EntryStream
 * @see Multiset
 */
public sealed class Multimap<K, E, V extends Collection<E>> implements Iterable<Map.Entry<K, V>> permits ListMultimap, SetMultimap {

    /** Explicit map factory, or null when copies should mirror their current backing map without retaining a source map. */
    final Supplier<? extends Map<K, V>> mapSupplier;

    /** Creates a fresh, empty value collection each time a key gains its first value. */
    final Supplier<? extends V> valueSupplier;

    /** The map that actually stores the key-to-value-collection mappings. Never {@code null}. */
    final Map<K, V> backingMap;

    private transient Collection<E> values;

    private transient Set<Map.Entry<K, V>> entries;

    /**
     * Constructs a Multimap with a {@link HashMap} backing map and {@link java.util.ArrayList} value
     * collections.
     *
     * <p>Because the value collections are {@code ArrayList}s, {@code V} must be a type an {@code ArrayList}
     * can be assigned to - {@code List<E>} or {@code Collection<E>}. Both permitted subclasses declare their
     * own no-arg constructor with the right value type, so this one is only reached by instantiating the base
     * class directly; prefer {@link N#newMultimap(Supplier, Supplier)}, which makes the value type explicit.</p>
     */
    Multimap() {
        this(HashMap.class, ArrayList.class);
    }

    /**
     * Constructs a Multimap with the specified map type and collection type.
     *
     * <p>This constructor initializes a Multimap with a map of the specified type for the backing map
     * and a collection of the specified type for the value collection.</p>
     *
     * @param mapType the class of the map to be used as the backing map
     * @param valueType the class of the collection to be used as the value collection
     * @throws IllegalArgumentException if either type is {@code null} or has no supported construction path, or the map
     *         supplier returns a non-empty map
     * @throws NullPointerException if the map supplier returns {@code null}
     */
    @SuppressWarnings("rawtypes")
    Multimap(final Class<? extends Map> mapType, final Class<? extends Collection> valueType) throws IllegalArgumentException, NullPointerException {
        this(Suppliers.ofMap(N.checkArgNotNull(mapType, cs.mapType)), valueTypeToSupplier(valueType));
    }

    /**
     * Constructs a Multimap with the specified map supplier and value supplier.
     *
     * <p>This constructor initializes a Multimap with a map provided by the specified supplier for the backing map
     * and a collection provided by the specified supplier for the value collection.</p>
     *
     * @param mapSupplier a factory for a fresh empty map on every call, including calls by
     *                     {@link #copy()} and {@link #toMultiset()}. The map must allow equal,
     *                     mutable value collections at different keys.
     * @param valueSupplier the supplier that creates a new value collection for each key; it must return a
     *                      new empty, non-{@code null} collection on every call (a {@code null} result is
     *                      reported as {@link NullPointerException} by the operation that needed it)
     * @throws IllegalArgumentException if either supplier is {@code null}, or if {@code mapSupplier}
     *         returns a non-empty map
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}
     */
    Multimap(final Supplier<? extends Map<K, V>> mapSupplier, final Supplier<? extends V> valueSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);
        N.checkArgNotNull(valueSupplier, cs.valueSupplier);

        final Map<K, V> suppliedMap = N.requireNonNull(mapSupplier.get(), "mapSupplier.get()");

        if (!suppliedMap.isEmpty()) {
            throw new IllegalArgumentException("The supplied map must be empty");
        }

        this.mapSupplier = mapSupplier;
        this.valueSupplier = valueSupplier;
        backingMap = suppliedMap;
    }

    /**
     * Constructs a Multimap with the specified map and value supplier.
     *
     * <p>This constructor initializes a Multimap with the provided map as the backing map
     * and a collection provided by the specified supplier for the value collection.</p>
     *
     * @param valueMap the map to be used directly as the backing map (not copied)
     * @param valueSupplier the supplier that creates a new value collection for each key
     * @implNote Copy-producing operations use the same rules as {@link #toMap()} to create a compatible
     *           empty map from {@code valueMap}.
     */
    @Internal
    Multimap(final Map<K, V> valueMap, final Supplier<? extends V> valueSupplier) {
        mapSupplier = null;
        this.valueSupplier = valueSupplier;
        backingMap = valueMap;
    }

    /**
     * Converts the provided collection class type into a {@link Supplier} that creates instances of that type.
     *
     * <p>This method takes a class type that extends {@link Collection} and returns a {@code Supplier}
     * that dynamically creates new instances of the specified collection type on each call.</p>
     *
     * @param valueType the class type that extends {@link Collection}
     * @return a {@code Supplier} that creates new instances of the specified collection type
     * @throws IllegalArgumentException if {@code valueType} is {@code null}, is not a {@code Collection} class, or has no
     *         supported construction path
     */
    @SuppressWarnings("rawtypes")
    static Supplier valueTypeToSupplier(final Class<? extends Collection> valueType) throws IllegalArgumentException {
        return Suppliers.ofCollection(N.checkArgNotNull(valueType, cs.valueType));
    }

    /**
     * Gives each source key its own mutable group before any later maps are merged.
     * A custom map may use its integer constructor argument as an eviction limit. Include
     * the keys from later maps in that limit even when the first map is empty.
     *
     * @param <K> the key type
     * @param <E> the value type
     * @param <C> the group type
     * @param source the first map, or {@code null} for an empty result
     * @param maxKeyCount an upper bound for a custom backing map, or zero to use the source size
     * @param factory supplies a fresh, empty group for each key
     * @return the new backing map with one value per source key
     * @throws IllegalArgumentException if the new map cannot retain every distinct source key
     */
    static <K, E, C extends Collection<E>> Map<K, C> singletonGroups(final Map<? extends K, ? extends E> source, final int maxKeyCount,
            final Supplier<? extends C> factory) {
        final int count = N.size(source);
        final Map<K, C> groups = Maps.newTargetMapForNewValues(source, count, Math.max(count, maxKeyCount), false);

        if (count != 0) {
            for (final Map.Entry<? extends K, ? extends E> entry : source.entrySet()) {
                final C values = factory.get();
                values.add(entry.getValue());
                groups.put(entry.getKey(), values);
            }

            // A wrapper can hide identity or comparator rules. The first map must
            // keep every key. Later maps are deliberately grouped by the new map.
            if (groups.size() != count) {
                throw CopyTarget.keyLoss();
            }
        }

        return groups;
    }

    static int mergeBound(final Map<?, ?> a, final Map<?, ?> b, final Map<?, ?> c) {
        return needsMergeBound(a) ? (int) Math.min((long) N.size(a) + N.size(b) + N.size(c), Integer.MAX_VALUE) : 0;
    }

    // Only a custom map constructor can use the upper bound as an eviction limit.
    // JDK destinations use the size of the first map as a capacity hint.
    private static boolean needsMergeBound(final Map<?, ?> first) {
        return first.getClass().getModule() != Map.class.getModule() && !(first instanceof BiMap || first instanceof ImmutableMap);
    }

    /**
     * Copies the first non-null map and groups later entries using the resulting key comparison rules.
     * For a repeated map, reads the entries once. Repetition then affects only list lengths.
     *
     * @param <K> the key type
     * @param <E> the value type
     * @param <M> the list or set multimap type
     * @param maps the maps in encounter order, possibly null or containing nulls
     * @param fromMap creates the result from the first map and an optional bound on the key count
     * @return the merged multimap, empty when there is no non-null map
     * @throws IllegalArgumentException if the copy loses distinct keys from the first map
     * @throws ArithmeticException if the repeated values exceed the supported list size
     */
    static <K, E, M extends Multimap<K, E, ?>> M mergeMaps(final Collection<? extends Map<? extends K, ? extends E>> maps,
            final BiFunction<Map<? extends K, ? extends E>, Integer, M> fromMap) {
        if (N.isEmpty(maps)) {
            return fromMap.apply(null, 0);
        }

        final Collection<? extends Map<? extends K, ? extends E>> source = N.occurrenceSource(maps);
        if (source instanceof List<? extends Map<? extends K, ? extends E>> list && N.isCopiesList(list)) {
            // The first copy establishes every key. Repetition changes only the length of list groups.
            final M result = fromMap.apply(list.getFirst(), 0);
            if (result instanceof ListMultimap<?, ?> && !result.isEmpty() && list.size() > 1) {
                final int extra = N.checkedResultSize(list.size()) - 1;
                for (final Collection<E> values : result.valueCollections()) {
                    N.addAll(values, Collections.nCopies(extra, values.iterator().next()));
                }
            }

            return result;
        }

        final Iterator<? extends Map<? extends K, ? extends E>> iter = maps.iterator();
        while (iter.hasNext()) {
            final Map<? extends K, ? extends E> first = iter.next();
            if (first != null) {
                int bound = 0;
                if (needsMergeBound(first)) {
                    for (final Map<?, ?> map : maps) {
                        bound += Math.min(Integer.MAX_VALUE - bound, N.size(map));
                    }
                }

                final M result = fromMap.apply(first, bound);
                while (iter.hasNext()) {
                    result.putAll(iter.next());
                }
                return result;
            }
        }

        return fromMap.apply(null, 0);
    }

    /**
     * Returns the live collection for {@code key}, or {@code null} if that key is absent.
     * The collection supports the operations of its configured or wrapped implementation.
     *
     * <p>Removing the last value through {@link #removeEntry(Object, Object)} removes the key.
     * Clearing the collection directly leaves the key in the backing map. Such a key still
     * contributes to {@link #keyCount()}, contributes zero to {@link #totalValueCount()}, is
     * copied by {@link #copy()} and is omitted by {@link #toMultiset()}.</p>
     *
     * <pre>{@code
     * ListMultimap<String, Integer> map = N.newListMultimap();
     * map.put("a", 1);
     * map.removeEntry("a", 1);
     * map.get("a");                  // null
     *
     * map.put("b", 2);
     * map.get("b").clear();
     * map.containsKey("b");          // true
     * map.get("b").isEmpty();       // true
     * }</pre>
     *
     * @param key the key whose associated values are to be returned
     * @return the stored collection of values for the key, or {@code null} if the key is not present;
     *         its supported mutations depend on the configured or wrapped collection
     * @see #containsKey(Object)
     * @see #getOrDefault(Object, Collection)
     */
    public V get(final Object key) {
        //noinspection SuspiciousMethodCalls
        return backingMap.get(key);
    }

    /**
     * Returns the value collection associated with the specified key in the Multimap, or the provided default value if no value is found.
     *
     * <p>When the key is present, the returned collection is backed by the Multimap, so changes to the returned collection are reflected in the Multimap.
     * Usually, the returned collection should not be modified outside this Multimap directly, because it may cause unexpected behavior.
     * When the key is absent, the provided default value is returned as-is (it is not stored in the Multimap).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.put("key1", 1);
     * List<Integer> defaultList = new ArrayList<>();
     * List<Integer> values = multimap.getOrDefault("key2", defaultList);
     * // values == defaultList since "key2" doesn't exist
     * }</pre>
     *
     * @param key the key whose associated value collection is to be returned
     * @param defaultValue the default value to return if no value is associated with the key
     * @return the value collection associated with the specified key, or the default value if the key is not present in the Multimap
     * @see #get(Object)
     */
    public V getOrDefault(final Object key, final V defaultValue) {
        final V result = get(key);
        return result == null ? defaultValue : result;
    }

    /**
     * Associates the specified value with the specified key in this Multimap.
     * Unlike a regular Map, this method adds the value to the collection of values
     * associated with the key rather than replacing any existing value.
     *
     * <p>If the key is not already present in the Multimap, a new collection is created
     * for the key using the configured value supplier, and the value is added to it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> multimap = N.newListMultimap();
     * multimap.put("fruits", "apple");
     * multimap.put("fruits", "banana");      // "fruits" now maps to ["apple", "banana"]
     * multimap.put("vegetables", "carrot");  // adds new key "vegetables" -> ["carrot"]
     * }</pre>
     *
     * <p><b>Thread Safety:</b> This operation is not thread-safe. External synchronization
     * is required for concurrent access.</p>
     *
     * @param key the key with which the specified value is to be associated
     * @param e the value to be associated with the specified key
     * @return {@code true} if the value was successfully added to the collection,
     *         {@code false} if the collection does not permit duplicates and already contains the value
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @see #putIfValueAbsent(Object, Object)
     * @see #putValues(Object, Collection)
     */
    public boolean put(final K key, final E e) {
        return addOne(key, e);
    }

    /**
     * Adds one element under {@code key}, creating the value collection if the key is absent, and returns
     * whether the collection accepted it. Shared by {@link #put(Object, Object)},
     * {@link #putAll(Map)} and {@link #putIfValueAbsent(Object, Object)}.
     *
     * <p>The mapping is retained only after a successful add, and an already-present but <i>empty</i>
     * collection that refuses the add is dropped, so this class's mutators never leave an empty value
     * collection behind. (An empty collection can only be reached through a live collection handed out by
     * {@link #get(Object)} or through an externally retained wrapped backing map.)</p>
     *
     * @param key the key to add under
     * @param e the element to add
     * @return {@code true} if the value collection accepted {@code e}
     */
    private boolean addOne(final K key, final E e) {
        return addOne(key, backingMap.get(key), e);
    }

    /**
     * {@link #addOne(Object, Object)} for a caller that has already looked {@code key} up, so the lookup is
     * not repeated.
     *
     * @param key the key to add under
     * @param value the value collection currently mapped to {@code key}, or {@code null} if the key is absent
     * @param e the element to add
     * @return {@code true} if the value collection accepted {@code e}
     */
    private boolean addOne(final K key, final V value, final E e) {
        if (value == null) {
            final V newVal = newValueCollection();

            if (newVal.add(e)) {
                backingMap.put(key, newVal);
                return true;
            }

            return false;
        }

        final boolean added = value.add(e);

        if (!added && value.isEmpty()) {
            backingMap.remove(key);
        }

        return added;
    }

    /**
     * Adds every element of {@code c} under {@code key}, creating the value collection if the key is absent,
     * and returns whether the collection accepted any of them. Shared by
     * {@link #putValues(Object, Collection)}, {@link #putValues(Map)} and {@link #putValues(Multimap)}.
     *
     * <p>Callers must have established that {@code c} is non-empty. Key lifecycle is maintained exactly as in
     * {@link #addOne(Object, Object)}.</p>
     *
     * @param key the key to add under
     * @param c the non-empty collection of elements to add
     * @return {@code true} if the value collection accepted at least one element of {@code c}
     */
    private boolean addMany(final K key, final Collection<? extends E> c) {
        final V val = backingMap.get(key);

        if (val == null) {
            return addNewValues(key, c) != null;
        }

        final boolean added = appendValues(val, c);

        if (!added && val.isEmpty()) {
            backingMap.remove(key);
        }

        return added;
    }

    /**
     * Like {@link #addMany(Object, Collection)}, but returns the stored non-empty value collection (or {@code null}
     * if every element of {@code c} was rejected and no values remain), avoiding a trailing {@code get(key)} probe.
     */
    private V addManyAndGet(final K key, final Collection<? extends E> c) {
        final V val = backingMap.get(key);

        if (val == null) {
            return addNewValues(key, c);
        }

        if (!appendValues(val, c) && val.isEmpty()) {
            backingMap.remove(key);
            return null;
        }

        return val;
    }

    private V addNewValues(final K key, final Collection<? extends E> elements) {
        final V values = newValueCollection();

        if (!appendValues(values, elements)) {
            return null;
        }

        backingMap.put(key, values);
        return values;
    }

    private static boolean usesArrayForBulkAdd(final Collection<?> target) {
        // LinkedList also materializes its entire addAll input with toArray().
        return target.getClass() == ArrayList.class || target.getClass() == LinkedList.class || target.getClass() == CopyOnWriteArrayList.class;
    }

    private static <T> boolean appendValues(final Collection<T> target, final Collection<? extends T> elements) {
        if (target instanceof Set<?>
                && (N.hasKnownSetEquality(target) || target.getClass() == java.util.TreeSet.class || target.getClass() == ConcurrentSkipListSet.class)) {
            return target != elements && target.addAll(N.setElements(elements));
        }

        // Unwrap ImmutableCollection.wrap(...) so wrapped nCopies/Multiset keep overflow checks and bulk fast paths.
        final Collection<? extends T> source = N.occurrenceSource(elements);

        if (target instanceof List<?> && N.hasCompactOccurrences(source) && usesArrayForBulkAdd(target)) {
            final int size = source.size();
            N.checkedResultSize((long) target.size() + size);

            if (target.getClass() == ArrayList.class && size > 0) {
                if (source instanceof Multiset<? extends T> counts) {
                    // ArrayList.addAll finishes reading the source before changing the live list.
                    // A custom backing map may fail on a later entry or observe the destination.
                    if (counts.canBatchReads() && N.useMultisetCounts(counts, size)) {
                        N.appendOccurrences((ArrayList<T>) target, counts, Multiset.Entry::count);
                        return true;
                    }
                } else {
                    N.appendCopies((ArrayList<T>) target, ((List<? extends T>) source).getFirst(), size);
                    return true;
                }
            }
        }

        // Multiset supports self-addition directly, with one overflow check per distinct element.
        return target.addAll(target == elements && !(target instanceof Multiset<?>) ? new ArrayList<>(elements) : elements);
    }

    /**
     * Returns a new value collection from the value supplier.
     *
     * @return the supplier's result; never {@code null}
     * @throws NullPointerException if the value supplier returns {@code null}
     */
    private V newValueCollection() throws NullPointerException {
        return N.requireNonNull(valueSupplier.get(), "valueSupplier returned null");
    }

    /**
     * Associates all the specified keys and values from the provided map to this Multimap.
     *
     * <p>This method iterates over the provided map and for each entry, it associates the key with the value in this Multimap.
     * If the Multimap previously contained mappings for a key, the new value is added to the collection of values associated with this key.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.put("a", 1);
     * Map<String, Integer> map = Map.of("a", 3, "b", 2);
     * multimap.putAll(map);
     * // multimap now contains: {a=[1, 3], b=[2]}
     * }</pre>
     *
     * @param m the map whose keys and values are to be added to this Multimap
     * @return {@code true} if the operation modifies the Multimap, {@code false} otherwise
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @see #put(Object, Object)
     * @see #putValues(Object, Collection)
     */
    public boolean putAll(final Map<? extends K, ? extends E> m) {
        if (N.isEmpty(m)) {
            return false;
        }

        boolean wasModified = false;

        for (final Map.Entry<? extends K, ? extends E> e : m.entrySet()) {
            wasModified |= addOne(e.getKey(), e.getValue());
        }

        return wasModified;
    }

    /**
     * Associates the specified value with the specified key only if the value is not already present.
     * This method provides a way to add a value to a key's collection while avoiding duplicates.
     *
     * <p>The method behaves as follows:</p>
     * <ul>
     *   <li>If the key is not present, creates a new collection and adds the value</li>
     *   <li>If the key is present but the value is not in its collection, adds the value</li>
     *   <li>If the key is present and the value already exists in its collection, does nothing</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SetMultimap<String, Integer> multimap = N.newSetMultimap();
     * multimap.putIfValueAbsent("numbers", 1);  // returns true, adds 1
     * multimap.putIfValueAbsent("numbers", 1);  // returns false, 1 already exists
     * multimap.putIfValueAbsent("numbers", 2);  // returns true, adds 2
     * }</pre>
     *
     * @param key the key with which the specified value is to be associated
     * @param e the value to be associated with the specified key if not already present
     * @return {@code true} if the value was added (either to a new or existing collection),
     *         {@code false} if the value already exists in the key's collection
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @see #putIfKeyAbsent(Object, Object)
     * @see #put(Object, Object)
     */
    public boolean putIfValueAbsent(final K key, final E e) {
        final V val = backingMap.get(key);

        if (val != null && val.contains(e)) {
            return false;
        }

        // Pass `val` through rather than calling addOne(key, e): the lookup has already been paid for here,
        // and repeating it would cost an extra O(log n) probe on a sorted backing map.
        return addOne(key, val, e);
    }

    /**
     * Associates the specified value with the specified key only if the key is not already present.
     * This method is useful when you want to ensure a key is only initialized once, regardless
     * of how many values might be added to it later.
     *
     * <p>Unlike {@link #putIfValueAbsent(Object, Object)}, this method only checks for key presence,
     * not whether the specific value already exists in the collection.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> multimap = N.newListMultimap();
     * multimap.putIfKeyAbsent("new-key", "value1");  // returns true, creates new key
     * multimap.putIfKeyAbsent("new-key", "value2");  // returns false, key exists
     * multimap.put("new-key", "value2");             // returns true; can still add more values
     * }</pre>
     *
     * @param key the key with which the specified value is to be associated
     * @param e the value to be associated with the specified key
     * @return {@code true} if the key was not present and a new mapping was created,
     *         {@code false} if the key was already present (value is not added)
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @see #putIfValueAbsent(Object, Object)
     * @see #put(Object, Object)
     */
    public boolean putIfKeyAbsent(final K key, final E e) {
        return backingMap.get(key) == null && addOne(key, null, e);
    }

    /**
     * Associates all values from the provided collection with the specified key in this Multimap.
     * This is a bulk operation that adds multiple values to a key at once.
     *
     * <p>If the key already exists, the values are added to its existing collection.
     * If the key doesn't exist, a new collection is created and populated with the values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.put("evens", 2);
     * multimap.putValues("evens", Arrays.asList(4, 6, 8));  // "evens" -> [2, 4, 6, 8]
     * multimap.putValues("odds", Arrays.asList(1, 3, 5));   // "odds" -> [1, 3, 5]
     * }</pre>
     *
     * <p><b>Note:</b> The behavior depends on the underlying collection type. For ListMultimap,
     * duplicates are allowed. For SetMultimap, duplicate values are automatically filtered out.</p>
     *
     * @param key the key with which the specified values are to be associated
     * @param c the collection of values to be associated with the specified key
     * @return {@code true} if any values were added to the Multimap,
     *         {@code false} if the collection was empty or no values were added
     * @throws ArithmeticException if expanding repeated values would exceed the supported list size
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @see #put(Object, Object)
     * @see #putValuesIfKeyAbsent(Object, Collection)
     * @see Collection#addAll(Collection)
     */
    public boolean putValues(final K key, final Collection<? extends E> c) {
        if (N.isEmpty(c)) {
            return false;
        }

        return addMany(key, c);
    }

    /**
     * Associates all the specified values from the provided collection with the specified key in this Multimap if the key is not already present.
     * If the key is already present, this method does nothing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValuesIfKeyAbsent("key1", Arrays.asList(1, 2, 3));  // returns true
     * multimap.putValuesIfKeyAbsent("key1", Arrays.asList(4, 5));     // returns false, key exists
     * // multimap contains: {key1=[1, 2, 3]}
     * }</pre>
     *
     * @param key the key with which the specified values are to be associated
     * @param c the collection of values to be associated with the specified key
     * @return {@code true} if the key was not already present and the association was successfully added, {@code false} if the key is already present or the specified value collection is empty
     * @throws ArithmeticException if expanding repeated values would exceed the supported list size
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @see #putIfKeyAbsent(Object, Object)
     * @see #putValues(Object, Collection)
     */
    public boolean putValuesIfKeyAbsent(final K key, final Collection<? extends E> c) {
        return N.notEmpty(c) && backingMap.get(key) == null && addNewValues(key, c) != null;
    }

    /**
     * Adds all key-to-collection mappings from the specified map to this Multimap.
     *
     * <p>For each entry in the provided map, all values in the entry's collection are associated
     * with the corresponding key in this Multimap. If a key already exists, the new values are
     * appended to its existing collection.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * Map<String, List<Integer>> map = Map.of(
     *     "key1", Arrays.asList(1, 2),
     *     "key2", Arrays.asList(3, 4));
     * multimap.putValues(map);
     * // multimap now contains: {key1=[1, 2], key2=[3, 4]}
     * }</pre>
     *
     * <p>An entry of {@code m} whose value collection is {@code null} or empty is skipped: it does not
     * create a key here. (This is why {@link #copy()} does not go through this method - a copy must
     * reproduce a key that is mapped to an empty collection.)</p>
     *
     * @param m the map whose keys and collections of values are to be added to this Multimap; entries with
     *          a {@code null} or empty value collection are skipped
     * @return {@code true} if the operation modifies the Multimap, {@code false} otherwise
     * @throws ArithmeticException if expanding repeated values would exceed the supported list size
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @see #putAll(Map)
     * @see #putValues(Object, Collection)
     */
    public boolean putValues(final Map<? extends K, ? extends Collection<? extends E>> m) {
        if (N.isEmpty(m)) {
            return false;
        }

        boolean wasModified = false;

        if (m == backingMap) {
            // Iterate backingMap directly to avoid backingMap.get(...) inside addMany, which would structurally
            // modify an access-ordered LinkedHashMap and throw ConcurrentModificationException.
            for (final Map.Entry<K, V> e : backingMap.entrySet()) {
                final V val = e.getValue();

                if (N.notEmpty(val)) {
                    wasModified |= appendValues(val, val);
                }
            }

            return wasModified;
        }

        for (final Map.Entry<? extends K, ? extends Collection<? extends E>> e : m.entrySet()) {
            final Collection<? extends E> elements = e.getValue();

            if (N.notEmpty(elements)) {
                wasModified |= addMany(e.getKey(), elements);
            }
        }

        return wasModified;
    }

    /**
     * Adds all key-to-collection mappings from the specified Multimap to this Multimap.
     *
     * <p>For each key in the provided Multimap, all of its associated values are appended to
     * this Multimap's collection for that key. If a key already exists in this Multimap,
     * the new values are added to the existing collection.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap1 = N.newListMultimap();
     * multimap1.putValues("key1", Arrays.asList(1, 2));
     *
     * ListMultimap<String, Integer> multimap2 = N.newListMultimap();
     * multimap2.putValues("key1", Arrays.asList(3, 4));
     * multimap2.putValues("key2", Arrays.asList(5, 6));
     *
     * multimap1.putValues(multimap2);
     * // multimap1 now contains: {key1=[1, 2, 3, 4], key2=[5, 6]}
     * }</pre>
     *
     * <p>A key of {@code m} whose value collection is empty is skipped: it does not create a key here.
     * (This is why {@link #copy()} does not go through this method - a copy must reproduce a key that is
     * mapped to an empty collection.)</p>
     *
     * @param m the Multimap whose keys and collections of values are to be added to this Multimap; keys
     *          mapped to an empty collection are skipped
     * @return {@code true} if the operation modifies the Multimap, {@code false} otherwise
     * @throws ArithmeticException if expanding repeated values would exceed the supported list size
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @see #putAll(Map)
     * @see #putValues(Map)
     */
    public boolean putValues(final Multimap<? extends K, ? extends E, ? extends Collection<? extends E>> m) {
        return m != null && putValues(m.backingMap);
    }

    /**
     * Removes a single occurrence of the specified value from the collection associated with the given key.
     * This method is useful for removing specific key-value pairs from the Multimap.
     *
     * <p>If the removal leaves the key with an empty collection, the key itself is removed
     * from the Multimap to maintain consistency.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.put("numbers", 1);
     * multimap.put("numbers", 2);
     * multimap.put("numbers", 1);
     *
     * multimap.removeEntry("numbers", 1);   // Removes first occurrence of 1
     * // "numbers" now maps to [2, 1]
     *
     * multimap.removeEntry("numbers", 3);   // returns false, 3 not found
     * }</pre>
     *
     * @param key the key whose associated collection is to be modified
     * @param e the element to be removed from the collection
     * @return {@code true} if the element was found and removed,
     *         {@code false} if the key was not found or the element was not in the collection
     * @see #removeAll(Object)
     * @see #removeValues(Object, Collection)
     */
    public boolean removeEntry(final Object key, final Object e) {
        @SuppressWarnings("SuspiciousMethodCalls")
        final V val = backingMap.get(key);

        //noinspection SuspiciousMethodCalls
        if (val != null && val.remove(e)) {
            if (val.isEmpty()) {
                //noinspection SuspiciousMethodCalls
                backingMap.remove(key);
            }

            return true;
        }

        return false;
    }

    /**
     * Removes a single occurrence of each specified key-value pair from this Multimap.
     *
     * <p>This method iterates over the provided map and for each entry, it attempts to remove a single occurrence of the key-value pair from this Multimap.
     * If the key-value pair is successfully removed and the collection of values associated with the key becomes empty as a result, the key is also removed from the Multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("key1", Arrays.asList(1, 2, 3, 2));
     * multimap.putValues("key2", Arrays.asList(4, 5));
     *
     * Map<String, Integer> toRemove = Map.of("key1", 2, "key2", 4);
     * multimap.removeEntries(toRemove);
     * // multimap now contains: {key1=[1, 3, 2], key2=[5]}
     * }</pre>
     *
     * @param m the map whose key-value pairs are to be removed from this Multimap
     * @return {@code true} if at least one key-value pair was successfully removed from the Multimap, {@code false} otherwise
     * @see #removeEntry(Object, Object)
     * @see #removeValues(Object, Collection)
     */
    public boolean removeEntries(final Map<?, ?> m) {
        if (N.isEmpty(m)) {
            return false;
        }

        boolean wasModified = false;

        for (final Map.Entry<?, ?> e : m.entrySet()) {
            final Object key = e.getKey();
            //noinspection SuspiciousMethodCalls
            final V val = backingMap.get(key);

            if (N.notEmpty(val)) {
                wasModified |= val.remove(e.getValue());

                if (val.isEmpty()) {
                    //noinspection SuspiciousMethodCalls
                    backingMap.remove(key);
                }
            }
        }

        return wasModified;
    }

    /**
     * Removes all values associated with the specified key from this Multimap.
     * This is equivalent to removing the entire mapping for the key.
     *
     * <p>After this operation, the key will no longer exist in the Multimap,
     * and any subsequent {@link #get(Object)} calls with this key will return {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> multimap = N.newListMultimap();
     * multimap.putValues("colors", Arrays.asList("red", "blue", "green"));
     *
     * Collection<String> removed = multimap.removeAll("colors");
     * // removed contains ["red", "blue", "green"]
     * // multimap.containsKey("colors") returns false
     * }</pre>
     *
     * <p><b>Note:</b> The returned collection is the actual collection that was stored
     * in the Multimap, not a copy. The mapping is removed, but other references to that collection
     * still observe changes to it.</p>
     *
     * @param key the key whose entire mapping is to be removed
     * @return the collection of values that were associated with the key,
     *         or {@code null} if the key was not present in the Multimap
     * @see #removeEntry(Object, Object)
     * @see #clear()
     */
    public V removeAll(final Object key) {
        //noinspection SuspiciousMethodCalls
        return backingMap.remove(key);
    }

    /**
     * Removes all occurrences of the specified elements from the collection of values associated with the specified key in this Multimap.
     *
     * <p>This method retrieves the collection of values associated with the specified key and attempts to remove all occurrences of the elements from it.
     * If the elements are successfully removed and the collection becomes empty as a result, the key is also removed from the Multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("numbers", Arrays.asList(1, 2, 3, 2, 4, 2));
     *
     * multimap.removeValues("numbers", Arrays.asList(2, 3));
     * // multimap now contains: {numbers=[1, 4]}
     * }</pre>
     *
     * <p>Membership is determined by {@code valuesToRemove.contains(value)}, preserving {@code valuesToRemove}'s
     * comparator or identity-based membership rules. A stored value that
     * {@code valuesToRemove} is not allowed to be asked about - a {@code null} in a null-hostile collection such
     * as {@code List.of(...)}, or a foreign type in a {@link java.util.TreeSet} - counts as not a member rather
     * than propagating the {@link NullPointerException} or {@link ClassCastException} that
     * {@link Collection#contains(Object)} is permitted to throw for such an element.</p>
     *
     * <p>This is the rule the bulk removals share: {@link #removeValues(Map)}, {@link #removeValues(Multimap)}
     * and both {@code removeValuesIf} overloads also decide membership with the supplied collection's
     * {@code contains}. The single-value methods - {@link #removeEntry(Object, Object)},
     * {@link #removeEntries(Map)}, {@code removeEntriesIf}, {@code replaceEntry} and the query
     * {@link #containsEntry(Object, Object)} - use the value collection's own equivalence instead, so the two
     * families can disagree: for a value set keyed by a comparator inconsistent with {@code equals},
     * {@code containsEntry(key, value)} can report {@code true} for a value that
     * {@code removeValues(key, List.of(value))} does not remove.</p>
     *
     * @param key the key whose associated collection of values is to be processed
     * @param valuesToRemove the collection of elements to be removed from the collection of values associated with the specified key
     * @return {@code true} if at least one element was successfully removed from the collection of values associated with the specified key, {@code false} otherwise
     * @implNote The method tests membership in {@code valuesToRemove} once per stored value.
     *           With ordinary lists of built-in scalar values it may index the smaller collection first.
     *           If the stored collection is a {@link Multiset}, a single test covers all occurrences
     *           of the same element.
     * @see #removeEntry(Object, Object)
     * @see #removeValues(Map)
     * @see #removeValues(Multimap)
     */
    public boolean removeValues(final Object key, final Collection<?> valuesToRemove) {
        if (N.isEmpty(valuesToRemove)) {
            return false;
        }

        boolean wasModified = false;
        @SuppressWarnings("SuspiciousMethodCalls")
        final V val = backingMap.get(key);

        if (N.notEmpty(val)) {
            wasModified = removeMatchingValues(val, valuesToRemove);

            if (wasModified && val.isEmpty()) {
                //noinspection SuspiciousMethodCalls
                backingMap.remove(key);
            }
        }

        return wasModified;
    }

    private boolean removeMatchingValues(final V val, final Collection<?> valuesToRemove) {
        final Predicate<Object> indexed = N.indexedRemoval(val, valuesToRemove);
        if (indexed != null) {
            return val.removeIf(indexed);
        }

        // AbstractSet.removeAll can reverse the membership test based on relative sizes.
        // Keep the argument's rule even on views whose iterator does not support removal.
        if (val instanceof List<?> list) {
            return N.removeInEncounterOrder(list, value -> containsSafely(valuesToRemove, value));
        }

        if (val instanceof CopyOnWriteArraySet || val instanceof Multiset<?>) {
            return val.removeIf(value -> containsSafely(valuesToRemove, value));
        }

        boolean modified = false;

        for (final Iterator<E> it = val.iterator(); it.hasNext();) {
            if (containsSafely(valuesToRemove, it.next())) {
                it.remove();
                modified = true;
            }
        }

        return modified;
    }

    private boolean removeAllNonEmptyEntries() {
        boolean wasModified = false;

        for (final Iterator<Map.Entry<K, V>> it = backingMap.entrySet().iterator(); it.hasNext();) {
            if (!it.next().getValue().isEmpty()) {
                it.remove();
                wasModified = true;
            }
        }

        return wasModified;
    }

    /**
     * Answers {@code c.contains(value)}, treating the {@link NullPointerException} and {@link ClassCastException}
     * that {@link Collection#contains(Object)} is permitted to throw for an element the collection cannot hold as
     * a negative answer. {@code AbstractSet.removeAll} suppressed the same two exceptions whenever it chose to
     * iterate the argument, so answering rather than throwing is what callers of a bulk removal saw.
     *
     * @param c the collection whose membership decides the answer
     * @param value the value to test for membership
     * @return {@code true} if {@code c} reports {@code value} as a member
     */
    private static boolean containsSafely(final Collection<?> c, final Object value) {
        try {
            return c.contains(value);
        } catch (final NullPointerException | ClassCastException e) {
            return false;
        }
    }

    /**
     * Removes all occurrences of the specified elements from their corresponding key collections in this Multimap.
     *
     * <p>For each entry in the provided map, all occurrences of the entry's values are removed from
     * the collection associated with the entry's key in this Multimap. Keys whose collections become
     * empty after removal are automatically removed from the Multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> listMultimap = ListMultimap.of("a", 1, "b", 2, "a", 2, "a", 2);
     * listMultimap.removeValues(N.asMap("a", N.asList(2)));
     * // listMultimap now contains: {"a": [1], "b": [2]}
     * }</pre>
     *
     * <p>If {@code m} is this multimap's backing map, the method drops all mappings with
     * nonempty collections. It leaves previously empty mappings and any retained references
     * to the removed collections intact.</p>
     *
     * @param m the map whose keys and collections of elements are to be removed from this Multimap
     * @return {@code true} if at least one element was successfully removed from the collections of values associated with the specified keys, {@code false} otherwise
     * @see #removeValues(Object, Collection)
     * @see #removeValues(Multimap)
     */
    public boolean removeValues(final Map<?, ? extends Collection<?>> m) {
        if (N.isEmpty(m)) {
            return false;
        }

        if (m == backingMap) {
            return removeAllNonEmptyEntries();
        }

        boolean wasModified = false;

        for (final Map.Entry<?, ? extends Collection<?>> e : m.entrySet()) {
            wasModified |= removeValues(e.getKey(), e.getValue());
        }

        return wasModified;
    }

    /**
     * Removes all occurrences of the specified elements from their corresponding key collections in this Multimap.
     *
     * <p>For each key in the provided Multimap, all occurrences of its associated values are removed from
     * the collection mapped to the same key in this Multimap. Keys whose collections become empty after
     * removal are automatically removed from this Multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap1 = N.newListMultimap();
     * multimap1.putValues("key1", Arrays.asList(1, 2, 3, 2));
     * multimap1.putValues("key2", Arrays.asList(4, 5));
     *
     * ListMultimap<String, Integer> multimap2 = N.newListMultimap();
     * multimap2.putValues("key1", Arrays.asList(2, 3));
     *
     * multimap1.removeValues(multimap2);
     * // multimap1 now contains: {key1=[1], key2=[4, 5]}
     * }</pre>
     *
     * <p>{@code m} may be this very instance or a distinct multimap wrapping this multimap's backing map:
     * every value is removed, which empties this multimap except for a key already mapped to an empty value
     * collection - such a key has nothing to remove, so it is kept and does not contribute to the returned
     * {@code boolean}. For that self/aliased case the value collections are dropped rather than emptied, so a
     * caller still holding one of them - through the map handed to a {@code wrap} factory, say - sees its
     * contents unchanged.</p>
     *
     * @param m the Multimap whose keys and collections of elements are to be removed from this Multimap
     * @return {@code true} if at least one element was successfully removed from the collections of values associated with the specified keys, {@code false} otherwise
     * @implNote Delegates to {@link #removeValues(Map)}. Passing this very instance or another multimap wrapping
     *           the same backing map is handled in a single pass over the entry set, in time proportional to the
     *           number of keys.
     * @see #removeValues(Object, Collection)
     * @see #removeValues(Map)
     */
    public boolean removeValues(final Multimap<?, ?, ?> m) {
        return m != null && removeValues(m.backingMap);
    }

    /**
     * Removes a single occurrence of the specified value from all collections where the key satisfies the given predicate.
     * This method allows conditional removal based on key properties.
     *
     * <p>The method works in two phases:</p>
     * <ol>
     *   <li>Identifies all keys that satisfy the predicate</li>
     *   <li>For each matching key, removes one occurrence of the specified value from its collection</li>
     * </ol>
     *
     * <p>Keys with empty collections after removal are automatically removed from the Multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("active", Arrays.asList(1, 2, 1, 3));
     * multimap.putValues("inactive", Arrays.asList(1, 2, 3));
     * multimap.putValues("archived", Arrays.asList(1, 2));
     *
     * // Remove value 1 from keys that don't equal "archived"
     * multimap.removeEntriesIf(key -> !key.equals("archived"), 1);
     * // "active" -> [2, 1, 3], "inactive" -> [2, 3], "archived" -> [1, 2]
     * }</pre>
     *
     * @param keyPredicate the predicate that determines which keys to process
     * @param value the value to be removed from matching collections
     * @return {@code true} if at least one value was removed from any collection,
     *         {@code false} if no values were removed (either no keys matched or value not found)
     * @throws IllegalArgumentException if {@code keyPredicate} is {@code null}.
     * @see #removeEntry(Object, Object)
     * @see #removeValuesIf(Predicate, Collection)
     */
    public boolean removeEntriesIf(final Predicate<? super K> keyPredicate, final Object value) throws IllegalArgumentException {
        N.checkArgNotNull(keyPredicate, cs.keyPredicate);

        return removeEntriesIf((key, values) -> keyPredicate.test(key), value);
    }

    /**
     * Removes a single occurrence of the specified value from the collections of values associated with keys that satisfy the specified entry predicate.
     *
     * <p>This method iterates over the key-value pairs in the Multimap and applies the predicate to each pair. If the predicate returns {@code true},
     * it retrieves the collection of values associated with the key and attempts to remove a single occurrence of the specified value from it.
     * If the value is successfully removed and the collection becomes empty as a result, the key is also removed from the Multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("small", Arrays.asList(1, 2, 1));
     * multimap.putValues("large", Arrays.asList(1, 2, 3, 4, 5));
     *
     * // Remove value 1 from collections with more than 3 elements
     * multimap.removeEntriesIf((key, values) -> values.size() > 3, 1);
     * // multimap now contains: {small=[1, 2, 1], large=[2, 3, 4, 5]}
     * }</pre>
     *
     * @param entryPredicate the predicate to be applied to each key and its value collection in the Multimap
     * @param value the value to be removed from the collections of values associated with the keys that satisfy the predicate
     * @return {@code true} if at least one value was successfully removed from the collections of values associated with the keys that satisfy the predicate, {@code false} otherwise
     * @throws IllegalArgumentException if {@code entryPredicate} is {@code null}.
     * @see #removeEntriesIf(Predicate, Object)
     * @see #removeEntry(Object, Object)
     * @see Collection#remove(Object)
     */
    public boolean removeEntriesIf(final BiPredicate<? super K, ? super V> entryPredicate, final Object value) throws IllegalArgumentException {
        N.checkArgNotNull(entryPredicate, cs.entryPredicate);

        boolean wasModified = false;

        for (final K k : matchingKeys(entryPredicate, false)) {
            wasModified |= removeEntry(k, value);
        }

        return wasModified;
    }

    /**
     * Removes all occurrences of the specified values from collections where the key satisfies the given predicate.
     * This method enables bulk conditional removal based on key properties.
     *
     * <p>For each key that satisfies the predicate, all occurrences of all specified values
     * are removed from its collection. This is more efficient than repeatedly calling
     * {@link #removeEntry(Object, Object)} for each key/value pair.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> multimap = N.newListMultimap();
     * multimap.putValues("fruits", Arrays.asList("apple", "banana", "apple", "orange"));
     * multimap.putValues("vegetables", Arrays.asList("carrot", "apple", "tomato"));
     * multimap.putValues("berries", Arrays.asList("strawberry", "apple"));
     *
     * // Remove "apple" and "orange" from keys starting with "f"
     * Set<String> toRemove = Set.of("apple", "orange");
     * multimap.removeValuesIf(key -> key.startsWith("f"), toRemove);
     * // "fruits" -> ["banana"], "vegetables" unchanged, "berries" unchanged
     * }</pre>
     *
     * <p><b>Note:</b> This method mutates this Multimap in place. If all values are removed
     * from a key's collection, the key is removed from the Multimap.</p>
     *
     * <p>Membership is determined by {@code valuesToRemove.contains(value)}, preserving {@code valuesToRemove}'s
     * comparator or identity-based membership rules. If {@code valuesToRemove} is itself a selected
     * value collection returned by {@link #get(Object)}, its contents are used for every selected
     * key before the collection is cleared.</p>
     * <p>If selected keys share a value collection, every selected key whose matching values were removed
     * and whose collection is now empty is removed. Keys outside the predicate and collections that were
     * already empty before this operation are left in place.</p>
     *
     * @param keyPredicate the predicate that determines which keys to process
     * @param valuesToRemove the collection of values to remove from matching collections
     * @return {@code true} if any values were removed from any collection,
     *         {@code false} if no changes were made (no keys matched, values not found, or values collection empty)
     * @throws IllegalArgumentException if {@code keyPredicate} is {@code null}.
     * @see #removeValues(Object, Collection)
     * @see #removeKeysIf(Predicate)
     */
    public boolean removeValuesIf(final Predicate<? super K> keyPredicate, final Collection<?> valuesToRemove) throws IllegalArgumentException {
        N.checkArgNotNull(keyPredicate, cs.keyPredicate);

        return removeValuesIf((key, values) -> keyPredicate.test(key), valuesToRemove);
    }

    /**
     * Removes all occurrences of the specified elements from the collections of values associated with keys that satisfy the specified predicate.
     *
     * <p>This method iterates over the keys in the Multimap and applies the predicate to each key-value pair. If the predicate returns {@code true},
     * it retrieves the collection of values associated with the key and attempts to remove all occurrences of the elements from it.
     * If the elements are successfully removed and the collection becomes empty as a result, the key is also removed from the Multimap.</p>
     *
     * <p>As with {@link #removeValuesIf(Predicate, Collection)}, membership is determined using
     * {@code valuesToRemove.contains(value)}. A selected value collection passed as {@code valuesToRemove}
     * is cleared last. If selected keys share a collection that becomes empty, each is removed.
     * Unselected keys and collections that were already empty are left in place.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("small", Arrays.asList(1, 2, 3));
     * multimap.putValues("large", Arrays.asList(1, 2, 3, 4, 5, 6));
     *
     * // Remove 1 and 2 from collections with more than 4 elements
     * multimap.removeValuesIf((key, values) -> values.size() > 4, Arrays.asList(1, 2));
     * // multimap now contains: {small=[1, 2, 3], large=[3, 4, 5, 6]}
     * }</pre>
     *
     * @param entryPredicate the predicate to be applied to each key and its value collection in the Multimap
     * @param valuesToRemove the collection of elements to be removed from the collections of values associated with the keys that satisfy the predicate
     * @return {@code true} if at least one element was successfully removed from the collections of values associated with the keys that satisfy the predicate, {@code false} otherwise
     * @throws IllegalArgumentException if {@code entryPredicate} is {@code null}.
     * @see #removeValuesIf(Predicate, Collection)
     * @see #removeValues(Object, Collection)
     * @see Collection#removeAll(Collection)
     */
    public boolean removeValuesIf(final BiPredicate<? super K, ? super V> entryPredicate, final Collection<?> valuesToRemove) throws IllegalArgumentException {
        N.checkArgNotNull(entryPredicate, cs.entryPredicate);

        if (N.isEmpty(valuesToRemove)) {
            return false;
        }

        return removeValuesFromKeys(matchingKeys(entryPredicate, true), valuesToRemove);
    }

    private List<K> matchingKeys(final BiPredicate<? super K, ? super V> predicate, final boolean requireValues) {
        // Finish testing before mutating. A list preserves encounter order and distinct identity keys
        // that would collapse in a HashSet, even if two of the keys are equal.
        List<K> matches = null;

        for (final Map.Entry<K, V> entry : backingMap.entrySet()) {
            final V values = entry.getValue();

            if (predicate.test(entry.getKey(), values) && (!requireValues || N.notEmpty(values))) {
                if (matches == null) {
                    matches = new ArrayList<>();
                }

                matches.add(entry.getKey());
            }
        }

        return matches == null ? Collections.emptyList() : matches;
    }

    private boolean removeValuesFromKeys(final List<K> keys, final Collection<?> valuesToRemove) {
        boolean wasModified = false;
        int deferred = 0;

        for (int i = 0; i < keys.size(); i++) {
            final K key = keys.get(i);
            final V values = backingMap.get(key);

            if (values == valuesToRemove) {
                // Keep the original contains() semantics for later keys, including custom comparators.
                // The consumed prefix of the private match list can hold the keys to clear last.
                keys.set(deferred++, key);
            } else if (values != null) {
                if (values.isEmpty()) {
                    // A prior selected key emptied this shared collection (or its backing collection).
                    backingMap.remove(key);
                } else if (removeMatchingValues(values, valuesToRemove)) {
                    wasModified = true;

                    if (values.isEmpty()) {
                        backingMap.remove(key);
                    }
                }
            }
        }

        if (deferred > 0) {
            valuesToRemove.clear();
            for (int i = 0; i < deferred; i++) {
                backingMap.remove(keys.get(i));
            }
            return true;
        }

        return wasModified;
    }

    /**
     * Removes all entries (keys and their associated value collections) where the key satisfies the given predicate.
     * This is a bulk removal operation for entire mappings based on key criteria.
     *
     * <p>This method is useful for filtering out entire key-value mappings based on key properties,
     * such as removing expired entries, inactive items, or entries matching certain patterns.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("user1", Arrays.asList(1, 2, 3));
     * multimap.putValues("admin1", Arrays.asList(4, 5));
     * multimap.putValues("user2", Arrays.asList(6, 7));
     * multimap.putValues("guest1", Arrays.asList(8));
     *
     * // Remove all non-admin entries
     * multimap.removeKeysIf(key -> !key.startsWith("admin"));
     * // Only "admin1" -> [4, 5] remains
     *
     * // Remove entries with numeric suffix greater than 5
     * multimap.removeKeysIf(key -> {
     *     String suffix = key.substring(key.length() - 1);
     *     return Integer.parseInt(suffix) > 5;
     * });
     * }</pre>
     *
     * @param keyPredicate the predicate that determines which entries to remove
     * @return {@code true} if any entries were removed from the Multimap,
     *         {@code false} if no entries matched the predicate
     * @throws IllegalArgumentException if {@code keyPredicate} is {@code null}.
     * @see #removeAll(Object)
     * @see #removeKeysIf(BiPredicate)
     */
    public boolean removeKeysIf(final Predicate<? super K> keyPredicate) throws IllegalArgumentException {
        N.checkArgNotNull(keyPredicate, cs.keyPredicate);

        return removeKeysIf((key, values) -> keyPredicate.test(key));
    }

    /**
     * Removes all entries where both the key and its value collection satisfy the given predicate.
     * This method provides fine-grained control by considering both key and value collection properties.
     *
     * <p>Unlike {@link #removeKeysIf(Predicate)}, this method passes both the key and its entire
     * value collection to the predicate, allowing decisions based on collection properties
     * such as size, specific contents, or other aggregate conditions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("small", Arrays.asList(1, 2));
     * multimap.putValues("medium", Arrays.asList(1, 2, 3, 4));
     * multimap.putValues("large", Arrays.asList(1, 2, 3, 4, 5, 6));
     *
     * // Remove entries with more than 3 values
     * multimap.removeKeysIf((key, values) -> values.size() > 3);
     * // Only "small" -> [1, 2] remains
     *
     * // Remove entries where key length equals collection size
     * multimap.removeKeysIf((key, values) -> key.length() == values.size());
     *
     * // Remove entries containing a specific value
     * multimap.removeKeysIf((key, values) -> values.contains(42));
     * }</pre>
     *
     * @param entryPredicate the bi-predicate that accepts a key and its value collection
     * @return {@code true} if any entries were removed, {@code false} if no entries matched
     * @throws IllegalArgumentException if {@code entryPredicate} is {@code null}.
     * @see #removeKeysIf(Predicate)
     */
    public boolean removeKeysIf(final BiPredicate<? super K, ? super V> entryPredicate) throws IllegalArgumentException {
        N.checkArgNotNull(entryPredicate, cs.entryPredicate);

        final List<K> keys = matchingKeys(entryPredicate, false);

        for (final K key : keys) {
            removeAll(key);
        }

        return !keys.isEmpty();
    }

    /**
     * Replaces the first occurrence of an old value with a new value in the collection associated with the given key.
     *
     * <p>Only a {@link List} value collection keeps the replaced element's position (the element is set in
     * place). Other collections remove one occurrence and add the replacement. Where the new value
     * lands is up to that collection: a sorted set places it by its ordering, while an insertion-ordered set
     * ({@link java.util.LinkedHashSet}) or a {@link java.util.Deque} appends it at the end.</p>
     *
     * <p>For a sorted set, an ordinary {@link HashSet}, {@link LinkedHashSet},
     * {@link EnumSet}, {@link IdentityHashSet} or {@link CopyOnWriteArraySet}, a replacement
     * that would duplicate a distinct member is rejected before the old member is removed.
     * For a set with an unknown membership rule, the set itself decides whether to accept the
     * replacement. To restore the stored member after a rejection, the method may keep a
     * temporary copy of the original members. Restoration by re-insertion may change their
     * iteration order.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> multimap = N.newListMultimap();
     * multimap.putValues("colors", Arrays.asList("red", "blue", "red", "green"));
     *
     * // Replace first "red" with "orange"
     * multimap.replaceEntry("colors", "red", "orange");
     * // "colors" -> ["orange", "blue", "red", "green"]
     *
     * // Try to replace non-existent value
     * boolean replaced = multimap.replaceEntry("colors", "yellow", "purple");
     * // replaced is false, collection unchanged
     *
     * // SetMultimap example
     * SetMultimap<String, Integer> setMap = N.newSetMultimap();
     * setMap.putValues("nums", Arrays.asList(1, 2, 3));
     * setMap.replaceEntry("nums", 2, 20);   // Removes 2, adds 20
     * }</pre>
     *
     * @param key the key whose value collection should be modified
     * @param oldValue the value to be replaced (can be null)
     * @param newValue the value to replace with (can be null)
     * @return {@code true} if the old value was found and replaced,
     *         {@code false} if the key doesn't exist or old value not found
     * @throws IllegalStateException if a non-list collection rejects the replacement.
     *         The method attempts to restore the original member and reports any restoration
     *         failure as a suppressed exception.
     * @see #replaceValues(Object, Collection)
     * @see #replaceEntriesIf(Predicate, Object, Object)
     */
    public boolean replaceEntry(final K key, final E oldValue, final E newValue) throws IllegalStateException {
        final V val = backingMap.get(key);

        if (val == null) {
            return false;
        }

        return replaceEntry(key, val, oldValue, newValue);
    }

    /**
     * Replaces the first occurrence of {@code oldValue} with {@code newValue} in the known-present {@code value} collection.
     *
     * @param key the key mapped to {@code value}
     * @param value the live value collection currently mapped to {@code key}; must not be {@code null}
     * @param oldValue the value to replace
     * @param newValue the replacement value
     * @return {@code true} if {@code oldValue} was found and replaced
     * @throws IllegalStateException if a non-List {@code value} rejects {@code newValue}
     */
    private boolean replaceEntry(final K key, final V value, final E oldValue, final E newValue) throws IllegalStateException {
        if (value instanceof List) {
            final List<E> list = (List<E>) value;

            if (list instanceof RandomAccess) {
                for (int i = 0, len = list.size(); i < len; i++) {
                    if (N.equals(oldValue, list.get(i))) {
                        list.set(i, newValue);
                        return true;
                    }
                }
            } else {
                // One ListIterator pass, not indexOf() followed by set(index, ..), which would walk a
                // linked list twice.
                final ListIterator<E> iter = list.listIterator();

                while (iter.hasNext()) {
                    if (N.equals(oldValue, iter.next())) {
                        iter.set(newValue);
                        return true;
                    }
                }
            }
        } else {
            final boolean duplicate;

            try {
                duplicate = isKnownSetDuplicate(value, oldValue, newValue);
            } catch (final RuntimeException ex) {
                // A failed hash or comparator lookup must not replace a stored member with
                // the caller's equal lookup object, or move it to the end of a linked set.
                if (!value.contains(oldValue)) {
                    return false;
                }

                throw replacementFailure(key, value, ex, null, "Failed to add the new value: %s for key: %s for replacement", newValue, key);
            }

            if (duplicate) {
                if (!value.contains(oldValue)) {
                    return false;
                }

                throw new IllegalStateException(Strings.lenientFormat("Failed to add the new value: %s for key: %s (already present)", newValue, key));
            }

            return replaceNonListEntry(key, value, oldValue, newValue);
        }

        return false;
    }

    private boolean replaceNonListEntry(final K key, final Collection<E> values, final E oldValue, final E newValue) {
        E original = oldValue;
        List<E> candidates = null;
        boolean standardEquality = false;

        if (values instanceof NavigableSet<E> sorted) {
            // A lookup for "RED" can remove the stored "Red". Retain that exact member for rollback.
            original = sorted.ceiling(oldValue);
        } else if (values instanceof Set<?> && !N.hasKnownSetEquality(values)) {
            if (!values.contains(oldValue)) {
                return false;
            }

            // Opaque sets (e.g. a view of a comparator map) expose no way to retrieve the
            // matching member. On failure the set's own contains identifies the missing one.
            candidates = new ArrayList<>(values);
        } else if (values instanceof Multiset<E> counts) {
            final int oldCount = counts.getCount(oldValue);

            if (oldCount == 0) {
                return false;
            }

            if (oldCount == 1) {
                if (counts.isNavigableBacked()) {
                    // Retrieve the exact stored representative (e.g. "Red" for lookup "RED") in O(log n) without copying.
                    original = counts.ceilingStoredKey(oldValue);
                } else if (counts.usesStandardEqualsMap()) {
                    standardEquality = true;
                } else if (!counts.hasIdentityKeySemantics()) {
                    // Opaque backing maps (e.g. wrapped comparator maps) expose no direct lookup for the stored key.
                    candidates = new ArrayList<>(counts.elementSet());
                }
            }
        } else if (!(values instanceof Set<?>)) {
            for (final E member : values) {
                if (N.equals(oldValue, member)) {
                    original = member;
                    break;
                }
            }
        } else if (!(values instanceof IdentityHashSet<?> || values instanceof EnumSet<?>) && !N.isBuiltinScalar(newValue)) {
            // An ordinary hash set can still reject a custom key on insertion after a
            // successful contains() probe. Keep the stored reference until the add succeeds.
            if (!values.contains(oldValue)) {
                return false;
            }
            standardEquality = true;
        }

        if (standardEquality) {
            final boolean equal;
            try {
                equal = N.equals(oldValue, newValue);
                if (equal) {
                    // Replacing an equal member requires removal first. A second hash or
                    // equality check can fail, so find the exact reference needed for recovery.
                    final Collection<E> members;
                    if (values instanceof Multiset<E> counts) {
                        counts.getCount(newValue);
                        members = counts.elementSet();
                    } else {
                        members = values;
                    }

                    for (final E member : members) {
                        if (N.equals(oldValue, member)) {
                            original = member;
                            break;
                        }
                    }
                }
            } catch (final RuntimeException | Error ex) {
                throw replacementFailure(key, values, ex, null, "Failed to add the new value: %s for key: %s for replacement", newValue, key);
            }

            if (!equal) {
                return replaceDistinctMember(key, values, oldValue, newValue);
            }
        }

        if (!values.remove(oldValue)) {
            return false;
        }

        Throwable rejected = null;

        try {
            if (values.add(newValue)) {
                return true;
            }
        } catch (final RuntimeException | Error ex) {
            rejected = ex;
        }

        Throwable rollback = null;

        try {
            if (candidates != null) {
                for (final E member : candidates) {
                    if (!values.contains(member)) {
                        original = member;
                        break;
                    }
                }
            }

            if (!values.add(original)) {
                rollback = new IllegalStateException("The collection refused the original value");
            }
        } catch (final RuntimeException | Error ex) {
            rollback = ex;
        }

        throw replacementFailure(key, values, rejected, rollback, "Failed to add the new value: %s for key: %s for replacement", newValue, key);
    }

    // Insert first so a failed hash, equality check or count increment leaves the old
    // representative and its position in a linked collection unchanged.
    private boolean replaceDistinctMember(final K key, final Collection<E> values, final E oldValue, final E newValue) {
        final boolean added;
        try {
            added = values.add(newValue);
        } catch (final RuntimeException | Error ex) {
            throw replacementFailure(key, values, ex, null, "Failed to add the new value: %s for key: %s for replacement", newValue, key);
        }

        if (!added) {
            throw replacementFailure(key, values, null, null, "Failed to add the new value: %s for key: %s for replacement", newValue, key);
        }

        try {
            if (values.remove(oldValue)) {
                return true;
            }
        } catch (final RuntimeException | Error ex) {
            try {
                values.remove(newValue);
            } catch (final RuntimeException | Error rollbackEx) {
                if (rollbackEx != ex) {
                    ex.addSuppressed(rollbackEx);
                }
            }
            throw ex;
        }

        values.remove(newValue);
        return false;
    }

    // Test for a *different* member under the set's own rule. Two spellings of the same
    // member in a case-insensitive set can legitimately replace one another.
    @SuppressWarnings("unchecked")
    private static <E> boolean isKnownSetDuplicate(final Collection<E> value, final E oldValue, final E newValue) {
        if (oldValue == newValue || !(value instanceof Set<?>)) {
            return false;
        }

        if (value instanceof SortedSet<E> sorted) {
            try {
                final Comparator<? super E> cmp = sorted.comparator();
                final int order = cmp == null ? ((Comparable<? super E>) oldValue).compareTo(newValue) : cmp.compare(oldValue, newValue);
                return order != 0 && sorted.contains(newValue);
            } catch (final RuntimeException ex) {
                // Replacing the sole member is possible even if old and new are incomparable.
                return false;
            }
        }

        // A set backed by an arbitrary map can use a comparator without being a SortedSet.
        return N.hasKnownSetEquality(value) && value.contains(newValue) && (value instanceof IdentityHashSet<?> || !N.equals(oldValue, newValue));
    }

    @FunctionalInterface
    private interface ValueSnapshot<T> {
        boolean addTo(Collection<T> target);
    }

    private static <T> ValueSnapshot<T> snapshot(final Collection<? extends T> source) {
        // Unwrap ImmutableCollection.wrap(...) so wrapped nCopies/Multiset keep compact snapshots and overflow guards.
        final Collection<? extends T> unwrapped = N.occurrenceSource(source);

        if (unwrapped instanceof Multiset<? extends T> counts && N.useMultisetCounts(counts, counts.size())) {
            // Snapshot representatives in encounter order without allocating an entry per key.
            // Equal but distinct keys in an identity map must stay separate.
            final InternalUtil.RunSnapshot<T> runs = new InternalUtil.RunSnapshot<>(counts);
            long sum = 0;

            for (int i = 0; i < runs.size(); i++) {
                sum += runs.count(i);
            }

            final long total = sum;

            return target -> {
                if (runs.isEmpty()) {
                    return false;
                }

                if (target instanceof Multiset<T> result) {
                    for (int i = 0; i < runs.size(); i++) {
                        result.add(runs.get(i), runs.count(i));
                    }
                    return true;
                }

                if (target.getClass() == CopyOnWriteArraySet.class) {
                    // Publish all distinct elements in a single addAll to avoid O(k^2) backing-array copies.
                    return target.addAll(runs);
                }

                if (target instanceof Set<?> && (N.hasKnownSetEquality(target) || target.getClass() == java.util.TreeSet.class
                        || target.getClass() == ConcurrentSkipListSet.class)) {
                    boolean modified = false;

                    for (int i = 0; i < runs.size(); i++) {
                        modified |= target.add(runs.get(i));
                    }

                    return modified;
                }

                // Several individually valid runs can overflow when expanded together.
                if (usesArrayForBulkAdd(target)) {
                    final int capacity = N.checkedResultSize(target.size() + total);

                    if (target.getClass() == ArrayList.class) {
                        // Reserve the exact final capacity once to avoid repeated incremental resizes.
                        final ArrayList<T> list = (ArrayList<T>) target;
                        list.ensureCapacity(capacity);

                        for (int i = 0; i < runs.size(); i++) {
                            N.appendCopies(list, runs.get(i), runs.count(i));
                        }

                        return true;
                    }

                    if (target.getClass() == CopyOnWriteArrayList.class) {
                        // Materialize once and publish in a single addAll to avoid O(k * N) backing-array copies.
                        final Object[] expanded = new Object[(int) total];
                        int offset = 0;

                        for (int i = 0; i < runs.size(); i++) {
                            final int count = runs.count(i);
                            N.fill(expanded, offset, offset + count, runs.get(i));
                            offset += count;
                        }

                        @SuppressWarnings("unchecked")
                        final List<T> batch = Arrays.asList((T[]) expanded);
                        return target.addAll(batch);
                    }
                }

                boolean modified = false;

                for (int i = 0; i < runs.size(); i++) {
                    modified |= appendValues(target, Collections.nCopies(runs.count(i), runs.get(i)));
                }

                return modified;
            };
        }

        if (N.isCopiesList(unwrapped)) {
            return target -> appendValues(target, unwrapped);
        }

        // Collection.toArray owns its storage. Keep that one array instead of copying it
        // again in ArrayList(Collection) when the source is a set or a multiset.
        @SuppressWarnings("unchecked")
        final List<? extends T> copy = source.getClass() == ArrayList.class ? new ArrayList<>(source) : Arrays.asList((T[]) source.toArray());
        return target -> appendValues(target, copy);
    }

    /**
     * Replaces the contents of a live collection. Callers remove the key for an empty
     * replacement. They can pass the live collection itself to keep its current contents.
     *
     * @param key the key associated with the target collection
     * @param target the live value collection to refill in place
     * @param replacement the new contents; must not be empty
     * @throws IllegalStateException if {@code target} rejects the replacement
     */
    private void replaceCollectionContents(final K key, final V target, final Collection<? extends E> replacement) {
        if (replacement != target) {
            // Even an unmodifiable replacement may be a view of the target.
            replaceFromSnapshot(key, target, snapshot(replacement));
        }
    }

    private void replaceFromSnapshot(final K key, final V target, final ValueSnapshot<E> replacement) {
        final ValueSnapshot<E> previous = target.isEmpty() ? null : snapshot(target);
        Throwable rejected = null;

        try {
            target.clear();

            if (replacement.addTo(target)) {
                return;
            }
        } catch (final RuntimeException | Error ex) {
            rejected = ex;
        }

        Throwable rollback = null;

        try {
            target.clear();

            if (previous != null && !previous.addTo(target)) {
                rollback = new IllegalStateException("The collection refused its previous contents");
            }
        } catch (final RuntimeException | Error ex) {
            rollback = ex;
        }

        throw replacementFailure(key, target, rejected, rollback, "Failed to replace values for key: %s", key);
    }

    private IllegalStateException replacementFailure(final K key, final Collection<E> values, final Throwable rejected, final Throwable rollback,
            final String format, final Object... args) {
        // Recovery (including evicting an emptied key) must precede any user toString() call,
        // because an Error thrown while formatting the message would otherwise bypass cleanup.
        Throwable cleanupFailure = null;

        try {
            if (values.isEmpty()) {
                backingMap.remove(key);
            }
        } catch (final RuntimeException | Error ex) {
            cleanupFailure = ex;
        }

        final Throwable failure;

        if (rejected instanceof Error) {
            failure = rejected;
        } else {
            try {
                failure = new IllegalStateException(Strings.lenientFormat(format, args), rejected);
            } catch (final Error formatError) {
                if (rejected != null && rejected != formatError) {
                    formatError.addSuppressed(rejected);
                }
                if (rollback != null && rollback != formatError && rollback != rejected) {
                    formatError.addSuppressed(rollback);
                }
                if (cleanupFailure != null && cleanupFailure != formatError && cleanupFailure != rejected && cleanupFailure != rollback) {
                    formatError.addSuppressed(cleanupFailure);
                }
                throw formatError;
            }
        }

        if (rollback != null && rollback != failure) {
            failure.addSuppressed(rollback);
        }

        if (cleanupFailure != null && cleanupFailure != failure && cleanupFailure != rollback) {
            failure.addSuppressed(cleanupFailure);
        }

        if (failure instanceof Error error) {
            throw error;
        }

        return (IllegalStateException) failure;
    }

    /**
     * Replaces one occurrence of an old value with a new value in all collections where the key matches the predicate.
     * This allows targeted replacement across multiple keys based on key properties.
     *
     * <p>For each key that satisfies the predicate, this method will replace only the FIRST
     * occurrence of the old value in that key's collection. Different keys may have the
     * replacement happen at different positions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("user_123", Arrays.asList(99, 85, 99, 92));
     * multimap.putValues("user_456", Arrays.asList(78, 99, 88));
     * multimap.putValues("admin_001", Arrays.asList(99, 99, 95));
     *
     * // Replace first occurrence of 99 with 100 for all user keys
     * multimap.replaceEntriesIf(key -> key.startsWith("user_"), 99, 100);
     * // "user_123" -> [100, 85, 99, 92]
     * // "user_456" -> [78, 100, 88]
     * // "admin_001" -> [99, 99, 95] (unchanged)
     *
     * // Update default timeout value for test environments
     * multimap.replaceEntriesIf(key -> key.contains("test"), 30, 60);
     * }</pre>
     *
     * <p>This method is not atomic: keys are processed in the backing map's iteration order and each is
     * updated in place, so if a later key fails the updates already made to earlier keys remain.</p>
     *
     * @param keyPredicate the predicate to test each key
     * @param oldValue the value to be replaced in matching collections
     * @param newValue the replacement value
     * @return {@code true} if at least one replacement was made,
     *         {@code false} if no keys matched or old value was not found
     * @throws IllegalArgumentException if {@code keyPredicate} is {@code null}.
     * @throws IllegalStateException if a Set-based value collection rejects the new value (e.g. the new value already exists in that collection)
     * @see #replaceEntriesIf(BiPredicate, Object, Object)
     * @see #replaceEntry(Object, Object, Object)
     * @see #replaceValuesIf(Predicate, Collection)
     */
    public boolean replaceEntriesIf(final Predicate<? super K> keyPredicate, final E oldValue, final E newValue)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(keyPredicate, cs.keyPredicate);

        return replaceEntriesIf((key, values) -> keyPredicate.test(key), oldValue, newValue);
    }

    /**
     * Replaces a single occurrence of the specified old value with the new value for keys that satisfy the specified predicate in this Multimap.
     *
     * <p>This method iterates over the keys in the Multimap and applies the predicate to each key-value pair. If the predicate returns {@code true},
     * it retrieves the collection of values associated with the key and attempts to replace a single occurrence of the old value with the new value.
     * If the old value is successfully replaced, the method returns {@code true}. If the old value is not found in the collection of values associated with the key,
     * no change is made for that key.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("small", Arrays.asList(1, 2, 3));
     * multimap.putValues("large", Arrays.asList(1, 2, 3, 4, 5));
     *
     * // Replace 1 with 100 in collections with more than 3 elements
     * multimap.replaceEntriesIf((key, values) -> values.size() > 3, 1, 100);
     * // multimap now contains: {small=[1, 2, 3], large=[100, 2, 3, 4, 5]}
     * }</pre>
     *
     * <p>This method is not atomic: keys are processed in the backing map's iteration order and each is
     * updated in place, so if a later key fails the updates already made to earlier keys remain.</p>
     *
     * @param entryPredicate the predicate to be applied to each key and its value collection in the Multimap
     * @param oldValue the old value to be replaced in the collections of values associated with the keys that satisfy the predicate
     * @param newValue the new value to replace the old value in the collections of values associated with the keys that satisfy the predicate
     * @return {@code true} if at least one old value was successfully replaced in the collections of values associated with the keys that satisfy the predicate, {@code false} otherwise
     * @throws IllegalArgumentException if {@code entryPredicate} is {@code null}.
     * @throws IllegalStateException if a Set-based value collection rejects the new value (e.g. the new value already exists in that collection)
     * @see #replaceEntriesIf(Predicate, Object, Object)
     * @see #replaceEntry(Object, Object, Object)
     */
    public boolean replaceEntriesIf(final BiPredicate<? super K, ? super V> entryPredicate, final E oldValue, final E newValue)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(entryPredicate, cs.entryPredicate);

        boolean wasModified = false;

        for (final Map.Entry<K, V> entry : backingMap.entrySet()) {
            if (entryPredicate.test(entry.getKey(), entry.getValue())) {
                wasModified |= replaceEntry(entry.getKey(), entry.getValue(), oldValue, newValue); //NOSONAR
            }
        }

        return wasModified;
    }

    /**
     * Replaces all values associated with the specified key with a collection of new values.
     * This is a bulk replacement operation that clears the existing collection and adds new values.
     *
     * <p>If {@code newValues} is {@code null} or empty, the specified key is removed from this Multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("scores", Arrays.asList(85, 92, 78, 88, 91));
     *
     * // Replace all scores with a single average
     * multimap.replaceValues("scores", Arrays.asList(87));
     * // "scores" -> [87]
     *
     * // Consolidate multiple statuses to a single status
     * ListMultimap<String, String> statusMap = N.newListMultimap();
     * statusMap.putValues("status", Arrays.asList("pending", "processing", "pending"));
     * statusMap.replaceValues("status", Arrays.asList("completed"));
     * // "status" -> ["completed"]
     *
     * // No effect on non-existent key
     * boolean replaced = statusMap.replaceValues("missing", Arrays.asList("completed"));
     * // replaced is false
     * }</pre>
     *
     * @param key the key whose entire value collection should be replaced
     * @param newValues the new values that will replace all existing values; if {@code null} or
     *                  empty, the key is removed from this Multimap
     * @return {@code true} if the key existed (values were replaced or the key was removed),
     *         {@code false} if the key was not present in the Multimap
     * @throws IllegalStateException if the configured value collection rejects the replacement;
     *         the previous contents are restored when the collection permits it
     * @see #replaceEntry(Object, Object, Object)
     * @see #put(Object, Object)
     */
    public boolean replaceValues(final K key, final Collection<? extends E> newValues) throws IllegalStateException {
        final V val = backingMap.get(key);

        if (val == null) {
            return false;
        }

        if (N.isEmpty(newValues)) {
            backingMap.remove(key);

            return true;
        }

        replaceCollectionContents(key, val, newValues);

        return true;
    }

    /**
     * Replaces the entire value collection for keys that satisfy the specified predicate.
     *
     * <p>If {@code newValues} is {@code null} or empty, matching keys are removed from this Multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("key1", Arrays.asList(1, 2, 3));
     * multimap.putValues("key2", Arrays.asList(4, 5));
     *
     * // Replace all values for keys that start with "key"
     * multimap.replaceValuesIf(key -> key.startsWith("key"), Arrays.asList(100, 200));
     * // multimap now contains: {key1=[100, 200], key2=[100, 200]}
     * }</pre>
     *
     * <p>This method is not atomic. When {@code newValues} is not empty, keys are processed in the backing map's
     * iteration order and each matching key is updated in place as it is reached, so if a later key fails the
     * updates already made to earlier keys remain. When {@code newValues} is {@code null} or empty, the predicate
     * is first applied to every key and the matching keys are removed only afterwards, so if the predicate throws,
     * no key is removed. In both cases the predicate must not structurally modify this Multimap (add or remove
     * keys); doing so typically fails with a {@link java.util.ConcurrentModificationException}.</p>
     *
     * @param keyPredicate the predicate to be applied to each key in the Multimap
     * @param newValues the replacement values; if {@code null} or empty, matching keys are removed
     * @return {@code true} if at least one key was updated or removed, {@code false} otherwise
     * @throws IllegalArgumentException if {@code keyPredicate} is {@code null}.
     * @throws IllegalStateException if a configured value collection rejects the replacement;
     *         that key's previous contents are restored when the collection permits it
     */
    public boolean replaceValuesIf(final Predicate<? super K> keyPredicate, final Collection<? extends E> newValues)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(keyPredicate, cs.keyPredicate);

        return replaceValuesIf((key, values) -> keyPredicate.test(key), newValues);
    }

    /**
     * Replaces the entire value collection for keys whose key-value collections satisfy the specified predicate.
     *
     * <p>If {@code newValues} is {@code null} or empty, matching keys are removed from this Multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("small", Arrays.asList(1, 2, 3));
     * multimap.putValues("large", Arrays.asList(1, 2, 3, 4, 5));
     *
     * // Replace values for collections with more than 3 elements
     * multimap.replaceValuesIf((key, values) -> values.size() > 3, Arrays.asList(100));
     * // multimap now contains: {small=[1, 2, 3], large=[100]}
     * }</pre>
     *
     * <p>This method is not atomic. When {@code newValues} is not empty, keys are processed in the backing map's
     * iteration order and each matching key is updated in place as it is reached, so if a later key fails the
     * updates already made to earlier keys remain. When {@code newValues} is {@code null} or empty, the predicate
     * is first applied to every key and the matching keys are removed only afterwards, so if the predicate throws,
     * no key is removed. In both cases the predicate must not structurally modify this Multimap (add or remove
     * keys); doing so typically fails with a {@link java.util.ConcurrentModificationException}.</p>
     *
     * @param entryPredicate the predicate to be applied to each key and its value collection in the Multimap
     * @param newValues the replacement values; if {@code null} or empty, matching keys are removed
     * @return {@code true} if at least one key was updated or removed, {@code false} otherwise
     * @throws IllegalArgumentException if {@code entryPredicate} is {@code null}.
     * @throws IllegalStateException if a configured value collection rejects the replacement;
     *         that key's previous contents are restored when the collection permits it
     */
    public boolean replaceValuesIf(final BiPredicate<? super K, ? super V> entryPredicate, final Collection<? extends E> newValues)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(entryPredicate, cs.entryPredicate);

        if (backingMap.isEmpty()) {
            return false;
        }

        if (N.isEmpty(newValues)) {
            return removeKeysIf(entryPredicate);
        }

        // Snapshot before any callback or write. The source may be a view of a collection being replaced.
        final ValueSnapshot<E> copiedValues = snapshot(newValues);
        boolean wasModified = false;

        for (final Map.Entry<K, V> entry : backingMap.entrySet()) {
            final V values = entry.getValue();

            if (entryPredicate.test(entry.getKey(), values)) {
                replaceFromSnapshot(entry.getKey(), values, copiedValues);
                wasModified = true;
            }
        }

        return wasModified;
    }

    /**
     * Replaces all values associated with each key in this Multimap according to the provided function.
     *
     * <p>This method iterates over the keys in the Multimap and applies the function to each key-value pair.
     * The function should return a new collection of values that will replace the old collection associated with the key.
     * If the function returns {@code null} or an empty collection, the key is removed from the Multimap.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("numbers", Arrays.asList(1, 2, 3));
     * multimap.putValues("values", Arrays.asList(4, 5));
     *
     * // Double all values
     * multimap.replaceAll((key, values) -> {
     *     List<Integer> doubled = new ArrayList<>();
     *     for (Integer v : values) {
     *         doubled.add(v * 2);
     *     }
     *     return doubled;
     * });
     * // multimap now contains: {numbers=[2, 4, 6], values=[8, 10]}
     * }</pre>
     *
     * <p>If the function returns the same non-empty collection instance that was passed in, that
     * entry is left unchanged. If the function empties the collection in place and returns it, the
     * empty-result rule above applies and the key is removed.</p>
     *
     * <p><b>The collection instance a function returns is not stored.</b> Its <i>contents</i> are copied
     * into the collection already held for that key, which keeps its identity - so a caller still holding a
     * collection from {@link #get(Object)} sees the new values, and returning a different collection
     * implementation does not change the type this Multimap stores.</p>
     *
     * <p>This method is not atomic: keys are processed in the backing map's iteration order and each is
     * updated - or removed - as it is reached, so if a later key fails the replacements and removals already
     * made for earlier keys remain.</p>
     *
     * @param function the function that transforms each key's value collection; must not be {@code null}.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws IllegalStateException if the returned non-empty collection of values cannot be added
     *         back into the existing value collection for a key
     * @see #compute(Object, BiFunction)
     * @see #replaceValuesIf(BiPredicate, Collection)
     */
    public void replaceAll(final BiFunction<? super K, ? super V, ? extends V> function) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(function, cs.function);

        final Iterator<Map.Entry<K, V>> iter = backingMap.entrySet().iterator();

        while (iter.hasNext()) {
            final Map.Entry<K, V> entry = iter.next();
            final V value = entry.getValue();
            final V newValue = function.apply(entry.getKey(), value);

            // Emptiness first: the documented "null or empty result removes the mapping" must also apply
            // when the function emptied and returned the SAME live collection instance.
            if (N.isEmpty(newValue)) {
                // Removed at once, not deferred to after the loop: if a later key fails, a deferred removal
                // would be lost and could leave this key mapped to the collection the function emptied.
                iter.remove();
            } else {
                replaceCollectionContents(entry.getKey(), value, newValue);
            }
        }
    }

    /**
     * Computes and associates a value collection for the specified key if it's not already present.
     * This method implements lazy initialization for Multimap entries, computing values only when needed.
     *
     * <p>If the key already has an associated value collection, that existing collection is returned
     * without calling the mapping function. This makes the method safe to call repeatedly.</p>
     *
     * <p>If the mapping function returns {@code null} or an empty collection, no entry is created,
     * and the method returns {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> multimap = N.newListMultimap();
     *
     * // Initialize default permissions for new users
     * multimap.computeIfAbsent("user123",
     *     key -> new ArrayList<>(Arrays.asList("read", "write")));
     *
     * // Won't overwrite existing values
     * multimap.put("admin", "super");
     * multimap.computeIfAbsent("admin",
     *     key -> Arrays.asList("basic"));   // returns existing ["super"]
     *
     * // Compute based on key properties
     * multimap.computeIfAbsent("guest_temp", key -> {
     *     if (key.startsWith("guest_")) {
     *         return Arrays.asList("read-only");
     *     }
     *     return Arrays.asList("read", "write");
     * });
     * }</pre>
     *
     * <p><b>The collection instance the function returns is not stored.</b> Its <i>contents</i> are copied
     * into a fresh collection obtained from this Multimap's value supplier, which is what gets stored and
     * returned - so the returned collection is never the one the function produced, and mutating the
     * function's collection afterwards does not affect this Multimap. This matches
     * {@link #compute(Object, BiFunction)} and {@link #replaceAll(BiFunction)}, and it is what keeps the
     * value-collection type this Multimap was configured with.</p>
     *
     * <p><b>Thread Safety:</b> This operation is not atomic. External synchronization is required
     * for concurrent access.</p>
     *
     * @param key the key for which to compute an initial value collection
     * @param mappingFunction the function to compute the initial collection, called only if key is absent
     * @return the existing collection if key was present, or the newly created collection holding the
     *         computed contents, or {@code null} if the mapping function returned null/empty
     * @throws IllegalArgumentException if {@code mappingFunction} is {@code null}
     * @throws ArithmeticException if expanding repeated values would exceed the supported list size
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @see #computeIfPresent(Object, BiFunction)
     * @see #compute(Object, BiFunction)
     */
    public V computeIfAbsent(final K key, final Function<? super K, ? extends V> mappingFunction) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mappingFunction, cs.mappingFunction);

        final V oldValue = get(key);

        if (oldValue != null) {
            return oldValue;
        }

        final V newValue = mappingFunction.apply(key);

        if (N.notEmpty(newValue)) {
            return addManyAndGet(key, newValue);
        }

        // An empty mapping result returns null even if the callback inserted a value.
        return null;
    }

    /**
     * Updates the value collection for the specified key using a remapping function, but only if the key is present.
     * This method allows conditional transformation of existing collections without affecting absent keys.
     *
     * <p>If the key is not present, this method does nothing and returns {@code null}.</p>
     *
     * <p>If the remapping function returns {@code null} or an empty collection, the entire mapping
     * (key and its collection) is removed from the Multimap.</p>
     *
     * <p>The remapping function receives both the key and its current collection, allowing
     * transformations based on both key properties and current values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("scores", Arrays.asList(85, 92, 78, 95, 88));
     * multimap.putValues("grades", Arrays.asList(75, 82));
     *
     * // Transform scores above threshold to 100
     * multimap.computeIfPresent("scores", (key, values) -> {
     *     return values.stream()
     *         .map(score -> score >= 90 ? 100 : score)
     *         .collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
     * });
     * // "scores" -> [85, 100, 78, 100, 88]
     *
     * // Remove collections with fewer than 3 elements
     * multimap.computeIfPresent("grades", (key, values) -> {
     *     return values.size() >= 3 ? values : null;
     * });
     * // "grades" is removed from multimap
     *
     * // No effect on absent keys
     * multimap.computeIfPresent("absent", (key, values) -> new ArrayList<>());
     * // No change
     * }</pre>
     *
     * @param key the key whose value collection should be remapped
     * @param remappingFunction the function that computes a new collection based on key and current collection
     * @return the updated collection, or {@code null} if the key was not present or the function returned null/empty
     * @throws IllegalArgumentException if {@code remappingFunction} is {@code null}.
     * @throws IllegalStateException if the configured value collection rejects the computed replacement
     * @see #computeIfAbsent(Object, Function)
     * @see #compute(Object, BiFunction)
     */
    public V computeIfPresent(final K key, final BiFunction<? super K, ? super V, ? extends V> remappingFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(remappingFunction, cs.remappingFunction);

        final V oldValue = get(key);

        if (oldValue == null) {
            return null;
        }

        return applyRemapping(key, oldValue, remappingFunction.apply(key, oldValue));
    }

    /**
     * Computes the value for the specified key using the given remapping function.
     *
     * <p>This method first retrieves the current value associated with the specified key. Then, it applies the remapping function to the key and its current associated value,
     * and updates the key's associated value in the Multimap with the result. If the remapping function returns {@code null} or an empty collection,
     * the key is removed from the Multimap.</p>
     *
     * <p>If the key is not already associated with a value in the Multimap, this method associates the key with the new value returned by the remapping function.
     * In that case, if the remapping function returns {@code null} or an empty collection, no entry is created.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("numbers", Arrays.asList(1, 2, 3));
     *
     * // Add 10 to all values or create new list with 10
     * multimap.compute("numbers", (key, values) -> {
     *     if (values == null) {
     *         return Arrays.asList(10);
     *     }
     *     List<Integer> result = new ArrayList<>();
     *     for (Integer v : values) {
     *         result.add(v + 10);
     *     }
     *     return result;
     * });
     * // multimap now contains: {numbers=[11, 12, 13]}
     * }</pre>
     *
     * <p>When the key was already present, the collection instance the function returns is not stored: its
     * contents are copied into the collection already held for that key, which keeps its identity, and that
     * same instance is returned. Only for a previously absent key is a new collection created.</p>
     *
     * @param key the key whose associated value is to be computed
     * @param remappingFunction the function to compute a value
     * @return the new value associated with the specified key, or {@code null} if the remapping function returns {@code null} or an empty collection
     * @throws IllegalArgumentException if {@code remappingFunction} is {@code null}
     * @throws ArithmeticException if expanding repeated values would exceed the supported list size
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @throws IllegalStateException if the configured value collection rejects the computed replacement
     */
    public V compute(final K key, final BiFunction<? super K, ? super V, ? extends V> remappingFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        N.checkArgNotNull(remappingFunction, cs.remappingFunction);

        final V oldValue = get(key);
        return applyRemapping(key, oldValue, remappingFunction.apply(key, oldValue));
    }

    private V applyRemapping(final K key, final V oldValue, final V newValue) {
        // The callback may have emptied and returned the same live collection.
        if (N.isEmpty(newValue)) {
            if (oldValue != null) {
                backingMap.remove(key);
            }

            return null;
        }

        if (oldValue == null) {
            return addManyAndGet(key, newValue);
        }

        replaceCollectionContents(key, oldValue, newValue);

        return oldValue;
    }

    /**
     * Merges a collection of elements with the existing values for a key using a custom merging function.
     * This method provides flexible control over how new elements are combined with existing ones.
     *
     * <p>The merge operation works as follows:</p>
     * <ul>
     *   <li>If the key doesn't exist, the elements are added directly and the resulting collection is returned</li>
     *   <li>If the key exists, the remapping function receives the current collection and the new elements,
     *       allowing you to define custom merge logic (e.g., union, intersection, custom filtering)</li>
     *   <li>If the function returns {@code null} or an empty collection, the key is removed from the Multimap</li>
     *   <li>If the function returns the same non-empty collection instance (oldValue == newValue),
     *       it is retained, including any changes the function made to it</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("numbers", Arrays.asList(1, 2, 3));
     *
     * // Union: add all new elements to existing ones
     * multimap.merge("numbers", Arrays.asList(4, 5), (oldVals, newVals) -> {
     *     List<Integer> result = new ArrayList<>(oldVals);
     *     result.addAll(newVals);
     *     return result;
     * });
     * // "numbers" -> [1, 2, 3, 4, 5]
     *
     * // Custom logic: only keep values > 10 (key already present, so the function runs)
     * multimap.merge("numbers", Arrays.asList(15, 8, 22), (oldVals, newVals) -> {
     *     List<Integer> combined = new ArrayList<>(oldVals);
     *     combined.addAll(newVals);
     *     return combined.stream().filter(v -> v > 10).collect(java.util.stream.Collectors.toList());
     * });
     *
     * // Remove key if the function returns an empty collection
     * multimap.merge("numbers", Arrays.asList(1, 2), (old, neu) -> Collections.emptyList());
     * // "numbers" key is removed
     * }</pre>
     *
     * <p><b>Overload ambiguity:</b> when the element type {@code E} is {@code Object} or itself a collection
     * type, a call that passes a collection together with a lambda matches both
     * {@link #merge(Object, Collection, BiFunction)} and {@link #merge(Object, Object, BiFunction)} and does not
     * compile ("reference to merge is ambiguous"). Cast the argument to {@code E} - for example
     * {@code mm.merge(key, (Object) list, fn)} - to merge the collection as a single element, or pass a
     * {@code BiFunction} variable (not a lambda) whose second type argument is the collection type, for example
     * {@code BiFunction<List<Object>, Collection<Integer>, List<Object>>}, to merge its elements.</p>
     *
     * @param <C> the type of the collection containing elements to merge
     * @param key the key whose value should be merged with the elements
     * @param elements the collection of elements to merge with existing values; must not be {@code null}
     *                 (an empty collection is allowed), mirroring {@link java.util.Map#merge} where the
     *                 supplied merge value may not be {@code null}
     * @param remappingFunction the function that defines how to merge old and new collections
     * @return the updated collection associated with the key, or {@code null} if the key was removed
     *         by the remapping function, or if the key was absent and {@code elements} is empty (nothing is stored)
     * @throws IllegalArgumentException if {@code elements} is {@code null}, or if {@code remappingFunction} is
     *         {@code null}
     * @throws ArithmeticException if expanding repeated values would exceed the supported list size
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @throws IllegalStateException if the configured value collection rejects the merged replacement
     * @see #merge(Object, Object, BiFunction)
     * @see #compute(Object, BiFunction)
     */
    public <C extends Collection<? extends E>> V merge(final K key, final C elements, final BiFunction<? super V, ? super C, ? extends V> remappingFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        N.checkArgNotNull(elements, cs.elements);
        N.checkArgNotNull(remappingFunction, cs.remappingFunction);

        final V oldValue = get(key);

        if (oldValue == null) {
            return elements.isEmpty() ? null : addNewValues(key, elements);
        }
        return applyRemapping(key, oldValue, remappingFunction.apply(oldValue, elements));
    }

    /**
     * Merges a single element with the existing values for a key using a custom merging function.
     * This is the single-element variant of {@link #merge(Object, Collection, BiFunction)}.
     *
     * <p>The merge operation works as follows:</p>
     * <ul>
     *   <li>If the key doesn't exist, the element is added directly and the resulting collection is returned</li>
     *   <li>If the key exists, the remapping function receives the current collection and the new element,
     *       allowing custom logic to determine the final collection state</li>
     *   <li>If the function returns {@code null} or an empty collection, the key is removed</li>
     *   <li>If the function returns the same non-empty collection instance, it is retained,
     *       including any changes the function made to it</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("scores", Arrays.asList(85, 92, 78));
     *
     * // Add element if it improves the average
     * multimap.merge("scores", 95, (oldVals, newVal) -> {
     *     double currentAvg = oldVals.stream().mapToInt(Integer::intValue).average().orElse(0);
     *     if (newVal > currentAvg) {
     *         List<Integer> updated = new ArrayList<>(oldVals);
     *         updated.add(newVal);
     *         return updated;
     *     }
     *     return oldVals;
     * });
     *
     * // Replace all existing values if the new value meets a condition
     * multimap.merge("scores", 100, (oldVals, newVal) -> {
     *     if (newVal > 50) {
     *         return Arrays.asList(newVal);
     *     }
     *     return oldVals;
     * });
     * }</pre>
     *
     * <p><b>Overload ambiguity:</b> when the element type {@code E} is {@code Object} or itself a collection
     * type, a call that passes a collection together with a lambda matches both
     * {@link #merge(Object, Collection, BiFunction)} and {@link #merge(Object, Object, BiFunction)} and does not
     * compile ("reference to merge is ambiguous"). Cast the argument to {@code E} - for example
     * {@code mm.merge(key, (Object) list, fn)} - to merge the collection as a single element, or pass a
     * {@code BiFunction} variable (not a lambda) whose second type argument is the collection type, for example
     * {@code BiFunction<List<Object>, Collection<Integer>, List<Object>>}, to merge its elements.</p>
     *
     * @param key the key whose value should be merged with the element
     * @param e the element to merge with existing values; must not be {@code null}, mirroring
     *          {@link java.util.Map#merge} where the supplied merge value may not be {@code null}. Note
     *          this is stricter than {@link #put(Object, Object)}, which does store a {@code null} element
     *          when the value collection permits one.
     * @param remappingFunction the function that defines how to merge the collection with the new element
     * @return the updated collection associated with the key, or {@code null} if the key was removed
     * @throws IllegalArgumentException if {@code e} is {@code null}, or if {@code remappingFunction} is {@code null}
     * @throws NullPointerException if a new value collection is needed and the value supplier returns {@code null}
     * @throws IllegalStateException if the configured value collection rejects the merged replacement
     * @see #merge(Object, Collection, BiFunction)
     * @see #compute(Object, BiFunction)
     */
    public V merge(final K key, final E e, final BiFunction<? super V, ? super E, ? extends V> remappingFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        N.checkArgNotNull(e, cs.element);
        N.checkArgNotNull(remappingFunction, cs.remappingFunction);

        final V oldValue = get(key);

        if (oldValue == null) {
            final V newVal = newValueCollection();

            if (newVal.add(e)) {
                backingMap.put(key, newVal);
                return newVal;
            }

            return null;
        }
        return applyRemapping(key, oldValue, remappingFunction.apply(oldValue, e));
    }

    /**
     * Creates an inverted Multimap where keys and values are swapped.
     * This operation transforms a Multimap&lt;K, E, V&gt; into a Multimap&lt;E, K, VV&gt;.
     *
     * <p>The verb <i>invert</i> denotes a copy-producing transformation: the returned multimap is
     * independent of this one. In contrast, {@link BiMap#inverse()} returns a live view backed by
     * the same mappings.</p>
     *
     * <p>In the resulting Multimap:</p>
     * <ul>
     *   <li>Each value from the original collections becomes a key</li>
     *   <li>Each original key becomes a value in the new collections</li>
     *   <li>If multiple keys had the same value, they all appear in that value's collection</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> original = N.newListMultimap();
     * original.putValues("group1", Arrays.asList(1, 2, 3));
     * original.putValues("group2", Arrays.asList(2, 4));
     * original.put("group3", 1);
     *
     * // Invert: numbers become keys, groups become values
     * ListMultimap<Integer, String> inverted = original.invert(N::newListMultimap);
     * // Result (order within each value list follows the source's HashMap key
     * // iteration order, which is not guaranteed):
     * // 1 -> ["group1", "group3"]  (or ["group3", "group1"])
     * // 2 -> ["group1", "group2"]
     * // 3 -> ["group1"]
     * // 4 -> ["group2"]
     *
     * // Different Multimap types
     * SetMultimap<Integer, String> invertedSet = original.invert(N::newSetMultimap);
     * }</pre>
     *
     * <p>The destination's map and value collection determine insertion cost and whether
     * duplicates are retained. Repeated scalar values from {@link Collections#nCopies(int, Object)}
     * or a {@link Multiset} can be added in groups for built-in list, set and multiset factories.</p>
     *
     * @param <VV> the collection type for values in the inverted Multimap
     * @param <M> the specific Multimap type to create
     * @param multimapSupplier factory for a fresh, empty Multimap with its own backing map. It receives
     *                         this Multimap's key count as a capacity hint. The number of distinct values
     *                         may be larger or smaller. Using the total value count instead could reserve
     *                         space for many keys that never arrive when values repeat.
     * @return a new inverted Multimap with keys and values swapped
     * @throws IllegalArgumentException if {@code multimapSupplier} is {@code null}, returns a nonempty
     *         Multimap or reuses this Multimap's backing map
     * @throws ArithmeticException if expanding a group of repeated values exceeds the supported list size
     * @throws NullPointerException if {@code multimapSupplier} returns {@code null}.
     * @see #copy()
     */
    public <VV extends Collection<K>, M extends Multimap<E, K, VV>> M invert(final IntFunction<? extends M> multimapSupplier)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(multimapSupplier, cs.multimapSupplier);

        final M res = N.requireNonNull(multimapSupplier.apply(keyCount()), "multimapSupplier returned null");

        if (res.backingMap == backingMap || !res.isEmpty()) {
            throw new IllegalArgumentException("The supplier must return a new empty multimap");
        }

        return invertInto(res);
    }

    final <VV extends Collection<K>, M extends Multimap<E, K, VV>> M invertInto(final M target) {
        for (final Map.Entry<K, V> entry : backingMap.entrySet()) {
            final V values = entry.getValue();
            if (N.isEmpty(values)) {
                continue;
            }

            final Collection<E> source = N.occurrenceSource(values);
            if (source instanceof List<E> list && N.isCopiesList(list)) {
                putInvertedCopies(target, list.getFirst(), entry.getKey(), list.size());
            } else if (source instanceof Multiset<E> counts && counts.canBatchReads() && N.useMultisetCounts(counts, counts.size())) {
                for (final Multiset.Entry<E> group : counts.entrySet()) {
                    putInvertedCopies(target, group.element(), entry.getKey(), group.count());
                }
            } else {
                for (final E element : values) {
                    target.put(element, entry.getKey());
                }
            }
        }

        return target;
    }

    private void putInvertedCopies(final Multimap<E, K, ?> target, final E element, final K key, final int count) {
        final Class<?> mapType = target.backingMap.getClass();
        // Custom maps, keys and value collections can observe each put. In standard
        // hash maps repeated scalar lookups reach the same destination collection.
        if (count > 1 && (mapType == HashMap.class || mapType == LinkedHashMap.class) && N.isBuiltinScalar(element)) {
            final Supplier<?> factory = target.valueSupplier;
            if (factory == Suppliers.ofList() || factory == Suppliers.ofLinkedList() || (N.isBuiltinScalar(key)
                    && (factory == Suppliers.ofSet() || factory == Suppliers.ofLinkedHashSet() || factory == Suppliers.ofMultiset()))) {
                target.putValues(element, Collections.nCopies(count, key));
                return;
            }
        }

        for (int i = 0; i < count; i++) {
            target.put(element, key);
        }
    }

    /**
     * Creates a shallow copy of this Multimap with the same structure and contents.
     * The new Multimap has independent map and collection structure; keys and individual elements are shared.
     *
     * <p>This is a shallow copy, meaning:</p>
     * <ul>
     *   <li>The Multimap structure is duplicated</li>
     *   <li>New collections are created for each key</li>
     *   <li>The individual elements themselves are not cloned</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> original = N.newListMultimap();
     * original.putValues("colors", Arrays.asList("red", "blue", "green"));
     *
     * ListMultimap<String, String> copy = original.copy();
     * copy.put("colors", "yellow");   // only affects the copy
     *
     * original.keyCount();  // still 1 key
     * copy.keyCount();      // still 1 key, but different collections
     * }</pre>
     *
     * <p><b>Note:</b> the returned instance is a base {@code Multimap} created with this Multimap's
     * value supplier and either its explicit map supplier or a compatible empty copy of its current backing map;
     * subclasses override this method to preserve their concrete type.</p>
     *
     * <p>Every key of this Multimap appears in the copy, including a key whose value collection is
     * empty. Normal mutators never leave such a key behind, but one that was emptied through a live
     * collection from {@link #get(Object)} (or through an externally supplied backing map) is copied
     * faithfully rather than dropped, so such a key never makes {@code copy().equals(this)} false.</p>
     *
     * @return a new Multimap containing the same key-value mappings as this one
     * @throws IllegalArgumentException if the map supplier returns a non-empty map or this Multimap's own backing map,
     *         a stored value collection is {@code null}, or the value supplier returns a non-empty collection or a
     *         collection already in use (by this Multimap or by an earlier key of the copy), or the supplied collection
     *         cannot retain every occurrence, or the map loses distinct keys
     * @throws ArithmeticException if expanding repeated values would exceed the supported list size
     * @throws NullPointerException if the map supplier or the value supplier returns {@code null}
     * @throws UnsupportedOperationException if a supplied map or value collection does not support the mutations needed to copy entries
     * @see #invert(IntFunction)
     */
    public Multimap<K, E, V> copy() throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        final Multimap<K, E, V> copy = mapSupplier == null ? new Multimap<>(Maps.newTargetMapForNewValues(backingMap), valueSupplier)
                : new Multimap<>(mapSupplier, valueSupplier);

        copyInto(copy);

        return copy;
    }

    /**
     * Copies every mapping of this Multimap into {@code target}, which must have been freshly built with this
     * Multimap's value supplier and map-copy policy (the sole uses are {@link #copy()} and the subclass overrides of it).
     *
     * <p>The constructor can only check that a supplied map is empty <i>at that moment</i>. A map supplier that
     * hands out one shared instance therefore passes construction whenever the original is still empty, and
     * {@link #copy()} would then return an alias: writes to the "copy" would be visible through the original.
     * That case is rejected here; the value collections are checked by {@link #copyEntriesInto(Map)}.</p>
     *
     * <p>This is deliberately not {@code target.putValues(this)}: {@code putValues} skips a source entry
     * whose value collection is empty, which would make {@code copy()} silently drop such a key and stop
     * being {@code equals} to its source. A copy must reproduce what is actually stored.</p>
     *
     * @param target the freshly created Multimap to copy this Multimap's mappings into
     * @throws IllegalArgumentException if {@code target} shares this Multimap's backing map, or as documented by
     *         {@link #copyEntriesInto(Map)}
     * @throws NullPointerException as documented by {@link #copyEntriesInto(Map)}
     * @throws UnsupportedOperationException if {@code target}'s map or value collections do not support the mutations needed
     *         to copy entries
     */
    void copyInto(final Multimap<K, E, V> target) throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        copyEntriesInto(target.backingMap);
    }

    final void checkCopyTarget(final Map<?, ?> target) {
        if (target == backingMap) {
            throw new IllegalArgumentException("The map supplier returned this Multimap's own backing map");
        }
    }

    // The normal, empty destination needs only a final size check. A supplied prefilled
    // map can hide both collisions and eviction behind entries it already held.
    final <C> CopyTarget<K, C> copyTarget(final Map<K, C> target) {
        checkCopyTarget(target);

        if (target.isEmpty() || backingMap.isEmpty()) {
            return new CopyTarget<>(target, backingMap.size(), false);
        }

        final Map<K, Boolean> keys = Maps.newFaithfulScratch(target instanceof BiMap<?, ?> biMap ? biMap.keyMap : target, backingMap.size());
        long expected = target.size();
        int overlaps = 0;

        for (final K key : backingMap.keySet()) {
            if (keys != null && keys.put(key, Boolean.TRUE) != null) {
                throw CopyTarget.keyLoss();
            }

            if (target.containsKey(key)) {
                overlaps++;
            } else {
                expected++;
            }
        }

        return new CopyTarget<>(target, expected, keys == null && overlaps > 1);
    }

    static final class CopyTarget<K, C> {
        private final Map<K, C> target;
        private final long expected;
        private final IdentityHashMap<C, Boolean> written;

        CopyTarget(final Map<K, C> target, final long expected, final boolean trackReplacements) {
            this.target = target;
            this.expected = expected;
            written = trackReplacements ? new IdentityHashMap<>() : null;
        }

        boolean needsFreshValues() {
            return written != null;
        }

        void put(final K key, final C value) {
            final C previous = target.put(key, value);

            if (written != null) {
                // Two keys may both match the same original entry under a hidden comparator.
                // Then even the expected size is unchanged. Replacing a fresh copy proves
                // that this key already received another source mapping.
                if (written.containsKey(previous)) {
                    throw keyLoss();
                }
                written.put(value, Boolean.TRUE);
            }
        }

        void verify() {
            if (target.size() < expected) {
                throw keyLoss();
            }
        }

        private static IllegalArgumentException keyLoss() {
            return new IllegalArgumentException("The destination map cannot retain every distinct key");
        }
    }

    /**
     * Puts an independent copy of every value collection of this Multimap into {@code target}, under the same key.
     * Shared by {@link #copy()} (through {@link #copyInto(Multimap)}), {@link #toMap()} and {@link #toMap(IntFunction)},
     * so every copying operation copies a value collection the same way: through
     * {@link #copyValueCollection(Collection, Map)}, which a subclass may override to keep per-collection state
     * (a {@link SetMultimap} keeps each sorted set's comparator, for example).
     *
     * <p>Every copy must be a new instance, distinct from every value collection of this Multimap and from every
     * copy made before it; otherwise two keys, or the copy and this Multimap, would share one live collection.
     * A key mapped to an empty collection is copied too.</p>
     *
     * @param target the map to put the copies into; each key is <i>replaced</i> in it, not merged
     * @throws IllegalArgumentException if the target is the backing map, a stored value collection is {@code null}, or the value supplier returns
     *         a non-empty collection or a collection already in use, or the copy loses keys or occurrences
     * @throws NullPointerException if the value supplier returns {@code null}
     */
    void copyEntriesInto(final Map<K, V> target) throws IllegalArgumentException, NullPointerException {
        final CopyTarget<K, V> destination = copyTarget(target);

        if (backingMap.isEmpty()) {
            return;
        }

        final Map<V, Boolean> seen;

        if (!needsCopyIndex()) {
            seen = null;
        } else {
            seen = new IdentityHashMap<>((int) Math.min(2L * backingMap.size(), Integer.MAX_VALUE));

            // Reserve every source before the first copy, including empty siblings.
            for (final V source : backingMap.values()) {
                seen.put(source, Boolean.TRUE);
            }
        }

        for (final Map.Entry<K, V> entry : backingMap.entrySet()) {
            final V source = N.checkArgNotNull(entry.getValue(), "the backing map contains a null value collection");
            final V copy = copyValueCollection(source, seen);

            if (seen != null && seen.put(copy, Boolean.TRUE) != null) {
                throw new IllegalArgumentException("A value collection copy must be a new instance, not one already in use");
            }

            destination.put(entry.getKey(), copy);
        }

        destination.verify();
    }

    // The built-in factories always create a fresh collection. A custom supplier,
    // even for the same class, could return a source collection or an earlier copy.
    boolean needsCopyIndex() {
        final Supplier<?> factory = valueSupplier;
        return factory != Suppliers.ofList() && factory != Suppliers.ofLinkedList() && factory != Suppliers.ofSet() && factory != Suppliers.ofLinkedHashSet()
                && factory != Suppliers.ofTreeSet();
    }

    /**
     * Returns an independent copy of {@code source}, one of this Multimap's value collections. The base
     * implementation fills a new collection from the value supplier ({@link #fillNewValueCollection(Collection, Map)});
     * {@link SetMultimap} overrides it to keep each set's own ordering and membership policy.
     *
     * @param source the value collection to copy; never {@code null}
     * @param seen the identity index of sources and prior copies, or {@code null} for a known fresh factory
     * @return the copy; never {@code null}
     * @throws IllegalArgumentException if the copy cannot be made independently or faithfully
     * @throws NullPointerException if the value supplier returns {@code null}
     */
    @SuppressWarnings("unchecked")
    V copyValueCollection(final V source, final Map<V, Boolean> seen) throws IllegalArgumentException, NullPointerException {
        if ((Supplier<?>) valueSupplier == Suppliers.ofList()) {
            // Unwrap ImmutableCollection.wrap(...) so wrapped nCopies/Multiset keep overflow checks and bulk fast paths.
            final Collection<? extends E> unwrapped = N.occurrenceSource(source);

            if (N.hasCompactOccurrences(unwrapped)) {
                final ArrayList<E> result = new ArrayList<>(N.checkedResultSize(unwrapped.size()));
                appendValues(result, unwrapped);
                return (V) result;
            }

            // The built-in list factory produces ArrayList. Its copy constructor can use
            // the source's array directly, avoiding a second buffer for each small list.
            return (V) new ArrayList<>(source);
        }

        final V copy = fillNewValueCollection(source, seen);

        if (valueCount(copy) != valueCount(source)) {
            throw new IllegalArgumentException("The supplied collection cannot retain every source occurrence");
        }

        return copy;
    }

    /**
     * Returns a new collection from the value supplier holding the elements of {@code source}.
     *
     * @param source the value collection to copy
     * @param seen the identity index of sources and prior copies, or {@code null} for a known fresh factory
     * @return the filled collection
     * @throws IllegalArgumentException if the value supplier returns a non-empty collection or a
     *         collection in {@code seen} - checked before anything is added, so a source is never modified
     * @throws NullPointerException if the value supplier returns {@code null}
     */
    final V fillNewValueCollection(final V source, final Map<V, Boolean> seen) throws IllegalArgumentException, NullPointerException {
        final V copy = newValueCollection();

        if (seen != null && seen.containsKey(copy)) {
            throw new IllegalArgumentException("The value supplier returned a collection already in use; it must return a new empty collection on every call");
        } else if (!copy.isEmpty()) {
            throw new IllegalArgumentException("The value supplier returned a non-empty collection; it must return a new empty collection on every call");
        }

        appendValues(copy, source);

        return copy;
    }

    /**
     * Tests whether this Multimap contains the specified key-value pair.
     * This method checks for exact key-value associations rather than just key or value presence.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.put("numbers", 1);
     * multimap.put("numbers", 2);
     * multimap.put("letters", null);
     *
     * multimap.containsEntry("numbers", 1);     // returns true
     * multimap.containsEntry("numbers", 3);     // returns false
     * multimap.containsEntry("missing", 1);     // returns false
     * multimap.containsEntry("letters", null);  // returns true (null values supported)
     * }</pre>
     *
     * @param key the key to check for
     * @param e the value to check for in the key's collection
     * @return {@code true} if the key exists and its collection contains the specified value,
     *         {@code false} otherwise
     * @see #containsKey(Object)
     * @see #containsValue(Object)
     */
    public boolean containsEntry(final Object key, final Object e) {
        @SuppressWarnings("SuspiciousMethodCalls")
        final V val = backingMap.get(key);

        //noinspection SuspiciousMethodCalls
        return val != null && val.contains(e);
    }

    /**
     * Tests whether this Multimap contains the specified key.
     *
     * <p>Note: This Multimap automatically removes a key when its value collection becomes
     * empty, so a key is only present if it has at least one associated value (when the
     * Multimap's own mutation methods are used).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.put("numbers", 42);
     *
     * multimap.containsKey("numbers");  // returns true
     * multimap.containsKey("missing");  // returns false
     * multimap.containsKey(null);       // result depends on backing map (usually false)
     * }</pre>
     *
     * @param key the key to check for
     * @return {@code true} if this Multimap contains the specified key, {@code false} otherwise
     * @see #containsValue(Object)
     * @see #containsEntry(Object, Object)
     */
    public boolean containsKey(final Object key) {
        //noinspection SuspiciousMethodCalls
        return backingMap.containsKey(key);
    }

    /**
     * Tests whether this Multimap contains the specified value in any of its collections.
     * This method searches through all value collections to find the specified element.
     *
     * <p>Each value collection is queried once until a match is found. With lists this
     * may scan every value. With hash sets each query takes constant time on average.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.put("group1", 10);
     * multimap.put("group2", 20);
     * multimap.put("group1", null);
     *
     * multimap.containsValue(10);    // returns true
     * multimap.containsValue(30);    // returns false
     * multimap.containsValue(null);  // returns true (null values supported)
     * }</pre>
     *
     * @param e the value to search for across all collections
     * @return {@code true} if any collection in this Multimap contains the specified value,
     *         {@code false} if not found or Multimap is empty
     * @see #containsKey(Object)
     * @see #containsEntry(Object, Object)
     */
    public boolean containsValue(final Object e) {
        final Collection<V> values = backingMap.values();

        for (final V val : values) {
            //noinspection SuspiciousMethodCalls
            if (val.contains(e)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Performs the given action for each individual key-element pair in this Multimap.
     * This method "flattens" the Multimap structure, treating each element separately rather than as collections.
     *
     * <p>Unlike iterating over {@link #stream()} or {@link #iterator()} (which operate on key-collection pairs),
     * this method operates on key-element pairs, iterating through every individual element.</p>
     *
     * <p>The name is deliberately not {@code forEach}: the inherited {@link Iterable#forEach(java.util.function.Consumer)}
     * visits key-<i>collection</i> pairs, so two same-named overloads would have differed only by the arity
     * of the caller's lambda while iterating at different granularities.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("group1", Arrays.asList(1, 2, 3));
     * multimap.putValues("group2", Arrays.asList(4, 5));
     *
     * // Process each key-element pair individually
     * multimap.forEachKeyValue((key, element) -> {
     *     System.out.println(key + " contains " + element);
     * });
     * // Output (key order follows the backing HashMap's iteration order, which is
     * // not guaranteed; elements within a key follow its collection's order):
     * // group1 contains 1
     * // group1 contains 2
     * // group1 contains 3
     * // group2 contains 4
     * // group2 contains 5
     *
     * // Collect all values with their keys
     * Map<String, List<Integer>> collected = new HashMap<>();
     * multimap.forEachKeyValue((key, element) ->
     *     collected.computeIfAbsent(key, k -> new ArrayList<>()).add(element));
     * }</pre>
     *
     * <p><b>Performance:</b> This method processes every individual element, so the time complexity
     * is O(n) where n is the total number of elements across all collections.</p>
     *
     * @param action the action to be performed for each key-element pair
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @see #allValues()
     * @see #entryStream()
     */
    @Beta
    public void forEachKeyValue(final BiConsumer<? super K, ? super E> action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        for (final Map.Entry<K, V> entry : backingMap.entrySet()) {
            final K key = entry.getKey();

            for (final E e : entry.getValue()) {
                action.accept(key, e);
            }
        }
    }

    /**
     * Returns a Set view of the keys contained in this Multimap.
     * The returned set is backed by the Multimap, so changes to the Multimap are reflected in the set.
     *
     * <p><b>Live View:</b> The returned set is the backing map's key set. Structural changes to the
     * Multimap (adding/removing keys) are visible in this set. Removing a key through this set also
     * removes the corresponding mapping from the Multimap; however, the set does not support adding
     * keys (just as a {@link Map#keySet()} does not).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.put("key1", 1);
     * multimap.put("key2", 2);
     *
     * Set<String> keys = multimap.keySet();
     * System.out.println(keys.size());            // prints 2
     * System.out.println(keys.contains("key1"));  // prints true
     *
     * // Live view - changes reflect
     * multimap.put("key3", 3);
     * System.out.println(keys.size());   // prints 3
     *
     * // Iteration
     * for (String key : keys) {
     *     Collection<?> values = multimap.get(key);
     *     System.out.println(key + " has " + values.size() + " values");
     * }
     * }</pre>
     *
     * @return a Set view of the keys contained in this Multimap
     * @see #allValues()
     * @see #totalValueCount()
     */
    public Set<K> keySet() {
        return backingMap.keySet();
    }

    /**
     * Returns a Collection view of all value collections in this Multimap.
     * Each element in the returned collection is itself a collection of values for a key.
     *
     * <p><b>Live View:</b> The returned collection is the backing map's own {@code values()} view, so it
     * reflects subsequent changes to this Multimap. Its supported removals are those of the backing map,
     * and mutating an inner collection bypasses this
     * class's key lifecycle:</p>
     * <ul>
     *   <li>{@code add} and {@code addAll} throw {@link UnsupportedOperationException}, as for any
     *       {@link Map#values()} view.</li>
     *   <li>{@code remove(collection)} removes <b>one arbitrary</b> mapping whose value collection is
     *       {@code equals} to the argument - not necessarily the one you meant, when several keys hold
     *       equal collections.</li>
     *   <li>{@code clear} removes every mapping, and {@code Iterator.remove} removes the mapping just
     *       returned.</li>
     *   <li>Mutating one of the <i>inner</i> collections it yields is the same as mutating the collection
     *       from {@link #get(Object)} - see that method for what it implies.</li>
     * </ul>
     * <p>Prefer this class's own mutators, which maintain the key lifecycle. Note that {@link #allValues()},
     * by contrast, is an unmodifiable view.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("evens", Arrays.asList(2, 4, 6));
     * multimap.putValues("odds", Arrays.asList(1, 3, 5));
     *
     * Collection<List<Integer>> valueCollections = multimap.valueCollections();
     * for (List<Integer> collection : valueCollections) {
     *     System.out.println("Collection size: " + collection.size());
     * }
     * }</pre>
     *
     * <p><b>Note:</b> If you need all individual elements rather than collections,
     * use {@link #allValues()} instead.</p>
     *
     * @return a Collection view of the value collections contained in this Multimap
     * @see #keySet()
     * @see #allValues()
     */
    public Collection<V> valueCollections() {
        return backingMap.values();
    }

    /**
     * Returns a read-only view collection containing the <i>value</i> from each key-element pair contained in
     * this multimap, without collapsing duplicates. When the total fits in an {@code int},
     * {@code allValues().size() == totalValueCount()}; for a larger total, the collection view's
     * {@code size()} saturates at {@link Integer#MAX_VALUE} as required by {@link Collection#size()}.
     *
     * <p>The returned collection is backed by this multimap and reflects subsequent changes.
     * Its JDK streams observe the values present when the terminal operation starts.
     * It is unmodifiable; use {@code put/remove} operations on the multimap to mutate.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("evens", Arrays.asList(2, 4, 6));
     * multimap.putValues("odds", Arrays.asList(1, 3, 5));
     *
     * Collection<Integer> allValues = multimap.allValues();
     * System.out.println(allValues);                   // prints e.g. [1, 3, 5, 2, 4, 6] (key order not guaranteed)
     * System.out.println(allValues.size());            // prints 6
     * System.out.println(multimap.totalValueCount());  // prints 6
     * }</pre>
     *
     * @return an unmodifiable collection view of all individual values in this Multimap
     * @see #flatValues(IntFunction)
     * @see #totalValueCount()
     * @see #stream()
     */
    public Collection<E> allValues() {
        final Collection<E> result = values;

        return (result == null) ? values = ImmutableCollection.wrap(createValues()) : result;
    }

    /**
     * Returns all individual values from all collections in this Multimap in a collection of a specific type.
     * This is the customizable variant of {@link #allValues()} that allows choosing the collection type.
     *
     * <p>The supplier function receives the total count of values as a capacity hint,
     * which can improve performance by pre-sizing the collection appropriately. The hint
     * is saturated at {@link Integer#MAX_VALUE} if the exact total is larger. Built-in hash-based factories
     * can use a smaller hint for repeated values. A custom factory must handle the full hint itself.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("evens", Arrays.asList(2, 4, 6));
     * multimap.putValues("odds", Arrays.asList(1, 3, 5));
     *
     * // Get unique values in encounter order. The built-in factory can size repeated groups by distinct count.
     * Set<Integer> uniqueOrdered = multimap.flatValues(IntFunctions.ofLinkedHashSet());
     *
     * // Get as TreeSet for sorted unique values
     * TreeSet<Integer> sorted = multimap.flatValues(size -> new TreeSet<>());
     *
     * // Get as ArrayList with pre-sized capacity
     * List<Integer> allValues = multimap.flatValues(IntFunctions.ofList());
     *
     * // Get as concurrent collection
     * ConcurrentLinkedQueue<Integer> concurrent = multimap.flatValues(size -> new ConcurrentLinkedQueue<>());
     * }</pre>
     *
     * @param <C> the type of collection to return
     * @param supplier factory for a fresh, empty collection, given the total value count as a capacity hint
     * @return a new collection of the specified type containing all values from this Multimap
     * @throws IllegalArgumentException if {@code supplier} is {@code null}, returns a nonempty collection
     *         or returns this Multimap's values view or one of its value collections
     * @throws ArithmeticException if a standard list cannot hold the reported total within the supported array limit
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     * @see #allValues()
     */
    @Beta
    public <C extends Collection<E>> C flatValues(final IntFunction<C> supplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(supplier, cs.supplier);

        int count = 0;
        boolean hasEmptyCollection = false;

        for (final V v : backingMap.values()) {
            // Collection.size() already saturates. An exact long count would unnecessarily
            // acquire spliterators of very large collections just to truncate the result.
            final int size = N.collectionCapacity(v, supplier);
            count += Math.min(Integer.MAX_VALUE - count, size);
            hasEmptyCollection |= size == 0;
        }

        if ((IntFunction<?>) supplier == IntFunctions.ofList()) {
            N.checkedResultSize(count);
        }

        final C result = InternalUtil.checkCollectionDestination(supplier.apply(count));
        if (result == values) {
            throw new IllegalArgumentException("The supplier returned this multimap's values view");
        }

        if (hasEmptyCollection) {
            // A cleared value collection can still belong to this map. Detect it before any writes.
            for (final V v : backingMap.values()) {
                if (result == v) {
                    throw new IllegalArgumentException("The supplier returned a collection held by this multimap");
                }
            }
        }

        if (count > N.MAX_ARRAY_SIZE && usesArrayForBulkAdd(result)) {
            N.checkedResultSize(count);
        }

        final boolean arrayResult = result.getClass() == ArrayList.class;
        for (final V v : backingMap.values()) {
            if (arrayResult && v.getClass() == ArrayList.class && v.size() <= 4) {
                // ArrayList.addAll creates a temporary array for each key. Copy short lists directly
                // and leave larger groups to bulk array copies. User-defined addAll still takes precedence.
                final ArrayList<E> list = (ArrayList<E>) v;
                for (int i = 0, size = list.size(); i < size; i++) {
                    result.add(list.get(i));
                }
            } else {
                appendValues(result, v);
            }
        }

        return result;
    }

    /**
     * Returns an {@link EntryStream} of individual key-element pairs in this Multimap.
     *
     * <p>This is a flattened view: for each key, every element in its value collection becomes
     * a separate entry in the returned stream. The iteration order follows the backing map's
     * entry order and the iteration order of each value collection.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("a", Arrays.asList(1, 2));
     * multimap.putValues("b", Arrays.asList(3));
     *
     * multimap.entryStream().forEach((key, value) -> {
     *     System.out.println(key + ":" + value);
     * });
     * // Possible output (key order follows the backing map and is not guaranteed):
     * // a:1
     * // a:2
     * // b:3
     * }</pre>
     *
     * @return an EntryStream of flattened key-element pairs
     * @see #stream()
     * @see #forEachKeyValue(BiConsumer)
     */
    public EntryStream<K, E> entryStream() {
        return EntryStream.of(backingMap).flatmapValue(Fn.identity());
    }

    /**
     * Returns a Stream of key-collection entries for functional-style operations on this Multimap.
     * This enables powerful stream-based transformations and queries.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("small", Arrays.asList(1, 2));
     * multimap.putValues("medium", Arrays.asList(3, 4, 5));
     * multimap.putValues("large", Arrays.asList(6, 7, 8, 9));
     *
     * // Find keys with more than 2 values
     * List<String> bigKeys = multimap.stream()
     *     .filter(e -> e.getValue().size() > 2)
     *     .map(Map.Entry::getKey)
     *     .toList();
     * // Returns ["medium", "large"] (element order follows the backing HashMap, not guaranteed)
     *
     * // Calculate total of all values
     * int total = multimap.stream()
     *     .flatMap(e -> Stream.of(e.getValue()))
     *     .mapToInt(Integer::intValue)
     *     .sum();
     *
     * // Group by collection size
     * Map<Integer, List<String>> bySize = multimap.stream()
     *     .collect(Collectors.groupingBy(
     *         e -> e.getValue().size(),
     *         Collectors.mapping(Map.Entry::getKey, Collectors.toList())
     *     ));
     * }</pre>
     *
     * <p>The streamed entries are the same live, {@code setValue}-free entries {@link #iterator()} yields -
     * see that method.</p>
     *
     * @return a Stream of key-collection entries from this Multimap
     * @see #entryStream()
     * @see #iterator()
     */
    public Stream<Map.Entry<K, V>> stream() {
        return Stream.of(entrySetView());
    }

    /**
     * Returns an iterator over the key-collection entries in this Multimap.
     * This iterator allows traversing all mappings in the Multimap.
     *
     * <p>Each element in the iteration is a Map.Entry where:</p>
     * <ul>
     *   <li>The key is a key from the Multimap</li>
     *   <li>The value is the entire collection of values associated with that key</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("group1", Arrays.asList(1, 2, 3));
     * multimap.putValues("group2", Arrays.asList(4, 5));
     *
     * for (Map.Entry<String, List<Integer>> entry : multimap) {
     *     System.out.println(entry.getKey() + " -> " + entry.getValue());
     * }
     * // Output (entry order follows the backing HashMap's iteration order,
     * // which is not guaranteed):
     * // group1 -> [1, 2, 3]
     * // group2 -> [4, 5]
     * }</pre>
     *
     * <p>The returned iterator walks the backing map's own entry set, so it is a live view and inherits that
     * map's concurrent-modification behaviour: with a fail-fast backing map (the default {@link HashMap}, or
     * {@link java.util.LinkedHashMap}/{@link java.util.TreeMap}) adding or removing a key during iteration
     * may raise {@link java.util.ConcurrentModificationException}, whereas a weakly consistent one such as
     * {@link java.util.concurrent.ConcurrentHashMap} does not. {@link Iterator#remove()} delegates to the backing iterator
     * and, when supported, removes the whole mapping, as {@link #removeAll(Object)} would.</p>
     *
     * <p><b>{@link Map.Entry#setValue} is not supported and throws {@link UnsupportedOperationException}.</b>
     * It would install a caller-supplied collection directly into the backing map, bypassing both the value
     * supplier and the key lifecycle: an unmodifiable or otherwise foreign collection installed that way makes
     * {@link #put(Object, Object)}, {@link #putValues(Object, Collection)}, {@link #removeEntry(Object, Object)}
     * and {@link #replaceValues(Object, Collection)} fail for that key until the whole mapping is dropped with
     * {@link #removeAll(Object)}. Use {@link #replaceValues(Object, Collection)} to swap a key's contents.
     * Mutating the value collection an entry hands back is permitted when that collection supports the operation,
     * and bypasses the key lifecycle - see {@link #get(Object)} for what that implies.</p>
     *
     * @return an iterator over the key-collection entries in this Multimap
     * @see #stream()
     * @see #entryStream()
     */
    @Override
    public Iterator<Entry<K, V>> iterator() {
        return entrySetView().iterator();
    }

    /**
     * Returns the live entry view that {@link #iterator()} and {@link #stream()} traverse: the backing map's
     * entries, each wrapped so that {@link Map.Entry#setValue} is refused. Everything else - {@code size},
     * {@code contains}, {@code remove}, {@code clear} and {@code Iterator.remove} - delegates straight to the
     * backing map's own entry set, so the view stays as cheap and as live as that one.
     *
     * @return the cached entry view; never {@code null}
     */
    Set<Map.Entry<K, V>> entrySetView() {
        final Set<Map.Entry<K, V>> result = entries;

        return (result == null) ? entries = new EntrySetView() : result;
    }

    /**
     * The live view over the backing map's entries whose {@link Map.Entry#setValue} is refused.
     * See {@link Multimap#iterator()} for why {@code setValue} is withdrawn while {@code Iterator.remove}
     * is kept.
     */
    final class EntrySetView extends AbstractSet<Map.Entry<K, V>> {

        @Override
        public Iterator<Map.Entry<K, V>> iterator() {
            final Iterator<Map.Entry<K, V>> backingEntryIter = backingMap.entrySet().iterator();

            // A plain Iterator, not ObjIterator: ObjIterator extends ImmutableIterator, whose remove() is
            // deprecated because it never removes anything. This iterator's remove() does remove - it is
            // only setValue that is withdrawn - so it must not claim that type.
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return backingEntryIter.hasNext();
                }

                @Override
                public Map.Entry<K, V> next() {
                    // ImmutableEntry copies the key and the value REFERENCE, so the value collection it hands
                    // back is still the live one this Multimap stores - only setValue is withdrawn. A present
                    // key's collection instance is never swapped by this class, so the copy cannot go stale.
                    return ImmutableEntry.copyOf(backingEntryIter.next());
                }

                @Override
                public void remove() {
                    // Delegated deliberately: iterator() documents that remove() drops the whole mapping.
                    backingEntryIter.remove();
                }
            };
        }

        @Override
        public int size() {
            return backingMap.size();
        }

        @Override
        public boolean isEmpty() {
            return backingMap.isEmpty();
        }

        @Override
        public boolean contains(final Object o) {
            // AbstractCollection.contains would scan linearly; the backing entry set answers directly.
            return backingMap.entrySet().contains(o);
        }

        @Override
        public boolean remove(final Object o) {
            return backingMap.entrySet().remove(o);
        }

        @Override
        public void clear() {
            backingMap.clear();
        }
    }

    /**
     * Converts this Multimap to a Multiset where each key's count equals the size of its value collection.
     * This is useful for analyzing key frequencies or distribution of values across keys.
     *
     * <p>The conversion works as follows:</p>
     * <ul>
     *   <li>Each key from the Multimap becomes an element in the Multiset</li>
     *   <li>Each key contributes every occurrence, including counts beyond a {@link Multiset}'s
     *       saturated {@code size()}. If the destination map considers
     *       several keys equal, their counts are added. This can happen when a wrapper hides
     *       identity-based key comparison and the fallback map uses {@code equals}.</li>
     *   <li>Under this class's normal mutation invariant, every key has at least one value and therefore a positive count.
     *       If a live value collection or wrapped backing map was externally emptied, that zero-count key is omitted from the Multiset.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> multimap = N.newListMultimap();
     * multimap.putValues("user1", Arrays.asList("action1", "action2", "action3"));
     * multimap.putValues("user2", Arrays.asList("action1"));
     * multimap.putValues("user3", Arrays.asList("action1", "action2"));
     *
     * Multiset<String> activityCount = multimap.toMultiset();
     * // Result: {"user1"=3, "user2"=1, "user3"=2}
     *
     * // Find most active user
     * String mostActive = activityCount.entrySet().stream()
     *     .max(Comparator.comparingInt(Multiset.Entry::count))
     *     .map(Multiset.Entry::element)
     *     .orElse(null);
     * // Returns "user1"
     * }</pre>
     *
     * @return a new Multiset of the combined positive counts under the destination map's key rules
     * @throws IllegalArgumentException if this Multimap's map supplier returns a non-empty map, this Multimap's
     *         own backing map, or a {@link BiMap} - a Multiset cannot use a BiMap as its backing map, because it
     *         stores counts as map values and a BiMap requires unique values. Also thrown if a single
     *         count or the sum of merged counts exceeds {@link Integer#MAX_VALUE}.
     * @throws NullPointerException if this Multimap's map supplier returns {@code null}
     * @see #toMap()
     * @see Multiset
     */
    @SuppressWarnings("unchecked")
    public Multiset<K> toMultiset() throws IllegalArgumentException, NullPointerException {
        // Use the map supplier when present so custom comparators are preserved and an explicit BiMap supplier is rejected.
        final Multiset<K> multiset;

        if (mapSupplier == null) {
            multiset = new Multiset<>(Maps.newTargetMapForNewValues(backingMap));
        } else {
            final Map<?, ?> suppliedMap = N.requireNonNull(mapSupplier.get(), "mapSupplier.get()");

            checkCopyTarget(suppliedMap);

            multiset = new Multiset<>(() -> (Map<K, MutableInt>) suppliedMap);
        }

        for (final Map.Entry<K, V> entry : backingMap.entrySet()) {
            final long occurrences = valueCount(entry.getValue());

            if (occurrences > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("A multiset cannot store more than Integer.MAX_VALUE occurrences of a key");
            }

            multiset.add(entry.getKey(), (int) occurrences);
        }

        return multiset;
    }

    /**
     * Converts this Multimap to a standard Map with independent collection copies.
     * Each value collection is copied; the keys and individual elements themselves are shared.
     *
     * <p>The returned Map:</p>
     * <ul>
     *   <li>Uses a compatible independent map (common concrete types and sorted-map comparators are preserved; an
     *       uninstantiable runtime type - a wrapper or an anonymous map class, for example - falls back to an
     *       IdentityHashMap, WeakHashMap or ConcurrentHashMap for a map of that family, and to a LinkedHashMap
     *       otherwise). For a {@link BiMap}, the destination permits equal value collections.
     *       An identity key index yields an {@code IdentityHashMap}, a sorted index yields a {@code TreeMap}
     *       with its comparator, and other indexes yield a {@code LinkedHashMap}.</li>
     *   <li>Contains copies of all value collections (not references to original collections), made exactly as
     *       {@link #copy()} makes them - so, for a {@link SetMultimap}, a sorted set keeps its comparator</li>
     *   <li>Has independent map and collection structure; mutations to shared keys or element objects remain visible through both</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("group1", Arrays.asList(1, 2, 3));
     * multimap.putValues("group2", Arrays.asList(4, 5));
     *
     * Map<String, List<Integer>> map = multimap.toMap();
     * map.get("group1").add(99);     // only affects the map, not the multimap
     *
     * multimap.put("group1", 100);   // only affects the multimap, not the map
     * }</pre>
     *
     * @return a new independent Map containing all key-collection pairs from this Multimap
     * @throws IllegalArgumentException if a stored value collection is {@code null}, or a value collection is copied
     *         through the value supplier and it returns a non-empty collection or a collection already
     *         in use (see {@link #copy()}), or the copy loses keys or occurrences
     * @throws ArithmeticException if expanding repeated values would exceed the supported list size
     * @throws NullPointerException if a value collection is copied through the value supplier and it returns {@code null}
     * @see #toMap(IntFunction)
     * @see #toMultiset()
     */
    public Map<K, V> toMap() throws IllegalArgumentException, NullPointerException {
        final Map<K, V> result = Maps.newTargetMapForNewValues(backingMap);

        copyEntriesInto(result);

        return result;
    }

    /**
     * Converts this Multimap to a Map of a specific type with independent collection copies.
     * This method provides control over the type of Map to create.
     *
     * <p>The supplier function receives the size of this Multimap as a hint for initial capacity,
     * which can improve performance by reducing rehashing.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("a", Arrays.asList(1, 2));
     * multimap.putValues("b", Arrays.asList(3, 4));
     *
     * // Convert to TreeMap for sorted keys
     * TreeMap<String, List<Integer>> treeMap = multimap.toMap(size -> new TreeMap<>());
     *
     * // Convert to LinkedHashMap for insertion order. `size` is an expected key count, so convert it to
     * // a capacity with N.newLinkedHashMap rather than passing it straight to the capacity constructor.
     * LinkedHashMap<String, List<Integer>> linkedMap = multimap.toMap(N::newLinkedHashMap);
     *
     * // Convert to concurrent map
     * ConcurrentHashMap<String, List<Integer>> concurrentMap =
     *     multimap.toMap(ConcurrentHashMap::new);
     * }</pre>
     *
     * <p>Each value collection is copied exactly as {@link #toMap()} copies it. A supplied map can
     * contain entries. Existing mappings for the copied keys are replaced. The destination must
     * retain all distinct source keys, including keys with empty value collections, and all
     * unrelated entries. A failed copy may leave the supplied map partially updated.</p>
     *
     * @param <M> the specific Map type to create
     * @param supplier function that creates a new Map instance, receives Multimap size as parameter; must not return {@code null}
     * @return a new Map of the specified type containing all key-collection pairs
     * @throws IllegalArgumentException if {@code supplier} is {@code null} or returns this Multimap's backing map, a stored value collection is
     *         {@code null}, or a value collection is copied through the value supplier and it returns a non-empty
     *         collection or a collection already in use (see {@link #copy()}), or the copy loses keys or occurrences
     * @throws NullPointerException if {@code supplier} returns {@code null}, a value collection is copied through the value
     *         supplier and it returns {@code null}, or a stored key is {@code null} and the supplied map rejects null-key insertion
     * @throws ArithmeticException if expanding repeated values would exceed the supported list size
     * @throws ClassCastException if a stored key cannot be compared or inserted into the supplied map
     * @throws UnsupportedOperationException if entries are copied and the supplied map does not support insertion
     * @see #toMap()
     */
    public <M extends Map<K, V>> M toMap(final IntFunction<? extends M> supplier)
            throws IllegalArgumentException, NullPointerException, ClassCastException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        final M result = N.requireNonNull(supplier.apply(keyCount()), "supplier returned null");

        copyEntriesInto(result);

        return result;
    }

    /**
     * Removes all key-value pairs from this Multimap, leaving it empty.
     * After this call, {@link #isEmpty()} will return {@code true} and {@link #totalValueCount()} will return 0.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("key1", Arrays.asList(1, 2, 3));
     * multimap.putValues("key2", Arrays.asList(4, 5));
     *
     * multimap.clear();
     * // multimap is now empty
     * // keyCount() returns 0
     * // isEmpty() returns true
     * }</pre>
     *
     */
    public void clear() {
        backingMap.clear();
    }

    /**
     * Returns the number of distinct keys in this Multimap.
     *
     * <p>This method is deprecated. Use {@link #keyCount()} for clarity.</p>
     *
     * <p><b>Not Guava's {@code size()}:</b> Guava's {@code Multimap.size()} counts key-value pairs, which is
     * {@link #totalValueCount()} here; this method counts keys, exactly like {@link #keyCount()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.put("a", 1);
     * int keys = multimap.size();       // deprecated; prefer multimap.keyCount()
     * }</pre>
     *
     * @return the number of distinct keys in this Multimap
     * @deprecated use {@code keyCount()} instead.
     * @see #keyCount()
     */
    @Deprecated
    public int size() {
        return backingMap.size();
    }

    /**
     * Returns the number of distinct keys in this Multimap.
     *
     * <p>This counts keys only, not the total number of individual values.
     * To count all values across all collections, use {@link #totalValueCount()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("key1", Arrays.asList(1, 2, 3));
     * multimap.putValues("key2", Arrays.asList(4, 5));
     *
     * int keyCount = multimap.keyCount();           // returns 2
     * int valueCount = multimap.totalValueCount();  // returns 5
     * }</pre>
     *
     * @return the number of distinct keys in this Multimap
     * @see #keySet()
     * @see #totalValueCount()
     * @see #isEmpty()
     */
    public int keyCount() {
        return backingMap.size();
    }

    /**
     * Returns the total count of all individual values across all value collections in this Multimap.
     * A stored {@link Multiset} contributes its exact number of occurrences, even when its
     * {@link Multiset#size()} has reached {@link Integer#MAX_VALUE}.
     *
     * <p>Unlike {@link #keyCount()} which counts distinct keys, this method counts every individual
     * value. For example, if you have 3 keys with 3, 2, and 4 values respectively, this method
     * returns 9 (3+2+4), while {@link #keyCount()} returns 3.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("group1", Arrays.asList(1, 2, 3));
     * multimap.putValues("group2", Arrays.asList(4, 5));
     * multimap.putValues("group3", Arrays.asList(6, 7, 8, 9));
     *
     * int totalValues = multimap.totalValueCount();  // returns 9
     * int keyCount = multimap.keyCount();            // returns 3
     * }</pre>
     *
     * @return the total count of all individual values in all value collections
     * @throws ArithmeticException if the total count exceeds {@link Integer#MAX_VALUE}
     * @see #keyCount()
     * @see #isEmpty()
     */
    public int totalValueCount() throws ArithmeticException {
        return Numbers.toIntExact(totalValueCountAsLong());
    }

    private static long valueCount(final Collection<?> values) {
        if (values instanceof Multiset<?> counts) {
            return counts.sumOfOccurrences();
        }

        // Wrappers can preserve the exact spliterator size even after Collection.size() saturates.
        final int size = values.size();
        return size == Integer.MAX_VALUE ? Math.max(size, values.spliterator().getExactSizeIfKnown()) : size;
    }

    private long totalValueCountAsLong() {
        long count = 0;

        for (final V v : backingMap.values()) {
            count = Math.addExact(count, valueCount(v));
        }

        return count;
    }

    private int saturatedTotalValueCount() {
        int count = 0;
        for (final V v : backingMap.values()) {
            final int size = v.size();
            if (size >= Integer.MAX_VALUE - count) {
                return Integer.MAX_VALUE;
            }
            count += size;
        }

        return count;
    }

    /**
     * Checks if this Multimap contains no keys.
     * Returns {@code true} if there are no keys in the Multimap, {@code false} otherwise.
     *
     * <p>This method checks whether the Multimap has any keys. Mutations through this class normally
     * remove a key when its value collection becomes empty. However, callers can mutate a live value
     * collection returned by {@link #get(Object)} or an externally supplied backing map, so a retained
     * empty collection can make this method return {@code false} while {@link #totalValueCount()} returns 0.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     *
     * // Initially empty
     * multimap.isEmpty();   // returns true
     *
     * // After adding values
     * multimap.put("key1", 1);
     * multimap.isEmpty();   // returns false
     *
     * // After removing all keys
     * multimap.removeAll("key1");
     * multimap.isEmpty();   // returns true
     *
     * // Conditional processing
     * if (!multimap.isEmpty()) {
     *     multimap.forEachKeyValue((key, value) -> {
     *         System.out.println(key + ": " + value);
     *     });
     * }
     *
     * // With acceptIfNotEmpty
     * multimap.acceptIfNotEmpty(mm -> {
     *     mm.forEachKeyValue((k, v) -> System.out.println(k + ": " + v));
     * }).orElse(() -> {
     *     System.out.println("No data available");
     * });
     * }</pre>
     *
     * @return {@code true} if the Multimap contains no keys, {@code false} otherwise
     * @see #totalValueCount()
     * @see #acceptIfNotEmpty(Throwables.Consumer)
     */
    public boolean isEmpty() {
        return backingMap.isEmpty();
    }

    /**
     * Applies a function to this Multimap and returns the result.
     * This enables functional-style transformations and method chaining.
     *
     * <p>This method is useful for:</p>
     * <ul>
     *   <li>Transforming the Multimap into another data structure</li>
     *   <li>Extracting computed values from the Multimap</li>
     *   <li>Integrating with functional pipelines</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("a", Arrays.asList(1, 2, 3));
     * multimap.putValues("b", Arrays.asList(4, 5));
     *
     * // Transform to summary statistics
     * String summary = multimap.apply(mm -> {
     *     int totalKeys = mm.keyCount();
     *     int totalValues = mm.totalValueCount();
     *     return String.format("Keys: %d, Values: %d", totalKeys, totalValues);
     * });
     * // Returns "Keys: 2, Values: 5"
     *
     * // Convert to another representation
     * Map<String, List<Integer>> data = multimap.apply(mm -> mm.toMap());
     *
     * // Chain with other operations
     * int maxCollectionSize = multimap.apply(mm ->
     *     mm.stream()
     *       .map(e -> e.getValue().size())
     *       .max(Integer::compare)
     *       .orElse(0)
     * );
     * }</pre>
     *
     * @param <R> the type of the result
     * @param <X> the type of exception that may be thrown
     * @param function the function to apply to this Multimap
     * @return the result of applying the function
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws X if the function throws an exception
     * @see #applyIfNotEmpty(Throwables.Function)
     * @see #accept(Throwables.Consumer)
     */
    public <R, X extends Exception> R apply(final Throwables.Function<? super Multimap<K, E, V>, R, X> function) throws IllegalArgumentException, X {
        N.checkArgNotNull(function, cs.function);

        return function.apply(this);
    }

    /**
     * Applies a function to this Multimap only if it's not empty, returning the result wrapped in an Optional.
     * This provides safe handling of potentially empty Multimaps in functional pipelines.
     *
     * <p>If the Multimap is empty, returns {@link Optional#empty()} without calling the function.
     * If the Multimap is not empty, applies the function and wraps the result in an Optional.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     *
     * // Empty multimap - returns Optional.empty()
     * Optional<Integer> result1 = multimap.applyIfNotEmpty(mm ->
     *     mm.allValues().stream().mapToInt(Integer::intValue).sum()
     * );
     * // result1 is empty
     *
     * // Non-empty multimap - applies function
     * multimap.putValues("nums", Arrays.asList(1, 2, 3));
     * Optional<Integer> result2 = multimap.applyIfNotEmpty(mm ->
     *     mm.allValues().stream().mapToInt(Integer::intValue).sum()
     * );
     * // result2 contains 6
     *
     * // Chain with Optional operations
     * String message = multimap.applyIfNotEmpty(mm ->
     *     "Total: " + mm.totalValueCount()
     * ).orElse("No data");
     * }</pre>
     *
     * @param <R> the type of the result
     * @param <X> the type of exception that may be thrown
     * @param function the function to apply if the Multimap is not empty
     * @return an Optional containing the result if this Multimap is not empty, otherwise an empty
     *         Optional.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws X if the function throws an exception
     * @throws NullPointerException if the function returns {@code null}
     * @see #apply(Throwables.Function)
     * @see #acceptIfNotEmpty(Throwables.Consumer)
     */
    public <R, X extends Exception> Optional<R> applyIfNotEmpty(final Throwables.Function<? super Multimap<K, E, V>, R, X> function)
            throws IllegalArgumentException, X, NullPointerException {
        N.checkArgNotNull(function, cs.function);

        return isEmpty() ? Optional.empty() : Optional.of(function.apply(this));
    }

    /**
     * Performs an action on this Multimap, useful for side effects and method chaining.
     * This method enables functional-style operations that don't produce a return value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.putValues("scores", Arrays.asList(85, 92, 78));
     *
     * // Perform logging
     * multimap.accept(mm -> {
     *     System.out.println("Key count: " + mm.keyCount());
     *     System.out.println("Total values: " + mm.totalValueCount());
     * });
     *
     * // Perform validation
     * multimap.accept(mm -> {
     *     if (mm.totalValueCount() > 1000) {
     *         throw new IllegalStateException("Too many values");
     *     }
     * });
     *
     * // Method chaining with side effects
     * multimap.accept(mm -> System.out.println("Processing " + mm.keyCount() + " keys"));
     * Map<String, List<Integer>> snapshot = multimap.apply(mm -> mm.toMap());
     * }</pre>
     *
     * @param <X> the type of exception that may be thrown
     * @param action the consumer action to perform on this Multimap
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws X if the action throws an exception
     * @see #acceptIfNotEmpty(Throwables.Consumer)
     * @see #apply(Throwables.Function)
     */
    public <X extends Exception> void accept(final Throwables.Consumer<? super Multimap<K, E, V>, X> action) throws IllegalArgumentException, X {
        N.checkArgNotNull(action, cs.action);

        action.accept(this);
    }

    /**
     * Performs an action on this Multimap only if it's not empty, with support for else clause.
     * This enables conditional processing with fallback behavior for empty Multimaps.
     *
     * <p>The action is only executed if {@link #isEmpty()} returns {@code false}, i.e. this Multimap
     * has at least one key. Returns an {@link OrElse} instance that allows chaining an alternative
     * action for the empty case.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     *
     * // Simple conditional action
     * multimap.acceptIfNotEmpty(mm -> {
     *     System.out.println("Processing " + mm.keyCount() + " keys");
     *     // Process the multimap
     * });
     *
     * // With else clause
     * multimap.acceptIfNotEmpty(mm -> {
     *     mm.forEachKeyValue((k, v) -> System.out.println(k + ": " + v));
     * }).orElse(() -> {
     *     System.out.println("No data to process");
     * });
     *
     * // More complex example
     * multimap.putValues("data", Arrays.asList(1, 2, 3));
     * multimap.acceptIfNotEmpty(mm -> {
     *     mm.forEachKeyValue((key, value) -> {
     *         System.out.println(key + ": " + value);
     *     });
     * }).orElse(() -> {
     *     System.out.println("Using default data");
     * });
     * }</pre>
     *
     * @param <X> the type of exception that may be thrown
     * @param action the consumer action to perform if the Multimap is not empty
     * @return an OrElse instance for chaining an alternative action for the empty case
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws X if the action throws an exception
     * @see #accept(Throwables.Consumer)
     * @see #applyIfNotEmpty(Throwables.Function)
     */
    public <X extends Exception> OrElse acceptIfNotEmpty(final Throwables.Consumer<? super Multimap<K, E, V>, X> action) throws IllegalArgumentException, X {
        N.checkArgNotNull(action, cs.action);

        return If.is(!isEmpty()).then(this, action);
    }

    /**
     * Returns the hash code value for this Multimap.
     * The hash code is computed from the backing map's hash code, which in turn is based
     * on the hash codes of all key-value collection pairs.
     *
     * <p>Two Multimaps that are equal according to the {@link #equals(Object)} method have the same hash code -
     * which is what hash-based collections like HashMap and HashSet rely on - provided both backing maps decide
     * key equality with {@code equals} and each value collection's {@code hashCode()} is consistent with its own
     * {@code equals()} ({@link List#hashCode()} and {@link Set#hashCode()} specify such a hash code, while
     * {@link Collection#hashCode()} stipulates nothing). Deciding equality some other way breaks the guarantee
     * even when {@link Map#hashCode()} is implemented exactly as specified, because that hash code is built from
     * {@code key.hashCode()}: two multimaps backed by {@link java.util.TreeMap}s that share one comparator
     * inconsistent with {@code equals} can compare equal in both directions and still report different hash
     * codes - under {@code String.CASE_INSENSITIVE_ORDER}, {@code A=[1]} and {@code a=[1]} hash to 97 and 65 -
     * and so can an {@link java.util.IdentityHashMap}-backed multimap compared with a {@link HashMap}-backed
     * one.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> m1 = N.newListMultimap();
     * m1.putValues("a", Arrays.asList(1, 2));
     * ListMultimap<String, Integer> m2 = N.newListMultimap();
     * m2.putValues("a", Arrays.asList(1, 2));
     * boolean sameHash = m1.hashCode() == m2.hashCode();   // true (both are HashMap-backed, so equal implies the same hash)
     *
     * m2.put("a", 3);
     * boolean changedHash = m1.hashCode() != m2.hashCode();   // true for these contents
     *
     * int emptyHash = N.newListMultimap().hashCode();   // 0 (the empty backing map's hash code)
     * }</pre>
     *
     * @return the hash code value for this Multimap
     * @see #equals(Object)
     */
    @Override
    public int hashCode() {
        return backingMap.hashCode();
    }

    /**
     * Compares the specified object with this Multimap for equality.
     * Returns {@code true} if the specified object is also a Multimap and both have
     * identical key-value collection mappings.
     *
     * <p>Two Multimaps are considered equal if:</p>
     * <ul>
     *   <li>They have the same set of keys</li>
     *   <li>For each key, the associated value collections are equal</li>
     *   <li>The equality check uses the backing map's equals method</li>
     * </ul>
     *
     * <p><b>Equality is delegated to the backing maps, so it is only well defined between multimaps whose
     * backing maps share the same key equivalence.</b> Two multimaps built on maps that judge keys
     * differently - a {@link HashMap} versus an {@link java.util.IdentityHashMap}, or versus a
     * {@link java.util.TreeMap} whose comparator is inconsistent with {@code equals} - can compare unequal
     * in one direction and equal in the other, and can report different hash codes while comparing equal.
     * This is inherited from {@link Map#equals(Object)}, which probes the other map with its own lookup
     * rules. Compare only multimaps with compatible backing maps.</p>
     *
     * <p><b>Note:</b> Equality is delegated to the backing maps, so the value-collection types
     * must also match: a {@code List} value collection never equals a {@code Set} value collection.
     * Consequently a nonempty {@link ListMultimap} and a nonempty {@link SetMultimap} are never equal even when they
     * hold the same logical key-to-elements mappings. Empty instances compare equal. The contents and ordering of each value
     * collection also matter (e.g., {@code [1, 2, 2]} is not equal to {@code [1, 2]}, and
     * {@code [1, 2]} is not equal to {@code [2, 1]}, for lists).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> m1 = N.newListMultimap();
     * m1.putValues("a", Arrays.asList(1, 2));
     * ListMultimap<String, Integer> m2 = N.newListMultimap();
     * m2.putValues("a", Arrays.asList(1, 2));
     * m1.equals(m2);  // returns true (same mappings)
     * m1.equals(m1);  // returns true (same instance)
     *
     * m2.put("a", 3);
     * m1.equals(m2);   // returns false ("a" maps to [1, 2] vs [1, 2, 3])
     *
     * ListMultimap<String, Integer> m3 = N.newListMultimap();
     * m3.putValues("a", Arrays.asList(2, 1));
     * m1.equals(m3);                 // returns false (list order differs: [1, 2] vs [2, 1])
     *
     * m1.equals("not a multimap");   // returns false
     * }</pre>
     *
     * @param obj the object to be compared for equality with this Multimap
     * @return {@code true} if the specified object is equal to this Multimap, {@code false} otherwise
     * @see #hashCode()
     */
    @Override
    public boolean equals(final Object obj) {
        return obj == this || (obj instanceof Multimap && backingMap.equals(((Multimap<?, ?, ?>) obj).backingMap));
    }

    // A backing map cannot see this wrapper as itself. Track the active calls by
    // identity so recursive keys and collection elements keep the backing map's format.
    private record Formatting(Multimap<?, ?, ?> owner, Formatting parent) {
        private static final ThreadLocal<Formatting> CURRENT = new ThreadLocal<>();
    }

    /**
     * Returns a string representation of this Multimap in standard Map format.
     * The string format matches that of a standard Java Map, showing all key-collection pairs.
     * A reference back to a multimap already being formatted is shown as {@code (this Map)}.
     *
     * <p>The string representation consists of:</p>
     * <ul>
     *   <li>Key-value mappings enclosed in braces: {@code "{}"}</li>
     *   <li>Adjacent mappings separated by comma and space: {@code ", "}</li>
     *   <li>Each mapping rendered as: {@code key=collection}</li>
     *   <li>The order depends on the backing map type (HashMap, LinkedHashMap, etc.)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, Integer> multimap = N.newListMultimap();
     * multimap.put("key1", 1);
     * multimap.put("key1", 2);
     * multimap.toString();              // returns "{key1=[1, 2]}"
     *
     * N.newListMultimap().toString();   // returns "{}" (empty multimap)
     * }</pre>
     *
     * <p><b>Note:</b> This method is primarily intended for debugging and logging.
     * The exact format may vary depending on the backing map and collection implementations
     * (for example, key order is not guaranteed for a HashMap-backed multimap).</p>
     *
     * @return a string representation of this Multimap
     */
    @Override
    public String toString() {
        if (backingMap.isEmpty()) {
            return "{}";
        }

        final Formatting previous = Formatting.CURRENT.get();
        for (Formatting frame = previous; frame != null; frame = frame.parent) {
            if (frame.owner == this) {
                return "(this Map)";
            }
        }

        Formatting.CURRENT.set(new Formatting(this, previous));
        try {
            return backingMap.toString();
        } finally {
            if (previous == null) {
                Formatting.CURRENT.remove();
            } else {
                Formatting.CURRENT.set(previous);
            }
        }
    }

    /**
     * Creates the live, flattened view of all individual values that {@link #allValues()} caches and returns.
     *
     * @return a new unmodifiable-in-practice view collection over every key-element pair's element
     */
    Collection<E> createValues() {
        return new Values();
    }

    /**
     * The live, flattened view over every element of every value collection in the enclosing Multimap.
     * It is created once by {@code createValues()} and exposed (wrapped as immutable) by
     * {@link Multimap#allValues()}; it holds no data of its own and reflects subsequent changes to the
     * Multimap.
     */
    final class Values extends AbstractCollection<E> {
        @Override
        public Iterator<E> iterator() {
            return valueIterator();
        }

        @Override
        public Spliterator<E> spliterator() {
            return valueSpliterator();
        }

        @Override
        public void forEach(final Consumer<? super E> action) {
            N.requireNonNull(action);

            for (final V v : backingMap.values()) {
                v.forEach(action);
            }
        }

        @Override
        public int size() {
            return Multimap.this.saturatedTotalValueCount();
        }

        @Override
        public boolean isEmpty() {
            for (final V v : backingMap.values()) {
                if (!v.isEmpty()) {
                    return false;
                }
            }

            return true;
        }

        @Override
        public boolean contains(final Object obj) {
            return Multimap.this.containsValue(obj);
        }
    }

    /**
     * Returns an iterator over every element of every value collection, concatenated in the backing
     * map's entry order and, within each entry, in that value collection's own iteration order.
     *
     * @return an iterator over all individual values in this Multimap
     */
    Iterator<E> valueIterator() {
        return Iterators.concatIterables(Multimap.this.backingMap.values());
    }

    /**
     * Returns a spliterator over every element of every value collection, sized with the exact total
     * value count - which may exceed {@link Integer#MAX_VALUE}, and so may exceed what
     * {@link #allValues()}{@code .size()} can report.
     *
     * <p>The spliterator binds on its first size estimate, split, or traversal. It reports
     * {@link Spliterator#SIZED} and {@link Spliterator#SUBSIZED}.</p>
     *
     * @return a spliterator over all individual values in this Multimap
     */
    Spliterator<E> valueSpliterator() {
        return new LateBindingSizedSpliterator<>(() -> Spliterators.spliterator(valueIterator(), totalValueCountAsLong(), 0));
    }
}
