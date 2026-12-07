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

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.ObjIntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.If.OrElse;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.IntBiFunction;
import com.landawn.abacus.util.function.ObjIntFunction;
import com.landawn.abacus.util.function.ObjIntPredicate;
import com.landawn.abacus.util.stream.Stream;

//Copied from Google Guava under Apache License 2.0 and modified.
/**
 * A collection that supports order-independent equality, like {@link Set}, but allows duplicate elements.
 * A multiset is also sometimes called a <i>bag</i>. This final class provides a complete implementation
 * for managing collections where elements can occur multiple times with efficient counting operations.
 *
 * <p>Elements of a multiset that are equal to one another are referred to as <i>occurrences</i> of
 * the same single element. The total number of occurrences of an element in a multiset is called
 * the <i>count</i> of that element (the terms "frequency" and "multiplicity" are equivalent, but
 * not used in this API). Since the count of an element is represented as an {@code int}, a multiset
 * may never contain more than {@link Integer#MAX_VALUE} occurrences of any one element.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Duplicate Elements:</b> Unlike Set, allows multiple occurrences of the same element</li>
 *   <li><b>Count Operations:</b> Efficient operations for getting, setting, and modifying element counts</li>
 *   <li><b>Collection Interface:</b> Implements Collection&lt;E&gt; for seamless integration</li>
 *   <li><b>Flexible Backing:</b> Customizable backing Map implementation for different performance characteristics</li>
 *   <li><b>Statistical Operations:</b> Built-in methods for analyzing occurrence patterns</li>
 *   <li><b>Stream Integration:</b> Full support for stream operations and functional programming</li>
 *   <li><b>Thread Safety:</b> Not thread-safe; external synchronization is required for concurrent modification</li>
 * </ul>
 *
 * <p><b>IMPORTANT - Count Limitations:</b></p>
 * <ul>
 *   <li>Element counts are limited to {@code Integer.MAX_VALUE}</li>
 *   <li>Negative count arguments to count-setting and occurrence add/remove methods throw IllegalArgumentException;
 *       non-positive results from remapping callbacks remove the element as documented by those methods</li>
 *   <li>Setting count to 0 effectively removes the element from the multiset</li>
 *   <li>{@link #size()} returns {@link Integer#MAX_VALUE} if the total occurrence count exceeds that value,
 *       as required by the {@link Collection} contract; use {@link #sumOfOccurrences()} for the exact {@code long} total</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Frequency Counting:</b> Counting occurrences of elements in datasets</li>
 *   <li><b>Statistical Analysis:</b> Analyzing distribution patterns and frequencies</li>
 *   <li><b>Inventory Management:</b> Tracking quantities of items</li>
 *   <li><b>Text Processing:</b> Word frequency analysis and text mining</li>
 *   <li><b>Data Aggregation:</b> Grouping and counting similar items</li>
 *   <li><b>Survey Results:</b> Collecting and analyzing response frequencies</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic multiset operations
 * Multiset<String> words = new Multiset<>();
 * words.add("hello", 3);                        // Add 3 occurrences
 * words.add("world", 2);                        // Add 2 occurrences
 * System.out.println(words.getCount("hello"));  // prints 3
 * System.out.println(words.size());             // prints 5 (total elements)
 *
 * // Creating from collections
 * List<String> data = Arrays.asList("a", "b", "a", "c", "b", "a");
 * Multiset<String> frequency = new Multiset<>(data);
 * frequency.forEach((element, count) ->
 *     System.out.println(element + ": " + count));
 * // Possible output (key order is not guaranteed): a: 3, b: 2, c: 1
 *
 * // Statistical operations
 * Multiset<Integer> scores = Multiset.of(85, 90, 85, 92, 88, 85);
 * Optional<Pair<Integer, Integer>> mode = scores.maxOccurrences();
 * System.out.println("Most frequent score: " + mode.get().right());  // prints 85
 * System.out.println("Frequency: " + mode.get().left());             // prints 3
 *
 * // Stream operations
 * Map<String, Integer> filtered = Multiset.of("apple", "banana", "apple", "cherry")
 *     .entries()
 *     .filter(entry -> entry.count() > 1)
 *     .toMap(Multiset.Entry::element, Multiset.Entry::count);
 *
 * // Custom backing map for sorted elements
 * Multiset<String> sorted = new Multiset<>(() -> new TreeMap<>());
 * sorted.addAll(Arrays.asList("zebra", "apple", "banana"));
 * // Elements will be ordered alphabetically
 * }</pre>
 *
 * <p><b>Multiset-Specific Operations:</b></p>
 * <ul>
 *   <li>{@code getCount(element)} - Get the count of an element</li>
 *   <li>{@code setCount(element, count)} - Set the count of an element</li>
 *   <li>{@code add(element, count)} - Add multiple occurrences at once</li>
 *   <li>{@code remove(element, count)} - Remove specific number of occurrences</li>
 *   <li>{@code removeAllOccurrencesOf(element)} - Remove all occurrences of an element</li>
 *   <li>{@code elementSet()} - Get the set of distinct elements</li>
 *   <li>{@code entrySet()} - Get entries with element-count pairs</li>
 *   <li>{@code toMap()} - Convert to Map&lt;E, Integer&gt;</li>
 * </ul>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li>Backed by HashMap by default - O(1) average time for most operations</li>
 *   <li>Can use TreeMap for sorted element access - O(log n) operations</li>
 *   <li>Space complexity: O(k) where k is the number of distinct elements</li>
 *   <li>Iteration time proportional to total element count, not distinct elements</li>
 * </ul>
 *
 * <p><b>Null Handling:</b></p>
 * <ul>
 *   <li><b>Null elements:</b> permitted exactly when the backing map permits {@code null} keys. The default
 *       {@link HashMap} backing does, so {@code multiset.add(null)} succeeds and {@code getCount(null)}
 *       reports its count; a {@link TreeMap} using natural ordering throws {@link NullPointerException} instead.
 *       A custom comparator may permit null keys.</li>
 *   <li><b>Foreign-typed lookup keys:</b> the query methods that accept {@code Object} - {@link #contains(Object)},
 *       {@link #getCount(Object)}, {@link #remove(Object, int)}, {@link #removeAllOccurrencesOf(Object)} - pass the
 *       key straight to the backing map, so they inherit its behaviour for a key of an unrelated type. A
 *       {@link HashMap} backing reports "absent"; a non-empty {@link TreeMap}-backed multiset throws
 *       {@link ClassCastException} once it compares the key. An <i>empty</i> sorted backing never compares, so a
 *       <i>comparator-based</i> one still reports "absent"; a comparator-less {@link TreeMap} throws even when
 *       empty, because {@code TreeMap.getEntry} casts the key to {@link Comparable} before it inspects the root -
 *       unless the foreign key happens to be {@link Comparable} itself, in which case the cast succeeds and the
 *       empty tree reports "absent".</li>
 *   <li><b>Null collection arguments:</b> {@link #addAll(Collection)}, {@link #removeAll(Collection)} and
 *       {@link #removeAllOccurrencesOf(Collection)} treat a {@code null} collection as empty and make no
 *       change; {@link #containsAll(Collection)} treats it as vacuously contained and returns {@code true}.
 *       This is deliberately more lenient than the {@link Collection} contract, which specifies
 *       {@link NullPointerException}. {@link #retainAll(Collection)} is the one exception - it throws
 *       {@link NullPointerException}, because treating {@code null} as empty there would silently discard
 *       every element.</li>
 *   <li><b>Null function arguments:</b> rejected. The methods that override a JDK interface
 *       ({@link #forEach(Consumer)}, {@link #removeIf(Predicate)}, {@link #toArray(Object[])}) throw
 *       {@link NullPointerException} as their contracts require; this class's own methods throw
 *       {@link IllegalArgumentException}.</li>
 * </ul>
 *
 * <p><b>Which elements count as "the same":</b> that is decided by the backing map, not by this class - a
 * {@link HashMap} backing uses {@code equals}/{@code hashCode}, an {@link java.util.IdentityHashMap} backing
 * uses reference identity, and a {@link TreeMap} backing uses its comparator. The bulk methods that take a
 * {@link Collection} split on this, and the split is inherited from the {@link Collection} contract rather
 * than chosen here:</p>
 * <ul>
 *   <li>{@link #removeAllOccurrencesOf(Collection)}, {@link #removeOccurrences(Collection, int)} and
 *       {@link #containsAll(Collection)} look each argument element up <i>in this multiset</i>, so the
 *       <b>backing map's</b> equivalence decides - which is also what {@link Collection#containsAll}
 *       specifies ("contains all of the elements in the specified collection").</li>
 *   <li>{@link #retainAll(Collection)} instead asks {@code c.contains(element)}, so the <b>argument
 *       collection's</b> equivalence decides - which is what {@link Collection#retainAll} specifies.</li>
 * </ul>
 * <p>These agree for the default {@link HashMap} backing. They diverge when the backing map draws finer
 * distinctions: given an {@code IdentityHashMap}-backed multiset holding two equal-but-distinct instances
 * {@code a} and {@code b}, {@code removeAllOccurrencesOf(List.of(a))} removes only {@code a}, while
 * {@code retainAll(List.of(a))} keeps both (because {@code List.contains(b)} is true). Likewise
 * {@code containsAll(List.of(c))} is {@code false} for a third equal-but-distinct instance {@code c},
 * even though {@code List.of(a).contains(c)} would be {@code true}.</p>
 *
 * <p><b>Thread Safety:</b>
 * This class is <b>not</b> thread-safe, regardless of the backing {@code Map} implementation. Many
 * operations (for example {@link #add(Object, int)}, {@link #remove(Object, int)}, and the {@code compute}/
 * {@code merge} family) read a count and then mutate it in place, so they are not atomic even when the
 * backing map is itself thread-safe (such as {@link java.util.concurrent.ConcurrentHashMap}). If multiple
 * threads access a multiset concurrently and at least one of them modifies it, the access must be
 * synchronized externally.</p>
 *
 * <p><b>Comparison with Other Collections:</b></p>
 * <ul>
 *   <li><b>vs Set:</b> Allows duplicates, provides count information</li>
 *   <li><b>vs List:</b> No ordering guarantees, optimized for count operations</li>
 *   <li><b>vs Map&lt;E,Integer&gt;:</b> Implements Collection interface, specialized multiset operations</li>
 * </ul>
 *
 * <p><b>{@code Map} vs. {@code BiMap} vs. {@code Multimap} vs. {@code Multiset}:</b> these model different
 * key/value relationships — pick by how many (and what kind of) values a key holds:</p>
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
 *     <td>{@link Multimap} ({@link ListMultimap} / {@link SetMultimap})</td>
 *     <td>one key &rarr; many values</td>
 *     <td>{@code {a=[1, 2], b=[3]}}</td>
 *     <td>a key may hold several values (avoids hand-rolling {@code Map<K, List<V>>})</td>
 *   </tr>
 *   <tr>
 *     <td>{@code Multiset}</td>
 *     <td>element &rarr; occurrence count</td>
 *     <td>{@code {a x 2, b x 1}}</td>
 *     <td>counting occurrences / frequencies (a {@code Map<E, Integer>} done right)</td>
 *   </tr>
 * </table>
 *
 * <p><b>Implementation Note:</b>
 * This implementation is backed by a {@link Map} where keys are the distinct elements and values
 * are their occurrence counts stored as {@link MutableInt} objects for efficiency. The backing map type
 * can be customized via constructors to achieve different performance characteristics.</p>
 *
 * <p><b>Attribution:</b>
 * This class includes code adapted from Apache Commons Lang, Google Guava, and other
 * open source projects under the Apache License 2.0. Methods from these libraries may have been
 * modified for consistency, performance optimization, and null-safety enhancement.</p>
 *
 * @param <E> the type of elements maintained by this multiset.
 */
public final class Multiset<E> implements Collection<E> {

    private static final Comparator<Map.Entry<?, MutableInt>> cmpByCount = (a, b) -> N.compare(a.getValue().value(), b.getValue().value());

    private final Map<E, MutableInt> backingMap;

    /**
     * Constructs an empty multiset with a default {@link HashMap} as the backing map.
     * Storage grows as distinct elements are added.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * multiset.add("hello");
     * }</pre>
     *
     */
    public Multiset() {
        // The map this(HashMap.class) resolves to on every call: HashMap is a built-in class, so no supplier can be
        // registered for it and Suppliers.ofMap(HashMap.class) always yields a new HashMap. Creating it directly skips
        // the per-construction Class -> Supplier lookup and the supplier-result checks.
        backingMap = new HashMap<>();
    }

    /**
     * Constructs an empty multiset with the specified initial capacity.
     * Uses a {@link HashMap} as the backing map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>(100);
     * // Can efficiently store up to 100 distinct elements
     * }</pre>
     *
     * @param initialCapacity the expected number of distinct elements, used to size the backing map.
     * @throws IllegalArgumentException if the initial capacity is negative.
     */
    public Multiset(final int initialCapacity) throws IllegalArgumentException {
        N.checkArgNotNegative(initialCapacity, cs.initialCapacity);

        backingMap = N.newHashMap(initialCapacity);
    }

    /**
     * Constructs a multiset containing the elements of the specified collection.
     * The multiset will contain all elements from the collection, preserving duplicates.
     *
     * <p>If the input is another {@code Multiset}, its element counts are transferred one entry at a time
     * rather than one occurrence at a time, and the initial capacity is its number of distinct elements.
     * If it is a {@link Set}, the initial capacity is set to its size. If it is any other
     * {@link Collection}, the initial expected distinct count is capped at 16 (or half its size if smaller),
     * and the backing map grows as needed. For any other
     * (or {@code null}) iterable, a small default capacity is used.</p>
     *
     * <p>The new multiset is always {@link HashMap}-backed, so it identifies elements by
     * {@code equals}/{@code hashCode}. Copying a source whose own backing map draws finer distinctions
     * (an {@link java.util.IdentityHashMap}, or a comparator that separates elements {@code equals} calls
     * equal) therefore <i>merges</i> those elements, summing their counts - which is what iterating the
     * source occurrence by occurrence would also produce. If the source's own equivalence must be preserved,
     * create the copy with a same-typed backing map (see {@link #Multiset(Supplier)}) and
     * {@link #addAll(Collection) addAll} the source into it, or read the source through {@link #entrySet()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "a", "c", "b", "a");
     * Multiset<String> multiset = new Multiset<>(list);
     * System.out.println(multiset.getCount("a"));   // prints 3
     * }</pre>
     *
     * @param iterable the collection whose elements are to be placed into this multiset; a {@code null}
     *                  iterable results in an empty multiset.
     * @throws IllegalArgumentException if the elements of {@code iterable} merge to more than
     *         {@link Integer#MAX_VALUE} occurrences of any one element.
     */
    public Multiset(final Iterable<? extends E> iterable) throws IllegalArgumentException {
        this(initCapacity(iterable));

        if (iterable instanceof Multiset<? extends E> multiset) {
            for (final Map.Entry<? extends E, MutableInt> entry : multiset.backingMap.entrySet()) {
                add(entry.getKey(), entry.getValue().value());
            }
        } else if (iterable instanceof Collection c) {
            addAll(c);
        } else if (iterable != null) {
            for (final E e : iterable) {
                add(e);
            }
        }
    }

    private static int initCapacity(final Iterable<?> iterable) {
        if (iterable instanceof Multiset<?> multiset) {
            // Must precede the Collection branch: Multiset.size() is the TOTAL occurrence count, so sizing
            // from it allocates a backing map proportional to the counts instead of to the number of
            // distinct elements - copying {a x 100_000_000} asked for a 50M-entry map and ran out of heap.
            return multiset.countOfDistinctElements();
        } else if (iterable instanceof Set set) {
            return set.size();
        } else if (iterable instanceof Collection c) {
            // Occurrence count is not distinct cardinality; avoid a large table for repeated values.
            return Math.min(c.size() / 2, 16);
        } else {
            return 9;
        }
    }

    /**
     * Constructs an empty multiset with a backing map of the specified type.
     * This allows customization of the internal map implementation for specific use cases
     * (e.g., {@link LinkedHashMap} for insertion order preservation, {@link TreeMap} for sorted elements).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a multiset that maintains insertion order
     * Multiset<String> orderedMultiset = new Multiset<>(LinkedHashMap.class);
     *
     * // The standard Map interfaces are accepted too, and resolve to their usual implementations
     * Multiset<String> byInterface = new Multiset<>(Map.class);        // backed by a HashMap
     * Multiset<String> sorted      = new Multiset<>(SortedMap.class);  // backed by a TreeMap
     * }</pre>
     *
     * <p>The type is resolved by {@link Suppliers#ofMap(Class)}, which does not always instantiate the class
     * itself: {@link java.util.EnumMap} resolves to a {@link HashMap} (it has no no-arg constructor),
     * {@link ImmutableMap} and its non-sorted subtypes resolve to a <i>mutable</i> {@link HashMap}, and
     * {@link ImmutableSortedMap} / {@link ImmutableNavigableMap} resolve to a {@link TreeMap}. The backing map
     * must support {@code put}/{@code remove} and must place no constraint on its <i>values</i>: every
     * element's count is stored as a value and distinct elements routinely share a count, so a
     * {@link BiMap} (whose values must be unique) is rejected.</p>
     *
     * @param valueMapType the class of the map to be used as the backing map. It must be <i>instantiable</i>:
     *        either a concrete class with an accessible no-arg constructor, or one of the standard map
     *        interfaces and abstract types ({@link Map}, {@link java.util.SortedMap},
     *        {@link java.util.NavigableMap}, {@link java.util.concurrent.ConcurrentMap},
     *        {@link java.util.concurrent.ConcurrentNavigableMap}, {@link java.util.AbstractMap}), which
     *        {@link Suppliers#ofMap(Class)} resolves to their usual implementations.
     * @throws IllegalArgumentException if {@code valueMapType} is {@code null} or a {@link BiMap} type,
     *         or if the specified map type has no supported construction path, or its supplier returns a non-empty map.
     * @throws NullPointerException if the supplier for the specified map type returns {@code null}.
     */
    @SuppressWarnings("rawtypes")
    public Multiset(final Class<? extends Map> valueMapType) throws IllegalArgumentException, NullPointerException {
        this(Suppliers.ofMap(checkValueMapType(valueMapType)));
    }

    /**
     * Validates the backing-map type passed to {@link #Multiset(Class)}.
     *
     * @param valueMapType the requested backing-map type
     * @return {@code valueMapType}
     * @throws IllegalArgumentException if {@code valueMapType} is {@code null} or a {@link BiMap} type
     */
    @SuppressWarnings("rawtypes")
    private static Class<? extends Map> checkValueMapType(final Class<? extends Map> valueMapType) throws IllegalArgumentException {
        N.checkArgNotNull(valueMapType, cs.valueMapType);

        if (BiMap.class.isAssignableFrom(valueMapType)) {
            throw new IllegalArgumentException("'valueMapType' cannot be a BiMap (" + valueMapType.getName()
                    + "): a Multiset stores each element's count as a map value, and a BiMap requires its values to be unique");
        }

        return valueMapType;
    }

    /**
     * Constructs an empty multiset with a backing map supplied by the provided supplier.
     * This provides maximum flexibility in creating the backing map instance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a multiset with a custom map supplier
     * Multiset<String> multiset = new Multiset<>(() -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER));
     * }</pre>
     *
     * <p><b>Overload note:</b> {@link Iterable} is itself a functional interface, so a no-arg lambda whose body
     * type fits <i>both</i> shapes is ambiguous between this constructor and {@link #Multiset(Iterable)} and
     * will not compile. In practice that is only a lambda returning {@code null}: give it an explicit target
     * type when you need one.</p>
     * <pre>{@code
     * new Multiset<String>(() -> new TreeMap<>());   // fine - a TreeMap is not an Iterator
     * // new Multiset<String>(() -> null);           // does NOT compile: "reference to Multiset is ambiguous"
     * Supplier<Map<String, Object>> supplier = () -> null;
     * new Multiset<String>(supplier);                // fine - throws NullPointerException as documented
     * }</pre>
     *
     * <p>The supplied map must support {@code put}/{@code remove} and must place no constraint on its
     * <i>values</i>: every element's count is stored as a value and distinct elements routinely share a
     * count, so a {@link BiMap} (whose values must be unique) is rejected.</p>
     *
     * @param mapSupplier the supplier that provides the empty map to be used as the backing map; must not be {@code null}
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}, or if the map returned by the
     *         supplier is not empty or is a {@link BiMap}.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     */
    @SuppressWarnings("unchecked")
    public Multiset(final Supplier<? extends Map<? extends E, ?>> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        final Map<? extends E, ?> suppliedMap = N.requireNonNull(mapSupplier.get(), "mapSupplier.get()");

        // A BiMap fails on the second distinct element (both counts are MutableInt(1), which are equal as
        // values), and the in-place MutableInt updates would also corrupt its inverse index.
        if (suppliedMap instanceof BiMap) {
            throw new IllegalArgumentException("'mapSupplier' cannot supply a BiMap: a Multiset stores each element's count as a map value,"
                    + " and a BiMap requires its values to be unique");
        }

        if (!suppliedMap.isEmpty()) {
            throw new IllegalArgumentException("The supplied map must be empty");
        }

        backingMap = (Map<E, MutableInt>) suppliedMap;
    }

    /**
     * Constructs a multiset directly backed by the specified map.
     *
     * @param valueMap the backing map; must not be {@code null} or a {@link BiMap}
     * @throws NullPointerException if {@code valueMap} is {@code null}
     * @throws IllegalArgumentException if {@code valueMap} is a {@link BiMap}
     */
    Multiset(final Map<E, MutableInt> valueMap) throws NullPointerException, IllegalArgumentException {
        N.requireNonNull(valueMap);

        if (valueMap instanceof BiMap) {
            throw new IllegalArgumentException(
                    "'valueMap' cannot be a BiMap: a Multiset stores each element's count as a map value," + " and a BiMap requires its values to be unique");
        }

        backingMap = valueMap;
    }

    /**
     * Creates a new multiset containing the specified elements.
     * Duplicate elements in the array will be counted as separate occurrences.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "b", "a", "c");
     * System.out.println(multiset.getCount("a"));   // prints 2
     * }</pre>
     *
     * @param <T> the type of elements.
     * @param a the elements to be placed into the multiset.
     * @return a new multiset containing the specified elements.
     */
    @SafeVarargs
    public static <T> Multiset<T> of(final T... a) {
        if (N.isEmpty(a)) {
            return new Multiset<>();
        }

        // Grow with distinct values instead of reserving a key slot for every occurrence.
        final Multiset<T> multiset = new Multiset<>(N.newHashMap(Math.min(a.length, 16)));

        for (final T e : a) {
            multiset.add(e, 1);
        }

        return multiset;
    }

    /**
     * Creates a new multiset containing the elements of the specified collection.
     * This is a static factory method alternative to the constructor.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("x", "y", "x", "z");
     * Multiset<String> multiset = Multiset.create(list);
     * }</pre>
     *
     * @param <T> the type of elements.
     * @param collection the iterable whose elements are to be placed into the multiset; a {@code null}
     *             iterable results in an empty multiset.
     * @return a new multiset containing the elements of the specified iterable.
     * @throws IllegalArgumentException if the elements of {@code collection} merge to more than
     *         {@link Integer#MAX_VALUE} occurrences of any one element.
     */
    public static <T> Multiset<T> create(final Iterable<? extends T> collection) throws IllegalArgumentException {
        return new Multiset<>(collection);
    }

    /**
     * Creates a new multiset containing the elements from the specified iterator.
     * This method consumes the iterator and counts occurrences of each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "b", "a").iterator();
     * Multiset<String> multiset = Multiset.create(iter);
     * System.out.println(multiset.getCount("a"));   // prints 2
     * }</pre>
     *
     * @param <T> the type of elements.
     * @param iterator the iterator whose elements are to be placed into the multiset; a {@code null}
     *             iterator results in an empty multiset.
     * @return a new multiset containing the elements from the iterator.
     * @throws IllegalArgumentException if adding an element would exceed {@link Integer#MAX_VALUE} occurrences.
     */
    public static <T> Multiset<T> create(final Iterator<? extends T> iterator) throws IllegalArgumentException {
        final Multiset<T> result = new Multiset<>();

        if (iterator != null) {
            while (iterator.hasNext()) {
                result.add(iterator.next());
            }
        }

        return result;
    }

    /**
     * Finds the element with the minimum number of occurrences in this multiset.
     * If multiple elements have the same minimum count, one is arbitrarily chosen.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "b", "c");
     * Optional<Pair<Integer, String>> min = multiset.minOccurrences();
     * // min contains Pair.of(1, "c")
     * }</pre>
     *
     * @return an Optional containing a Pair of (count, element) with minimum occurrences,
     *         or empty Optional if the multiset is empty.
     */
    public Optional<Pair<Integer, E>> minOccurrences() {
        if (backingMap.isEmpty()) {
            return Optional.empty();
        }

        final Iterator<Map.Entry<E, MutableInt>> it = backingMap.entrySet().iterator();
        if (!it.hasNext()) {
            return Optional.empty();
        }

        Map.Entry<E, MutableInt> entry = it.next();
        E minCountElement = entry.getKey();
        int minCount = entry.getValue().value();

        while (it.hasNext()) {
            entry = it.next();
            final int count = entry.getValue().value();

            if (count < minCount) {
                minCountElement = entry.getKey();
                minCount = count;
            }
        }

        return Optional.of(Pair.of(minCount, minCountElement));
    }

    /**
     * Finds the element with the maximum number of occurrences in this multiset.
     * If multiple elements have the same maximum count, one is arbitrarily chosen.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "b", "c");
     * Optional<Pair<Integer, String>> max = multiset.maxOccurrences();
     * // max contains Pair.of(3, "b")
     * }</pre>
     *
     * @return an Optional containing a Pair of (count, element) with maximum occurrences,
     *         or empty Optional if the multiset is empty.
     */
    public Optional<Pair<Integer, E>> maxOccurrences() {
        if (backingMap.isEmpty()) {
            return Optional.empty();
        }

        final Iterator<Map.Entry<E, MutableInt>> it = backingMap.entrySet().iterator();
        if (!it.hasNext()) {
            return Optional.empty();
        }

        Map.Entry<E, MutableInt> entry = it.next();
        E maxCountElement = entry.getKey();
        int maxCount = entry.getValue().value();

        while (it.hasNext()) {
            entry = it.next();
            final int count = entry.getValue().value();

            if (count > maxCount) {
                maxCountElement = entry.getKey();
                maxCount = count;
            }
        }

        return Optional.of(Pair.of(maxCount, maxCountElement));
    }

    /**
     * Finds all elements with the minimum number of occurrences in this multiset.
     * Returns all elements that share the lowest occurrence count.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "c", "d");
     * Optional<Pair<Integer, List<String>>> allMin = multiset.allMinOccurrences();
     * // allMin contains Pair.of(1, ["c", "d"]) (list order may vary)
     * }</pre>
     *
     * @return an Optional containing a Pair of (count, list of elements) with minimum occurrences,
     *         or empty Optional if the multiset is empty.
     */
    public Optional<Pair<Integer, List<E>>> allMinOccurrences() {
        if (backingMap.isEmpty()) {
            return Optional.empty();
        }

        final Iterator<Map.Entry<E, MutableInt>> it = backingMap.entrySet().iterator();
        if (!it.hasNext()) {
            return Optional.empty();
        }

        Map.Entry<E, MutableInt> entry = it.next();
        int min = entry.getValue().value();
        final List<E> res = new ArrayList<>();
        res.add(entry.getKey());

        while (it.hasNext()) {
            entry = it.next();
            final int count = entry.getValue().value();

            if (count < min) {
                min = count;
                res.clear();
                res.add(entry.getKey());
            } else if (count == min) {
                res.add(entry.getKey());
            }
        }

        return Optional.of(Pair.of(min, res));
    }

    /**
     * Finds all elements with the maximum number of occurrences in this multiset.
     * Returns all elements that share the highest occurrence count.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "a", "b", "b", "b", "c");
     * Optional<Pair<Integer, List<String>>> allMax = multiset.allMaxOccurrences();
     * // allMax contains Pair.of(3, ["a", "b"]) (list order may vary)
     * }</pre>
     *
     * @return an Optional containing a Pair of (count, list of elements) with maximum occurrences,
     *         or empty Optional if the multiset is empty.
     */
    public Optional<Pair<Integer, List<E>>> allMaxOccurrences() {
        if (backingMap.isEmpty()) {
            return Optional.empty();
        }

        final Iterator<Map.Entry<E, MutableInt>> it = backingMap.entrySet().iterator();
        if (!it.hasNext()) {
            return Optional.empty();
        }

        Map.Entry<E, MutableInt> entry = it.next();
        int max = entry.getValue().value();
        final List<E> res = new ArrayList<>();
        res.add(entry.getKey());

        while (it.hasNext()) {
            entry = it.next();
            final int count = entry.getValue().value();

            if (count > max) {
                max = count;
                res.clear();
                res.add(entry.getKey());
            } else if (count == max) {
                res.add(entry.getKey());
            }
        }

        return Optional.of(Pair.of(max, res));
    }

    /**
     * Calculates the sum of all occurrences of all elements in this multiset.
     * This is equivalent to the total number of elements including duplicates.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "b");
     * System.out.println(multiset.sumOfOccurrences());   // prints 5
     * }</pre>
     *
     * @return the total count of all elements.
     * @throws ArithmeticException if the total count overflows a {@code long}
     * @see #size()
     */
    public long sumOfOccurrences() {
        if (backingMap.isEmpty()) {
            return 0;
        }

        long sum = 0;

        for (final MutableInt count : backingMap.values()) {
            sum = Numbers.addExact(sum, count.value());
        }

        return sum;
    }

    /**
     * Calculates the average number of occurrences per distinct element in this multiset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "a", "b", "b");
     * OptionalDouble avg = multiset.averageOfOccurrences();
     * // avg contains 2.5 (5 total occurrences / 2 distinct elements)
     * }</pre>
     *
     * @return an OptionalDouble containing the average occurrences per distinct element,
     *         or empty if the multiset is empty.
     * @throws ArithmeticException if the total number of occurrences exceeds {@link Long#MAX_VALUE}.
     */
    public OptionalDouble averageOfOccurrences() throws ArithmeticException {
        if (backingMap.isEmpty()) {
            return OptionalDouble.empty();
        }

        long sum = 0;
        long distinct = 0;

        for (final MutableInt count : backingMap.values()) {
            sum = Numbers.addExact(sum, count.value());
            distinct++;
        }

        return distinct == 0 ? OptionalDouble.empty() : OptionalDouble.of((double) sum / distinct);
    }

    // Query Operations

    /**
     * Returns the number of occurrences of the specified element in this multiset.
     *
     * <p>This method gives the same result as {@link Collections#frequency} for an
     * {@link Object#equals}-based multiset, but with better performance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "b", "a", "c");
     * multiset.count("a");  // returns 2
     * multiset.count("d");  // returns 0 (absent)
     * }</pre>
     *
     * <p><b>Migration Guidance:</b></p>
     * <p>This method is deprecated. Use {@link #getCount(Object)} instead for clearer semantics.</p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * String element = "a";
     *
     * // Old code:
     * int oldCount = multiset.count(element);
     *
     * // New code:
     * int newCount = multiset.getCount(element);
     * }</pre>
     *
     * @param element the element to count occurrences of.
     * @return the number of occurrences of the element; zero if not present.
     * @deprecated Use {@link #getCount(Object)} instead for better clarity.
     * @see #getCount(Object)
     */
    @Deprecated
    public int count(final Object element) {
        return getCount(element);
    }

    /**
     * Returns the number of occurrences of the specified element in this multiset.
     *
     * <p>This method gives the same result as {@link Collections#frequency} for an
     * {@link Object#equals}-based multiset, but with better performance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "b", "a", "c");
     * System.out.println(multiset.getCount("a"));  // prints 2
     * System.out.println(multiset.getCount("d"));  // prints 0
     * }</pre>
     *
     * @param element the element to count occurrences of.
     * @return the number of occurrences of the element; zero if not present.
     * @see Collections#frequency(java.util.Collection, Object)
     */
    public int getCount(final Object element) {
        @SuppressWarnings("SuspiciousMethodCalls")
        final MutableInt count = backingMap.get(element);

        return count == null ? 0 : count.value();
    }

    // Bulk Operations

    /**
     * Sets the count of the specified element to a specific value.
     * If the new count is zero, the element is removed from the multiset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * int oldCount = multiset.setCount("apple", 5);    // returns 0 (no previous count)
     * System.out.println(multiset.getCount("apple"));  // prints 5
     * }</pre>
     *
     * @param element the element to set the count of.
     * @param occurrences the desired count; must be non-negative.
     * @return the count of the element before the operation.
     * @throws IllegalArgumentException if occurrences is negative.
     * @see #setCount(Object, int, int)
     * @see #add(Object, int)
     */
    public int setCount(final E element, final int occurrences) throws IllegalArgumentException {
        checkOccurrences(occurrences, cs.occurrences);

        final MutableInt count = backingMap.get(element);
        final int oldCount = count == null ? 0 : count.value();

        if (occurrences == 0) {
            if (count != null) {
                backingMap.remove(element);
            }
        } else {
            if (count == null) {
                backingMap.put(element, MutableInt.of(occurrences));
            } else {
                count.setValue(occurrences);
            }
        }

        return oldCount;
    }

    /**
     * Conditionally sets the count of the specified element to a new value if it currently has the expected count.
     * This operation is useful for conditional updates (note: it is not atomic and provides no thread-safety guarantee).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("apple", "apple");
     * boolean updated = multiset.setCount("apple", 2, 5);  // returns true
     * System.out.println(multiset.getCount("apple"));      // prints 5
     *
     * updated = multiset.setCount("apple", 2, 10);          // returns false (current count is 5, not 2)
     * }</pre>
     *
     * @param element the element to set the count of.
     * @param oldOccurrences the expected current count; must be non-negative.
     * @param newOccurrences the desired new count; must be non-negative.
     * @return {@code true} if the count was updated, {@code false} if the current count didn't match oldOccurrences.
     * @throws IllegalArgumentException if oldOccurrences or newOccurrences is negative.
     * @see #setCount(Object, int)
     */
    public boolean setCount(final E element, final int oldOccurrences, final int newOccurrences) throws IllegalArgumentException {
        checkOccurrences(oldOccurrences, cs.oldOccurrences);
        checkOccurrences(newOccurrences, cs.newOccurrences);

        final MutableInt count = backingMap.get(element);
        final int oldCount = count == null ? 0 : count.value();

        if (oldOccurrences == oldCount) {
            if (newOccurrences == 0) {
                if (count != null) {
                    backingMap.remove(element);
                }
            } else {
                if (count == null) {
                    backingMap.put(element, MutableInt.of(newOccurrences));
                } else {
                    count.setValue(newOccurrences);
                }
            }
            return true;
        }

        return false;
    }

    /**
     * Adds a single occurrence of the specified element to this multiset.
     *
     * <p>This method always increments the count of the element by one and increases the total size
     * of the multiset by one. The reported {@link #size()} remains saturated at {@link Integer#MAX_VALUE}
     * when the total is larger; {@link #sumOfOccurrences()} reports the exact total.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * multiset.add("apple");
     * System.out.println(multiset.getCount("apple"));   // prints 1
     * }</pre>
     *
     * @param element the element to add one occurrence of.
     * @return {@code true} (as specified by {@link Collection#add}).
     * @throws IllegalArgumentException if the element already has {@link Integer#MAX_VALUE} occurrences.
     */
    @Override
    public boolean add(final E element) throws IllegalArgumentException {
        add(element, 1);
        return true;
    }

    /**
     * Adds the specified number of occurrences of an element to this multiset.
     *
     * <p>This method is functionally equivalent (except for overflow checking) to calling
     * {@code addAll(Collections.nCopies(occurrencesToAdd, element))}, but performs much better.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * int oldCount = multiset.add("apple", 3);         // returns 0 (no previous count)
     * System.out.println(multiset.getCount("apple"));  // prints 3
     * }</pre>
     *
     * @param element the element to add occurrences of.
     * @param occurrencesToAdd the number of occurrences to add; must be non-negative.
     * @return the count of the element before the operation.
     * @throws IllegalArgumentException if occurrencesToAdd is negative, or if the addition would exceed
     *         {@link Integer#MAX_VALUE} occurrences.
     * @see #addAndGetCount(Object, int)
     * @see #setCount(Object, int)
     */
    public int add(final E element, final int occurrencesToAdd) throws IllegalArgumentException {
        return addAndGetOldCount(element, occurrencesToAdd, cs.occurrencesToAdd);
    }

    /**
     * Shared implementation of {@link #add(Object, int)} and {@link #addAndGetCount(Object, int)}.
     *
     * @param element the element to add occurrences of
     * @param occurrencesToAdd the number of occurrences to add; must be non-negative
     * @param argName the name of the caller's parameter, so both validation messages point at the argument
     *                the caller actually passed
     * @return the count of the element before the operation
     * @throws IllegalArgumentException if {@code occurrencesToAdd} is negative, or if the addition would
     *         exceed {@link Integer#MAX_VALUE} occurrences
     */
    private int addAndGetOldCount(final E element, final int occurrencesToAdd, final String argName) throws IllegalArgumentException {
        checkOccurrences(occurrencesToAdd, argName);

        MutableInt count = backingMap.get(element);

        if (count != null && occurrencesToAdd > (Integer.MAX_VALUE - count.value())) {
            throw new IllegalArgumentException("The total count for element '" + element + "' is out of the bound of int (current=" + count.value() + ", "
                    + argName + "=" + occurrencesToAdd + ")");
        }

        final int oldCount = count == null ? 0 : count.value();

        if (count == null) {
            if (occurrencesToAdd > 0) {
                count = MutableInt.of(occurrencesToAdd);
                backingMap.put(element, count);
            }
        } else {
            count.add(occurrencesToAdd);
        }

        return oldCount;
    }

    /**
     * Adds the specified number of occurrences of an element to this multiset and returns the new count.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("apple", "apple");
     * int newCount = multiset.addAndGetCount("apple", 3);
     * System.out.println(newCount);   // prints 5
     * }</pre>
     *
     * @param element the element to add occurrences of.
     * @param occurrences the number of occurrences to add; must be non-negative.
     * @return the count of the element after the operation.
     * @throws IllegalArgumentException if occurrences is negative, or if the addition would exceed
     *         {@link Integer#MAX_VALUE} occurrences.
     * @see #add(Object, int)
     */
    @Beta
    public int addAndGetCount(final E element, final int occurrences) throws IllegalArgumentException {
        // The helper returns the count before the operation and has already rejected an addition that
        // would overflow, so the sum below is exactly the new count and cannot itself overflow.
        return addAndGetOldCount(element, occurrences, cs.occurrences) + occurrences;
    }

    /**
     * Adds all elements from the specified collection to this multiset.
     * Each occurrence in the collection is added (so the count of an element is incremented
     * by the number of times that element appears in the collection).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * List<String> list = Arrays.asList("a", "b", "a");
     * multiset.addAll(list);
     * System.out.println(multiset.getCount("a"));   // prints 2
     * }</pre>
     *
     * <p>If {@code c} is another {@code Multiset}, its counts are added one distinct element at a time
     * (as by {@link #add(Object, int)}) rather than one occurrence at a time.</p>
     *
     * @param c the collection containing elements to be added; a {@code null} or empty collection is
     *          treated as no elements to add and yields {@code false}.
     * @return {@code true} if this multiset changed as a result of the call.
     * @throws IllegalArgumentException if the addition would push any element past
     *         {@link Integer#MAX_VALUE} occurrences. Elements are added one at a time, so the elements
     *         accepted before the failing one stay added; when {@code c} is a {@code Multiset}, all
     *         occurrences of one distinct element are added in a single step, so the failing element's
     *         count is left unchanged.
     */
    @Override
    public boolean addAll(final Collection<? extends E> c) throws IllegalArgumentException {
        return addAll(c, 1);
    }

    /**
     * Adds {@code occurrencesToAdd} for every element in the specified collection.
     * The count of an element is incremented by {@code occurrencesToAdd} for each time it
     * appears in {@code c} (so a duplicate element in {@code c} causes the count to be
     * incremented multiple times).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * List<String> list = Arrays.asList("a", "b");
     * multiset.addAll(list, 3);
     * System.out.println(multiset.getCount("a"));  // prints 3
     * System.out.println(multiset.getCount("b"));  // prints 3
     * }</pre>
     *
     * @param c the collection containing elements to be added; a {@code null} or empty collection is
     *          treated as no elements to add and yields {@code false}.
     * @param occurrencesToAdd the number of occurrences to add for each appearance of an element in {@code c}.
     *        If {@code c} is another {@code Multiset}, each distinct element's count there is multiplied by
     *        {@code occurrencesToAdd} and added in a single step rather than one occurrence at a time.
     * @return {@code true} if this multiset changed as a result of the call.
     * @throws IllegalArgumentException if occurrencesToAdd is negative, or if the addition would push any
     *         element past {@link Integer#MAX_VALUE} occurrences. Elements are added one at a time, so the
     *         elements accepted before the failing one stay added; when {@code c} is a {@code Multiset}, all
     *         occurrences of one distinct element are added in a single step, so the failing element's
     *         count is left unchanged.
     */
    @Beta
    public boolean addAll(final Collection<? extends E> c, final int occurrencesToAdd) throws IllegalArgumentException {
        checkOccurrences(occurrencesToAdd, cs.occurrencesToAdd);

        if (N.isEmpty(c) || occurrencesToAdd == 0) {
            return false;
        }

        // Track actual modifications: a Multiset with only non-positive backing entries or a collection that
        // yields no elements during iteration must return false per Collection.addAll's contract.
        boolean modified = false;

        if (c instanceof Multiset<? extends E> multiset) {
            // Add each distinct element's whole count directly from the backing map without allocating Entry snapshots.
            // Self-addition only mutates existing MutableInt values in place (no structural map modification).
            if (multiset.backingMap == backingMap) {
                for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
                    final MutableInt count = entry.getValue();
                    final int current = count.value();
                    final long toAdd = (long) current * occurrencesToAdd;

                    if (toAdd <= 0) {
                        continue;
                    }

                    if (toAdd > Integer.MAX_VALUE - current) {
                        throw new IllegalArgumentException("The total count for element '" + entry.getKey() + "' is out of the bound of int (current=" + current
                                + ", count in c * occurrencesToAdd=" + toAdd + ")");
                    }

                    count.add((int) toAdd);
                    modified = true;
                }
            } else {
                for (final Map.Entry<? extends E, MutableInt> entry : multiset.backingMap.entrySet()) {
                    final long toAdd = (long) entry.getValue().value() * occurrencesToAdd;

                    if (toAdd <= 0) {
                        continue;
                    }

                    final E element = entry.getKey();
                    final MutableInt count = backingMap.get(element);
                    final int current = count == null ? 0 : count.value();

                    if (toAdd > Integer.MAX_VALUE - current) {
                        throw new IllegalArgumentException("The total count for element '" + element + "' is out of the bound of int (current=" + current
                                + ", count in c * occurrencesToAdd=" + toAdd + ")");
                    }

                    if (count == null) {
                        backingMap.put(element, MutableInt.of((int) toAdd));
                    } else {
                        count.add((int) toAdd);
                    }

                    modified = true;
                }
            }
        } else if (c == backingMap.keySet()) {
            for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
                final MutableInt count = entry.getValue();
                final int current = count == null ? 0 : count.value();

                if (occurrencesToAdd > Integer.MAX_VALUE - current) {
                    throw new IllegalArgumentException("The total count for element '" + entry.getKey() + "' is out of the bound of int (current=" + current
                            + ", " + cs.occurrencesToAdd + "=" + occurrencesToAdd + ")");
                }

                if (count == null) {
                    entry.setValue(MutableInt.of(occurrencesToAdd));
                } else {
                    count.add(occurrencesToAdd);
                }

                modified = true;
            }
        } else {
            for (final E e : c) {
                add(e, occurrencesToAdd);
                modified = true;
            }
        }

        return modified;
    }

    /**
     * Removes a single occurrence of the specified element from this multiset, if present.
     *
     * <p>If the element has multiple occurrences, only one is removed.
     * If the element has only one occurrence, it is removed completely from the multiset.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * multiset.remove("a");
     * System.out.println(multiset.getCount("a"));   // prints 1
     * }</pre>
     *
     * @param element the element to remove one occurrence of.
     * @return {@code true} if an occurrence was found and removed.
     */
    @Override
    public boolean remove(final Object element) {
        return remove(element, 1) > 0;
    }

    /**
     * Removes the specified number of occurrences of an element from this multiset.
     * If the multiset contains fewer occurrences than specified, all occurrences are removed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "a", "b");
     * int oldCount = multiset.remove("a", 2);      // returns 3 (previous count)
     * System.out.println(multiset.getCount("a"));  // prints 1
     * }</pre>
     *
     * @param element the element to remove occurrences of.
     * @param occurrencesToRemove the number of occurrences to remove; must be non-negative.
     * @return the count of the element before the operation.
     * @throws IllegalArgumentException if occurrencesToRemove is negative.
     * @see #removeAndGetCount(Object, int)
     * @see #removeAllOccurrencesOf(Object)
     */
    public int remove(final Object element, final int occurrencesToRemove) throws IllegalArgumentException {
        return removeAndGetOldCount(element, occurrencesToRemove, cs.occurrencesToRemove);
    }

    /**
     * Shared implementation of {@link #remove(Object, int)} and {@link #removeAndGetCount(Object, int)}.
     *
     * @param element the element to remove occurrences of
     * @param occurrencesToRemove the number of occurrences to remove; must be non-negative
     * @param argName the name of the caller's parameter, so the validation message points at the argument
     *                the caller actually passed
     * @return the count of the element before the operation
     * @throws IllegalArgumentException if {@code occurrencesToRemove} is negative
     */
    private int removeAndGetOldCount(final Object element, final int occurrencesToRemove, final String argName) throws IllegalArgumentException {
        checkOccurrences(occurrencesToRemove, argName);

        @SuppressWarnings("SuspiciousMethodCalls")
        final MutableInt count = backingMap.get(element);

        if (count == null) {
            return 0;
        }

        final int oldCount = count.value();

        if (oldCount <= occurrencesToRemove) {
            //noinspection SuspiciousMethodCalls
            backingMap.remove(element);
        } else {
            count.subtract(occurrencesToRemove);
        }

        return oldCount;
    }

    /**
     * Removes the specified number of occurrences of an element and returns the new count.
     * If the multiset contains fewer occurrences than specified, all occurrences are removed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "a", "b");
     * int newCount = multiset.removeAndGetCount("a", 2);
     * System.out.println(newCount);   // prints 1
     * }</pre>
     *
     * @param element the element to remove occurrences of.
     * @param occurrences the number of occurrences to remove; must be non-negative.
     * @return the count of the element after the operation.
     * @throws IllegalArgumentException if occurrences is negative.
     * @see #remove(Object, int)
     */
    @Beta
    public int removeAndGetCount(final Object element, final int occurrences) throws IllegalArgumentException {
        // The helper returns the count before the operation and removes the element outright when it holds
        // no more than `occurrences`, so the remainder is clamped at zero rather than going negative.
        return Math.max(removeAndGetOldCount(element, occurrences, cs.occurrences) - occurrences, 0);
    }

    /**
     * Removes the specified number of occurrences of each element in the collection from this multiset.
     *
     * @param c the collection containing elements to be removed.
     * @param occurrencesToRemove the number of occurrences to remove for each element.
     * @return {@code true} if this multiset changed as a result of the call.
     * @throws IllegalArgumentException if occurrencesToRemove is negative.
     * @deprecated The name collides with {@link #removeAll(Collection)} (which removes <i>all</i> occurrences
     *             of each element); use {@link #removeOccurrences(Collection, int)} for clearer semantics.
     */
    @Deprecated
    public boolean removeAll(final Collection<?> c, final int occurrencesToRemove) throws IllegalArgumentException {
        return removeOccurrences(c, occurrencesToRemove);
    }

    /**
     * Removes the specified number of occurrences of each element in the collection from this multiset.
     * If an element has fewer occurrences than specified, all its occurrences are removed.
     *
     * <p>Duplicate elements in {@code c} repeat the removal: an input count of {@code n} removes up to
     * {@code n * occurrencesToRemove} occurrences. Input contents are captured before mutation, so live
     * views such as {@link #elementSet()} are supported. Multiset inputs use their counts directly
     * without expanding repeated elements into an intermediate collection.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "a", "b", "b");
     * multiset.removeOccurrences(Arrays.asList("a", "b"), 2);
     * System.out.println(multiset.getCount("a"));  // prints 1
     * System.out.println(multiset.getCount("b"));  // prints 0
     * }</pre>
     *
     * @param c the collection containing elements to be removed; a {@code null} or empty collection is
     *          treated as no elements to remove and yields {@code false}.
     * @param occurrencesToRemove the number of occurrences to remove for each element.
     * @return {@code true} if this multiset changed as a result of the call.
     * @throws IllegalArgumentException if occurrencesToRemove is negative.
     */
    public boolean removeOccurrences(final Collection<?> c, final int occurrencesToRemove) throws IllegalArgumentException {
        checkOccurrences(occurrencesToRemove, cs.occurrencesToRemove);

        if (N.isEmpty(c) || occurrencesToRemove == 0) {
            return false;
        }

        if (c == this || (c instanceof Multiset<?> multiset && multiset.backingMap == backingMap)) {
            clear();
            return true;
        }

        boolean result = false;

        // Capture the input before removing anything, as r148 did: it may be a live elementSet() view of this
        // multiset, or a Multiset whose backing map shares entries with this one (for example one backed by
        // descendingMap() of the same TreeMap), and removing from this multiset would then invalidate an iterator
        // over it halfway. Keys and counts are captured once per distinct element, not per occurrence.
        if (c instanceof Multiset<?> multiset) {
            final int size = multiset.backingMap.size();
            final Object[] keys = new Object[size];
            final int[] counts = new int[size];
            int n = 0;

            for (final Map.Entry<?, MutableInt> entry : multiset.backingMap.entrySet()) {
                if (n == size) {
                    break;
                }

                keys[n] = entry.getKey();
                counts[n++] = entry.getValue().value();
            }

            for (int i = 0; i < n; i++) {
                final int occurrences = (int) Math.min((long) counts[i] * occurrencesToRemove, Integer.MAX_VALUE);
                if (occurrences > 0) {
                    result |= remove(keys[i], occurrences) > 0;
                }
            }
        } else {
            final Object[] elements = c.toArray();

            for (final Object e : elements) {
                result |= remove(e, occurrencesToRemove) > 0;
            }
        }

        return result;
    }

    /**
     * Removes all occurrences of all elements in the specified collection from this multiset.
     *
     * <p><b>Note:</b> This method ignores the occurrence count in the collection and removes
     * ALL occurrences of each element present in the collection.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "c");
     * multiset.removeAll(Arrays.asList("a", "b"));
     * System.out.println(multiset);   // prints {c=1} (only "c" remains)
     * }</pre>
     *
     * <p><b>Migration Guidance:</b></p>
     * <p>This method is deprecated. Use {@link #removeAllOccurrencesOf(Collection)} instead for clearer semantics.</p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "c");
     * Collection<String> collection = Arrays.asList("a", "b");
     *
     * // Old code:
     * multiset.removeAll(collection);
     *
     * // New code:
     * multiset.removeAllOccurrencesOf(collection);
     * }</pre>
     *
     * @param c the collection containing elements to be removed; a {@code null} or empty collection is
     *          treated as no elements to remove and yields {@code false}.
     * @return {@code true} if this multiset changed as a result of the call.
     * @deprecated replaced by {@link #removeAllOccurrencesOf(Collection)} for better clarity.
     */
    @Deprecated
    @Override
    public boolean removeAll(final Collection<?> c) {
        return removeAllOccurrencesOf(c);
    }

    /**
     * Removes all occurrences of a specific element from this multiset.
     * After this operation, the element will not be present in the multiset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "a", "b");
     * int removed = multiset.removeAllOccurrencesOf("a");
     * System.out.println(removed);                 // prints 3
     * System.out.println(multiset.contains("a"));  // prints false
     * }</pre>
     *
     * @param e the element whose all occurrences are to be removed.
     * @return the count of the element before removal, or 0 if not present.
     */
    public int removeAllOccurrencesOf(final Object e) {
        @SuppressWarnings("SuspiciousMethodCalls")
        final MutableInt count = backingMap.remove(e);

        return count == null ? 0 : count.value();
    }

    /**
     * Removes all occurrences of every element in the specified collection from this multiset.
     * For each distinct element in {@code c}, all of its occurrences are removed regardless of count.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "c");
     * multiset.removeAllOccurrencesOf(Arrays.asList("a", "b"));
     * System.out.println(multiset);   // prints {c=1} (only "c" remains)
     * }</pre>
     *
     * @param c the collection containing elements whose occurrences are to be removed; a {@code null} or
     *          empty collection is treated as no elements to remove and yields {@code false}.
     * @return {@code true} if this multiset changed as a result of the call.
     */
    public boolean removeAllOccurrencesOf(final Collection<?> c) {
        if (N.isEmpty(c)) {
            return false;
        } else if (c == this || c == backingMap.keySet() || (c instanceof Multiset<?> multiset && multiset.backingMap == backingMap)) {
            // N.isEmpty(c) above already established that this multiset is not empty, so clearing it
            // always changes it.
            clear();
            return true;
        }

        boolean result = false;

        if (c instanceof Multiset<?> multiset) {
            // Multiset.toArray() expands every occurrence (O(total count)), so capture the distinct keys instead, before
            // removing any (as r148 did): the argument's backing map may share entries with this one (a view such as
            // descendingMap() of the same map), whose iterator a removal here would invalidate.
            for (final Object e : multiset.backingMap.keySet().toArray()) {
                result |= backingMap.remove(e) != null;
            }
        } else {
            final Object[] keys = c.toArray();

            for (final Object e : keys) {
                result |= backingMap.remove(e) != null;
            }
        }

        return result;
    }

    /**
     * Removes all occurrences of elements that satisfy the given predicate.
     * The predicate is tested against each distinct element (not each occurrence).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("apple", "apple", "banana", "cherry");
     * multiset.removeAllOccurrencesIf(s -> s.startsWith("a"));
     * // Removes all occurrences of "apple"
     * }</pre>
     *
     * <p>This method is exactly equivalent to {@link #removeIf(Predicate)}, which is the {@link Collection}
     * override of the same operation; it differs only in rejecting a {@code null} predicate with
     * {@link IllegalArgumentException} rather than {@link NullPointerException}.</p>
     *
     * @param predicate the predicate which returns {@code true} for elements to be removed.
     * @return {@code true} if any elements were removed.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #removeIf(Predicate)
     */
    public boolean removeAllOccurrencesIf(final Predicate<? super E> predicate) throws IllegalArgumentException {
        // Validate here so this method keeps its documented IllegalArgumentException; removeIf, which
        // implements Collection.removeIf, is required by that contract to throw NullPointerException.
        N.checkArgNotNull(predicate, cs.predicate);

        return removeIf(predicate);
    }

    /**
     * Removes all occurrences of elements that satisfy the given predicate.
     * The predicate receives both the element and its count.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "a", "b", "b", "c");
     * multiset.removeAllOccurrencesIf((element, count) -> count >= 3);
     * // Removes all occurrences of "a" (which has count 3)
     * }</pre>
     *
     * @param predicate the predicate which returns {@code true} for elements to be removed.
     * @return {@code true} if any elements were removed.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public boolean removeAllOccurrencesIf(final ObjIntPredicate<? super E> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        // Stage in a List, never a Set: the backing map may key by identity (IdentityHashMap) or by a
        // comparator finer than equals, in which case a HashSet would collapse two distinct backing-map
        // keys into one and leave the second one behind. Keys from a single map iteration are already
        // unique, so a List needs no de-duplication.
        List<E> removingKeys = null;

        for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
            if (predicate.test(entry.getKey(), entry.getValue().value())) {
                if (removingKeys == null) {
                    removingKeys = new ArrayList<>();
                }

                removingKeys.add(entry.getKey());
            }
        }

        if (N.isEmpty(removingKeys)) {
            return false;
        }

        for (final E e : removingKeys) {
            backingMap.remove(e);
        }

        return true;
    }

    /**
     * Updates the count of each element in this multiset based on the provided function.
     * The function receives each element and its current count, and returns the new count.
     * If the function returns {@code null} or a non-positive value, the element is removed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "b");
     * multiset.updateAllOccurrences((element, count) -> count * 2);
     * System.out.println(multiset.getCount("a"));  // prints 4
     * System.out.println(multiset.getCount("b"));  // prints 6
     * }</pre>
     *
     * <p>The function is applied to every element before any count is changed, so if it throws, this
     * multiset is left exactly as it was. The function must not modify this multiset.</p>
     *
     * @param function the function to compute new counts; returning {@code null} or a non-positive
     *                 value causes the element to be removed from the multiset.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     */
    public void updateAllOccurrences(final ObjIntFunction<? super E, Integer> function) throws IllegalArgumentException {
        N.checkArgNotNull(function, cs.function);

        if (backingMap.isEmpty()) {
            return;
        }

        // Two phases: evaluate the function for every element without touching the map, then apply the
        // results. Writing each new count as soon as it was computed (while deferring the removals) left a
        // half-applied update behind whenever the function threw part-way through.
        final int distinct = backingMap.size();
        final List<MutableInt> countsToSet = new ArrayList<>(distinct);
        final IntList newCounts = new IntList(distinct);
        List<E> keysToRemove = null;

        for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
            final Integer newVal = function.apply(entry.getKey(), entry.getValue().value());

            if (newVal == null || newVal <= 0) {
                if (keysToRemove == null) {
                    keysToRemove = new ArrayList<>();
                }

                keysToRemove.add(entry.getKey());
            } else {
                countsToSet.add(entry.getValue());
                newCounts.add(newVal);
            }
        }

        for (int i = 0, size = countsToSet.size(); i < size; i++) {
            countsToSet.get(i).setValue(newCounts.get(i));
        }

        if (N.notEmpty(keysToRemove)) {
            for (final E key : keysToRemove) {
                backingMap.remove(key);
            }
        }
    }

    /**
     * Computes the count of the specified element if it is not already present.
     * If the element is present, returns its current count without modification.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * int count = multiset.computeIfAbsent("apple", e -> 5);
     * System.out.println(count);   // prints 5
     *
     * count = multiset.computeIfAbsent("apple", e -> 10);
     * System.out.println(count);   // prints 5 (not modified)
     * }</pre>
     *
     * <p>The function must not modify this multiset: the count it returns is written over whatever the
     * function did, so such a modification is silently lost.</p>
     *
     * @param e the element whose count is to be computed.
     * @param mappingFunction the function to compute a count.
     * @return the existing count if the element is already present; otherwise the count returned by
     *         {@code mappingFunction} when it is positive (the element is then added with that count), or
     *         {@code 0} when the function returns a non-positive value (in which case the element is not added)
     * @throws IllegalArgumentException if {@code mappingFunction} is {@code null}.
     */
    public int computeIfAbsent(final E e, final ToIntFunction<? super E> mappingFunction) throws IllegalArgumentException {
        N.checkArgNotNull(mappingFunction, cs.mappingFunction);

        final MutableInt count = backingMap.get(e);

        if (count != null) {
            return count.value();
        }

        final int newValue = mappingFunction.applyAsInt(e);

        if (newValue > 0) {
            backingMap.put(e, MutableInt.of(newValue));
            return newValue;
        }

        return 0;
    }

    /**
     * Computes a new count for the specified element if it is already present.
     * If the element is not present, returns 0 without modification.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("apple", "apple");
     * int newCount = multiset.computeIfPresent("apple", (e, count) -> count * 2);
     * System.out.println(newCount);   // prints 4
     * }</pre>
     *
     * <p>The function must not modify this multiset: the count it returns is written over whatever the
     * function did, so such a modification is silently lost.</p>
     *
     * @param e the element whose count is to be computed.
     * @param remappingFunction the function to compute a new count; returning {@code null} or a
     *                          non-positive value removes the element from the multiset.
     * @return the new count of the element after applying the function, or 0 if the element was
     *         not present or was removed by the function
     * @throws IllegalArgumentException if {@code remappingFunction} is {@code null}.
     */
    public int computeIfPresent(final E e, final ObjIntFunction<? super E, Integer> remappingFunction) throws IllegalArgumentException {
        N.checkArgNotNull(remappingFunction, cs.remappingFunction);

        final int oldValue = getCount(e);

        if (oldValue == 0) {
            return oldValue;
        }

        // Box the result so a null return from the remapping function — interpreted as
        // "remove the entry" per java.util.Map.computeIfPresent semantics — does not NPE
        // during auto-unboxing.
        final Integer remapped = remappingFunction.apply(e, oldValue);
        final int newValue = remapped == null ? 0 : remapped;

        if (newValue > 0) {
            setCount(e, newValue);
        } else {
            backingMap.remove(e);
        }

        return newValue > 0 ? newValue : 0;
    }

    /**
     * Computes a new count for the specified element, whether present or not.
     * The remapping function receives the element and its current count (0 if not present).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("apple", "apple");
     * int newCount = multiset.compute("apple", (e, count) -> count + 3);
     * System.out.println(newCount);   // prints 5
     *
     * newCount = multiset.compute("banana", (e, count) -> count + 2);
     * System.out.println(newCount);   // prints 2
     * }</pre>
     *
     * <p>The function must not modify this multiset: the count it returns is written over whatever the
     * function did, so such a modification is silently lost.</p>
     *
     * @param key the element whose count is to be computed.
     * @param remappingFunction the function to compute a new count from the element and its current
     *                          count (0 if absent); returning {@code null} or a non-positive value
     *                          removes the element from the multiset.
     * @return the new count of the element, or 0 if the element was removed
     * @throws IllegalArgumentException if {@code remappingFunction} is {@code null}.
     */
    public int compute(final E key, final ObjIntFunction<? super E, Integer> remappingFunction) throws IllegalArgumentException {
        N.checkArgNotNull(remappingFunction, cs.remappingFunction);

        final MutableInt count = backingMap.get(key);
        final int oldValue = count == null ? 0 : count.value();
        // Box to allow null return — treated as "remove" per java.util.Map.compute semantics.
        final Integer remapped = remappingFunction.apply(key, oldValue);
        final int newValue = remapped == null ? 0 : remapped;

        if (newValue > 0) {
            if (count == null) {
                backingMap.put(key, MutableInt.of(newValue));
            } else {
                setCount(key, newValue);
            }
        } else if (oldValue > 0) {
            backingMap.remove(key);
        }

        return newValue > 0 ? newValue : 0;
    }

    /**
     * Merges the specified value with the current count of the element using the remapping function.
     * If the element is not present, the value is used directly as the new count and the
     * {@code remappingFunction} is <i>not</i> called (mirroring {@link java.util.Map#merge}, where the
     * function is invoked only when the key is already mapped).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("apple", "apple");
     * int newCount = multiset.merge("apple", 3, (oldCount, value) -> oldCount + value);
     * System.out.println(newCount);   // prints 5
     *
     * newCount = multiset.merge("banana", 4, (oldCount, value) -> oldCount + value);
     * System.out.println(newCount);   // prints 4
     * }</pre>
     *
     * <p>The function must not modify this multiset: the count it returns is written over whatever the
     * function did, so such a modification is silently lost.</p>
     *
     * @param key the element whose count is to be merged.
     * @param value the value to use as the new count if the element is absent, or to pass as the
     *              second argument to {@code remappingFunction} if the element is already present.
     * @param remappingFunction the function to compute the new count from the old count and {@code value};
     *                          returning {@code null} or a non-positive value removes the element.
     * @return the new count of the element, or 0 if the element was removed
     * @throws IllegalArgumentException if {@code value} is negative or {@code remappingFunction} is {@code null}.
     */
    public int merge(final E key, final int value, final IntBiFunction<Integer> remappingFunction) throws IllegalArgumentException {
        checkOccurrences(value, cs.value);
        N.checkArgNotNull(remappingFunction, cs.remappingFunction);

        final MutableInt count = backingMap.get(key);

        if (count == null) {
            if (value > 0) {
                backingMap.put(key, MutableInt.of(value));
            }

            return value;
        }

        // Box to allow null return from the remapping function — treated as "remove" per
        // java.util.Map.merge semantics.
        final Integer remapped = remappingFunction.apply(count.value(), value);
        final int newValue = remapped == null ? 0 : remapped;

        if (newValue > 0) {
            setCount(key, newValue);
        } else {
            backingMap.remove(key);
        }

        return newValue > 0 ? newValue : 0;
    }

    // Comparison and hashing

    // Refined Collection Methods

    /**
     * Retains only the elements in this multiset that are contained in the specified collection.
     * In other words, removes all elements that are not in the specified collection.
     *
     * <p><b>Note:</b> This method only checks for element presence, not occurrence counts.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "c");
     * multiset.retainAll(Arrays.asList("a", "c"));
     * // multiset now contains only "a" (2 occurrences) and "c" (1 occurrence)
     * }</pre>
     *
     * <p>Unlike the other bulk methods of this class, a {@code null} argument is <i>not</i> treated as an
     * empty collection: it throws {@link NullPointerException} as {@link Collection#retainAll} requires.
     * Treating it as empty would silently discard every element. Passing an explicitly empty collection
     * still clears this multiset, which is the documented meaning of retaining nothing.</p>
     *
     * <p>Membership is tested with {@code c.contains(element)}, so - as {@link Collection#retainAll} also
     * specifies - a {@code null} element in this multiset propagates a {@link NullPointerException} out of a
     * {@code c} that forbids {@code null} (a {@link java.util.TreeSet}, say). That applies only to a <i>non-empty</i>
     * {@code c}; an empty one takes the clear-everything path above without testing any element.</p>
     *
     * @param c the collection containing elements to be retained; must not be {@code null}.
     * @return {@code true} if this multiset changed as a result of the call.
     * @throws NullPointerException if {@code c} is {@code null}, or if {@code c} is non-empty and forbids
     *         {@code null} elements while this multiset contains {@code null}.
     */
    @Override
    public boolean retainAll(final Collection<?> c) throws NullPointerException {
        N.requireNonNull(c, cs.c);

        if (c.isEmpty()) {
            final boolean result = !backingMap.isEmpty();
            clear();
            return result;
        }

        final Collection<?> retained = (c.getClass() == ArrayList.class || c.getClass() == LinkedList.class) && c.size() > 16 && backingMap.size() > 2
                ? N.newHashSet(c)
                : c;

        // Stage in a List, never a Set: see removeAllOccurrencesIf(ObjIntPredicate). A HashSet here would
        // merge two backing-map keys that are equal under equals but distinct under the backing map's own
        // equivalence, leaving one of them unretained-but-unremoved.
        List<E> others = null;

        for (final E e : backingMap.keySet()) {
            if (!retained.contains(e)) {
                if (others == null) {
                    others = new ArrayList<>();
                }

                others.add(e);
            }
        }

        if (others == null) {
            return false;
        }

        boolean modified = false;

        for (final E e : others) {
            modified |= backingMap.remove(e) != null;
        }

        return modified;
    }

    /**
     * Returns {@code true} if this multiset contains at least one occurrence of the specified element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "b", "a");
     * System.out.println(multiset.contains("a"));  // prints true
     * System.out.println(multiset.contains("c"));  // prints false
     * }</pre>
     *
     * @param element the element whose presence is to be tested.
     * @return {@code true} if this multiset contains at least one occurrence of the element
     * @see #containsAll(Collection)
     * @see #getCount(Object)
     */
    @Override
    public boolean contains(final Object element) {
        //noinspection SuspiciousMethodCalls
        return backingMap.containsKey(element);
    }

    /**
     * Returns {@code true} if this multiset contains at least one occurrence of each element
     * in the specified collection.
     *
     * <p><b>Note:</b> This method does not consider occurrence counts. It returns {@code true}
     * even if the collection contains multiple occurrences of an element and this multiset
     * contains only one.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "b", "c");
     * System.out.println(multiset.containsAll(Arrays.asList("a", "b")));  // prints true
     * System.out.println(multiset.containsAll(Arrays.asList("a", "d")));  // prints false
     * }</pre>
     *
     * @param c the collection to be checked for containment; a {@code null} or empty collection
     *          is vacuously contained and yields {@code true}
     * @return {@code true} if this multiset contains all elements in the specified collection
     * @see #contains(Object)
     */
    @Override
    public boolean containsAll(final Collection<?> c) {
        if (N.isEmpty(c)) {
            return true;
        }

        // A Multiset's own iterator yields one element per OCCURRENCE, so passing one straight to
        // containsAll would walk O(total count). Only distinct elements matter for containment.
        return backingMap.keySet().containsAll(c instanceof Multiset<?> multiset ? multiset.elementSet() : c);
    }

    // Query Operations

    // Comparison and hashing

    // Refined Collection Methods

    /**
     * Returns a view of the distinct elements contained in this multiset.
     * The element set is backed by the multiset, so changes to the multiset are reflected
     * in the element set, and removing an element from the returned set removes all of its
     * occurrences from the multiset.
     *
     * <p>The returned set supports removal ({@code remove}, {@code removeAll}, {@code retainAll},
     * {@code clear} and {@code Iterator.remove}) but not addition: {@code add} and {@code addAll}
     * throw {@link UnsupportedOperationException}. Its iteration order is that of the backing map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "b", "c");
     * Set<String> elements = multiset.elementSet();
     * System.out.println(elements);   // prints [a, b, c] (order may vary)
     * }</pre>
     *
     * @return a live view of the distinct elements in this multiset; never {@code null}
     * @see #entrySet()
     * @see #countOfDistinctElements()
     */
    public Set<E> elementSet() {
        return backingMap.keySet();
    }

    private transient Set<Entry<E>> entrySet; // NOSONAR

    /**
     * Returns a view of the contents of this multiset, grouped into {@link Entry} instances,
     * each providing an element and its count.
     *
     * <p>The entry set contains exactly one entry for each distinct element in the multiset.
     * The entry set is backed by the multiset, so changes to the multiset are reflected in
     * the entry set.</p>
     *
     * <p><b>The returned set is read-only.</b> Unlike {@link #elementSet()}, it supports no mutation:
     * {@code add} always throws {@link UnsupportedOperationException}, and {@code remove},
     * {@code removeAll}, {@code retainAll}, {@code removeIf}, {@code clear} and {@code Iterator.remove}
     * throw it whenever they would actually have to remove something. As is usual for an optional
     * operation, a call that turns out to be a no-op may simply report {@code false} instead - for example
     * {@code removeAll} of an empty collection, or {@code retainAll} of every entry. To remove elements,
     * use {@link #removeAllOccurrencesOf(Object)} or {@link #elementSet()}.</p>
     *
     * <p>Each returned {@link Entry} is an immutable snapshot of an element and its count taken when the
     * entry was produced, so its {@link Entry#count() count} does not track later changes to the multiset
     * and never becomes zero.</p>
     *
     * <p><b>Caveat for a backing map finer than {@code equals}:</b> this view holds one entry per backing-map
     * key, but {@link Entry#equals} compares element and count. A multiset whose backing map separates two
     * elements that {@code equals} calls equal (an {@link java.util.IdentityHashMap}, say) can therefore yield
     * two entries that are equal to <i>each other</i> when their counts also match - which the {@link Set}
     * contract does not allow. Iterating the view is unaffected and the view's {@link Set#size() size} is correct; the loss only
     * appears if the entries are copied into an {@code equals}-based set, as {@code new HashSet<>(entrySet())}
     * would. Use {@link #toMap()} for such a multiset.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "b");
     * for (Multiset.Entry<String> entry : multiset.entrySet()) {
     *     System.out.println(entry.element() + ": " + entry.count());
     * }
     * // Possible output (entry order may vary): a: 2
     * //                                     b: 3
     * }</pre>
     *
     * @return a set of entries representing the data of this multiset
     */
    public Set<Multiset.Entry<E>> entrySet() {
        Set<Multiset.Entry<E>> result = entrySet;

        if (result == null) {
            entrySet = result = new EntrySet();
        }

        return result;
    }

    class EntrySet extends AbstractSet<Multiset.Entry<E>> {

        @Override
        public boolean contains(final Object obj) {
            if (obj instanceof Multiset.Entry<?> entry) {
                if (entry.count() <= 0) {
                    return false;
                }

                @SuppressWarnings("SuspiciousMethodCalls")
                final MutableInt count = backingMap.get(entry.element());

                return count != null && count.value() == entry.count();
            }

            return false;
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
        public ObjIterator<Entry<E>> iterator() {
            final Iterator<Map.Entry<E, MutableInt>> backingEntryIter = backingMap.entrySet().iterator();

            return new ObjIterator<>() {
                @Override
                public boolean hasNext() {
                    return backingEntryIter.hasNext();
                }

                /**
                 * {@inheritDoc}
                 * @throws NoSuchElementException if no element remains in this iterator
                 */
                @Override
                public Entry<E> next() throws NoSuchElementException {
                    final Map.Entry<E, MutableInt> next = backingEntryIter.next();
                    return new ImmutableEntry<>(next.getKey(), next.getValue().value());
                }
            };
        }
    }

    /**
     * Returns an iterator over the elements in this multiset.
     * Elements that occur multiple times will appear multiple times in the iterator,
     * though not necessarily consecutively.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * Iterator<String> iter = multiset.iterator();
     * while (iter.hasNext()) {
     *     System.out.println(iter.next());
     * }
     * // May print: a, a, b (order of identical elements not guaranteed)
     * }</pre>
     *
     * <p>The returned iterator does <i>not</i> support {@link Iterator#remove()} - it throws
     * {@link UnsupportedOperationException}, as {@code Iterator} permits. Use {@link #remove(Object)},
     * {@link #removeAllOccurrencesOf(Object)} or {@link #removeIf(Predicate)} instead.</p>
     *
     * @return an iterator over all element occurrences in this multiset
     * @see #spliterator()
     */
    @Override
    public ObjIterator<E> iterator() {
        final Iterator<Map.Entry<E, MutableInt>> entryIter = backingMap.entrySet().iterator();

        final class MultisetIterator extends ObjIterator<E> {
            private E element = null;
            private int count = 0;
            private int cnt = 0;

            @Override
            public boolean hasNext() {
                if (cnt >= count) {
                    // The loop skips any entry whose count is not positive, which this class's own mutators
                    // never store but a caller-supplied backing map could.
                    while (cnt >= count && entryIter.hasNext()) {
                        final Map.Entry<E, MutableInt> entry = entryIter.next();
                        element = entry.getKey();
                        count = entry.getValue().value();
                        cnt = 0;
                    }

                    if (cnt >= count) {
                        element = null;
                    }
                }

                return cnt < count;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if no element remains in this iterator
             */
            @Override
            public E next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final E ret = element;

                if (++cnt >= count) {
                    element = null;
                }

                return ret;
            }

            @Override
            public long count() {
                long remaining = cnt < count ? (long) count - cnt : 0L;
                cnt = count;
                element = null;

                while (entryIter.hasNext()) {
                    final int entryCount = entryIter.next().getValue().value();

                    if (entryCount > 0) {
                        remaining = Numbers.addExact(remaining, entryCount);
                    }
                }

                return remaining;
            }

            void skipOccurrences(long remaining) {
                if (remaining <= 0) {
                    return;
                }

                if (cnt < count) {
                    final int avail = count - cnt;

                    if (remaining < avail) {
                        cnt += (int) remaining;
                        return;
                    }

                    remaining -= avail;
                    cnt = count;
                    element = null;
                }

                while (remaining > 0 && entryIter.hasNext()) {
                    final Map.Entry<E, MutableInt> entry = entryIter.next();
                    final int entryCount = entry.getValue().value();

                    if (entryCount > 0) {
                        if (remaining < entryCount) {
                            element = entry.getKey();
                            count = entryCount;
                            cnt = (int) remaining;
                            return;
                        }

                        remaining -= entryCount;
                    }
                }
            }

            @Override
            public ObjIterator<E> skip(final long n) throws IllegalArgumentException {
                N.checkArgNotNegative(n, cs.n);

                if (n == 0) {
                    return this;
                }

                final class SkippedMultisetIterator extends ObjIterator<E> {
                    private final MultisetIterator root;
                    private SkippedMultisetIterator prev;
                    private long remaining;

                    SkippedMultisetIterator(final MultisetIterator root, final SkippedMultisetIterator prev, final long remaining) {
                        this.root = root;
                        this.prev = prev;
                        this.remaining = remaining;
                    }

                    private void skipRemaining() {
                        if (remaining <= 0 && prev == null) {
                            return;
                        }

                        // Fold chained .skip(n1).skip(n2)... calls iteratively so each remains O(distinct) rather
                        // than falling back to ObjIterator.skip's per-occurrence loop.
                        long total = 0;

                        for (SkippedMultisetIterator cur = this; cur != null;) {
                            final SkippedMultisetIterator nextPrev = cur.prev;
                            final long r = cur.remaining;
                            cur.prev = null;
                            cur.remaining = 0;

                            if (r > 0) {
                                if (Long.MAX_VALUE - total < r) {
                                    root.skipOccurrences(total);
                                    total = r;
                                } else {
                                    total += r;
                                }
                            }

                            cur = nextPrev;
                        }

                        if (total > 0) {
                            root.skipOccurrences(total);
                        }
                    }

                    @Override
                    public ObjIterator<E> skip(final long n) throws IllegalArgumentException {
                        N.checkArgNotNegative(n, cs.n);

                        if (n == 0) {
                            return this;
                        }

                        return new SkippedMultisetIterator(root, this, n);
                    }

                    @Override
                    public boolean hasNext() {
                        skipRemaining();
                        return root.hasNext();
                    }

                    @Override
                    public E next() throws NoSuchElementException {
                        skipRemaining();
                        return root.next();
                    }

                    @Override
                    public long count() {
                        skipRemaining();
                        return root.count();
                    }

                    @Override
                    public Object[] toArray() {
                        skipRemaining();
                        return root.toArray();
                    }

                    @Override
                    public <A> A[] toArray(final A[] output) throws NullPointerException, ArrayStoreException {
                        N.requireNonNull(output, cs.a);
                        skipRemaining();
                        return root.toArray(output);
                    }

                    @Override
                    public List<E> toList() {
                        skipRemaining();
                        return root.toList();
                    }

                    @Override
                    public <X extends Exception> void foreachRemaining(final Throwables.Consumer<? super E, X> action) throws IllegalArgumentException, X {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        root.foreachRemaining(action);
                    }

                    @Override
                    public <X extends Exception> void foreachIndexed(final Throwables.IntObjConsumer<? super E, X> action)
                            throws IllegalArgumentException, IllegalStateException, X {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        root.foreachIndexed(action);
                    }
                }

                return new SkippedMultisetIterator(this, null, n);
            }
        }

        return new MultisetIterator();
    }

    /**
     * Returns a spliterator over the element occurrences in this multiset, sized with the <i>exact</i> total
     * occurrence count - which may exceed {@link Integer#MAX_VALUE}.
     *
     * <p>This overrides the {@link Collection#spliterator()} default, which takes its size from
     * {@link #size()}. That default is wrong for this class: {@code size()} saturates at
     * {@link Integer#MAX_VALUE}, and because the resulting spliterator still reports
     * {@link Spliterator#SIZED}, {@code stream().count()} short-circuits on that saturated value and
     * silently returns {@code Integer.MAX_VALUE} rather than the true total. Sizing from
     * {@link #sumOfOccurrences()} keeps the exact {@code long}.</p>
     *
     * <p>The spliterator binds on its first size estimate, split, or traversal. Changes before binding
     * are visible, including changes between creating a JDK stream and starting its terminal operation.
     * Concurrent-modification behaviour after binding is the backing map's, inherited through {@link #iterator()}:
     * with a fail-fast backing map (the default {@link HashMap}, or {@link LinkedHashMap}/{@link TreeMap}) a
     * change to the <i>set of distinct elements</i> during traversal may raise
     * {@link java.util.ConcurrentModificationException}, while a change to an existing element's count does
     * not (it is not a structural change to the backing map); a weakly consistent backing map such as
     * {@link java.util.concurrent.ConcurrentHashMap} raises nothing at all. Do not modify the multiset while
     * a traversal is in progress.</p>
     *
     * <p>Characteristics reported are {@link Spliterator#SIZED} and {@link Spliterator#SUBSIZED}, which
     * {@link Spliterators#spliterator(Iterator, long, int)} adds unconditionally.</p>
     *
     * @return a spliterator over all element occurrences in this multiset
     * @see #iterator()
     * @see #sumOfOccurrences()
     * @see #size()
     */
    @Override
    public Spliterator<E> spliterator() {
        return new LateBindingSizedSpliterator<>(() -> Spliterators.spliterator(iterator(), sumOfOccurrences(), 0));
    }

    /**
     * Removes all occurrences of every element for which the given predicate returns {@code true}.
     * The predicate is evaluated once per distinct element, not per occurrence; if it returns
     * {@code true} for an element, all of that element's occurrences are removed. Elements are
     * removed after the evaluation pass, so the predicate is never invoked on a partially modified multiset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "a", "b");
     * multiset.removeIf(s -> s.equals("a"));
     * System.out.println(multiset.getCount("a"));  // prints 0
     * System.out.println(multiset.getCount("b"));  // prints 1
     * }</pre>
     *
     * @param filter a predicate that returns {@code true} for elements to remove; must not be {@code null}
     * @return {@code true} if any elements were removed
     * @throws NullPointerException if {@code filter} is {@code null}
     */
    @Override
    public boolean removeIf(final Predicate<? super E> filter) throws NullPointerException {
        N.requireNonNull(filter, cs.filter);

        // Stage in a List, never a Set: see removeAllOccurrencesIf(ObjIntPredicate). Allocated lazily, so a
        // filter that matches nothing - the common case for a guard-style predicate - allocates nothing.
        List<E> removingKeys = null;

        for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
            if (filter.test(entry.getKey())) {
                if (removingKeys == null) {
                    removingKeys = new ArrayList<>();
                }

                removingKeys.add(entry.getKey());
            }
        }

        if (N.isEmpty(removingKeys)) {
            return false;
        }

        for (final E key : removingKeys) {
            backingMap.remove(key);
        }

        return true;
    }

    /**
     * Returns the total number of all occurrences of all elements in this multiset.
     * This is the sum of counts for all distinct elements.
     *
     * <p><b>Note:</b> This is different from {@link #countOfDistinctElements()} which returns
     * the number of distinct elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "b");
     * System.out.println(multiset.size());                     // prints 5
     * System.out.println(multiset.countOfDistinctElements());  // prints 2
     * }</pre>
     *
     * <p>As required by {@link Collection#size()}, this method returns {@link Integer#MAX_VALUE}
     * when the exact total is larger. Use {@link #sumOfOccurrences()} when the exact total is needed.
     * {@link #spliterator()} is overridden so that {@code stream()} does not inherit this saturated value,
     * and {@link #toArray()} throws {@link IllegalStateException} rather than truncate once the total is too
     * large for an array.</p>
     *
     * <p><b>Cost:</b> unlike most {@link Collection#size()} implementations this is <i>not</i> constant
     * time - the total is summed over every distinct element on each call, so it is
     * O({@link #countOfDistinctElements()}). Prefer {@link #countOfDistinctElements()} when the number of
     * distinct elements is what is wanted, and {@link #isEmpty()} (which is constant time) for emptiness
     * checks. Copying the occurrences with {@code new ArrayList<>(ms)} also computes their total.
     * A spliterator computes its total when it binds, including during a stream's terminal operation.</p>
     *
     * @return the total number of element occurrences, saturated at {@link Integer#MAX_VALUE}
     * @see #countOfDistinctElements()
     * @see #sumOfOccurrences()
     * @see #spliterator()
     */
    @Override
    public int size() {
        if (backingMap.isEmpty()) {
            return 0;
        }

        long sum = 0;

        for (final MutableInt count : backingMap.values()) {
            sum += count.value();

            if (sum >= Integer.MAX_VALUE) {
                return Integer.MAX_VALUE;
            }
        }

        return (int) sum;
    }

    /**
     * Returns the number of distinct elements in this multiset.
     * This is equivalent to {@code elementSet().size()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "b", "c");
     * System.out.println(multiset.countOfDistinctElements());  // prints 3
     * System.out.println(multiset.size());                     // prints 6 (total occurrences)
     * }</pre>
     *
     * @return the number of distinct elements
     */
    @Beta
    public int countOfDistinctElements() {
        return backingMap.size();
    }

    /**
     * Checks if this multiset is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * System.out.println(multiset.isEmpty());   // prints true
     * multiset.add("test");
     * System.out.println(multiset.isEmpty());   // prints false
     * }</pre>
     *
     * @return {@code true} if this multiset contains no elements, {@code false} otherwise
     */
    @Override
    public boolean isEmpty() {
        return backingMap.isEmpty();
    }

    /**
     * Clears all elements from this multiset.
     *
     * <p>This method removes all elements from the multiset, effectively making it empty.
     * The count of all elements in the multiset will be zero after this operation.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * multiset.clear();
     * System.out.println(multiset.isEmpty());   // prints true
     * }</pre>
     *
     */
    @Override
    public void clear() {
        backingMap.clear();
    }

    /**
     * Converts the multiset to an array.
     *
     * <p>This method returns an array containing all the elements in this multiset.
     * Elements that occur multiple times in the multiset will appear multiple times in the array.
     * The order of elements in the array is unspecified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * Object[] array = multiset.toArray();
     * System.out.println(array.length);   // prints 3
     * }</pre>
     *
     * @return a newly allocated array containing all the elements in this multiset
     * @throws IllegalStateException if the exact number of occurrences exceeds {@code Integer.MAX_VALUE - 8},
     *         the largest array length every VM can allocate.
     */
    @Override
    public Object[] toArray() throws IllegalStateException {
        // Not toArray(N.EMPTY_OBJECT_ARRAY): for an empty multiset the delegate returns the array it was
        // given, which would hand every caller that one shared constant. Collection.toArray() requires a
        // newly allocated array in every case, so pass a fresh one.
        return toArray(new Object[0]);
    }

    /**
     * Converts the multiset to an array of a specific type.
     *
     * <p>This method returns an array containing all the elements in this multiset.
     * Elements that occur multiple times in the multiset will appear multiple times in the array.
     * The order of elements in the array is unspecified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * String[] array = multiset.toArray(new String[0]);
     * System.out.println(array.length);   // prints 3
     * }</pre>
     *
     * @param <T> the runtime type of the array to contain the multiset.
     * @param a the array into which the elements of this multiset are to be stored, if it is big enough;
     *              otherwise, a new array of the same runtime type is allocated for this purpose
     * @return an array containing all the elements in this multiset
     * @throws NullPointerException if {@code a} is {@code null}, as {@link Collection#toArray(Object[])} requires.
     * @throws IllegalStateException if the exact number of occurrences exceeds {@code Integer.MAX_VALUE - 8},
     *         the largest array length every VM can allocate.
     * @throws ArrayStoreException if an element cannot be stored in an array with the runtime component type of {@code a}
     */
    @Override
    public <T> T[] toArray(final T[] a) throws NullPointerException, IllegalStateException, ArrayStoreException {
        N.requireNonNull(a, cs.a);

        final long total = sumOfOccurrences();
        // Guard at the VM's array limit, not at Integer.MAX_VALUE: a total in (MAX_ARRAY_SIZE, MAX_VALUE]
        // fits an int but fails the allocation with OutOfMemoryError("Requested array size exceeds VM limit").
        if (total > N.MAX_ARRAY_SIZE) {
            throw new IllegalStateException("Multiset too large to materialize as array: " + total + " > " + N.MAX_ARRAY_SIZE);
        }

        final int size = (int) total;
        T[] ret = a.length < size ? N.newArray(a.getClass().getComponentType(), size) : a;

        int idx = 0;

        for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
            final int occurrences = entry.getValue().value();

            if (occurrences > 0) {
                if (idx > ret.length - occurrences) {
                    final long required = (long) idx + occurrences;

                    if (required > N.MAX_ARRAY_SIZE) {
                        throw new IllegalStateException("Multiset too large to materialize as array: " + required + " > " + N.MAX_ARRAY_SIZE);
                    }

                    ret = Arrays.copyOf(ret, (int) required);
                }

                N.fill(ret, idx, idx + occurrences, entry.getKey());
                idx += occurrences;
            }
        }

        if (ret != a && idx < ret.length) {
            return Arrays.copyOf(ret, idx);
        }

        // Collection.toArray(T[]) contract: when the supplied array is larger than the
        // collection, array[size()] must be set to null as the end-of-data sentinel.
        if (ret.length > idx) {
            ret[idx] = null;
        }

        return ret;
    }

    /**
     * Converts the multiset to a map where keys are elements and values are their counts.
     *
     * <p>This method returns a map where the keys are the elements in this multiset and the values are their corresponding counts.
     * Elements that occur multiple times in the multiset will appear only once in the map, with their count as the value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * Map<String, Integer> map = multiset.toMap();
     * System.out.println(map.get("a"));  // prints 2
     * System.out.println(map.get("b"));  // prints 1
     * }</pre>
     *
     * <p>The result has the backing map's own type (a sorted backing map yields a sorted map of the same kind
     * - a {@link TreeMap}, or a {@link java.util.concurrent.ConcurrentSkipListMap} for a concurrent one - with
     * the same comparator), so it keeps the backing map's key equivalence. When that type cannot be instantiated
     * reflectively (for example a {@code Collections.synchronizedMap} wrapper or an anonymous map class) the result
     * falls back to the matching JDK map family where one is known ({@code IdentityHashMap}, {@code WeakHashMap} or
     * {@code ConcurrentHashMap}, so identity keys stay apart) and otherwise to a {@link LinkedHashMap}; if the backing
     * map separates elements that {@code equals} treats as equal and the result is such a {@code LinkedHashMap}, two of
     * them would then collapse into one entry, and rather than silently lose a count this method throws.
     * Use {@link #toMap(IntFunction)} with a map of the matching equivalence, or {@link #entrySet()}, for
     * such a multiset.</p>
     *
     * @return a map with the elements of this multiset as keys and their counts as values
     * @throws IllegalStateException if the result map treats two distinct elements of this multiset as the
     *         same key, so that their counts would collapse into one entry.
     */
    public Map<E, Integer> toMap() throws IllegalStateException {
        final Map<E, Integer> result = Maps.newTargetMap(backingMap);

        for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
            // Counts are never null, so a non-null previous value means the result map merged two keys the
            // backing map keeps apart (possible only on the LinkedHashMap fallback of newTargetMap).
            if (result.put(entry.getKey(), entry.getValue().value()) != null) {
                throw new IllegalStateException("Cannot copy this Multiset into a " + result.getClass().getName() + ": its backing map ("
                        + backingMap.getClass().getName() + ") holds '" + entry.getKey()
                        + "' as distinct from another element that the copy treats as the same key, so their counts would collapse into one entry."
                        + " Use toMap(IntFunction) with a map of the backing map's own key equivalence, or entrySet().");
            }
        }

        return result;
    }

    /**
     * Converts the multiset to a map created by the provided supplier function.
     *
     * <p>This method returns a map where the keys are the elements in this multiset and the values are their corresponding counts.
     * Elements that occur multiple times in the multiset will appear only once in the map, with their count as the value.
     * The type of the map is determined by the provided supplier function. If that map treats two
     * source elements as the same key, the later entry in source iteration order overwrites the earlier
     * count; counts are not combined. Use a compatible key equivalence to preserve all counts.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * TreeMap<String, Integer> map = multiset.toMap(size -> new TreeMap<>());
     * }</pre>
     *
     * @param <M> the type of the map to be returned.
     * @param supplier a function that creates a new, empty map of the desired type; it is called
     *                 once with the number of distinct elements in this multiset as a size hint.
     * @return the map created by {@code supplier}, populated with the elements of this multiset as
     *         keys and their counts as values
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null} (even for an empty multiset), or a stored
     *         key is {@code null} and the supplied map rejects null-key insertion
     * @throws ClassCastException if a stored key cannot be compared or inserted into the supplied map
     * @throws UnsupportedOperationException if entries are copied and the supplied map does not support insertion
     * @see #toMap()
     */
    public <M extends Map<E, Integer>> M toMap(final IntFunction<? extends M> supplier)
            throws IllegalArgumentException, NullPointerException, ClassCastException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        return copyCountsInto(N.requireNonNull(supplier.apply(backingMap.size()), "supplier returned null"));
    }

    /**
     * Puts every element of this multiset into {@code result}, mapped to its count.
     *
     * @param <M> the type of the target map
     * @param result the target map; must not be {@code null}
     * @return {@code result}
     */
    private <M extends Map<E, Integer>> M copyCountsInto(final M result) {
        for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
            result.put(entry.getKey(), entry.getValue().value());
        }

        return result;
    }

    /**
     * Converts the multiset to a map sorted by occurrences in ascending order.
     *
     * <p>This method returns a map where the keys are the elements in this multiset and the values are their corresponding counts.
     * Elements that occur multiple times in the multiset will appear only once in the map, with their count as the value.
     * The map is sorted in ascending order by the count of the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "b", "b", "c", "c", "c");
     * Map<String, Integer> sorted = multiset.toMapSortedByOccurrences();
     * // Map entries ordered: a=1, b=2, c=3
     * }</pre>
     *
     * <p>The returned map is keyed by {@code equals}/{@code hashCode}, which is what makes the ordering
     * expressible. If this multiset's backing map draws <i>finer</i> distinctions than that (an
     * {@link java.util.IdentityHashMap}, or a comparator that separates elements {@code equals} calls equal)
     * two of its elements would collapse into a single entry; rather than return counts that do not sum to
     * {@link #sumOfOccurrences()}, this throws. Use {@link #toMap()} (which copies into the backing map's own
     * type when that type can be instantiated reflectively, otherwise into the fallback map it documents, and throws
     * only if that fallback would merge two elements), {@link #toMap(IntFunction)} with a map of the backing map's own key equivalence, or {@link #entrySet()} for such a multiset. A <i>coarser</i> backing (for example {@code String.CASE_INSENSITIVE_ORDER}) already merged
     * those elements when they were added, so it is unaffected.</p>
     *
     * @return a new insertion-ordered map (a {@link LinkedHashMap}) whose iteration order is by
     *         ascending count; empty if this multiset is empty
     * @throws IllegalStateException if the backing map's key equivalence is finer than {@code equals}/
     *         {@code hashCode}, so that two distinct elements would collapse into one entry.
     * @see #toMapSortedByOccurrences(Comparator)
     * @see #toMapSortedByKey(Comparator)
     */
    @SuppressWarnings("rawtypes")
    public Map<E, Integer> toMapSortedByOccurrences() throws IllegalStateException {
        return toMapSortedBy((Comparator) cmpByCount);
    }

    /**
     * Converts the multiset to a map sorted by occurrences using a custom comparator.
     *
     * <p>This method returns a map where the keys are the elements in this multiset and the values are their corresponding counts.
     * Elements that occur multiple times in the multiset will appear only once in the map, with their count as the value.
     * The map is sorted by the counts of the elements using the provided comparator.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "b", "b", "c", "c", "c");
     * Map<String, Integer> sorted = multiset.toMapSortedByOccurrences(Comparator.reverseOrder());
     * // Map entries ordered: c=3, b=2, a=1 (descending by count)
     * }</pre>
     *
     * <p>The returned map is keyed by {@code equals}/{@code hashCode}, which is what makes the ordering
     * expressible. If this multiset's backing map draws <i>finer</i> distinctions than that (an
     * {@link java.util.IdentityHashMap}, or a comparator that separates elements {@code equals} calls equal)
     * two of its elements would collapse into a single entry; rather than return counts that do not sum to
     * {@link #sumOfOccurrences()}, this throws. Use {@link #toMap()} (which copies into the backing map's own
     * type when that type can be instantiated reflectively, otherwise into the fallback map it documents, and throws
     * only if that fallback would merge two elements), {@link #toMap(IntFunction)} with a map of the backing map's own key equivalence, or {@link #entrySet()} for such a multiset. A <i>coarser</i> backing (for example {@code String.CASE_INSENSITIVE_ORDER}) already merged
     * those elements when they were added, so it is unaffected.</p>
     *
     * @param comparator the comparator to be used for sorting the counts of the elements
     * @return a new insertion-ordered map (a {@link LinkedHashMap}) whose iteration order is the order
     *         {@code comparator} induces on the counts; empty if this multiset is empty
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws IllegalStateException if the backing map's key equivalence is finer than {@code equals}/
     *         {@code hashCode}, so that two distinct elements would collapse into one entry.
     * @see #toMapSortedByOccurrences()
     */
    public Map<E, Integer> toMapSortedByOccurrences(final Comparator<? super Integer> comparator) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(comparator, cs.comparator);

        return toMapSortedBy((o1, o2) -> comparator.compare(o1.getValue().value(), o2.getValue().value()));
    }

    /**
     * Converts the multiset to a map sorted by keys.
     *
     * <p>This method returns a map where the keys are the elements in this multiset and the values are their corresponding counts.
     * Elements that occur multiple times in the multiset will appear only once in the map, with their count as the value.
     * The map is sorted by the keys of the elements using the provided comparator.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("c", "a", "b", "a");
     * Map<String, Integer> sorted = multiset.toMapSortedByKey(Comparator.naturalOrder());
     * // Map entries ordered: a=2, b=1, c=1
     * }</pre>
     *
     * <p>The returned map is keyed by {@code equals}/{@code hashCode}, which is what makes the ordering
     * expressible. If this multiset's backing map draws <i>finer</i> distinctions than that (an
     * {@link java.util.IdentityHashMap}, or a comparator that separates elements {@code equals} calls equal)
     * two of its elements would collapse into a single entry; rather than return counts that do not sum to
     * {@link #sumOfOccurrences()}, this throws. Use {@link #toMap()} (which copies into the backing map's own
     * type when that type can be instantiated reflectively, otherwise into the fallback map it documents, and throws
     * only if that fallback would merge two elements), {@link #toMap(IntFunction)} with a map of the backing map's own key equivalence, or {@link #entrySet()} for such a multiset. A <i>coarser</i> backing (for example {@code String.CASE_INSENSITIVE_ORDER}) already merged
     * those elements when they were added, so it is unaffected.</p>
     *
     * @param comparator the comparator to be used for sorting the keys of the elements; must not be {@code null}
     * @return a new insertion-ordered map (a {@link LinkedHashMap}) whose iteration order is the order
     *         {@code comparator} induces on the elements; empty if this multiset is empty
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws IllegalStateException if the backing map's key equivalence is finer than {@code equals}/
     *         {@code hashCode}, so that two distinct elements would collapse into one entry.
     * @see #toMapSortedByOccurrences()
     */
    public Map<E, Integer> toMapSortedByKey(final Comparator<? super E> comparator) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(comparator, cs.comparator);

        return toMapSortedBy(Comparators.comparingByKey(comparator));
    }

    /**
     * Converts the multiset to a map sorted by a custom comparator.
     *
     * <p>This method returns a map where the keys are the elements in this multiset and the values are their corresponding counts.
     * Elements that occur multiple times in the multiset will appear only once in the map, with their count as the value.
     * The map is sorted according to the order induced by the provided comparator.</p>
     *
     * <p>This method is package-private because its comparator is expressed over the internal
     * {@code Map.Entry<E, MutableInt>} representation. Callers outside this package use
     * {@link #toMapSortedByOccurrences(Comparator)} or {@link #toMapSortedByKey(Comparator)}, which are
     * thin wrappers over it.</p>
     *
     * @param comparator the comparator to be used for sorting; it compares {@code Map.Entry<E, MutableInt>} objects
     *            by their key, value, or both.
     * @return a new insertion-ordered map (a {@link LinkedHashMap}) whose iteration order is the order
     *         {@code comparator} induces on the backing entries; empty if this multiset is empty
     * @throws IllegalStateException if the backing map's key equivalence is finer than {@code equals}/
     *         {@code hashCode}, so that two distinct elements would collapse into one entry.
     */
    Map<E, Integer> toMapSortedBy(final Comparator<Map.Entry<E, MutableInt>> comparator) throws IllegalStateException {
        if (N.isEmpty(backingMap)) {
            return new LinkedHashMap<>();
        }

        // toArray(new Map.Entry[0]), never toArray(new Map.Entry[backingMap.size()]): the pre-sized form
        // makes the JDK write Collection.toArray(T[])'s trailing null sentinel whenever the map yields
        // fewer entries than its size() reported, and the sort below then dereferences that null. The
        // zero-length form always allocates exactly as many slots as there are entries.
        final Map.Entry<E, MutableInt>[] entries = backingMap.entrySet().toArray(new Map.Entry[0]);

        Arrays.sort(entries, comparator);

        final Map<E, Integer> resultMap = N.newLinkedHashMap(entries.length);

        for (final Map.Entry<E, MutableInt> entry : entries) {
            if (resultMap.put(entry.getKey(), entry.getValue().value()) != null) {
                throw new IllegalStateException("Cannot represent this Multiset as a sorted Map<E, Integer>: its backing map holds '" + entry.getKey()
                        + "' as distinct from another element that is equal to it under equals/hashCode, so they would collapse into one entry."
                        + " Use toMap() (which copies into the backing map's own type when that type can be instantiated reflectively, otherwise into its"
                        + " documented fallback map, and throws only if that fallback would merge two elements),"
                        + " toMap(IntFunction) with a map of the backing map's own key equivalence, or entrySet().");
            }
        }

        return resultMap;
    }

    /**
     * Returns an unmodifiable map where the keys are the elements in this multiset and the values are their corresponding counts.
     *
     * <p>Elements that occur multiple times in the multiset will appear only once in the map, with their count as the value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * ImmutableMap<String, Integer> immutableMap = multiset.toImmutableMap();
     * // Cannot be modified - throws UnsupportedOperationException
     * }</pre>
     *
     * @return an immutable map with the elements of this multiset as keys and their counts as values
     * @throws IllegalStateException if the map {@link #toMap()} builds treats two distinct elements of this
     *         multiset as the same key, so that their counts would collapse into one entry.
     * @see #toMap()
     */
    public ImmutableMap<E, Integer> toImmutableMap() throws IllegalStateException {
        return ImmutableMap.wrap(toMap());
    }

    /**
     * Returns an unmodifiable map where the keys are the elements in this multiset and the values are their corresponding counts.
     *
     * <p>Elements that occur multiple times in the multiset will appear only once in the map, with their count as the value.
     * The type of the map is determined by the provided supplier function. If that map treats two
     * source elements as the same key, the later entry in source iteration order overwrites the earlier
     * count; counts are not combined. Use a compatible key equivalence to preserve all counts.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("c", "a", "b", "a");
     * ImmutableMap<String, Integer> immutableMap =
     *     multiset.toImmutableMap(size -> new TreeMap<>());
     * }</pre>
     *
     * @param mapSupplier a function that creates a new, empty map of the desired type; it is called
     *                    once with the number of distinct elements in this multiset as a size hint.
     * @return an immutable map with the elements of this multiset as keys and their counts as values
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null} (even for an empty multiset), or a
     *         stored key is {@code null} and the supplied map rejects null-key insertion
     * @throws ClassCastException if a stored key cannot be compared or inserted into the supplied map
     * @throws UnsupportedOperationException if entries are copied and the supplied map does not support insertion
     * @see #toImmutableMap()
     */
    public ImmutableMap<E, Integer> toImmutableMap(final IntFunction<? extends Map<E, Integer>> mapSupplier)
            throws IllegalArgumentException, NullPointerException, ClassCastException, UnsupportedOperationException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return ImmutableMap.wrap(copyCountsInto(N.requireNonNull(mapSupplier.apply(backingMap.size()), "mapSupplier returned null")));
    }

    // Query Operations

    /**
     * Performs the given action for each element of the multiset until all elements
     * have been processed or the action throws an exception.
     *
     * <p>Elements that occur multiple times in the multiset will be passed to the {@code Consumer}
     * correspondingly many times, though not necessarily sequentially.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * multiset.forEach(System.out::println);   // prints a, a, b (order may vary)
     * }</pre>
     *
     * @param action the action to be performed for each element.
     * @throws NullPointerException if {@code action} is {@code null}, as {@link Iterable#forEach} requires.
     */
    @Override
    public void forEach(final Consumer<? super E> action) throws NullPointerException {
        N.requireNonNull(action, cs.action);

        for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
            final E element = entry.getKey();

            for (int i = 0, count = entry.getValue().value(); i < count; i++) {
                action.accept(element);
            }
        }
    }

    /**
     * Runs the specified action for each distinct element in this multiset, and the number of
     * occurrences of that element. This may be more efficient than iterating over the
     * {@link #entrySet()} either explicitly or with {@code entrySet().forEach(action)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b", "b", "b");
     * multiset.forEach((element, count) ->
     *     System.out.println(element + " occurs " + count + " times"));
     * // Prints: a occurs 2 times, b occurs 3 times (order may vary)
     * }</pre>
     *
     * @param action the action to be performed for each distinct element in the multiset and its count. This can be any instance of ObjIntConsumer.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    public void forEach(final ObjIntConsumer<? super E> action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
            action.accept(entry.getKey(), entry.getValue().value());
        }
    }

    /**
     * Returns an (unmodifiable) {@code Stream} with elements from the {@code Multiset}.
     * Elements that occur multiple times in the multiset will appear multiple times in this {@code Stream}, though not necessarily sequentially.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * List<String> list = multiset.elements().toList();   // returns [a, a, b] (order may vary)
     * }</pre>
     *
     * @return a Stream containing all element occurrences in this multiset
     * @see #iterator()
     */
    @Beta
    public Stream<E> elements() {
        return Stream.of(iterator());
    }

    /**
     * Returns an (unmodifiable) Stream of entries in this multiset.
     *
     * <p>Each entry in the Stream represents a distinct element in the multiset and its count.
     * The order of the entries in the Stream is unspecified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * multiset.entries().forEach(entry ->
     *     System.out.println(entry.element() + ": " + entry.count()));
     * // Prints: a: 2, b: 1 (order may vary)
     * }</pre>
     *
     * @return a Stream of entries representing the data of this multiset
     */
    @Beta
    public Stream<Multiset.Entry<E>> entries() {
        return Stream.of(entrySet());
    }

    /**
     * Applies the provided function to this multiset and returns the result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "b", "c");
     * int distinctCount = multiset.apply(ms -> ms.countOfDistinctElements());   // returns 3
     * }</pre>
     *
     * @param <R> the type of the result returned by the function.
     * @param <X> the type of the exception that can be thrown by the function.
     * @param function the function to be applied to this multiset.
     * @return the result of applying the provided function to this multiset
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws X if the provided function throws an exception of type X
     */
    public <R, X extends Exception> R apply(final Throwables.Function<? super Multiset<E>, ? extends R, X> function) throws IllegalArgumentException, X {
        N.checkArgNotNull(function, cs.function);

        return function.apply(this);
    }

    /**
     * Applies the provided function to this multiset and returns the result, if the multiset is not empty.
     *
     * <p>This method applies the provided function to this multiset and returns the result wrapped in an Optional.
     * If the multiset is empty, it returns an empty Optional.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * Optional<Integer> size = multiset.applyIfNotEmpty(ms -> ms.size());   // returns Optional.empty()
     *
     * multiset.add("test");
     * size = multiset.applyIfNotEmpty(ms -> ms.size());   // returns Optional.of(1)
     * }</pre>
     *
     * @param <R> the type of the result returned by the function.
     * @param <X> the type of the exception that can be thrown by the function.
     * @param function the function to be applied to this multiset.
     * @return an Optional containing the result of applying the provided function to this multiset, or an empty
     *         Optional if the multiset is empty.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws X if the provided function throws an exception of type X
     * @throws NullPointerException if the function returns {@code null}
     */
    public <R, X extends Exception> Optional<R> applyIfNotEmpty(final Throwables.Function<? super Multiset<E>, ? extends R, X> function)
            throws IllegalArgumentException, X, NullPointerException {
        N.checkArgNotNull(function, cs.function);

        return isEmpty() ? Optional.empty() : Optional.of(function.apply(this));
    }

    /**
     * Applies the provided consumer function to this multiset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "b", "c");
     * multiset.accept(ms -> System.out.println("Size: " + ms.size()));   // prints Size: 3
     * }</pre>
     *
     * @param <X> the type of the exception that can be thrown by the consumer function.
     * @param action the consumer function to be applied to this multiset.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws X if the provided consumer function throws an exception of type X
     */
    public <X extends Exception> void accept(final Throwables.Consumer<? super Multiset<E>, X> action) throws IllegalArgumentException, X {
        N.checkArgNotNull(action, cs.action);

        action.accept(this);
    }

    /**
     * Applies the provided consumer function to this multiset if it is not empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = new Multiset<>();
     * multiset.acceptIfNotEmpty(ms -> System.out.println("Not empty"))
     *         .orElse(() -> System.out.println("Empty"));   // prints Empty
     *
     * multiset.add("test");
     * multiset.acceptIfNotEmpty(ms -> System.out.println("Not empty"))
     *         .orElse(() -> System.out.println("Empty"));   // prints Not empty
     * }</pre>
     *
     * @param <X> the type of the exception that can be thrown by the consumer function.
     * @param action the consumer function to be applied to this multiset.
     * @return an instance of OrElse which can be used to perform some other operation if the Multiset is empty
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws X if the provided consumer function throws an exception of type X
     */
    public <X extends Exception> OrElse acceptIfNotEmpty(final Throwables.Consumer<? super Multiset<E>, X> action) throws IllegalArgumentException, X {
        N.checkArgNotNull(action, cs.action);

        return If.is(!backingMap.isEmpty()).then(this, action);
    }

    /**
     * Returns the hash code value for this multiset.
     *
     * <p>The hash code is the sum of the hashes of the element-count entries, where each entry's hash
     * is the element's hash code (zero for {@code null}) XOR its occurrence count.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> ms1 = Multiset.of("a", "b");
     * Multiset<String> ms2 = Multiset.of("b", "a");
     * System.out.println(ms1.hashCode() == ms2.hashCode());   // prints true
     * }</pre>
     *
     * @return the hash code value for this multiset
     */
    @Override
    public int hashCode() {
        int result = 0;

        // Identity-based maps also hash their values by identity; the count cells are an implementation detail.
        for (final Map.Entry<E, MutableInt> entry : backingMap.entrySet()) {
            result += (entry.getKey() == null ? 0 : entry.getKey().hashCode()) ^ entry.getValue().intValue();
        }

        return result;
    }

    /**
     * Checks if this Multiset is equal to the specified object.
     * The method returns {@code true} if the specified object is also a Multiset with the same
     * elements and the same occurrence count for each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> ms1 = Multiset.of("a", "a", "b");
     * Multiset<String> ms2 = Multiset.of("b", "a", "a");
     * System.out.println(ms1.equals(ms2));   // prints true
     * }</pre>
     *
     * <p>Elements are looked up in both backing maps using each map's key equivalence, and occurrence
     * counts are compared by value. Comparing in both directions preserves symmetry when the maps use
     * different key equivalences. As with {@link TreeMap}, a comparator inconsistent with {@code equals}
     * can still cause multisets that compare equal to report different hash codes. For the full equality
     * contract, use compatible backing maps whose equivalent keys have equal hash codes.</p>
     *
     * @param obj the object to be compared with this Multiset for equality.
     * @return {@code true} if the specified object is equal to this Multiset, {@code false} otherwise.
     */
    @Override
    public boolean equals(final Object obj) {
        if (obj == this) {
            return true;
        }

        if (!(obj instanceof Multiset<?> other) || backingMap.size() != other.backingMap.size()) {
            return false;
        }

        try {
            // Compare count values rather than their MutableInt identities, including for identity map wrappers.
            // Both directions are needed when the two maps disagree about which keys are equivalent,
            // while standard equals()-based maps of equal size only need one pass.
            if (isStandardEqualsMap(backingMap) && isStandardEqualsMap(other.backingMap)) {
                return hasSameCounts(backingMap, other.backingMap);
            }

            return hasSameCounts(backingMap, other.backingMap) && hasSameCounts(other.backingMap, backingMap);
        } catch (final ClassCastException | NullPointerException e) {
            return false;
        }
    }

    private static boolean isStandardEqualsMap(final Map<?, ?> map) {
        final Class<?> cls = map.getClass();
        return cls == HashMap.class || cls == LinkedHashMap.class || cls == ConcurrentHashMap.class;
    }

    private static boolean hasSameCounts(final Map<?, MutableInt> first, final Map<?, MutableInt> second) {
        for (final Map.Entry<?, MutableInt> entry : first.entrySet()) {
            final MutableInt count = second.get(entry.getKey());

            if (count == null || count.intValue() != entry.getValue().intValue()) {
                return false;
            }
        }

        return true;
    }

    /**
     * Returns a string representation of this Multiset.
     *
     * <p>The string representation consists of a list of key-value mappings in the Multiset, enclosed in braces ({@code {}}).
     * Adjacent mappings are separated by the characters {@code ", "} (comma and space).
     * Each key-value mapping is rendered as the key followed by an equals sign ({@code =}) followed by the associated value.</p>
     *
     * <p>Note that this <i>element=count</i> rendering differs from {@link Entry#toString()}, which renders
     * a single entry in the {@code "element x count"} form ({@code b} / {@code a x 2}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * System.out.println(multiset);   // prints {a=2, b=1} (order may vary)
     * }</pre>
     *
     * @return a string representation of this Multiset.
     */
    @Override
    public String toString() {
        return backingMap.toString();
    }

    /**
     * Rejects a negative occurrence count.
     *
     * @param occurrences the value to validate
     * @param argName the name of the caller's parameter, so the message points at the argument the caller
     *                actually passed rather than always saying {@code 'occurrences'}
     * @throws IllegalArgumentException if {@code occurrences} is negative
     */
    private static void checkOccurrences(final int occurrences, final String argName) throws IllegalArgumentException {
        if (occurrences < 0) {
            throw new IllegalArgumentException("The specified '" + argName + "' cannot be negative: " + occurrences);
        }
    }

    /**
     * An unmodifiable element-count pair for a multiset. The {@link Multiset#entrySet} method returns
     * a view of the multiset whose elements are of this type. Every entry it yields is an immutable
     * snapshot taken when the entry was produced: its {@link #count()} does not track later changes to
     * the multiset. Note that this type is unrelated to the similarly-named type {@code Map.Entry}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Multiset<String> multiset = Multiset.of("a", "a", "b");
     * for (Multiset.Entry<String> entry : multiset.entrySet()) {
     *     System.out.println(entry.element() + " appears " + entry.count() + " times");
     * }
     * }</pre>
     *
     * @param <E> the type of element contained in the multiset.
     */
    public interface Entry<E> {

        /**
         * Returns the multiset element corresponding to this entry. Multiple calls to this method
         * always return the same instance.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Multiset<String> multiset = Multiset.of("a", "a", "b");
         * for (Multiset.Entry<String> entry : multiset.entrySet()) {
         *     String element = entry.element();
         *     System.out.println("Element: " + element);
         * }
         * }</pre>
         *
         * @return the element corresponding to this entry
         */
        E element();

        /**
         * Returns the count of the associated element in the underlying multiset, as an unchanging
         * snapshot taken when this entry was produced. It does not track later changes to the multiset,
         * and is therefore always positive - an entry is only ever produced for an element the multiset
         * actually contains, and removing every occurrence afterwards does not turn this count into zero.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Multiset<String> multiset = Multiset.of("a", "a", "b");
         * for (Multiset.Entry<String> entry : multiset.entrySet()) {
         *     int count = entry.count();
         *     System.out.println("Count: " + count);
         * }
         * }</pre>
         *
         * @return the snapshot count of the element; always positive
         */
        int count();

        /**
         * Compares the specified object with this entry for equality.
         *
         * <p>Returns {@code true} if the given object is also a multiset entry and the two entries
         * represent the same element and count. That is, entries {@code a} and {@code b} are equal exactly
         * when {@code N.equals(a.element(), b.element()) && a.count() == b.count()}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Multiset<String> multiset = Multiset.of("a", "a", "b");
         * Multiset<String> other = Multiset.of("b", "a", "a");
         *
         * Multiset.Entry<String> fromA = multiset.entrySet().iterator().next();
         * boolean sameAsItself = fromA.equals(fromA);   // returns true
         *
         * // Entries from different multisets are equal when element and count both match:
         * boolean crossMultiset = multiset.entrySet().containsAll(other.entrySet());   // returns true
         * }</pre>
         *
         * @param o object to be compared for equality with this multiset entry.
         * @return {@code true} if the specified object is equal to this entry
         */
        @Override
        boolean equals(Object o);

        /**
         * Returns the hash code value for this multiset entry.
         *
         * <p>The hash code of a multiset entry for element {@code element} and count {@code count} is
         * defined as:</p>
         *
         * <pre>{@code
         * String element = "a";
         * int count = 2;
         * int hash = ((element == null) ? 0 : element.hashCode()) ^ count;
         * }</pre>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Multiset<String> multiset = Multiset.of("a", "a", "b");
         * Multiset.Entry<String> entry = multiset.entrySet().iterator().next();
         * int hash = entry.hashCode();
         * }</pre>
         *
         * @return the hash code value for this multiset entry
         */
        @Override
        int hashCode();

        /**
         * Returns the canonical string representation of this entry, defined as follows. If the count
         * for this entry is one, this is simply the string representation of the corresponding element.
         * Otherwise, it is the string representation of the element, followed by the three characters
         * {@code " x "} (space, letter x, space), followed by the count.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Multiset<String> multiset = Multiset.of("hello", "world", "world", "world");
         * for (Multiset.Entry<String> entry : multiset.entrySet()) {
         *     System.out.println(entry.toString());
         * }
         * // Possible output (entry order may vary): hello
         * //                                     world x 3
         * }</pre>
         *
         * @return a string representation of this entry
         */
        @Override
        String toString();
    }

    /**
     * An immutable implementation of the {@link Entry} interface.
     * This class represents a snapshot of an element-count pair at a specific point in time.
     *
     * @param <E> the type of element in this entry.
     */
    @SuppressWarnings("ClassCanBeRecord")
    static final class ImmutableEntry<E> implements Entry<E> { // NOSONAR
        private final E element;
        private final int count;

        /**
         * Constructs an immutable entry with the specified element and count.
         *
         * @param element the element for this entry.
         * @param count the count of occurrences for this element.
         */
        ImmutableEntry(final E element, final int count) {
            this.element = element;
            this.count = count;
        }

        /**
         * Returns the element associated with this entry.
         *
         * @return the element for this entry
         */
        @Override
        public E element() {
            return element;
        }

        /**
         * Returns the occurrence count of the element at the time this entry was created.
         *
         * @return the snapshot count; always positive
         */
        @Override
        public int count() {
            return count;
        }

        /**
         * Compares this entry to the specified object for equality.
         * Two entries are equal if they have the same element and count.
         *
         * @param object the object to compare with this entry.
         * @return {@code true} if the specified object is equal to this entry
         */
        @Override
        public boolean equals(final Object object) {
            if (object instanceof Multiset.Entry<?> that) {
                return count == that.count() && N.equals(element, that.element());
            }

            return false;
        }

        /**
         * Returns this entry's hash code, following the behavior specified in {@link
         * Multiset.Entry#hashCode}.
         *
         * @return the hash code for this entry
         */
        @Override
        public int hashCode() {
            return ((element == null) ? 0 : element.hashCode()) ^ count;
        }

        /**
         * Returns a string representation of this multiset entry. The string representation consists of
         * the associated element if the associated count is one, and otherwise the associated element
         * followed by the characters " x " (space, x and space) followed by the count. Elements and
         * counts are converted to strings as by {@code String.valueOf}.
         *
         * @return a string representation of this entry
         */
        @Override
        public String toString() {
            final String text = String.valueOf(element);

            return (count == 1) ? text : (text + " x " + count);
        }
    }
}
