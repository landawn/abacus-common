/*
 * Copyright (C) 2019 HaiYang Li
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

import java.lang.ref.Reference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.Spliterator;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalBoolean;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.u.OptionalShort;

/**
 * Static helpers for looking up, comparing and transforming maps.
 *
 * <h2>Choosing a lookup</h2>
 * <p>Use an {@code IfExists} method when a stored {@code null} has meaning.
 * The {@code IfPresent} and {@code IfAbsent} families treat it as missing.</p>
 *
 * <table>
 *   <caption>Results for missing keys and stored nulls</caption>
 *   <tr><th>Method</th><th>Missing key or path</th><th>Stored {@code null}</th></tr>
 *   <tr><td>{@link #getIfExists(Map, Object) getIfExists} and {@link #getByPathIfExists(Map, String) getByPathIfExists}</td>
 *       <td>{@code Nullable.empty()}</td><td>{@code Nullable.of(null)}</td></tr>
 *   <tr><td>{@link #getAs(Map, Object, Class) getAs} and {@link #getByPathAs(Map, String, Class) getByPathAs}</td>
 *       <td colspan="2">Empty optional</td></tr>
 *   <tr><td>{@link #getOrDefaultIfAbsent(Map, Object, Object) getOrDefaultIfAbsent} and typed variants</td>
 *       <td colspan="2">Return the default without storing it</td></tr>
 *   <tr><td>{@link #getOrPutIfAbsent(Map, Object, Supplier) getOrPutIfAbsent}</td>
 *       <td colspan="2">Create, store and return the supplied value</td></tr>
 *   <tr><td>{@link #getValuesIfPresent(Map, Collection) getValuesIfPresent}</td>
 *       <td colspan="2">Skip this key</td></tr>
 * </table>
 *
 * <pre>{@code
 * Map<String, Object> settings = new HashMap<>();
 * settings.put("timeout", "45");
 * settings.put("label", null);
 * settings.put("servers", List.of(Map.of("port", "8080")));
 *
 * Maps.getIfExists(settings, "label");                    // Nullable.of(null)
 * Maps.getIfExists(settings, "missing");                  // Nullable.empty()
 * Maps.getAsInt(settings, "timeout").orElse(30);          // 45
 * Maps.getByPathAsInt(settings, "servers[0].port").get(); // 8080
 * }</pre>
 *
 * <p>Read operations treat a {@code null} map as empty. Operations that can insert entries
 * ({@code putIfAbsent}, {@code putAllIf}, {@code merge} and {@code getOrPut*IfAbsent}) require a
 * non-null destination. Removing, replacing or renaming existing entries in a null map has no effect.
 * Other arguments, such as converters and predicates, are still checked.</p>
 *
 * <p>{@link #containsEntry(Map, Object, Object) containsEntry}, {@link #removeEntry(Map, Object, Object) removeEntry}
 * and path lookups treat a key rejected by the map with {@link ClassCastException} or
 * {@link NullPointerException} as missing. Other lookups use the supplied map's rules for null
 * and incompatible keys. For example, comparing a map containing a null key against a
 * natural-order {@link TreeMap} may throw {@code NullPointerException}.</p>
 *
 * <h2>Conversion</h2>
 * <p><b>Empty Text Is Absent</b> for numeric lookups. The numeric accessors return an empty
 * optional or the requested default for empty text. A nonempty string of spaces fails to parse.
 * The generic accessors convert a primitive numeric target through its wrapper, so {@code int.class}
 * and {@code Integer.class} agree on empty text. {@link #getAsChar(Map, Object) getAsChar} reads
 * {@code ""} as {@code U+0000}, {@link #getAsBoolean(Map, Object) getAsBoolean} reads it as
 * {@code false}, and {@link #getAsString(Map, Object) getAsString} preserves the empty string.</p>
 *
 * <p>The dedicated numeric accessors use {@link Numbers}. They accept a {@link Number} or
 * parse the value's string form. The generic accessors use {@link N#convert(Object, Class) N.convert(Object, Class)}.
 * For example, {@code getAs(map, key, Integer.class)} converts the character {@code 'A'} to
 * its code unit 65, while {@code getAsInt(map, key)} tries to parse {@code "A"} and throws
 * {@link NumberFormatException}.</p>
 *
 * <h2>Comparison and result maps</h2>
 * <p>Entry comparisons, conditional replacement and removal, intersections and differences
 * compare values with {@link N#deepEquals(Object, Object) N.deepEquals}. This compares nested arrays by
 * content. Keys follow the queried map's lookup rules.</p>
 *
 * <ul>
 *   <li>Operations retaining keys, such as {@link #filter(Map, BiPredicate) filter} and
 *       {@link #intersection(Map, Map) intersection}, reproduce the input map type where possible.
 *       Sorted maps retain their comparator and enum maps their key type. Concurrent navigable maps
 *       yield {@link ConcurrentSkipListMap} results. A custom size constructor receives an upper
 *       bound so that a map using it as an eviction limit has room for every result.</li>
 *   <li>When the original type cannot be recreated, the fallback preserves the behavior of
 *       {@link IdentityHashMap}, {@link WeakHashMap} and {@link ConcurrentHashMap} subclasses.
 *       Weak keys can still disappear when collected. Other fallbacks use {@link LinkedHashMap}
 *       for encounter order. A wrapper may hide the backing map's comparator, identity rules
 *       or eviction policy.</li>
 *   <li>{@link #difference(Map, Map) difference}, {@link #symmetricDifference(Map, Map) symmetricDifference}
 *       and {@link #transpose(Map) transpose} allow repeated result values even for {@link BiMap}
 *       inputs. Transposed rows also need room for null elements. See the individual methods for
 *       the corresponding map types.</li>
 *   <li>{@link #invert(Map) invert} and {@link #flatInvert(Map) flatInvert} use the input's
 *       values as new keys. Those keys use ordinary equality. Inverting a {@code BiMap}
 *       preserves a visible identity or comparator rule for the original keys in the reverse index.</li>
 *   <li>Capacity hints are estimates. Filters and comparisons start small when few entries may
 *       match. Large default {@link #zip(Iterable, Iterable) zip} and {@code invert} results may
 *       grow from a prefix when keys repeat or have custom equality. A custom zip factory receives the
 *       smaller collection size, or zero when either size is unknown.</li>
 * </ul>
 *
 * <pre>{@code
 * Map<String, Integer> sales = Maps.zip(List.of("Q1", "Q2", "Q3"), List.of(1200, 1450, 980));
 * Map<String, Integer> belowTarget = Maps.filterByValue(sales, amount -> amount < 1000);
 * // belowTarget contains Q3=980
 * List<Integer> firstHalf = Maps.getValuesIfPresent(sales, List.of("Q1", "Q2"));
 * // firstHalf contains [1200, 1450] in the requested order
 * }</pre>
 *
 * <h2>Mutation and concurrency</h2>
 * <p>Lookups can change the order of an access-ordered {@link LinkedHashMap}. Batch lookups
 * accept its live key and value views. Comparisons and conditional copies also handle the same
 * map through JDK wrappers or a reversed view. Coordinate compound operations externally
 * when sharing a map across threads. Supplying a concurrent map does not make a sequence of
 * lookups, callbacks and writes atomic.</p>
 *
 * <p><b>Attribution:</b>
 * This class includes code adapted from Apache Commons Lang, Google Guava, and other open source
 * projects under the Apache License 2.0. Methods from these libraries may have been modified for
 * consistency, performance optimization, and enhanced null-safety within the Abacus framework.</p>
 *
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.Beans
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.Iterators
 * @see com.landawn.abacus.util.Strings
 * @see com.landawn.abacus.util.stream.Stream
 * @see com.landawn.abacus.util.u.Optional
 * @see com.landawn.abacus.util.u.Nullable
 * @see java.util.Map
 * @see java.util.HashMap
 * @see java.util.LinkedHashMap
 * @see java.util.TreeMap
 * @see java.util.Collections
 */
public final class Maps {

    private static final Object NONE = new ClassUtil.None();

    /**
     * Seed capacity for the key list the {@code removeIf*} methods collect matches into.
     */
    private static final int REMOVAL_KEYS_INIT_CAPACITY = 7;

    private static final int DISTINCT_SAMPLE_SIZE = 128;
    private static final int DISTINCT_SAMPLE_THRESHOLD = 16_384;
    // A distinct prefix does not guarantee a distinct tail. Limit speculative capacity.
    private static final int MAX_SAMPLED_CAPACITY = 1 << 20;
    private static final int MAX_INITIAL_GROUPS = 4096;
    private static final Class<?> IMMUTABLE_SINGLETON_MAP = Map.of(0, 0).getClass();
    private static final Class<?> IMMUTABLE_MAP = Map.of().getClass();

    private Maps() {
        // Utility class.
    }

    /**
     * Creates a new entry (key-value pair) with the provided key and value.
     *
     * <p>This method generates a new entry using the provided key and value.
     * The created entry is mutable, meaning that its value can be changed after creation
     * via {@link java.util.Map.Entry#setValue(Object)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map.Entry<String, Integer> entry = Maps.newEntry("key", 1);
     * // entry.getKey() returns "key"
     * // entry.getValue() returns 1
     * }</pre>
     *
     * @param <K> the type of the key.
     * @param <V> the type of the value.
     * @param key the key of the new entry.
     * @param value the value of the new entry.
     * @return a new Entry with the provided key and value.
     * @deprecated replaced by {@link N#newEntry(Object, Object) N.newEntry(Object, Object)}.
     */
    @Deprecated
    public static <K, V> Map.Entry<K, V> newEntry(final K key, final V value) {
        return N.newEntry(key, value);
    }

    /**
     * Creates a new immutable entry with the provided key and value.
     *
     * <p>This method generates a new immutable entry (key-value pair) using the provided key and value.
     * The created entry is shallowly immutable: its key and value references cannot be replaced,
     * but the referenced objects are not copied or frozen.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableEntry<String, Integer> entry = Maps.newImmutableEntry("key", 1);
     * // entry.getKey() returns "key"
     * // entry.getValue() returns 1
     * // entry.setValue(2) throws UnsupportedOperationException
     * }</pre>
     *
     * @param <K> the type of the key.
     * @param <V> the type of the value.
     * @param key the key of the new entry.
     * @param value the value of the new entry.
     * @return a new ImmutableEntry with the provided key and value.
     * @deprecated replaced by {@link N#newImmutableEntry(Object, Object) N.newImmutableEntry(Object, Object)}.
     */
    @Deprecated
    public static <K, V> ImmutableEntry<K, V> newImmutableEntry(final K key, final V value) {
        return N.newImmutableEntry(key, value);
    }

    /**
     * Creates an empty map of the same kind as {@code m}, sized for {@code m}'s current entry count.
     * Equivalent to {@code newTargetMap(m, m == null ? 0 : m.size())}.
     *
     * @param m the template map whose runtime type should be mirrored, may be {@code null}
     * @return a new, empty map of the same kind as {@code m}, as described by {@link #newTargetMap(Map, int, int)}
     */
    @SuppressWarnings("rawtypes")
    static Map newTargetMap(final Map<?, ?> m) {
        return newTargetMap(m, m == null ? 0 : m.size());
    }

    /**
     * Same as {@link #newTargetMap(Map, int, int)} with {@code size} as both the expected and the maximum number
     * of entries - for a result that can never hold more than {@code size} entries (filtering, re-keying,
     * copying), so that {@code size} is a true upper bound.
     *
     * @param m the template map whose runtime type should be mirrored, may be {@code null}
     * @param size the expected, and maximum, number of entries
     * @return a new, empty map of the same kind as {@code m}, as described by {@link #newTargetMap(Map, int, int)}
     */
    @SuppressWarnings("rawtypes")
    static Map newTargetMap(final Map<?, ?> m, final int size) {
        return newTargetMap(m, size, size);
    }

    /**
     * Creates an empty map for a result that keeps {@code m}'s <em>keys</em> and values compatible with {@code m}
     * (the filter family, {@link #intersection(Map, Map)}, the scratch map of
     * {@link #replaceKeys(Map, Function)}, and same-key copies elsewhere in the library). It mirrors
     * {@code m}'s type - and with it the key semantics and encounter order - as far as that type can be
     * reproduced:
     * <ul>
     *   <li>a {@code null} template yields a {@code HashMap};</li>
     *   <li>a {@link ConcurrentNavigableMap} yields a {@link ConcurrentSkipListMap}, and any other
     *       {@link SortedMap} a {@link TreeMap}, each with the template's comparator;</li>
     *   <li>an {@link EnumMap} yields an empty {@code EnumMap} of the same key type (ordinal order);</li>
     *   <li>when an {@link IdentityHashMap} subclass cannot be recreated as an empty map, its fallback is an
     *       {@link IdentityHashMap}, preserving distinct keys that compare equal;</li>
     *   <li>an unreproducible {@link WeakHashMap} subclass falls back to a {@code WeakHashMap}, preserving weak keys,
     *       and an unreproducible {@link ConcurrentHashMap} subclass to a {@code ConcurrentHashMap}, preserving concurrency
     *       and rejection of null keys and values. Weak-key results can lose entries when their keys are collected;</li>
     *   <li>an abacus {@link ImmutableMap}, which cannot receive the result, and a class that cannot be
     *       constructed reflectively (an unmodifiable, synchronized or checked wrapper, a third-party immutable
     *       map, an anonymous map, ...) or whose factory returns the template or a nonempty map yield a {@link LinkedHashMap}, except for the
     *       map-family fallbacks above. Fallbacks preserve the stated family semantics, not arbitrary subclass overrides
     *       or eviction policies; the {@code LinkedHashMap} fallback keeps encounter order. A
     *       wrapper's own key semantics are out of reach through the wrapper: the result for
     *       {@code Collections.synchronizedMap(new TreeMap<>(String.CASE_INSENSITIVE_ORDER))} is an
     *       equals-keyed {@code LinkedHashMap};</li>
     *   <li>a {@link BiMap} yields a new {@code BiMap} whose key and value maps come from the template's own
     *       map suppliers, as for {@link BiMap#copy()}, so the result's maps and suppliers agree (including a supplier
     *       building a wrapper such as the one above); a {@code BiMap} backed by two {@code HashMap}s, or one whose
     *       suppliers fail or return the template's own maps, yields a {@code HashMap}-backed {@code BiMap} that
     *       receives {@code expectedSize} as a capacity hint;</li>
     *   <li>any other class is instantiated reflectively. The exact classes {@link HashMap}, {@link LinkedHashMap},
     *       {@link IdentityHashMap}, {@link ConcurrentHashMap}, {@link WeakHashMap} and {@link Hashtable}
     *       are created directly and receive {@code expectedSize} as a capacity hint.
     *       <b>Any other class's {@code int} constructor receives {@code maxSize}</b>, never an estimate: its
     *       {@code int} need not be a capacity - an LRU map's eviction cap, for one - and an estimate below the
     *       real result size made such a map evict result entries while it was being filled. The mirrored class
     *       keeps its own semantics for later puts, so the caller's own additions to such a result can still
     *       evict.</li>
     * </ul>
     *
     * @param m the template map whose runtime type should be mirrored, may be {@code null}
     * @param expectedSize the expected number of entries, used as a capacity hint only
     * @param maxSize an upper bound of the number of entries the result will receive
     * @return a new, empty map of the same kind as {@code m}, as described above
     */
    @SuppressWarnings({ "rawtypes", "unchecked", "deprecation" })
    static Map newTargetMap(final Map<?, ?> m, final int expectedSize, final int maxSize) {
        // N.newHashMap, not new HashMap<>(size): `expectedSize` is an expected entry count, and N.newHashMap
        // converts it to a capacity (size / 0.75 + 1). Passing it straight to the HashMap constructor -
        // as the fallbacks here used to - made the reflective and fallback paths of this one method
        // size differently and forced an extra rehash on every fallback.
        if (m == null) {
            return expectedSize == 0 ? new HashMap<>() : N.newHashMap(expectedSize);
        }

        // The two most common templates first. They get exactly the map the reflective path below creates for them
        // (N.newMap answers N.newHashMap / N.newLinkedHashMap, and a built-in class cannot be re-registered), without
        // its factory lookup and emptiness check.
        if (m.getClass() == HashMap.class) {
            return N.newHashMap(expectedSize);
        } else if (m.getClass() == LinkedHashMap.class) {
            return N.newLinkedHashMap(expectedSize);
        }

        if (m instanceof ConcurrentNavigableMap) {
            // Checked before SortedMap: a TreeMap would silently drop the template's thread safety.
            return new ConcurrentSkipListMap<>(((SortedMap) m).comparator());
        }

        if (m instanceof SortedMap) {
            return new TreeMap<>(((SortedMap) m).comparator());
        }

        if (m instanceof EnumMap) {
            // N.newMap cannot build an EnumMap (it answers a HashMap, losing the ordinal order), and the key
            // type is not public. The EnumMap copy constructor carries it over, even from an empty EnumMap.
            final EnumMap copy = new EnumMap((EnumMap) m);
            copy.clear();
            return copy;
        }

        final Class<? extends Map> cls = m.getClass();

        if (cls == IdentityHashMap.class) {
            return N.newIdentityHashMap(expectedSize);
        } else if (cls == ConcurrentHashMap.class) {
            return N.newConcurrentHashMap(expectedSize);
        } else if (cls == WeakHashMap.class) {
            return new WeakHashMap<>(N.initHashCapacity(expectedSize));
        } else if (cls == Hashtable.class) {
            //noinspection UseOfObsoleteCollectionType
            return new Hashtable<>(N.initHashCapacity(expectedSize));
        } else if (cls == BiMap.class) {
            final BiMap<?, ?> biMap = (BiMap<?, ?>) m;

            if (biMap.keyMap.getClass() == HashMap.class && biMap.valueMap.getClass() == HashMap.class) {
                return N.newBiMap(expectedSize);
            }

            // review 2026-11-26: build the key/value maps with the template's own suppliers, as copy() does. Mirroring
            // biMap.keyMap/valueMap fell back to a LinkedHashMap for a map newTargetMap cannot reproduce (a
            // synchronizedMap(new TreeMap<>(CASE_INSENSITIVE_ORDER)), say) while the result kept the template's
            // suppliers, so the result's copy() merged keys its own maps kept apart and replaceAll threw.
            // A supplier that fails, or hands back one of the template's own maps (an alias, which the constructor
            // cannot detect while the template is empty), yields the hash-based BiMap of r148 instead.
            try {
                final BiMap result = new BiMap(biMap.keyMapSupplier, biMap.valueMapSupplier);

                if (result.keyMap != biMap.keyMap && result.keyMap != biMap.valueMap && result.valueMap != biMap.keyMap && result.valueMap != biMap.valueMap) {
                    return result;
                }
            } catch (final RuntimeException ignored) {
                // fall through to the hash-based BiMap
            }

            return N.newBiMap(expectedSize);
        }

        // Non-public JDK implementation classes such as Map.of and Collections wrappers
        // cannot be registered with a custom factory or reliably recreated as mutable maps.
        if (m instanceof ImmutableMap || (cls.getModule() == Map.class.getModule() && !java.lang.reflect.Modifier.isPublic(cls.getModifiers()))) {
            return newFallbackMap(m, expectedSize);
        }

        try {
            // Every capacity-sized exact class (HashMap, LinkedHashMap, IdentityHashMap, ConcurrentHashMap,
            // WeakHashMap, Hashtable, BiMap) is handled directly above; any other class may read
            // its int constructor as something else (e.g. an LRU eviction cap), so pass maxSize.
            final Map result = N.newMap(cls, maxSize);

            // A registered creator can return the input itself, even when it is
            // empty. The result must be independent and contain no initial entries.
            if (result == m || !result.isEmpty()) {
                return newFallbackMap(m, expectedSize);
            }

            return result;
        } catch (final Exception e) {
            // A constructor or registered factory can reject just this size. A probe at a second
            // size could have side effects and cannot establish that all future attempts will fail.
            return newFallbackMap(m, expectedSize);
        }
    }

    /**
     * Preserves known map-family semantics when reflective recreation fails or produces a nonempty map.
     * An ordinary strong, equals-keyed map would merge identity keys, retain weak keys, or drop concurrency.
     * Other unreproducible maps retain encounter order. Arbitrary subclass overrides are not reproduced.
     *
     * @param template the original map, never null
     * @param expectedSize the expected number of result entries
     * @return an empty map preserving identity keys, weak keys, concurrency, or encounter order as applicable
     */
    @SuppressWarnings({ "rawtypes", "deprecation" })
    private static Map newFallbackMap(final Map<?, ?> template, final int expectedSize) {
        // Returning a JDK superclass is safe here, unlike in N.newInstance: callers only ever see a Map, never the
        // template's class. Anonymous maps (other than sorted maps and EnumMaps) land here because N.newInstance rejects
        // them, so the fallback must keep the map family's key semantics: a LinkedHashMap merged the identity-distinct
        // keys of an IdentityHashMap template.
        if (template instanceof IdentityHashMap) {
            return new IdentityHashMap<>(expectedSize);
        } else if (template instanceof WeakHashMap) {
            return new WeakHashMap<>(N.initHashCapacity(expectedSize));
        } else if (template instanceof ConcurrentHashMap) {
            return N.newConcurrentHashMap(expectedSize);
        }

        return N.newLinkedHashMap(expectedSize);
    }

    /**
     * Creates the result of {@link #invert(Map)} or the value index for {@link BiMap#copyOf(Map)}.
     * The new keys come from the input's values and use ordinary equality. A {@code null} template
     * or a plain {@link HashMap} yields a {@code HashMap}. A {@link BiMap} yields a {@code BiMap}
     * whose reverse index keeps any visible identity or comparator rule for the original keys.
     * All other inputs yield a {@link LinkedHashMap} in encounter order.
     *
     * @param m the template map, may be {@code null}
     * @return a new, empty map suitable for holding entries rekeyed from {@code m}'s values
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    static Map newOrderingMap(final Map<?, ?> m) {
        if (m == null) {
            return new HashMap<>();
        } else if (m instanceof BiMap<?, ?> biMap) {
            // Inverted keys use ordinary equality. The reverse index stores the
            // original keys, which can be distinct only by identity or comparator.
            if (biMap.keyMap instanceof IdentityHashMap) {
                // Create IdentityHashMap directly so a sized-only subclass without a no-arg
                // constructor does not fail in BiMap.supplierOfBackingMap -> Suppliers.ofMap.
                return new BiMap(N.newHashMap(m.size()), new IdentityHashMap<>(m.size()));
            } else if (biMap.keyMap instanceof SortedMap) {
                return new BiMap(N.newHashMap(m.size()), newTargetMap(biMap.keyMap));
            }

            return N.newBiMap(m.size());
        }

        return newGroupingMap(m, m.size());
    }

    // A group can contain many keys and two groups can be equal. Reusing a BiMap
    // for these mutable lists or sets would impose value uniqueness on the groups.
    static <K, V> Map<K, V> newGroupingMap(final Map<?, ?> map) {
        return newGroupingMap(map, Math.min(map.size(), MAX_INITIAL_GROUPS));
    }

    private static <K, V> Map<K, V> newGroupingMap(final Map<?, ?> map, final int expectedSize) {
        return map.getClass() == HashMap.class ? N.newHashMap(expectedSize) : N.newLinkedHashMap(expectedSize);
    }

    /**
     * Like {@link #newTargetMap(Map, int, int)}, but for results whose <i>values</i> are created by the operation
     * ({@link #transpose(Map)} rows, {@link #difference(Map, Map)} and {@link #symmetricDifference(Map, Map)}
     * {@link Pair}s). The new values may repeat, so a {@link BiMap} contributes only its key rules.
     * An identity index yields an {@link IdentityHashMap}, a sorted index yields a {@link TreeMap}
     * with the same comparator, and other indexes yield a {@link LinkedHashMap}.
     * When the new values may be {@code null}, a {@link ConcurrentNavigableMap} yields a
     * {@link TreeMap} with its comparator and any other {@link ConcurrentMap} or a {@link Hashtable}
     * yields a {@code LinkedHashMap}.
     *
     * @param <K> result key type
     * @param <V> result value type
     * @param m the template map whose runtime type should be mirrored, may be {@code null}
     * @param expectedSize the expected number of entries, used as a capacity hint only
     * @param maxSize an upper bound of the number of entries the result will receive
     * @param valuesMayBeNull whether the operation may store {@code null} values
     * @return a new, empty map as described above
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    static <K, V> Map<K, V> newTargetMapForNewValues(final Map<? extends K, ?> m, final int expectedSize, final int maxSize, final boolean valuesMayBeNull) {
        if (m instanceof BiMap<?, ?> biMap) {
            // Drop value uniqueness, but keep the forward index's key rules. Otherwise
            // distinct identity keys or comparator-distinct equal keys can coalesce.
            if (biMap.keyMap instanceof IdentityHashMap) {
                return new IdentityHashMap<>(expectedSize);
            } else if (biMap.keyMap instanceof SortedMap) {
                return new TreeMap<>(((SortedMap) biMap.keyMap).comparator());
            }

            return N.newLinkedHashMap(expectedSize);
        }

        if (valuesMayBeNull) {
            if (m instanceof ConcurrentNavigableMap) {
                return new TreeMap<>(((SortedMap) m).comparator());
            } else if (m instanceof ConcurrentMap || m instanceof Hashtable) {
                return N.newLinkedHashMap(expectedSize);
            }
        }

        return newTargetMap(m, expectedSize, maxSize);
    }

    /** Creates a same-key result map for new, non-null values, sized for all of the source keys. */
    static <K, V> Map<K, V> newTargetMapForNewValues(final Map<? extends K, ?> source) {
        final int size = N.size(source);
        return newTargetMapForNewValues(source, size, size, false);
    }

    /**
     * Returns the key set of the specified map if it is not {@code null} or empty. Otherwise, an empty immutable set is returned.
     * This is a convenience method that avoids {@code null} checks and provides a guaranteed {@code non-null} Set result.
     *
     * <p><b>Note:</b> The returned set is always <em>unmodifiable</em>; mutation attempts throw
     * {@link UnsupportedOperationException}. For a non-empty map it is a live read-only view over
     * {@link Map#keySet()} (later changes to the underlying map are reflected through it); for a
     * {@code null} or empty map a shared immutable empty set is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("one", 1);
     * map.put("two", 2);
     * // keys contains: ["one", "two"]
     * Set<String> keys = Maps.keySet(map);
     *
     * Map<String, Integer> emptyMap = null;
     * Set<String> emptyKeys = Maps.keySet(emptyMap);
     * // emptyKeys is an empty immutable set
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map whose keys are to be returned, may be {@code null}.
     * @return an unmodifiable view of the map's key set if non-empty, otherwise an empty immutable set.
     * @see N#nullToEmpty(Map) N.nullToEmpty(Map)
     */
    @Beta
    public static <K> Set<K> keySet(final Map<? extends K, ?> map) {
        return N.isEmpty(map) ? ImmutableSet.empty() : ImmutableSet.wrap((Set<K>) map.keySet());
    }

    /**
     * Returns the collection of values from the specified map if it is not {@code null} or empty.
     * Otherwise, an empty immutable list is returned.
     * This is a convenience method that avoids {@code null} checks and provides a guaranteed {@code non-null} Collection result.
     *
     * <p><b>Note:</b> The returned collection is always <em>unmodifiable</em>; mutation attempts
     * throw {@link UnsupportedOperationException}. For a non-empty map it is a live read-only view
     * over {@link Map#values()} (later changes to the underlying map are reflected through it); for
     * a {@code null} or empty map a shared immutable empty list is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("one", 1);
     * map.put("two", 2);
     * // values contains: [1, 2]
     * Collection<Integer> values = Maps.values(map);
     *
     * Map<String, Integer> emptyMap = null;
     * Collection<Integer> emptyValues = Maps.values(emptyMap);
     * // emptyValues is an empty immutable list
     * }</pre>
     *
     * @param <V> the type of values in the map.
     * @param map the map whose values are to be returned, may be {@code null}.
     * @return an unmodifiable view of the map's values if non-empty, otherwise an empty immutable list.
     * @see N#nullToEmpty(Map) N.nullToEmpty(Map)
     */
    @Beta
    public static <V> Collection<V> values(final Map<?, ? extends V> map) {
        return N.isEmpty(map) ? ImmutableList.empty() : ImmutableCollection.wrap((Collection<V>) map.values());
    }

    /**
     * Returns the entry set of the specified map if it is not {@code null} or empty.
     * Otherwise, an empty immutable set is returned.
     * This is a convenience method that avoids {@code null} checks and provides a guaranteed {@code non-null} Set result.
     *
     * <p><b>Note:</b> The returned set is always <em>structurally unmodifiable</em>; structural mutation attempts
     * (add/remove/clear) throw {@link UnsupportedOperationException}. For a non-empty map it is a
     * live view over {@link Map#entrySet()} (later changes to the underlying map are reflected
     * through it); for a {@code null} or empty map a shared immutable empty set is returned.
     * Entries obtained from a non-empty view are the backing map's entries, so
     * {@link Map.Entry#setValue(Object)} may still update that map.</p>
     * <p>The key and value types must match the backing map. To view entries under wider types,
     * copy them into entries with the desired types instead of widening this mutable entry view.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("one", 1);
     * map.put("two", 2);
     * // entries contains the key-value pairs: ["one"=1, "two"=2]
     * Set<Map.Entry<String, Integer>> entries = Maps.entrySet(map);
     *
     * Map<String, Integer> emptyMap = null;
     * Set<Map.Entry<String, Integer>> emptyEntries = Maps.entrySet(emptyMap);
     * // emptyEntries is an empty immutable set
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param <V> the type of values in the map.
     * @param map the map whose entry set is to be returned, may be {@code null}.
     * @return the entry set of the map if non-empty, otherwise an empty immutable set.
     * @see N#nullToEmpty(Map) N.nullToEmpty(Map)
     */
    @Beta
    public static <K, V> Set<Map.Entry<K, V>> entrySet(final Map<K, V> map) {
        return N.isEmpty(map) ? ImmutableSet.empty() : ImmutableSet.wrap(map.entrySet());
    }

    /**
     * Creates a Map by zipping together two Iterables, one containing keys and the other containing values.
     * Pairing stops when either Iterable is exhausted. Duplicate keys may make the resulting Map smaller
     * than the number of pairs; the last paired value for each key is retained.
     * Keys and values are paired in encounter order. The resulting {@code HashMap} has no
     * guaranteed iteration order. Runs of equal references in a {@link Multiset} or a
     * {@link Collections#nCopies(int, Object)} list can be processed together. For a repeated
     * scalar key and an ordinary array-backed list of values, only the last paired value is needed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Example 1: Same length iterables
     * List<String> keys = Arrays.asList("name", "age", "city");
     * List<String> values = Arrays.asList("John", "25", "New York");
     * Map<String, String> result = Maps.zip(keys, values);
     * result.equals(Map.of("name", "John", "age", "25", "city", "New York"));  // true
     * // Example 2: Different length iterables (keys shorter)
     * List<Integer> ids = Arrays.asList(1, 2);
     * List<String> names = Arrays.asList("Alice", "Bob", "Charlie");
     * Map<Integer, String> userMap = Maps.zip(ids, names);
     * userMap.equals(Map.of(1, "Alice", 2, "Bob"));  // true
     * }</pre>
     *
     * @param <K> the type of keys in the resulting Map.
     * @param <V> the type of values in the resulting Map.
     * @param keys an Iterable of keys for the resulting Map; may be {@code null} or empty.
     * @param values an Iterable of values for the resulting Map; may be {@code null} or empty.
     * @return a new {@code HashMap} where each key from {@code keys} is associated with the
     *         corresponding value from {@code values}; an empty map if either input is {@code null} or empty.
     * @see N#zip(Iterable, Iterable, BiFunction)
     * @see Iterators#zip(Iterator, Iterator, BiFunction)
     */
    public static <K, V> Map<K, V> zip(final Iterable<? extends K> keys, final Iterable<? extends V> values) {
        if (keys instanceof Collection<? extends K> keyCollection && values instanceof Collection<? extends V> valueCollection) {
            final Collection<? extends K> keySource = N.occurrenceSource(keyCollection);
            final Collection<? extends V> valueSource = N.occurrenceSource(valueCollection);
            if (keySource instanceof List<? extends K> copies && N.isCopiesList(copies) && valueSource instanceof List<? extends V> list
                    && InternalUtil.isIndexReadable(list) && !copies.isEmpty()) {
                final K key = copies.getFirst();
                // A custom key can observe every insertion through hashCode().
                if (N.isBuiltinScalar(key)) {
                    final int pairs = Math.min(copies.size(), list.size());
                    final Map<K, V> result = N.newHashMap(1);
                    if (pairs > 0) {
                        result.put(key, list.get(pairs - 1));
                    }
                    return result;
                }
            }

            if (N.hasCompactOccurrences(keySource) && N.hasCompactOccurrences(valueSource)) {
                // Each cursor reports only its current run. Pair up to the shorter run,
                // even when either total exceeds the saturated Collection.size().
                final ObjIterator<? extends K> ks = ObjIterator.of(keySource);
                final ObjIterator<? extends V> vs = ObjIterator.of(valueSource);
                final Map<K, V> result = new HashMap<>();
                while (ks.hasNext() && vs.hasNext()) {
                    final long run = Math.min(ks.repeatedPrefixSize(), vs.repeatedPrefixSize());
                    final K key = ks.next();
                    result.put(key, vs.next());

                    if (run > 1 && N.isBuiltinScalar(key)) {
                        ks.advanceBatch(run - 1);
                        vs.advanceBatch(run - 1);
                    }
                }

                return result;
            }
        }

        return zipInto(keys, values, null, IntFunctions.ofMap(), true);
    }

    /**
     * Creates a Map by zipping together two Iterables with a custom map supplier.
     * Pairing stops when either Iterable is exhausted. Duplicate keys may make the resulting Map smaller
     * than the number of pairs; the last paired value for each key is retained.
     * The keys and values are associated in the order in which they are provided.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> keys = Arrays.asList("a", "b", "c");
     * List<Integer> values = Arrays.asList(1, 2, 3);
     * LinkedHashMap<String, Integer> result = Maps.zip(keys, values, LinkedHashMap::new);
     * // result: {a=1, b=2, c=3} (maintains insertion order)
     * }</pre>
     *
     * @param <K> the type of keys in the resulting Map.
     * @param <V> the type of values in the resulting Map.
     * @param <M> the type of the resulting Map.
     * @param keys an Iterable of keys for the resulting Map; may be {@code null} or empty.
     * @param values an Iterable of values for the resulting Map; may be {@code null} or empty.
     * @param mapSupplier a function that creates a new Map instance given an expected size
     * @return a Map where each key from {@code keys} is associated with the corresponding value from {@code values};
     *         an empty map (from {@code mapSupplier.apply(0)}) if either input is {@code null} or empty.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see N#zip(Iterable, Iterable, BiFunction)
     * @see Iterators#zip(Iterator, Iterator, BiFunction)
     */
    public static <K, V, M extends Map<K, V>> M zip(final Iterable<? extends K> keys, final Iterable<? extends V> values,
            final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return zipInto(keys, values, null, mapSupplier, false);
    }

    /**
     * Creates a Map by zipping together two Iterables with a merge function to handle duplicate keys.
     * Pairing stops when either Iterable is exhausted. Duplicate keys and removals caused by a
     * {@code null} merge result may make the resulting Map smaller than the number of pairs.
     * If duplicate keys are encountered, the merge function is used to resolve the conflict.
     *
     * <p><b>Note:</b> Entries are inserted via {@link Map#merge(Object, Object, BiFunction)}, which does not
     * accept {@code null} values - a {@code null} element in {@code values} causes a {@link NullPointerException}.
     * The non-merging {@link #zip(Iterable, Iterable)} overload accepts {@code null} values.</p>
     *
     * <p><b>Note:</b> Also per {@code Map.merge}, a {@code mergeFunction} that returns {@code null}
     * <em>removes</em> the mapping the key currently has instead of storing {@code null}. That removal is
     * <b>not final</b>: the entries are merged one at a time, so a later element with the same key finds it
     * absent and is stored directly, <em>without</em> {@code mergeFunction} being called for it. A key is
     * therefore absent from the result only when {@code mergeFunction} was called for its <em>last</em>
     * occurrence and returned {@code null} -
     * {@code zip(["a","a"], [1,2], (v1,v2) -> null)} yields {@code {}}, but
     * {@code zip(["a","a","a"], [1,2,3], (v1,v2) -> null)} yields {@code {a=3}}. Use a merge function that
     * returns a sentinel, and strip it afterwards, when a dropped key must stay dropped.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> keys = Arrays.asList("a", "b", "a");
     * List<Integer> values = Arrays.asList(1, 2, 3);
     * Map<String, Integer> result = Maps.zip(keys, values,
     *     (v1, v2) -> v1 + v2, HashMap::new);
     * // result: {a=4, b=2} (values for duplicate key "a" are summed: 1 + 3 = 4)
     *
     * // A null merge result removes the key
     * Map<String, Integer> dropped = Maps.zip(Arrays.asList("a", "a"), Arrays.asList(1, 2),
     *     (v1, v2) -> null, HashMap::new);
     * // dropped: {} ("a" was removed, not stored as null)
     *
     * // ...but the removal is not final: a later element re-creates the key
     * Map<String, Integer> back = Maps.zip(Arrays.asList("a", "a", "a"), Arrays.asList(1, 2, 3),
     *     (v1, v2) -> null, HashMap::new);
     * // back: {a=3} (the 3rd element found "a" absent and was stored without calling the merge function)
     * }</pre>
     *
     * @param <K> the type of keys in the resulting Map.
     * @param <V> the type of values in the resulting Map.
     * @param <M> the type of the resulting Map.
     * @param keys an Iterable of keys for the resulting Map; may be {@code null} or empty.
     * @param values an Iterable of values for the resulting Map; may be {@code null} or empty.
     * @param mergeFunction a function used to resolve conflicts when duplicate keys are encountered
     * @param mapSupplier a function that creates a new Map instance given an expected size
     * @return a Map where each key from {@code keys} is associated with the corresponding value from {@code values};
     *         an empty map (from {@code mapSupplier.apply(0)}) if either input is {@code null} or empty.
     * @throws IllegalArgumentException if {@code mergeFunction} or {@code mapSupplier} is {@code null}.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}, if any paired element in {@code values}
     *         is {@code null}, or if a paired key is {@code null} and the supplied map does not permit {@code null} keys.
     * @see N#zip(Iterable, Iterable, BiFunction)
     * @see Iterators#zip(Iterator, Iterator, BiFunction)
     */
    public static <K, V, M extends Map<K, V>> M zip(final Iterable<? extends K> keys, final Iterable<? extends V> values,
            final BiFunction<? super V, ? super V, ? extends V> mergeFunction, final IntFunction<? extends M> mapSupplier)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return zipInto(keys, values, mergeFunction, mapSupplier, false);
    }

    private static <K, V, M extends Map<K, V>> M zipInto(final Iterable<? extends K> keys, final Iterable<? extends V> values,
            final BiFunction<? super V, ? super V, ? extends V> mergeFunction, final IntFunction<? extends M> mapSupplier, final boolean sampleKeys) {
        if (N.isEmptyCollection(keys) || N.isEmptyCollection(values)) {
            return N.requireNonNull(mapSupplier.apply(0), "mapSupplier returned null");
        }

        final Iterator<? extends K> keyIter = keys.iterator();
        final Iterator<? extends V> valueIter = values.iterator();

        final int keysSize = keys instanceof Collection<?> c ? c.size() : 0;
        final int valuesSize = values instanceof Collection<?> c ? c.size() : 0;
        final int minLen = N.min(keysSize, valuesSize);
        final M result;

        if (sampleKeys && minLen > DISTINCT_SAMPLE_THRESHOLD && !(keys instanceof Set<?>)) {
            // Inspect a prefix while pairing. A repeated key avoids reserving a large table up front.
            // Custom factories still run once with the documented input size.
            final M prefix = mapSupplier.apply(DISTINCT_SAMPLE_SIZE);
            for (int i = 0; i < DISTINCT_SAMPLE_SIZE; i++) {
                if (!keyIter.hasNext() || !valueIter.hasNext()) {
                    return prefix;
                }
                prefix.put(keyIter.next(), valueIter.next());
            }

            if (canReindexPrefix(prefix)) {
                result = mapSupplier.apply(Math.min(minLen, MAX_SAMPLED_CAPACITY));
                result.putAll(prefix);
            } else {
                result = prefix;
            }
        } else {
            result = N.requireNonNull(mapSupplier.apply(minLen), "mapSupplier returned null");
        }

        while (keyIter.hasNext() && valueIter.hasNext()) {
            if (mergeFunction == null) {
                result.put(keyIter.next(), valueIter.next());
            } else {
                result.merge(keyIter.next(), valueIter.next(), mergeFunction);
            }
        }

        return result;
    }

    private static boolean canReindexPrefix(final Map<?, ?> prefix) {
        if (prefix.size() != DISTINCT_SAMPLE_SIZE) {
            return false;
        }

        // Replaying a HashMap can reorder equal-hash keys. In particular Date.equals(Timestamp)
        // can be true when the reverse is false, so replay could silently discard a mapping.
        // Keep the original table for custom keys to avoid a second hash or equality callback.
        for (final Object key : prefix.keySet()) {
            if (key != null && !N.isStringOrBoxedPrimitive(key)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Retrieves the value associated with the specified key, wrapped in a {@link Nullable}.
     * <p>This method distinguishes between a key that maps to {@code null} and a key that is missing:</p>
     * <ul>
     * <li>If the key exists and maps to a value, returns {@code Nullable.of(value)}.</li>
     * <li>If the key exists and maps to {@code null}, returns {@code Nullable.of(null)}.</li>
     * <li>If the key does not exist or the map is {@code null}, returns {@code Nullable.empty()}.</li>
     * </ul>
     *
     * <p><b>Contrast with {@link #getOrDefaultIfAbsent(Map, Object, Object)}:</b><br>
     * This method <em>preserves</em> {@code null} values - a key mapped to {@code null} is considered present.
     * {@code getOrDefaultIfAbsent} treats {@code null} the same as a missing key and returns the default instead.
     * Choose this method when you need to distinguish "key present with {@code null}" from "key absent".</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> map = new HashMap<>();
     * map.put("key1", "value1");
     * map.put("key2", null);
     * Maps.getIfExists(map, "key1");  // returns Nullable.of("value1")
     * Maps.getIfExists(map, "key2");  // returns Nullable.of(null)
     * Maps.getIfExists(map, "key3");  // returns Nullable.empty()
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map
     * @param <V> the type of mapped values
     * @param map the map from which to retrieve the value
     * @param key the key whose associated value is to be returned
     * @return a {@code Nullable} wrapping the value if the key exists, otherwise an empty {@code Nullable}
     * @see #getOrDefaultIfAbsent(Map, Object, Object)
     * @see #getIfExists(Map, Object, Object)
     */
    // @ai-ignore getIfExists variants - intentional overloads for type-safe nested map access (1/2/3 level deep). Do not suggest consolidation.
    public static <K, V> Nullable<V> getIfExists(final Map<K, ? extends V> map, final K key) {
        if (N.isEmpty(map)) {
            return Nullable.empty();
        }

        final V val = map.get(key);

        if (val != null || map.containsKey(key)) {
            return Nullable.of(val);
        } else {
            return Nullable.empty();
        }
    }

    /**
     * Retrieves a value from a double-nested map structure (Map-in-Map) using two keys.
     *
     * <p>This is a safe-navigation shorthand for {@code map.get(key).get(k2)}. It returns
     * {@code Nullable.empty()} if any of the following conditions are met:</p>
     * <ul>
     *   <li>The outer map is {@code null}, empty, or does not contain {@code key}.</li>
     *   <li>The inner map (retrieved via {@code key}) is {@code null}, empty, or does not contain {@code k2}.</li>
     * </ul>
     *
     * <p><b>Key presence vs. value {@code null}:</b><br>
     * This method distinguishes between "key not present" and "key present with a {@code null} value".
     * If both keys exist in their respective maps, the result is {@code Nullable.of(value)},
     * even when the value is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a double-nested map: state -> city -> population
     * Map<String, Map<String, Integer>> populationMap = new HashMap<>();
     * Map<String, Integer> california = new HashMap<>();
     * california.put("Los Angeles", 4000000);
     * california.put("San Francisco", 870000);
     * populationMap.put("California", california);
     * // Successful retrieval
     * Nullable<Integer> pop1 = Maps.getIfExists(populationMap, "California", "Los Angeles");
     * // returns: Nullable.of(4000000)
     * // Missing inner key
     * Nullable<Integer> pop2 = Maps.getIfExists(populationMap, "California", "San Diego");
     * // returns: Nullable.empty()
     * // Missing outer key
     * Nullable<Integer> pop3 = Maps.getIfExists(populationMap, "Texas", "Houston");
     * // returns: Nullable.empty()
     *
     * // Null map
     * Nullable<Integer> pop4 = Maps.getIfExists(null, "California", "Los Angeles");
     * // returns: Nullable.empty()
     * }</pre>
     *
     * @param <K>  the type of keys in the outer map
     * @param <K2> the type of keys in the inner map
     * @param <V2> the type of values in the inner map
     * @param map  the outer map containing nested inner maps, may be {@code null}
     * @param key  the key used to retrieve the inner map from the outer map
     * @param k2   the key used to retrieve the value from the inner map
     * @return a {@code Nullable<V2>} containing the value if both keys are present
     *         (even if the value is {@code null}); otherwise {@code Nullable.empty()}
     *
     * @see #getIfExists(Map, Object)
     * @see #getIfExists(Map, Object, Object, Object)
     */
    public static <K, K2, V2> Nullable<V2> getIfExists(final Map<K, ? extends Map<? extends K2, ? extends V2>> map, final K key, final K2 k2) {
        if (N.isEmpty(map)) {
            return Nullable.empty();
        }

        final Map<? extends K2, ? extends V2> m2 = map.get(key);

        if (N.notEmpty(m2)) {
            final V2 v2 = m2.get(k2);

            if (v2 != null || m2.containsKey(k2)) {
                return Nullable.of(v2);
            }
        }

        return Nullable.empty();
    }

    /**
     * Retrieves a value from a triple-nested map structure (Map-in-Map-in-Map) using three keys.
     *
     * <p>This is a safe-navigation shorthand for {@code map.get(key).get(k2).get(k3)}. It returns
     * {@code Nullable.empty()} if any of the following conditions are met:</p>
     * <ul>
     *   <li>The outermost map is {@code null}, empty, or does not contain {@code key}.</li>
     *   <li>The middle map (retrieved via {@code key}) is {@code null}, empty, or does not contain {@code k2}.</li>
     *   <li>The innermost map (retrieved via {@code k2}) is {@code null}, empty, or does not contain {@code k3}.</li>
     * </ul>
     *
     * <p><b>Key presence vs. value {@code null}:</b><br>
     * This method distinguishes between "key not present" and "key present with a {@code null} value".
     * If all three keys exist in their respective maps, the result is {@code Nullable.of(value)},
     * even when the value is {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a triple-nested map structure: country -> state -> city -> population
     * Map<String, Map<String, Map<String, Integer>>> populationMap = new HashMap<>();
     * Map<String, Map<String, Integer>> usaStates = new HashMap<>();
     * Map<String, Integer> californiaCities = new HashMap<>();
     * californiaCities.put("Los Angeles", 4000000);
     * californiaCities.put("San Francisco", 870000);
     * usaStates.put("California", californiaCities);
     * populationMap.put("USA", usaStates);
     * // Successful retrieval
     * Nullable<Integer> pop1 = Maps.getIfExists(populationMap, "USA", "California", "Los Angeles");
     * // returns: Nullable.of(4000000)
     * // Missing innermost key
     * Nullable<Integer> pop2 = Maps.getIfExists(populationMap, "USA", "California", "San Diego");
     * // returns: Nullable.empty()
     * // Missing middle key
     * Nullable<Integer> pop3 = Maps.getIfExists(populationMap, "USA", "Texas", "Houston");
     * // returns: Nullable.empty()
     * // Missing outermost key
     * Nullable<Integer> pop4 = Maps.getIfExists(populationMap, "Canada", "Ontario", "Toronto");
     * // returns: Nullable.empty()
     *
     * // Null map
     * Nullable<Integer> pop5 = Maps.getIfExists(null, "USA", "California", "Los Angeles");
     * // returns: Nullable.empty()
     * }</pre>
     *
     * @param <K>  the type of keys in the outermost map
     * @param <K2> the type of keys in the middle map
     * @param <K3> the type of keys in the innermost map
     * @param <V3> the type of values in the innermost map
     * @param map  the outermost map containing nested maps, may be {@code null}
     * @param key  the key used to retrieve the middle map from the outermost map
     * @param k2   the key used to retrieve the innermost map from the middle map
     * @param k3   the key used to retrieve the value from the innermost map
     * @return a {@code Nullable<V3>} containing the value if all three keys are present
     *         (even if the value is {@code null}); otherwise {@code Nullable.empty()}
     * @see #getIfExists(Map, Object)
     * @see #getIfExists(Map, Object, Object)
     */
    public static <K, K2, K3, V3> Nullable<V3> getIfExists(final Map<K, ? extends Map<? extends K2, ? extends Map<? extends K3, ? extends V3>>> map,
            final K key, final K2 k2, final K3 k3) {
        if (N.isEmpty(map)) {
            return Nullable.empty();
        }

        final Map<? extends K2, ? extends Map<? extends K3, ? extends V3>> m2 = map.get(key);

        if (N.notEmpty(m2)) {
            final Map<? extends K3, ? extends V3> m3 = m2.get(k2);

            if (N.notEmpty(m3)) {
                final V3 v3 = m3.get(k3);

                if (v3 != null || m3.containsKey(k3)) {
                    return Nullable.of(v3);
                }
            }
        }

        return Nullable.empty();
    }

    /**
     * Resolves a value from a nested map/collection structure using a dot-separated path.
     *
     * <p>The path supports dot-separated keys and optional {@code [index]} segments to access
     * {@link Collection} elements (for example: {@code "user.addresses[0].city"}). Java arrays
     * are not supported by the index syntax. If the path cannot
     * be resolved (missing key, index out of bounds, or root map is {@code null}/empty),
     * this method returns {@code null}.</p>
     *
     * <p>If the path resolves to a {@code null} value, this method also returns {@code null}.
     * Use {@link #getByPathIfExists(Map, String)} when you need to distinguish "path exists
     * with {@code null}" from "path cannot be resolved".</p>
     *
     * <p><b>Path syntax details</b> (shared by every {@code getByPath*} method):</p>
     * <ul>
     *   <li>A {@code null} or empty {@code path} is <em>not</em> a traversal: it is looked up directly as a
     *       single key, so {@code getByPath(map, null)} returns the value stored under the {@code null} key
     *       and {@code getByPath(map, "")} the value stored under {@code ""}. A map that does not permit a
     *       {@code null} key (a {@link java.util.concurrent.ConcurrentHashMap}, a natural-order
     *       {@link TreeMap}) cannot contain one, so {@code null} is then simply unresolvable.</li>
     *   <li>Every path segment is a {@code String} key. A nested map keyed by another type - for example a
     *       {@code TreeMap<Integer, ?>}, whose lookup of a {@code String} throws {@link ClassCastException} -
     *       can therefore never be traversed: the path is unresolvable rather than an error. More generally,
     *       a {@code ClassCastException} or {@code NullPointerException} thrown by a traversed map's own
     *       {@code get}/{@code containsKey} (which the {@link Map} contract permits for a key the map cannot
     *       hold) is treated as "key not found". Exceptions from converting the resolved value are not
     *       affected.</li>
     *   <li>Empty segments are ignored, so leading, trailing and repeated separators are equivalent to a
     *       single one: {@code ".user.name"}, {@code "user..name"} and {@code "user.name."} all resolve
     *       {@code "user.name"}.</li>
     *   <li>A path that is <em>nothing but</em> separators ({@code "."}, {@code ".."}) therefore has no segments
     *       at all and is unresolvable. It is <b>not</b> reduced to the empty path: {@code getByPath(map, "")}
     *       reads the {@code ""} key, while {@code getByPath(map, ".")} answers {@code null} (and
     *       {@code getByPathIfExists(map, ".")} answers {@code Nullable.empty()}) even when that key is
     *       present.</li>
     *   <li>Consequently a map key that is the empty string is <b>not addressable</b> as an ordinary segment.
     *       Given {@code {"": {"a": 1}, "a": 99}}, the path {@code ".a"} resolves the top-level {@code "a"} (99),
     *       not the nested one - the leading empty segment is dropped rather than matched. {@link #flatten(Map)}
     *       <em>does</em> keep such a segment ({@code {"": {"a": 1}}} flattens to {@code {".a": 1}}), so a
     *       flattened key containing an empty segment cannot be read back with {@code getByPath}. Use
     *       {@link #getIfExists(Map, Object)} on the nested maps directly for those keys.
     *       <br>The one exception is the <em>prefix of an index segment</em>, which is whatever precedes the
     *       first {@code '['} and is allowed to be empty: given {@code {"": ["x", "y"]}}, the path
     *       {@code "[0]"} resolves {@code "x"}. That is a consequence of the index grammar below, not a way
     *       to address an empty key in general - {@code ""} still cannot name an intermediate map.</li>
     *   <li>A segment is read as an index segment when it contains a {@code '['} <em>and</em> ends with a
     *       {@code ']'}. Its bracketed suffix must then match exactly {@code ( '[' [0-9]+ ']' )+} - one or
     *       more groups of plain ASCII digits, running to the end of the segment. Anything else makes the
     *       whole path unresolvable rather than resolving to some other element: an empty or blank index
     *       ({@code "a[]"}, {@code "a[ ]"}), a signed, hexadecimal or otherwise non-decimal index
     *       ({@code "a[+1]"}, {@code "a[0x1]"}, {@code "a[-1]"}), text after the last group
     *       ({@code "a[0]junk]"}), and an index too large for an {@code int} are all rejected.</li>
     *   <li>Because {@code [...]} is reserved syntax, a map key that both contains a {@code '['} and ends
     *       with a {@code ']'} - such as {@code "a[b]"} - is <b>not addressable</b> through a path, even
     *       when the map plainly contains it. A key that merely ends with {@code ']'} and has no
     *       {@code '['}, such as {@code "a]"}, is an ordinary key and resolves normally. Use
     *       {@link #getIfExists(Map, Object)} for keys of the first kind.</li>
     *   <li>Indexing a non-list collection follows its iteration order and can take linear time.
     *       A {@link Multiset} uses occurrence positions and skips repeated values in a single step.
     *       Index {@link Integer#MAX_VALUE} can be valid when the actual number of occurrences exceeds
     *       the maximum reported by {@link Collection#size()}.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("user", N.asMap("name", "John", "age", null, "tags", Arrays.asList("a", "b")));
     *
     * String name = Maps.getByPath(map, "user.name");         // returns "John"
     * String firstTag = Maps.getByPath(map, "user.tags[0]");  // returns "a"
     * Integer age = Maps.getByPath(map, "user.age");          // returns null (path exists)
     * String missing = Maps.getByPath(map, "user.height");    // returns null (path missing)
     * }</pre>
     *
     * @param <T> the type of the value to be returned
     * @param map the map to query, may be {@code null}
     * @param path the dot-separated path to the value
     * @return the value at the specified path, or {@code null} if the path cannot be resolved
     * @see #getByPathAsOrDefaultIfAbsent(Map, String, Object, Class)
     * @see #getByPathIfExists(Map, String)
     */
    // @ai-ignore getByPath variants - dot-separated path navigation into nested map/collection structures. Each variant serves a distinct return-type contract (raw, typed, Optional, Nullable). Do not suggest consolidation.
    @MayReturnNull
    public static <T> T getByPath(final Map<String, ?> map, final String path) {
        final Object val = resolveByPath(map, path, null);

        if (val == NONE) {
            return null;
        }

        return (T) val;
    }

    /**
     * Retrieves a value from a nested map/collection structure using a dot-separated path
     * and returns it wrapped in a {@link Nullable} if the path exists.
     *
     * <p>The path syntax is the same as for {@link #getByPath(Map, String)}. If the path
     * can be resolved, the resulting value (which may be {@code null}) is wrapped in
     * {@code Nullable.of(...)}. If the path cannot be resolved (for example a key is
     * missing, an index is out of bounds, or the root map is {@code null}/empty),
     * {@code Nullable.empty()} is returned.</p>
     *
     * <p><b>Null vs. missing path:</b><br>
     * This method distinguishes between "path exists but value is {@code null}" and
     * "path does not exist":</p>
     *
     * <ul>
     *   <li>Path exists - {@code Nullable.of(value)} (even when {@code value == null})</li>
     *   <li>Path missing - {@code Nullable.empty()}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("user", N.asMap("name", "John", "age", null));
     *
     * // name.isPresent() = true, name.get() = "John"
     * Nullable<String> name = Maps.getByPathIfExists(map, "user.name");
     *
     * // age.isPresent() = true, age.get() = null
     * Nullable<Integer> age = Maps.getByPathIfExists(map, "user.age");
     *
     * Nullable<String> email = Maps.getByPathIfExists(map, "user.email");
     * // email.isPresent() = false
     * }</pre>
     *
     * @param <T>  the expected type of the value
     * @param map  the root map to traverse, may be {@code null}
     * @param path the dot-separated path with optional {@code [index]} segments
     * @return a {@code Nullable<T>} containing the value if the path exists (even if the
     *         value is {@code null}); otherwise {@code Nullable.empty()}
     * @see #getByPath(Map, String)
     */
    public static <T> Nullable<T> getByPathIfExists(final Map<String, ?> map, final String path) {
        final Object val = resolveByPath(map, path, null);

        if (val == NONE) {
            return Nullable.empty();
        }

        return Nullable.of((T) val);
    }

    /**
     * Retrieves a value from a nested map/collection structure using a dot-separated path
     * and converts it to an {@code int} if present.
     *
     * <p>The path syntax is the same as for {@link #getByPath(Map, String)}. If the path
     * cannot be resolved, if it resolves to {@code null}, or if it resolves to empty text (an empty
     * {@link CharSequence}, or any non-{@code Number} value whose string form is empty - see the class
     * documentation, <i>Empty Text Is Absent</i>), this method returns {@link OptionalInt#empty()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("user", N.asMap("age", "25", "score", ""));
     *
     * OptionalInt age = Maps.getByPathAsInt(map, "user.age");       // OptionalInt.of(25)
     * OptionalInt blank = Maps.getByPathAsInt(map, "user.score");   // OptionalInt.empty() ("" carries no value)
     * OptionalInt missing = Maps.getByPathAsInt(map, "user.rank");  // OptionalInt.empty()
     * }</pre>
     *
     * @param map  the root map to traverse, may be {@code null}
     * @param path the dot-separated path with optional {@code [index]} segments
     * @return an {@code OptionalInt} containing the resolved integer value, or empty if the
     *         path cannot be resolved, resolves to {@code null}, or resolves to empty text (an empty
     *         {@code CharSequence}, or any non-{@code Number} value whose string form is empty)
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as an integer. A
     *         value of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form,
     *         so {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed, and a fractional spelling such as
     *         {@code "25.9"} is rejected here even though the {@code Number} {@code 25.9} would be truncated - the
     *         same split the {@code getAs*} accessors have.
     * @throws ArithmeticException if the value is a {@code Number}, or a numeric {@code String}, whose value lies outside the {@code int} range.
     * @see #getAsInt(Map, Object)
     * @see #getByPathAsIntOrDefaultIfAbsent(Map, String, int)
     * @see #getByPathAsString(Map, String)
     * @see #getByPathAs(Map, String, Class)
     */
    public static OptionalInt getByPathAsInt(final Map<String, ?> map, final String path) throws NumberFormatException, ArithmeticException {
        return asOptionalInt(resolveByPath(map, path, null));
    }

    private static OptionalInt asOptionalInt(final Object val) {

        if (val == NONE || val == null) {
            return OptionalInt.empty();
        } else if (val instanceof Number) {
            // One range-checked conversion for both Number and String values. The Number branch used
            // Number.intValue(), which narrows out-of-range values silently, while the String branch
            // already range-checked - so the same logical value behaved differently by storage type.
            return OptionalInt.of(Numbers.toInt(val));
        } else {
            final String str = val.toString();

            return Strings.isEmpty(str) ? OptionalInt.empty() : OptionalInt.of(Numbers.toInt(str));
        }
    }

    /**
     * Retrieves a value from a nested map/collection structure using a dot-separated path,
     * converts it to an {@code int} if present, or returns {@code defaultValue} if the
     * path is absent, resolves to {@code null}, or resolves to empty text (an empty {@link CharSequence}, or
     * any non-{@code Number} value whose string form is empty - see the class documentation, <i>Empty Text Is
     * Absent</i>).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("user", N.asMap("age", "25", "score", ""));
     *
     * int age = Maps.getByPathAsIntOrDefaultIfAbsent(map, "user.age", 0);        // 25
     * int blank = Maps.getByPathAsIntOrDefaultIfAbsent(map, "user.score", -1);   // -1 ("" carries no value)
     * int missing = Maps.getByPathAsIntOrDefaultIfAbsent(map, "user.rank", -1);  // -1
     * }</pre>
     *
     * @param map          the root map to traverse, may be {@code null}
     * @param path         the dot-separated path with optional {@code [index]} segments
     * @param defaultValue the value to return if the path cannot be resolved, resolves to {@code null},
     *                     or resolves to empty text (an empty {@code CharSequence}, or any non-{@code Number}
     *                     value whose string form is empty)
     * @return the resolved integer value, or {@code defaultValue} if the path cannot be
     *         resolved, resolves to {@code null}, or resolves to empty text
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as an integer. A
     *         value of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form,
     *         so {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed, and a fractional spelling such as
     *         {@code "25.9"} is rejected here even though the {@code Number} {@code 25.9} would be truncated - the
     *         same split the {@code getAs*} accessors have.
     * @throws ArithmeticException if the value is a {@code Number}, or a numeric {@code String}, whose value lies outside the {@code int} range.
     * @see #getAsIntOrDefaultIfAbsent(Map, Object, int)
     * @see #getByPathAsInt(Map, String)
     */
    public static int getByPathAsIntOrDefaultIfAbsent(final Map<String, ?> map, final String path, final int defaultValue)
            throws NumberFormatException, ArithmeticException {
        final Object val = resolveByPath(map, path, null);

        if (val == NONE || val == null) {
            return defaultValue;
        } else {
            // See getByPathAsInt(Map, String): range-checked for Number values too.
            return Numbers.toInt(val, defaultValue);
        }
    }

    /**
     * Retrieves a value from a nested map/collection structure using a dot-separated path
     * and converts it to {@code String} if present.
     *
     * <p>The path syntax is the same as for {@link #getByPath(Map, String)}. If the path
     * cannot be resolved, if it resolves to {@code null}, or if {@link N#stringOf(Object) N.stringOf} returns {@code null},
     * this method returns {@link Optional#empty()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("user", N.asMap("name", "John", "age", 25));
     *
     * Optional<String> name = Maps.getByPathAsString(map, "user.name");  // Optional.of("John")
     * Optional<String> age = Maps.getByPathAsString(map, "user.age");    // Optional.of("25")
     * }</pre>
     *
     * @param map  the root map to traverse, may be {@code null}
     * @param path the dot-separated path with optional {@code [index]} segments
     * @return an {@code Optional<String>} containing the resolved string value, converted if
     *         necessary; otherwise empty if the path cannot be resolved, resolves to {@code null},
     *         or {@link N#stringOf(Object) N.stringOf} returns {@code null}
     * @see #getAsString(Map, Object)
     * @see #getByPathAsStringOrDefaultIfAbsent(Map, String, String)
     * @see #getByPathAsInt(Map, String)
     * @see #getByPathAs(Map, String, Class)
     */
    public static Optional<String> getByPathAsString(final Map<String, ?> map, final String path) {
        final Object val = resolveByPath(map, path, null);

        if (val == NONE || val == null) {
            return Optional.empty();
        } else if (val instanceof String) {
            return Optional.of((String) val);
        } else {
            return Optional.ofNullable(N.stringOf(val));
        }
    }

    /**
     * Retrieves a value from a nested map/collection structure using a dot-separated path,
     * converts it to {@code String} if present, or returns {@code defaultValue} if the
     * path is absent, resolves to {@code null}, or {@link N#stringOf(Object) N.stringOf} returns {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("user", N.asMap("name", "John", "age", 25));
     *
     * String name = Maps.getByPathAsStringOrDefaultIfAbsent(map, "user.name", "Unknown");      // "John"
     * String missing = Maps.getByPathAsStringOrDefaultIfAbsent(map, "user.email", "Unknown");  // "Unknown"
     * }</pre>
     *
     * @param map          the root map to traverse, may be {@code null}
     * @param path         the dot-separated path with optional {@code [index]} segments
     * @param defaultValue the default value to return if the path cannot be resolved, resolves to {@code null}, or converts to {@code null}; must not be {@code null}
     * @return the resolved string value, or {@code defaultValue} if the path cannot be
     *         resolved, resolves to {@code null}, or {@link N#stringOf(Object) N.stringOf} returns {@code null}
     * @throws IllegalArgumentException if {@code defaultValue} is {@code null}.
     * @see #getAsStringOrDefaultIfAbsent(Map, Object, String)
     * @see #getByPathAsString(Map, String)
     */
    public static String getByPathAsStringOrDefaultIfAbsent(final Map<String, ?> map, final String path, final String defaultValue)
            throws IllegalArgumentException {
        N.checkArgNotNull(defaultValue, cs.defaultValue); // NOSONAR

        final Object val = resolveByPath(map, path, null);

        if (val == NONE || val == null) {
            return defaultValue;
        } else if (val instanceof String) {
            return (String) val;
        } else {
            final String str = N.stringOf(val);
            return str == null ? defaultValue : str;
        }
    }

    /**
     * Retrieves a value from a nested map/collection structure using a dot-separated path
     * and converts it to {@code targetType} if present.
     *
     * <p>The path syntax is the same as for {@link #getByPath(Map, String)}. If the path
     * cannot be resolved, if it resolves to {@code null}, or if the conversion answers {@code null},
     * this method returns {@link Optional#empty()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("user", N.asMap("age", "25", "score", ""));
     *
     * Optional<Integer> age = Maps.getByPathAs(map, "user.age", Integer.class);      // Optional.of(25)
     * Optional<Integer> blank = Maps.getByPathAs(map, "user.score", Integer.class);  // Optional.empty()
     * Optional<Long> missing = Maps.getByPathAs(map, "user.id", Long.class);         // Optional.empty()
     * }</pre>
     *
     * @param <T>        the target type
     * @param map        the root map to traverse, may be {@code null}
     * @param path       the dot-separated path with optional {@code [index]} segments
     * @param targetType the target type to convert the value to; must not be {@code null}
     * @return an {@code Optional<T>} containing the resolved and converted value, or empty if the path
     *         cannot be resolved, resolves to {@code null}, or the conversion itself answers {@code null}
     *         (as {@link N#convert(Object, Class) N.convert(Object, Class)} does for {@code ""} to any numeric wrapper; a primitive numeric
     *         {@code targetType} such as {@code int.class} is converted as its wrapper, so {@code ""} is empty for it too)
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if
     *         {@link N#convert(Object, Class) N.convert(Object, Class)} rejects the resolved value - for example a
     *         self-referencing container, or a registered converter whose result is not a {@code targetType}.
     * @throws NumberFormatException if a resolved {@code String} value is converted to a numeric {@code targetType} but is
     *         not a valid number of that type.
     * @throws ArithmeticException if a resolved {@code Number} value, or a numeric {@code String}, is converted to an integral
     *         {@code targetType} whose range it overflows.
     * @see #getAs(Map, Object, Class)
     * @see #getByPathAsOrDefaultIfAbsent(Map, String, Object, Class)
     * @see #getByPathAsInt(Map, String)
     * @see #getByPathAsString(Map, String)
     */
    public static <T> Optional<T> getByPathAs(final Map<String, ?> map, final String path, final Class<? extends T> targetType)
            throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        N.checkArgNotNull(targetType, cs.targetType); // NOSONAR

        final Object val = resolveByPath(map, path, targetType);

        if (val == NONE || val == null) {
            return Optional.empty();
        } else {
            return Optional.of((T) val);
        }
    }

    /**
     * Resolves a value from a nested map/collection structure using a dot-separated path,
     * converts it to the specified target type if necessary, and returns {@code defaultValue}
     * if the path cannot be resolved, resolves to {@code null}, or converts to {@code null}.
     *
     * <p>This method uses the same null-as-absent rule as
     * {@link #getOrDefaultIfAbsent(Map, Object, Object)}: a resolved {@code null} value is
     * treated the same as a missing path. If the path resolves to a non-{@code null} value that
     * is not assignable to {@code targetType}, the value is converted using
     * {@link N#convert(Object, Class) N.convert(Object, Class)}.</p>
     *
     * <p><b>Note:</b> {@code defaultValue} is returned as-is when the path is absent, resolves
     * to {@code null}, or converts to {@code null}; it is not used to determine the conversion
     * target and must not be {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("user", N.asMap("age", "25", "email", null));
     *
     * int age = Maps.getByPathAsOrDefaultIfAbsent(map, "user.age", 0, Integer.class);           // returns 25 (converted from String)
     * int missing = Maps.getByPathAsOrDefaultIfAbsent(map, "user.height", 180, Integer.class);  // returns 180
     * String email = Maps.getByPathAsOrDefaultIfAbsent(map, "user.email", "unknown", String.class);
     * // returns "unknown" (null treated as absent)
     * }</pre>
     *
     * @param <T>          the type of the value to be returned
     * @param map          the map to query, may be {@code null}
     * @param path         the dot-separated path to the value
     * @param defaultValue the default value to return if the path cannot be resolved, resolves to {@code null},
     *                     or converts to {@code null}; must not be {@code null}
     * @param targetType   the class of the type to which a found, non-{@code null} value should be converted; must not be {@code null}
     * @return the resolved value converted to {@code targetType} if necessary; otherwise {@code defaultValue}
     *         if the root map is {@code null}/empty, the path cannot be resolved, the resolved value is
     *         {@code null}, or the conversion itself answers {@code null} (a primitive numeric {@code targetType}
     *         such as {@code int.class} is converted as its wrapper, so {@code ""} yields {@code defaultValue})
     * @throws IllegalArgumentException if {@code defaultValue} or {@code targetType} is {@code null}, or if
     *         {@link N#convert(Object, Class) N.convert(Object, Class)} rejects the resolved value - for example a
     *         self-referencing container, or a registered converter whose result is not a {@code targetType}.
     * @throws NumberFormatException if a resolved {@code String} value is converted to a numeric {@code targetType} but is
     *         not a valid number of that type.
     * @throws ArithmeticException if a resolved {@code Number} value, or a numeric {@code String}, is converted to an integral
     *         {@code targetType} whose range it overflows.
     * @see #getByPath(Map, String)
     * @see #getByPathIfExists(Map, String)
     * @see #getByPathAs(Map, String, Class)
     * @see #getAsOrDefaultIfAbsent(Map, Object, Object, Class)
     */
    public static <T> T getByPathAsOrDefaultIfAbsent(final Map<String, ?> map, final String path, final T defaultValue, final Class<? extends T> targetType)
            throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        N.checkArgNotNull(defaultValue, cs.defaultValue); // NOSONAR
        N.checkArgNotNull(targetType, cs.targetType); // NOSONAR

        final Object val = resolveByPath(map, path, targetType);

        if (val == NONE || val == null) {
            return defaultValue;
        } else {
            return (T) val;
        }
    }

    /**
     * Shared resolver behind every {@code getByPath*} method.
     *
     * <p>Returns the private {@link #NONE} sentinel when the path cannot be resolved, and the resolved
     * value - possibly {@code null}, converted to {@code targetType} when one is given - otherwise. The
     * distinction matters: {@code getByPathIfExists} must observe a resolved {@code null} as "present",
     * while the null-as-absent callers collapse both into their own default.</p>
     *
     * <p>{@code NONE} rather than the caller's own default value: a caller default is an ordinary object
     * that a map is free to actually contain, so using it as the not-found marker forced every return
     * site to re-check {@code containsKey} to tell "found it, and it happens to be that instance" from
     * "not found". {@code NONE} is private and unreachable from outside, so the check is unnecessary.</p>
     */
    private static Object resolveByPath(final Map<String, ?> map, final String path, final Class<?> targetType) {
        if (N.isEmpty(map)) {
            return NONE;
        } else if (N.isEmpty(path)) {
            // A null/empty path is not a traversal - it is looked up directly as a single key.
            final Object ret = getOrDefaultByPresence(map, path);

            return ret == NONE ? NONE : convertIfNecessary(ret, targetType);
        }

        final int pathLen = path.length();
        Map<?, ?> current = map;
        int start = 0;

        while (start < pathLen && path.charAt(start) == '.') {
            start++;
        }

        while (start < pathLen) {
            final int dot = path.indexOf('.', start);
            final int end = dot < 0 ? pathLen : dot;
            int next = end;

            while (next < pathLen && path.charAt(next) == '.') {
                next++;
            }

            // Only a segment with both brackets reserves index syntax. A key like "a]" is literal.
            final int open = path.charAt(end - 1) == ']' ? path.indexOf('[', start, end) : -1;
            final Object value;

            if (open >= 0) {
                value = resolveIndexedSegment(current, path, start, open, end);
            } else {
                final String key = path.substring(start, end);
                value = next == pathLen ? getOrDefaultByPresence(current, key) : getIfKeySupported(current, key);
            }

            if (next == pathLen) {
                return value == NONE ? NONE : convertIfNecessary(value, targetType);
            }

            if (!(value instanceof Map<?, ?> nested) || nested.isEmpty()) {
                return NONE;
            }

            current = nested;
            start = next;
        }

        return NONE; // The path consists entirely of separators.
    }

    private static Object resolveIndexedSegment(final Map<?, ?> map, final String path, final int start, final int open, final int end) {
        // The segment ends in ']', so a closing bracket always exists at or before end - 1.
        final int close = path.indexOf(']', open + 1);
        final int first = parseIndex(path, open + 1, close);

        if (first < 0) {
            return NONE;
        }

        // Validate all groups before the first lookup. Even get() can reorder an access-ordered map.
        // Re-read extra groups on descent so the common single-index case needs no index array.
        for (int pos = close + 1; pos < end;) {
            if (path.charAt(pos) != '[') {
                return NONE;
            }

            final int last = path.indexOf(']', pos + 1);

            if (parseIndex(path, pos + 1, last) < 0) {
                return NONE;
            }

            pos = last + 1;
        }

        final Object container = getIfKeySupported(map, path.substring(start, open));

        if (!(container instanceof Collection<?> collection)) {
            return NONE;
        }

        Object value = getIndexedElement(collection, first);

        for (int pos = close + 1; pos < end;) {
            if (!(value instanceof Collection<?> nested)) {
                return NONE;
            }

            final int last = path.indexOf(']', pos + 1);
            value = getIndexedElement(nested, parseIndex(path, pos + 1, last));
            pos = last + 1;
        }

        return value;
    }

    // Index syntax accepts ASCII digits only. Reject overflow as a missing path without constructing
    // an exception, allowing arbitrarily many leading zeroes.
    private static int parseIndex(final String path, final int start, final int end) {
        if (start == end) {
            return -1;
        }

        int index = 0;

        for (int i = start; i < end; i++) {
            final int digit = path.charAt(i) - '0';

            if (digit < 0 || digit > 9 || index > (Integer.MAX_VALUE - digit) / 10) {
                return -1;
            }

            index = index * 10 + digit;
        }

        return index;
    }

    private static Object getIndexedElement(final Collection<?> values, final int index) {
        final Collection<?> collection = N.occurrenceSource(values);
        // size() saturates at Integer.MAX_VALUE. At that boundary only a lookup can decide.
        // Skip the size scan altogether for multisets whose iterators advance by whole runs.
        if ((index > 0 || collection instanceof List<?>) && !(collection instanceof Multiset<?>)) {
            final int size = collection.size();

            if (index >= size && size < Integer.MAX_VALUE) {
                return NONE;
            }
        }

        if (collection instanceof List<?> list) {
            try {
                return list.get(index);
            } catch (final IndexOutOfBoundsException e) {
                return NONE;
            }
        }

        final Iterator<?> iter = InternalUtil.occurrenceIteratorFrom(collection, index);
        return iter.hasNext() ? iter.next() : NONE;
    }

    /**
     * Returns the value {@code key} maps to, or {@link #NONE} if the map does not contain {@code key}.
     * A key present with a {@code null} value answers {@code null}, not {@code NONE}. A key the map
     * rejects outright also answers {@code NONE}; see {@link #getIfKeySupported(Map, Object)}. Shared by the
     * {@code getByPath*} resolver and by {@code containsEntry}/{@code removeEntry}.
     */
    private static Object getOrDefaultByPresence(final Map<?, ?> map, final Object key) {
        try {
            final Object val = map.get(key);

            return val == null && !map.containsKey(key) ? NONE : val;
        } catch (final ClassCastException | NullPointerException e) {
            // See getIfKeySupported: a key the map cannot hold is a key it does not contain.
            return NONE;
        }
    }

    /**
     * Returns {@code map.get(key)}, or {@link #NONE} if the map rejects {@code key} with a
     * {@link ClassCastException} or {@link NullPointerException}.
     *
     * <p>Path segments are always {@code String}s (and a {@code null} path is looked up as the {@code null}
     * key), but a traversed map may be keyed by another type ({@code TreeMap<Integer, ?>} throws
     * {@code ClassCastException} for a {@code String}) or refuse {@code null} ({@code ConcurrentHashMap} and a
     * natural-order {@code TreeMap} throw {@code NullPointerException}). The {@link Map} contract permits both
     * exceptions for a key the map cannot hold, and such a map can never contain the key, so the path is
     * unresolvable - the documented {@code null}/{@code Nullable.empty()} answer - rather than an error
     * escaping from a lookup that is meant to be safe.</p>
     */
    private static Object getIfKeySupported(final Map<?, ?> map, final Object key) {
        try {
            return map.get(key);
        } catch (final ClassCastException | NullPointerException e) {
            return NONE;
        }
    }

    private static Object convertIfNecessary(final Object value, final Class<?> targetType) {
        if (value == null || targetType == null) {
            return value;
        }

        // See wrapNumericPrimitive: int.class must not turn "" into a fabricated 0.
        final Class<?> convType = wrapNumericPrimitive(targetType);

        return isInstanceOfConvertedType(convType, value) ? value : N.convert(value, convType);
    }

    private static boolean isInstanceOfConvertedType(final Class<?> convType, final Object value) {
        return convType.isAssignableFrom(value.getClass()) || (convType == boolean.class && value instanceof Boolean)
                || (convType == char.class && value instanceof Character);
    }

    /**
     * Maps a primitive <em>numeric</em> conversion target to its wrapper class and returns every other class
     * unchanged.
     *
     * <p>{@link N#convert(Object, Class)} answers {@code null} for empty text to a numeric wrapper, which these
     * accessors report as absent, but the primitive default ({@code 0}) to the primitive class - so
     * {@code getAs(map, key, int.class)} reported {@code ""} as a parsed {@code 0} while
     * {@code getAs(map, key, Integer.class)} and {@code getAsInt} reported it absent. Converting to the wrapper
     * gives the same value for every non-empty input. {@code char.class} and {@code boolean.class} are left
     * alone: for them {@code ""} is documented as present ({@code U+0000}, {@code false}). The
     * {@code isPrimitive()} guard matters: {@link ClassUtil#wrap(Class)} also maps {@code int[].class} to
     * {@code Integer[].class}, which would break an array target.</p>
     */
    private static Class<?> wrapNumericPrimitive(final Class<?> targetClass) {
        return targetClass.isPrimitive() && targetClass != boolean.class && targetClass != char.class && targetClass != void.class ? ClassUtil.wrap(targetClass)
                : targetClass;
    }

    /**
     * Returns the value associated with the specified key, or {@code defaultValue} if the key is
     * considered <em>absent</em>.
     *
     * <p>A key is treated as absent if:</p>
     * <ul>
     *   <li>the map is {@code null} or empty, or</li>
     *   <li>the map does not contain the key, or</li>
     *   <li>the value mapped to the key is {@code null}</li>
     * </ul>
     *
     * <p>This method therefore differs from {@link Map#getOrDefault(Object, Object)} in that
     * a {@code null} value is treated the same as a missing key.</p>
     *
     * <p><b>Contrast with {@link #getIfExists(Map, Object)}:</b><br>
     * This method treats a {@code null} value the same as a missing key (null-as-absent semantics).
     * {@code getIfExists} <em>preserves</em> {@code null} - a key mapped to {@code null} is considered present
     * and returns {@code Nullable.of(null)}.
     * Choose this method when {@code null} has no special meaning and you just need a fallback value.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> map = new HashMap<>();
     * map.put("key1", "value1");
     * map.put("key2", null);
     *
     * Maps.getOrDefaultIfAbsent(map, "key1", "default");  // returns "value1"
     * Maps.getOrDefaultIfAbsent(map, "key2", "default");  // returns "default" (null treated as absent)
     * Maps.getOrDefaultIfAbsent(map, "key3", "default");  // returns "default"
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param map the map from which to retrieve the value; may be {@code null} or empty
     * @param key the key whose associated value is to be returned
     * @param defaultValue the value to return if the key is absent; must not be {@code null}
     * @return the value mapped to {@code key}, or {@code defaultValue} if the key is absent
     * @throws IllegalArgumentException if {@code defaultValue} is {@code null}.
     * @see #getIfExists(Map, Object)
     * @see #getAsOrDefaultIfAbsent(Map, Object, Object, Class)
     */
    // @ai-ignore getOrDefaultIfAbsent variants - null-treating-as-absent retrieval with default values/suppliers and nested map support. Do not suggest consolidation.
    public static <K, V> V getOrDefaultIfAbsent(final Map<K, ? extends V> map, final K key, final V defaultValue) throws IllegalArgumentException {
        N.checkArgNotNull(defaultValue, cs.defaultValue);

        final V val = N.isEmpty(map) ? null : map.get(key);
        return val == null ? defaultValue : val;
    }

    /**
     * Returns the value from a two-level nested map structure, or {@code defaultValue} if the value
     * is considered <em>absent</em>.
     *
     * <p>The lookup proceeds as follows:</p>
     * <ol>
     *   <li>Retrieve the inner map associated with {@code key}</li>
     *   <li>Retrieve the value associated with {@code k2} from the inner map</li>
     * </ol>
     *
     * <p>The value is considered absent if:</p>
     * <ul>
     *   <li>the outer map is {@code null} or empty, or</li>
     *   <li>no inner map is associated with {@code key}, or</li>
     *   <li>the inner map does not contain {@code k2}, or</li>
     *   <li>the mapped value is {@code null}</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Map<String, Integer>> nested = new HashMap<>();
     * nested.put("data", Collections.singletonMap("count", 5));
     *
     * Maps.getOrDefaultIfAbsent(nested, "data", "count", 0);     // returns 5
     * Maps.getOrDefaultIfAbsent(nested, "data", "missing", 0);   // returns 0
     * Maps.getOrDefaultIfAbsent(nested, "missing", "count", 0);  // returns 0
     * }</pre>
     *
     * @param <K> the outer map key type
     * @param <K2> the inner map key type
     * @param <V2> the value type
     * @param map the outer map; may be {@code null} or empty
     * @param key the key used to retrieve the inner map
     * @param k2 the key used to retrieve the value from the inner map
     * @param defaultValue the value to return if the lookup result is absent; must not be {@code null}
     * @return the resolved value, or {@code defaultValue} if absent
     * @throws IllegalArgumentException if {@code defaultValue} is {@code null}.
     * @see #getIfExists(Map, Object, Object)
     */
    public static <K, K2, V2> V2 getOrDefaultIfAbsent(final Map<K, ? extends Map<? extends K2, ? extends V2>> map, final K key, final K2 k2,
            final V2 defaultValue) throws IllegalArgumentException {
        N.checkArgNotNull(defaultValue, cs.defaultValue);

        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final Map<? extends K2, ? extends V2> m2 = map.get(key);

        if (N.notEmpty(m2)) {
            final V2 v2 = m2.get(k2);

            if (v2 != null) {
                return v2;
            }
        }

        return defaultValue;
    }

    /**
     * Returns the value associated with the specified key, or a value supplied by
     * {@code defaultValueSupplier} if the key is considered <em>absent</em>.
     *
     * <p>A key is treated as absent if the map is {@code null} or empty, the key is not present,
     * or the associated value is {@code null}.</p>
     *
     * <p>The supplier is invoked <strong>only</strong> when the key is absent and its result
     * must not be {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> map = new HashMap<>();
     * map.put("key1", "value1");
     * map.put("key2", null);
     *
     * Maps.getOrDefaultIfAbsent(map, "key1", () -> "default");                         // returns "value1"
     * Maps.getOrDefaultIfAbsent(map, "key2", () -> "default");                         // returns "default" (null treated as absent)
     * Maps.getOrDefaultIfAbsent(map, "key3", () -> "default");                         // returns "default" (key missing)
     * Maps.getOrDefaultIfAbsent((Map<String, String>) null, "key1", () -> "default");  // returns "default" (null map)
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param map the map from which to retrieve the value; may be {@code null} or empty
     * @param key the key whose associated value is to be returned
     * @param defaultValueSupplier supplies the value to return if the key is absent
     * @return the mapped value, or the value supplied by {@code defaultValueSupplier} if absent
     * @throws IllegalArgumentException if {@code defaultValueSupplier} is {@code null}.
     * @throws NullPointerException if {@code defaultValueSupplier} returns {@code null}.
     */
    public static <K, V> V getOrDefaultIfAbsent(final Map<K, ? extends V> map, final K key, final Supplier<? extends V> defaultValueSupplier)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(defaultValueSupplier, cs.defaultValueSupplier);

        if (N.isEmpty(map)) {
            return N.requireNonNull(defaultValueSupplier.get(), "defaultValueSupplier returned null");
        }

        final V val = map.get(key);

        if (val == null) {
            return N.requireNonNull(defaultValueSupplier.get(), "defaultValueSupplier returned null");
        } else {
            return val;
        }
    }

    /**
     * Returns the List value to which the specified key is mapped, or an empty <b>immutable</b> List if the key is absent.
     * A key is considered absent if the map is empty, contains no mapping for the key, or the mapped value is {@code null}.
     *
     * <p><b>Important:</b> The empty List returned when the key is absent is <em>immutable</em> (via {@link N#emptyList() N.emptyList}).
     * Adding an element throws {@link UnsupportedOperationException}. Removing an absent element may simply return {@code false}.
     * If you need a mutable list, use {@link #getOrPutListIfAbsent(Map, Object)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, List<String>> map = new HashMap<>();
     * map.put("fruits", Arrays.asList("apple", "banana"));
     * map.put("empty", null);
     *
     * List<String> result1 = Maps.getOrEmptyListIfAbsent(map, "fruits");   // returns [apple, banana]
     * List<String> result2 = Maps.getOrEmptyListIfAbsent(map, "empty");    // returns immutable empty list
     * List<String> result3 = Maps.getOrEmptyListIfAbsent(map, "missing");  // returns immutable empty list
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <E> the type of elements in the list.
     * @param map the map from which to retrieve the value; may be {@code null} or empty.
     * @param key the key whose associated value is to be returned.
     * @return the List value mapped by the key, or an empty <b>immutable</b> List if the key is absent.
     * @see N#emptyList() N.emptyList()
     * @see #getOrPutListIfAbsent(Map, Object)
     */
    // @ai-ignore getOrEmpty*IfAbsent variants - return empty immutable collection (List/Set/Map) when key is absent. Do not suggest consolidation.
    public static <K, E> List<E> getOrEmptyListIfAbsent(final Map<K, ? extends List<E>> map, final K key) {
        if (N.isEmpty(map)) {
            return N.emptyList();
        }

        final List<E> val = map.get(key);

        if (val == null) {
            return N.emptyList();
        }

        return val;
    }

    /**
     * Returns the Set value to which the specified key is mapped, or an empty <b>immutable</b> Set if the key is absent.
     * A key is considered absent if the map is empty, contains no mapping for the key, or the mapped value is {@code null}.
     *
     * <p><b>Important:</b> The empty Set returned when the key is absent is <em>immutable</em> (via {@link N#emptySet() N.emptySet}).
     * Adding an element throws {@link UnsupportedOperationException}. Removing an absent element may simply return {@code false}.
     * If you need a mutable set, use {@link #getOrPutSetIfAbsent(Map, Object)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Set<Integer>> map = new HashMap<>();
     * map.put("primes", new LinkedHashSet<>(Arrays.asList(2, 3, 5, 7)));
     * map.put("empty", null);
     *
     * Set<Integer> result1 = Maps.getOrEmptySetIfAbsent(map, "primes");   // returns [2, 3, 5, 7]
     * Set<Integer> result2 = Maps.getOrEmptySetIfAbsent(map, "empty");    // returns immutable empty set
     * Set<Integer> result3 = Maps.getOrEmptySetIfAbsent(map, "missing");  // returns immutable empty set
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <E> the type of elements in the set.
     * @param map the map from which to retrieve the value; may be {@code null} or empty.
     * @param key the key whose associated value is to be returned.
     * @return the Set value mapped by the key, or an empty <b>immutable</b> Set if the key is absent.
     * @see N#emptySet() N.emptySet()
     * @see #getOrPutSetIfAbsent(Map, Object)
     */
    public static <K, E> Set<E> getOrEmptySetIfAbsent(final Map<K, ? extends Set<E>> map, final K key) {
        if (N.isEmpty(map)) {
            return N.emptySet();
        }

        final Set<E> val = map.get(key);

        if (val == null) {
            return N.emptySet();
        }

        return val;
    }

    /**
     * Returns the Map value to which the specified key is mapped, or an empty <b>immutable</b> Map if the key is absent.
     * A key is considered absent if the map is empty, contains no mapping for the key, or the mapped value is {@code null}.
     *
     * <p><b>Important:</b> The empty Map returned when the key is absent is <em>immutable</em> (via {@link N#emptyMap() N.emptyMap}).
     * Adding a mapping throws {@link UnsupportedOperationException}. Removing an absent key may simply return {@code null}.
     * If you need a mutable map, use {@link #getOrPutMapIfAbsent(Map, Object)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Map<String, Integer>> map = new HashMap<>();
     * Map<String, Integer> innerMap = new HashMap<>();
     * innerMap.put("a", 1);
     * innerMap.put("b", 2);
     * map.put("data", innerMap);
     * map.put("empty", null);
     *
     * Map<String, Integer> result1 = Maps.getOrEmptyMapIfAbsent(map, "data");     // returns {a=1, b=2}
     * Map<String, Integer> result2 = Maps.getOrEmptyMapIfAbsent(map, "empty");    // returns immutable empty map
     * Map<String, Integer> result3 = Maps.getOrEmptyMapIfAbsent(map, "missing");  // returns immutable empty map
     * }</pre>
     *
     * @param <K> the type of keys maintained by the outer map.
     * @param <KK> the type of keys maintained by the inner map.
     * @param <VV> the type of values maintained by the inner map.
     * @param map the map from which to retrieve the value; may be {@code null} or empty.
     * @param key the key whose associated value is to be returned.
     * @return the Map value mapped by the key, or an empty <b>immutable</b> Map if the key is absent.
     * @see N#emptyMap() N.emptyMap()
     * @see #getOrPutMapIfAbsent(Map, Object)
     */
    public static <K, KK, VV> Map<KK, VV> getOrEmptyMapIfAbsent(final Map<K, ? extends Map<KK, VV>> map, final K key) {
        if (N.isEmpty(map)) {
            return N.emptyMap();
        }

        final Map<KK, VV> val = map.get(key);

        if (val == null) {
            return N.emptyMap();
        }

        return val;
    }

    /**
     * Returns the value associated with the specified {@code key} if it exists and is not {@code null} in the specified {@code map},
     * otherwise puts a new value obtained from {@code defaultValueSupplier} and returns it.
     *
     * <p>Here, absent means the key is missing from the specified map or maps to {@code null}.
     * The supplier is invoked exactly once per call when the key is absent.</p>
     *
     * <p><b>Note:</b> The supplier must return a non-{@code null} value. If it returns {@code null},
     * a {@link NullPointerException} is thrown and the map is left unchanged - consistent with
     * {@link #getOrDefaultIfAbsent(Map, Object, Supplier)}. This guarantees that both the value
     * stored in the map and the value returned are never {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, List<String>> map = new HashMap<>();
     *
     * List<String> list1 = Maps.getOrPutIfAbsent(map, "key1", () -> new ArrayList<>());
     * list1.add("value1");
     * // map now contains: {"key1"=["value1"]}
     *
     * // list2 is the same instance as list1, supplier not called
     * List<String> list2 = Maps.getOrPutIfAbsent(map, "key1", () -> new ArrayList<>());
     *
     * map.put("key2", null);
     * List<String> list3 = Maps.getOrPutIfAbsent(map, "key2", () -> new ArrayList<>());
     * // New list created because value was null
     * }</pre>
     *
     * @param <K> the key type.
     * @param <V> the value type.
     * @param map the map to check and possibly update; must not be {@code null}.
     * @param key the key to check for, may be {@code null}.
     * @param defaultValueSupplier the supplier to provide a value when the key is absent; must not be
     *        {@code null} and must not return {@code null}.
     * @return the existing non-{@code null} value associated with the specified key, or the
     *         non-{@code null} value newly created by {@code defaultValueSupplier} (now stored in the
     *         map) if the key was absent.
     * @throws IllegalArgumentException if {@code map} or {@code defaultValueSupplier} is {@code null}.
     * @throws NullPointerException if {@code defaultValueSupplier} returns {@code null}.
     */
    // @ai-ignore getOrPut*IfAbsent variants - get-or-create pattern that inserts a new collection (List/Set/LinkedHashSet/Map/LinkedHashMap) when key is absent. Do not suggest consolidation.
    public static <K, V> V getOrPutIfAbsent(final Map<K, V> map, final K key, final Supplier<? extends V> defaultValueSupplier)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(map, cs.map);
        N.checkArgNotNull(defaultValueSupplier, cs.defaultValueSupplier);

        V val = map.get(key);

        if (val == null) {
            val = N.requireNonNull(defaultValueSupplier.get(), "defaultValueSupplier returned null");
            map.put(key, val);
        }

        return val;
    }

    /**
     * Returns the value associated with the specified {@code key} if it exists and is not {@code null} in the specified {@code map},
     * otherwise puts a new {@code List} and returns it.
     *
     * <p>Here, absent means the key is missing from the specified map or maps to {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, List<Integer>> map = new HashMap<>();
     *
     * List<Integer> list1 = Maps.getOrPutListIfAbsent(map, "numbers");
     * list1.add(1);
     * list1.add(2);
     * // map now contains: {"numbers"=[1, 2]}
     *
     * List<Integer> list2 = Maps.getOrPutListIfAbsent(map, "numbers");
     * // list2 is the same instance as list1
     * // list2 contains [1, 2]
     * }</pre>
     *
     * @param <K> the key type.
     * @param <E> the element type of the list.
     * @param map the map to check and possibly update; must not be {@code null}.
     * @param key the key to check for, may be {@code null}.
     * @return the value associated with the specified key, or a new {@code ArrayList} if the key is absent.
     * @throws IllegalArgumentException if {@code map} is {@code null}.
     */
    public static <K, E> List<E> getOrPutListIfAbsent(final Map<K, List<E>> map, final K key) throws IllegalArgumentException {
        return getOrPutIfAbsent(map, key, ArrayList::new);
    }

    /**
     * Returns the value associated with the specified {@code key} if it exists and is not {@code null} in the specified {@code map},
     * otherwise puts a new {@code Set} and returns it.
     *
     * <p>Here, absent means the key is missing from the specified map or maps to {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Set<String>> map = new HashMap<>();
     *
     * Set<String> set1 = Maps.getOrPutSetIfAbsent(map, "tags");
     * set1.add("java");
     * set1.add("spring");
     * map.get("tags").equals(Set.of("java", "spring"));  // true
     *
     * Set<String> set2 = Maps.getOrPutSetIfAbsent(map, "tags");
     * // set2 is the same instance as set1
     * }</pre>
     *
     * @param <K> the key type.
     * @param <E> the element type of the set.
     * @param map the map to check and possibly update; must not be {@code null}.
     * @param key the key to check for, may be {@code null}.
     * @return the value associated with the specified key, or a new {@code HashSet} if the key is absent.
     * @throws IllegalArgumentException if {@code map} is {@code null}.
     */
    public static <K, E> Set<E> getOrPutSetIfAbsent(final Map<K, Set<E>> map, final K key) throws IllegalArgumentException {
        return getOrPutIfAbsent(map, key, HashSet::new);
    }

    /**
     * Returns the value associated with the specified {@code key} if it exists and is not {@code null} in the specified {@code map},
     * otherwise puts a new {@code LinkedHashSet} and returns it.
     *
     * <p>Here, absent means the key is missing from the specified map or maps to {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Set<String>> map = new HashMap<>();
     *
     * Set<String> set = Maps.getOrPutLinkedHashSetIfAbsent(map, "orderedTags");
     * set.add("first");
     * set.add("second");
     * set.add("third");
     * // map now contains: {"orderedTags"=["first", "second", "third"]} (order preserved)
     * }</pre>
     *
     * @param <K> the key type.
     * @param <E> the element type of the set.
     * @param map the map to check and possibly update; must not be {@code null}.
     * @param key the key to check for, may be {@code null}.
     * @return the value associated with the specified key, or a new {@code LinkedHashSet} if the key is absent.
     * @throws IllegalArgumentException if {@code map} is {@code null}.
     */
    public static <K, E> Set<E> getOrPutLinkedHashSetIfAbsent(final Map<K, Set<E>> map, final K key) throws IllegalArgumentException {
        return getOrPutIfAbsent(map, key, LinkedHashSet::new);
    }

    /**
     * Returns the value associated with the specified {@code key} if it exists and is not {@code null} in the specified {@code map},
     * otherwise puts a new {@code Map} and returns it.
     *
     * <p>Here, absent means the key is missing from the specified map or maps to {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Map<String, Integer>> map = new HashMap<>();
     *
     * Map<String, Integer> innerMap = Maps.getOrPutMapIfAbsent(map, "scores");
     * innerMap.put("math", 95);
     * innerMap.put("english", 88);
     * map.get("scores").equals(Map.of("math", 95, "english", 88));  // true
     *
     * Map<String, Integer> sameMap = Maps.getOrPutMapIfAbsent(map, "scores");
     * // sameMap is the same instance as innerMap
     * }</pre>
     *
     * @param <K> the key type.
     * @param <KK> the key type of the value map.
     * @param <VV> the value type of the value map.
     * @param map the map to check and possibly update; must not be {@code null}.
     * @param key the key to check for, may be {@code null}.
     * @return the value associated with the specified key, or a new {@code HashMap} if the key is absent.
     * @throws IllegalArgumentException if {@code map} is {@code null}.
     */
    public static <K, KK, VV> Map<KK, VV> getOrPutMapIfAbsent(final Map<K, Map<KK, VV>> map, final K key) throws IllegalArgumentException {
        return getOrPutIfAbsent(map, key, HashMap::new);
    }

    /**
     * Returns the value associated with the specified {@code key} if it exists and is not {@code null} in the specified {@code map},
     * otherwise puts a new {@code LinkedHashMap} and returns it.
     *
     * <p>Here, absent means the key is missing from the specified map or maps to {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Map<String, String>> map = new HashMap<>();
     *
     * Map<String, String> innerMap = Maps.getOrPutLinkedHashMapIfAbsent(map, "config");
     * innerMap.put("first", "1");
     * innerMap.put("second", "2");
     * innerMap.put("third", "3");
     * // map now contains: {"config"={"first"="1", "second"="2", "third"="3"}} (order preserved)
     * }</pre>
     *
     * @param <K> the key type.
     * @param <KK> the key type of the value map.
     * @param <VV> the value type of the value map.
     * @param map the map to check and possibly update; must not be {@code null}.
     * @param key the key to check for, may be {@code null}.
     * @return the value associated with the specified key, or a new {@code LinkedHashMap} if the key is absent.
     * @throws IllegalArgumentException if {@code map} is {@code null}.
     */
    public static <K, KK, VV> Map<KK, VV> getOrPutLinkedHashMapIfAbsent(final Map<K, Map<KK, VV>> map, final K key) throws IllegalArgumentException {
        return getOrPutIfAbsent(map, key, LinkedHashMap::new);
    }

    /**
     * Returns the mapped boolean value wrapped in {@code OptionalBoolean}.
     * Returns {@code OptionalBoolean.empty()} if the map is {@code null}/empty, the key is absent,
     * or the mapped value is {@code null} or converts to {@code null}. Non-{@code null} values that are not {@link Boolean}
     * are converted with {@link N#convert(Object, Class) N.convert(Object, Class)}, the same conversion used by
     * {@link #getAs(Map, Object, Class)}: an {@code Integer}, {@code Short} or {@code Byte} is read by its value -
     * {@code 1} is {@code true}, {@code 0} and {@code -1} are {@code false}, and any other value ({@code 2}) is rejected
     * with an {@code IllegalArgumentException}; a {@link Number} of any other class ({@code 1L}, {@code 1.0},
     * {@code BigDecimal}) is rejected whatever its value; and anything else is read from its string form.
     *
     * <p><b>Exactly which strings are accepted:</b> {@code "1"}, {@code "y"}, {@code "Y"} and {@code "true"} (any
     * case) are {@code true}; {@code "0"}, {@code "-1"}, {@code "n"}, {@code "N"} and {@code "false"} (any case) are
     * {@code false}. Each may be surrounded by padding (Unicode whitespace or any character {@code <= ' '}), which is
     * stripped first; interior padding is not stripped. An empty string, or one consisting only of whitespace, is
     * {@code false}. <em>Every</em> other string is rejected with an {@code IllegalArgumentException} - including
     * numeric text such as {@code "2"} or {@code "1.0"} (text is never parsed as a number), spellings a reader may
     * expect to be accepted, such as {@code "T"}, {@code "yes"} and {@code "on"}, {@code "tr ue"}, and the string form
     * of an arbitrary object. A {@link Character} value is treated as a one-character string.</p>
     *
     * <p><b>Note:</b> {@link #getAs(Map, Object, Class)} with {@code Boolean.class} performs the very same conversion,
     * so both reject {@code "junk"} rather than reading it as {@code false}. Conversion failures from custom converters
     * or unsupported input structures propagate too.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("flag1", true);
     * map.put("flag2", "false");
     * map.put("flag3", null);
     *
     * OptionalBoolean result1 = Maps.getAsBoolean(map, "flag1");  // returns OptionalBoolean.of(true)
     * OptionalBoolean result2 = Maps.getAsBoolean(map, "flag2");  // returns OptionalBoolean.of(false)
     * OptionalBoolean result3 = Maps.getAsBoolean(map, "flag3");  // returns OptionalBoolean.empty()
     * OptionalBoolean result4 = Maps.getAsBoolean(map, "flag4");  // returns OptionalBoolean.empty()
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @return an {@code OptionalBoolean} containing the boolean value, or empty if the map is
     *         {@code null}/empty, the key is absent, or the value is {@code null} or converts to {@code null}.
     * @throws IllegalArgumentException if a non-{@code Boolean} value is rejected by
     *         {@link N#convert(Object, Class) N.convert(Object, Class)} - notably an {@code Integer}, {@code Short} or {@code Byte} other than
     *         {@code -1}, {@code 0} or {@code 1}, a {@code Number} of any other class, text that is none of the accepted
     *         strings, a self-referencing container, or a registered converter whose result is not a {@code Boolean}.
     */
    // @ai-ignore getAs* type-conversion variants - retrieve map values with automatic type conversion for each primitive type (boolean/char/byte/short/int/long/float/double/String) plus generic typed access. Each pair provides Optional and OrDefaultIfAbsent forms. Do not suggest consolidation.
    public static <K> OptionalBoolean getAsBoolean(final Map<K, ?> map, final K key) throws IllegalArgumentException {
        if (N.isEmpty(map)) {
            return OptionalBoolean.empty();
        }

        final Object val = map.get(key);

        if (val == null) {
            return OptionalBoolean.empty();
        } else if (val instanceof Boolean) {
            return OptionalBoolean.of((Boolean) val);
        } else {
            // Route non-Boolean values through the same conversion as getAs(map, key, Boolean.class).
            // Boolean.parseBoolean answers false for 1, "1" and 'Y', which contradicted the typed accessor
            // for the very values (numeric/String flags) this method exists to read.
            final Boolean b = N.convert(val, Boolean.class);
            // Keep the null check: the conversion can map a non-null value to null, and OptionalBoolean.of(null) would NPE.
            return b == null ? OptionalBoolean.empty() : OptionalBoolean.of(b);
        }
    }

    /**
     * Returns the mapped boolean value, or {@code defaultValue} if the map is {@code null}/empty,
     * the key is absent, or the mapped value is {@code null} or converts to {@code null}.
     * Non-{@code null} values that are not {@link Boolean} are converted with {@link N#convert(Object, Class) N.convert(Object, Class)},
     * the same conversion used by {@link #getAs(Map, Object, Class)}, with exactly the rules spelled out on
     * {@link #getAsBoolean(Map, Object)}: an {@code Integer}, {@code Short} or {@code Byte} is {@code true} when it is
     * {@code 1}, {@code false} when it is {@code 0} or {@code -1}, and rejected otherwise ({@code 2}); a {@link Number} of
     * any other class ({@code 1L}, {@code 1.0}) is rejected; any other value is read
     * from its string form, stripped of surrounding padding - {@code "1"}, {@code "y"}, {@code "Y"} and {@code "true"}
     * (any case) are {@code true}, {@code "0"}, {@code "-1"}, {@code "n"}, {@code "N"} and {@code "false"} (any case)
     * are {@code false}, blank text is {@code false}, and any other text ({@code "yes"}, {@code "2"}) is rejected.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("enabled", true);
     * map.put("disabled", "false");
     *
     * boolean result1 = Maps.getAsBooleanOrDefaultIfAbsent(map, "enabled", false);  // returns true
     * boolean result2 = Maps.getAsBooleanOrDefaultIfAbsent(map, "disabled", true);  // returns false
     * boolean result3 = Maps.getAsBooleanOrDefaultIfAbsent(map, "missing", true);   // returns true (default)
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param defaultValue the value to return if the map is {@code null}/empty, the key is absent, or the value is {@code null} or converts to {@code null}
     * @return the mapped boolean value, or {@code defaultValue} if the map is {@code null}/empty, the key is absent,
     *         or the value is {@code null} or converts to {@code null}
     * @throws IllegalArgumentException if a non-{@code Boolean} value is rejected by
     *         {@link N#convert(Object, Class) N.convert(Object, Class)} - notably an {@code Integer}, {@code Short} or {@code Byte} other than
     *         {@code -1}, {@code 0} or {@code 1}, a {@code Number} of any other class, text that is none of the accepted
     *         strings, a self-referencing container, or a registered converter whose result is not a {@code Boolean}.
     */
    public static <K> boolean getAsBooleanOrDefaultIfAbsent(final Map<K, ?> map, final K key, final boolean defaultValue) throws IllegalArgumentException {
        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final Object val = map.get(key);

        if (val == null) {
            return defaultValue;
        } else if (val instanceof Boolean) {
            return (Boolean) val;
        } else {
            // See getAsBoolean(Map, Object): same conversion as getAs(map, key, Boolean.class).
            final Boolean b = N.convert(val, Boolean.class);
            // Keep the null check: the conversion can map a non-null value to null, which would NPE on unboxing.
            return b == null ? defaultValue : b;
        }
    }

    /**
     * Returns the mapped character value wrapped in {@code OptionalChar}.
     * Returns {@code OptionalChar.empty()} if the map is {@code null}/empty, the key is absent,
     * or the mapped value is {@code null}.
     *
     * <p>A non-{@code null} value that is not a {@link Character} is converted by kind:</p>
     * <ul>
     *   <li>a {@link Number} is its UTF-16 code unit; a fractional value is first truncated toward zero,
     *       matching {@link #getAsInt(Map, Object)} and the other numeric accessors;</li>
     *   <li>anything else is converted from its string form: an empty string yields the null character
     *       {@code U+0000}, a single-character string yields that character (so {@code " "} is a space,
     *       not a parse failure), and a longer string is parsed as a numeric UTF-16 code-unit value with
     *       {@link Numbers#toLong(String)} - the same grammar the other {@code getAs*} accessors use, so
     *       {@code "0x41"} reads as {@code 'A'}.</li>
     * </ul>
     *
     * <p><b>Note:</b> the {@link Number} rule is why {@code 65} reads as {@code 'A'} rather than as the
     * digit {@code '6'} - a number names a code unit, not the text of one. The empty-string rule is a
     * deliberate exception to this class's "empty text is absent" convention, which the numeric accessors
     * follow.</p>
     *
     * <p><b>Differs from {@code getAs(map, key, Character.class)}</b>, which converts with
     * {@link N#convert(Object, Class) N.convert(Object, Class)}. That converter accepts, besides a single character, only a decimal code
     * unit with an optional sign ({@code "+65"} is {@code 'A'} in both). This method additionally accepts any
     * grammar {@link Numbers#toLong(String)} understands - {@code "0x41"} is {@code 'A'} here and a
     * {@link NumberFormatException} there - and truncates a fractional {@link Number}, so {@code 65.9} is
     * {@code 'A'} here and throws there. For an integral-valued {@code Number} within the {@code long} range
     * the two agree: both map it to the code unit ({@code 65}, {@code 65L} and {@code 65.0} are {@code 'A'})
     * and both reject a value outside {@code [0, 65535]} with an {@link IllegalArgumentException}; beyond the
     * {@code long} range, this method throws {@link ArithmeticException} while
     * {@code getAs(map, key, Character.class)} throws {@link NumberFormatException}. And an empty string is
     * {@code U+0000} here but {@link Optional#empty()} there.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("letter", 'A');
     * map.put("digit", "5");
     * map.put("empty", null);
     *
     * OptionalChar result1 = Maps.getAsChar(map, "letter");   // returns OptionalChar.of('A')
     * OptionalChar result2 = Maps.getAsChar(map, "digit");    // returns OptionalChar.of('5')
     * OptionalChar result3 = Maps.getAsChar(map, "empty");    // returns OptionalChar.empty()
     * OptionalChar result4 = Maps.getAsChar(map, "missing");  // returns OptionalChar.empty()
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @return an {@code OptionalChar} containing the character value, or empty if the map is
     *         {@code null}/empty, the key is absent, or the value is {@code null}.
     * @throws IllegalArgumentException if the value resolves to a code-unit value outside {@code [0, 65535]} -
     *         for a {@code Number} and for a multi-character {@code String} alike.
     * @throws NumberFormatException if the value is a multi-character {@code String} that cannot be parsed as a
     *         number at all. Note that a fractional spelling such as {@code "65.9"} is rejected here, while the
     *         {@code Number} {@code 65.9} is truncated - the same split the integral accessors have. The
     *         message names the value and this accessor's own contract; the parser's own message is kept as
     *         the {@linkplain Throwable#getCause() cause}.
     * @throws ArithmeticException if the value has no exact {@code long} value at all ({@code NaN}, an infinity,
     *         or a magnitude beyond {@code long}), whether it arrives as a {@code Number} or as a
     *         multi-character {@code String}. Its message reports the value as out of {@code char} range; the
     *         parser's {@code long} overflow is kept as the {@linkplain Throwable#getCause() cause}.
     */
    public static <K> OptionalChar getAsChar(final Map<K, ?> map, final K key) throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        if (N.isEmpty(map)) {
            return OptionalChar.empty();
        }

        final Object val = map.get(key);

        if (val == null) {
            return OptionalChar.empty();
        } else if (val instanceof Character) {
            return OptionalChar.of(((Character) val));
        } else if (val instanceof Number) {
            // A Number names the character's UTF-16 code unit, not the text of one. Routing numbers through
            // N.toString() made the mapping discontinuous, because parseChar() branches on string length:
            // 5 -> '5' (U+0035, since "5" is one char) and 9 -> '9', but 10 -> U+000A and 65 -> 'A'. It also
            // left 65.0 unparseable while 65 worked.
            return OptionalChar.of(toCodeUnit((Number) val));
        } else {
            final String str = val.toString();
            return str == null ? OptionalChar.empty() : OptionalChar.of(parseChar(str));
        }
    }

    /**
     * Returns the mapped character value, or {@code defaultValue} if the map is {@code null}/empty,
     * the key is absent, or the mapped value is {@code null}.
     *
     * <p>A non-{@code null} value that is not a {@link Character} is converted exactly as described by
     * {@link #getAsChar(Map, Object)}: a {@link Number} is its UTF-16 code unit (a fractional value first
     * truncated toward zero), and anything else is converted from its string form.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("grade", 'A');
     * map.put("initial", "J");
     *
     * char result1 = Maps.getAsCharOrDefaultIfAbsent(map, "grade", 'F');    // returns 'A'
     * char result2 = Maps.getAsCharOrDefaultIfAbsent(map, "initial", 'X');  // returns 'J'
     * char result3 = Maps.getAsCharOrDefaultIfAbsent(map, "missing", 'N');  // returns 'N' (default)
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param defaultValue the value to return if the map is {@code null}/empty, the key is absent, or the value is {@code null}
     * @return the mapped character value, or {@code defaultValue} if the map is {@code null}/empty, the key is absent,
     *         or the value is {@code null}
     * @throws IllegalArgumentException if the value resolves to a code-unit value outside {@code [0, 65535]} -
     *         for a {@code Number} and for a multi-character {@code String} alike.
     * @throws NumberFormatException if the value is a multi-character {@code String} that cannot be parsed as a
     *         number at all. Note that a fractional spelling such as {@code "65.9"} is rejected here, while the
     *         {@code Number} {@code 65.9} is truncated - the same split the integral accessors have. The
     *         message names the value and this accessor's own contract; the parser's own message is kept as
     *         the {@linkplain Throwable#getCause() cause}.
     * @throws ArithmeticException if the value has no exact {@code long} value at all ({@code NaN}, an infinity,
     *         or a magnitude beyond {@code long}), whether it arrives as a {@code Number} or as a
     *         multi-character {@code String}. Its message reports the value as out of {@code char} range; the
     *         parser's {@code long} overflow is kept as the {@linkplain Throwable#getCause() cause}.
     */
    public static <K> char getAsCharOrDefaultIfAbsent(final Map<K, ?> map, final K key, final char defaultValue)
            throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final Object val = map.get(key);

        if (val == null) {
            return defaultValue;
        } else if (val instanceof Character) {
            return (Character) val;
        } else if (val instanceof Number) {
            // See getAsChar(Map, Object): a Number is a code unit, not the text of one.
            return toCodeUnit((Number) val);
        } else {
            final String str = val.toString();
            return str == null ? defaultValue : parseChar(str);
        }
    }

    /**
     * Parses {@code str} as a {@code char}: empty/{@code null} yields {@code '\0'}; a single-character
     * string yields that character; a longer string is parsed as a numeric UTF-16 code-unit value.
     *
     * @throws NumberFormatException if a multi-character {@code str} is not a supported integral numeric spelling
     * @throws ArithmeticException if its numeric value cannot be represented as a long
     * @throws IllegalArgumentException if the parsed value is outside the UTF-16 code-unit range 0 through 65535
     */
    private static char parseChar(final String str) throws NumberFormatException, ArithmeticException, IllegalArgumentException {
        if (Strings.isEmpty(str)) {
            return 0;
        } else if (str.length() == 1) {
            return str.charAt(0);
        } else {
            // Numbers.toLong, not Integer.parseInt: every other getAs* accessor in this class parses through
            // the Numbers family, so Integer.parseInt left this one method with its own, narrower grammar
            // ("0x41" threw here while Numbers.toInt("0x41") is 65) and made it report an out-of-range value
            // as a NumberFormatException, while the very same value arriving as a Number produced an
            // IllegalArgumentException from toCodeUnit. One parser now serves both paths.
            final long value;

            try {
                value = Numbers.toLong(str);
            } catch (final NumberFormatException e) {
                // Numbers.toLong names `long` in its message, which is an implementation detail of this
                // accessor: a caller of getAsChar asked about a char and was told "is not a valid Long".
                // Re-state the failure in the accessor's own terms, keeping the original as the cause.
                final NumberFormatException nfe = new NumberFormatException("'" + str + "' is neither a single character nor a numeric UTF-16 code unit");
                nfe.initCause(e);
                throw nfe;
            } catch (final ArithmeticException e) {
                // Same reason: "long overflow: 99999999999999999999" -> "Value out of char range: ...".
                throw charOverflow(str, e);
            }

            return toCodeUnit(value);
        }
    }

    /**
     * Converts a {@code Number} to the {@code char} with that UTF-16 code unit, truncating a fractional
     * value toward zero the way {@link Numbers#toInt(Object)} does and rejecting a value outside
     * {@code [0, 65535]}.
     *
     * @throws ArithmeticException if {@code num} is {@code NaN} or infinite, or its magnitude is beyond {@code long}
     * @throws IllegalArgumentException if the truncated value is outside {@code [0, 65535]}
     */
    private static char toCodeUnit(final Number num) throws ArithmeticException, IllegalArgumentException {
        final long value;

        try {
            value = Numbers.toLong(num);
        } catch (final ArithmeticException e) {
            throw charOverflow(num, e);
        }

        return toCodeUnit(value);
    }

    /**
     * Re-states a {@code long} overflow from the {@link Numbers} parsers in {@code getAsChar}'s own terms.
     * The parser's message ("long overflow: NaN") names {@code long}, an implementation detail of this
     * accessor - the caller asked for a {@code char}. The exception type stays {@link ArithmeticException};
     * the original is kept as the cause.
     */
    private static ArithmeticException charOverflow(final Object value, final ArithmeticException cause) {
        final ArithmeticException ae = new ArithmeticException("Value out of char range: " + value);
        ae.initCause(cause);
        return ae;
    }

    /**
     * Narrows an already-parsed code-unit value to {@code char}, rejecting anything outside
     * {@code [0, 65535]}. Shared by the {@code Number} and the multi-character {@code String} paths of
     * {@link #getAsChar(Map, Object)} so both reject an out-of-range value the same way.
     * @throws IllegalArgumentException if {@code value} is outside {@code [0, 65535]}
     */
    private static char toCodeUnit(final long value) throws IllegalArgumentException {
        if (value < Character.MIN_VALUE || value > Character.MAX_VALUE) {
            throw new IllegalArgumentException("Integer value out of char range: " + value);
        }

        return (char) value;
    }

    /**
     * Returns the mapped byte value wrapped in {@code OptionalByte}.
     * Returns {@code OptionalByte.empty()} if the map is {@code null}/empty, the key is absent,
     * the mapped value is {@code null}, or the mapped value is empty text (an empty {@link CharSequence}, or any
     * non-{@link Number} value whose string form is empty). Non-{@code null} values - {@link Number} and {@link String}
     * alike - are converted with {@link Numbers#toByte(Object)}, and a value outside the target range is
     * rejected rather than silently narrowed. A fractional {@code Number} is truncated toward zero; a
     * fractional {@code String} such as {@code "65.9"} is <em>not</em> - it is rejected with a
     * {@link NumberFormatException}, because it does not spell an integer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("small", (byte) 10);
     * map.put("medium", 127);
     * map.put("text", "25");
     *
     * OptionalByte result1 = Maps.getAsByte(map, "small");    // returns OptionalByte.of(10)
     * OptionalByte result2 = Maps.getAsByte(map, "medium");   // returns OptionalByte.of(127)
     * OptionalByte result3 = Maps.getAsByte(map, "text");     // returns OptionalByte.of(25)
     * OptionalByte result4 = Maps.getAsByte(map, "missing");  // returns OptionalByte.empty()
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @return an {@code OptionalByte} containing the byte value, or empty if the map is
     *         {@code null}/empty, the key is absent, the value is {@code null}, or the value is empty text (an empty
     *         {@code CharSequence}, or any non-{@code Number} value whose string form is empty).
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     * @throws ArithmeticException if the value is a {@code Number}, or a numeric {@code String}, whose value lies outside the {@code byte} range.
     */
    public static <K> OptionalByte getAsByte(final Map<K, ?> map, final K key) throws NumberFormatException, ArithmeticException {
        if (N.isEmpty(map)) {
            return OptionalByte.empty();
        }

        final Object val = map.get(key);

        if (val == null) {
            return OptionalByte.empty();
        } else if (val instanceof Number) {
            // One range-checked conversion for both Number and String values. The Number branch used
            // Number.byteValue(), which narrows out-of-range values silently, while the String branch
            // already range-checked - so the same logical value behaved differently by storage type.
            return OptionalByte.of(Numbers.toByte(val));
        } else {
            final String str = val.toString();

            return Strings.isEmpty(str) ? OptionalByte.empty() : OptionalByte.of(Numbers.toByte(str));
        }
    }

    /**
     * Returns the mapped byte value, or {@code defaultValue} if the map is {@code null}/empty,
     * the key is absent, the mapped value is {@code null}, or the mapped value is empty text (an empty
     * {@link CharSequence}, or any non-{@link Number} value whose string form is empty).
     * Non-{@code null} values - {@link Number} and {@link String} alike - are converted with
     * {@link Numbers#toByte(Object)}, and a value outside the target range is rejected rather than
     * silently narrowed. A fractional {@code Number} is truncated toward zero; a fractional
     * {@code String} such as {@code "65.9"} is <em>not</em> - it is rejected with a
     * {@link NumberFormatException}, because it does not spell an integer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("id", (byte) 5);
     * map.put("count", "10");
     *
     * byte result1 = Maps.getAsByteOrDefaultIfAbsent(map, "id", (byte) 0);        // returns 5
     * byte result2 = Maps.getAsByteOrDefaultIfAbsent(map, "count", (byte) 0);     // returns 10
     * byte result3 = Maps.getAsByteOrDefaultIfAbsent(map, "missing", (byte) -1);  // returns -1 (default)
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param defaultValue the value to return if the map is {@code null}/empty, the key is absent, the value is
     *        {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *        non-{@code Number} value whose string form is empty)
     * @return the mapped byte value, or {@code defaultValue} if the map is {@code null}/empty, the key is absent,
     *         the value is {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *         non-{@code Number} value whose string form is empty)
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     * @throws ArithmeticException if the value is a {@code Number}, or a numeric {@code String}, whose value lies outside the {@code byte} range.
     */
    public static <K> byte getAsByteOrDefaultIfAbsent(final Map<K, ?> map, final K key, final byte defaultValue)
            throws NumberFormatException, ArithmeticException {
        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final Object val = map.get(key);

        return val == null ? defaultValue : Numbers.toByte(val, defaultValue);
    }

    /**
     * Returns the mapped short value wrapped in {@code OptionalShort}.
     * Returns {@code OptionalShort.empty()} if the map is {@code null}/empty, the key is absent,
     * the mapped value is {@code null}, or the mapped value is empty text (an empty {@link CharSequence}, or any
     * non-{@link Number} value whose string form is empty). Non-{@code null} values - {@link Number} and {@link String}
     * alike - are converted with {@link Numbers#toShort(Object)}, and a value outside the target range is
     * rejected rather than silently narrowed. A fractional {@code Number} is truncated toward zero; a
     * fractional {@code String} such as {@code "65.9"} is <em>not</em> - it is rejected with a
     * {@link NumberFormatException}, because it does not spell an integer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("year", (short) 2023);
     * map.put("count", 1000);
     * map.put("text", "500");
     *
     * OptionalShort result1 = Maps.getAsShort(map, "year");     // returns OptionalShort.of(2023)
     * OptionalShort result2 = Maps.getAsShort(map, "count");    // returns OptionalShort.of(1000)
     * OptionalShort result3 = Maps.getAsShort(map, "text");     // returns OptionalShort.of(500)
     * OptionalShort result4 = Maps.getAsShort(map, "missing");  // returns OptionalShort.empty()
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @return an {@code OptionalShort} containing the short value, or empty if the map is
     *         {@code null}/empty, the key is absent, the value is {@code null}, or the value is empty text (an empty
     *         {@code CharSequence}, or any non-{@code Number} value whose string form is empty).
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     * @throws ArithmeticException if the value is a {@code Number}, or a numeric {@code String}, whose value lies outside the {@code short} range.
     */
    public static <K> OptionalShort getAsShort(final Map<K, ?> map, final K key) throws NumberFormatException, ArithmeticException {
        if (N.isEmpty(map)) {
            return OptionalShort.empty();
        }

        final Object val = map.get(key);

        if (val == null) {
            return OptionalShort.empty();
        } else if (val instanceof Number) {
            // One range-checked conversion for both Number and String values. The Number branch used
            // Number.shortValue(), which narrows out-of-range values silently, while the String branch
            // already range-checked - so the same logical value behaved differently by storage type.
            return OptionalShort.of(Numbers.toShort(val));
        } else {
            final String str = val.toString();

            return Strings.isEmpty(str) ? OptionalShort.empty() : OptionalShort.of(Numbers.toShort(str));
        }
    }

    /**
     * Returns the mapped short value, or {@code defaultValue} if the map is {@code null}/empty,
     * the key is absent, the mapped value is {@code null}, or the mapped value is empty text (an empty
     * {@link CharSequence}, or any non-{@link Number} value whose string form is empty).
     * Non-{@code null} values - {@link Number} and {@link String} alike - are converted with
     * {@link Numbers#toShort(Object)}, and a value outside the target range is rejected rather than
     * silently narrowed. A fractional {@code Number} is truncated toward zero; a fractional
     * {@code String} such as {@code "65.9"} is <em>not</em> - it is rejected with a
     * {@link NumberFormatException}, because it does not spell an integer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("port", (short) 8080);
     * map.put("timeout", "3000");
     *
     * short result1 = Maps.getAsShortOrDefaultIfAbsent(map, "port", (short) 80);     // returns 8080
     * short result2 = Maps.getAsShortOrDefaultIfAbsent(map, "timeout", (short) 0);   // returns 3000
     * short result3 = Maps.getAsShortOrDefaultIfAbsent(map, "missing", (short) -1);  // returns -1 (default)
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param defaultValue the value to return if the map is {@code null}/empty, the key is absent, the value is
     *        {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *        non-{@code Number} value whose string form is empty)
     * @return the mapped short value, or {@code defaultValue} if the map is {@code null}/empty, the key is absent,
     *         the value is {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *         non-{@code Number} value whose string form is empty)
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     * @throws ArithmeticException if the value is a {@code Number}, or a numeric {@code String}, whose value lies outside the {@code short} range.
     */
    public static <K> short getAsShortOrDefaultIfAbsent(final Map<K, ?> map, final K key, final short defaultValue)
            throws NumberFormatException, ArithmeticException {
        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final Object val = map.get(key);

        return val == null ? defaultValue : Numbers.toShort(val, defaultValue);
    }

    /**
     * Returns the mapped integer value wrapped in {@code OptionalInt}.
     * Returns {@code OptionalInt.empty()} if the map is {@code null}/empty, the key is absent,
     * the mapped value is {@code null}, or the mapped value is empty text (an empty {@link CharSequence}, or any
     * non-{@link Number} value whose string form is empty). Non-{@code null} values - {@link Number} and {@link String}
     * alike - are converted with {@link Numbers#toInt(Object)}, and a value outside the target range is
     * rejected rather than silently narrowed. A fractional {@code Number} is truncated toward zero; a
     * fractional {@code String} such as {@code "65.9"} is <em>not</em> - it is rejected with a
     * {@link NumberFormatException}, because it does not spell an integer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("count", 42);
     * map.put("total", "100");
     * map.put("null", null);
     *
     * OptionalInt result1 = Maps.getAsInt(map, "count");    // returns OptionalInt.of(42)
     * OptionalInt result2 = Maps.getAsInt(map, "total");    // returns OptionalInt.of(100)
     * OptionalInt result3 = Maps.getAsInt(map, "null");     // returns OptionalInt.empty()
     * OptionalInt result4 = Maps.getAsInt(map, "missing");  // returns OptionalInt.empty()
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @return an {@code OptionalInt} containing the integer value, or empty if the map is
     *         {@code null}/empty, the key is absent, the value is {@code null}, or the value is empty text (an empty
     *         {@code CharSequence}, or any non-{@code Number} value whose string form is empty).
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     * @throws ArithmeticException if the value is a {@code Number}, or a numeric {@code String}, whose value lies outside the {@code int} range.
     */
    public static <K> OptionalInt getAsInt(final Map<K, ?> map, final K key) throws NumberFormatException, ArithmeticException {
        return N.isEmpty(map) ? OptionalInt.empty() : asOptionalInt(map.get(key));
    }

    /**
     * Returns the mapped integer value, or {@code defaultValue} if the map is {@code null}/empty,
     * the key is absent, the mapped value is {@code null}, or the mapped value is empty text (an empty
     * {@link CharSequence}, or any non-{@link Number} value whose string form is empty).
     * Non-{@code null} values - {@link Number} and {@link String} alike - are converted with
     * {@link Numbers#toInt(Object)}, and a value outside the target range is rejected rather than
     * silently narrowed. A fractional {@code Number} is truncated toward zero; a fractional
     * {@code String} such as {@code "65.9"} is <em>not</em> - it is rejected with a
     * {@link NumberFormatException}, because it does not spell an integer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("age", 25);
     * map.put("score", "98");
     *
     * int result1 = Maps.getAsIntOrDefaultIfAbsent(map, "age", 0);       // returns 25
     * int result2 = Maps.getAsIntOrDefaultIfAbsent(map, "score", 0);     // returns 98
     * int result3 = Maps.getAsIntOrDefaultIfAbsent(map, "missing", -1);  // returns -1 (default)
     * }</pre>
     *
     * @param <K> the type of keys in the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param defaultValue the value to return if the map is {@code null}/empty, the key is absent, the value is
     *        {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *        non-{@code Number} value whose string form is empty)
     * @return the mapped integer value, or {@code defaultValue} if the map is {@code null}/empty, the key is absent,
     *         the value is {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *         non-{@code Number} value whose string form is empty)
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     * @throws ArithmeticException if the value is a {@code Number}, or a numeric {@code String}, whose value lies outside the {@code int} range.
     */
    public static <K> int getAsIntOrDefaultIfAbsent(final Map<K, ?> map, final K key, final int defaultValue)
            throws NumberFormatException, ArithmeticException {
        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final Object val = map.get(key);

        return val == null ? defaultValue : Numbers.toInt(val, defaultValue);
    }

    /**
     * Returns the mapped long value wrapped in {@code OptionalLong}.
     * Returns {@code OptionalLong.empty()} if the map is {@code null}/empty, the key is absent,
     * the mapped value is {@code null}, or the mapped value is empty text (an empty {@link CharSequence}, or any
     * non-{@link Number} value whose string form is empty). Non-{@code null} values - {@link Number} and {@link String}
     * alike - are converted with {@link Numbers#toLong(Object)}, and a value outside the target range is
     * rejected rather than silently narrowed. A fractional {@code Number} is truncated toward zero; a
     * fractional {@code String} such as {@code "65.9"} is <em>not</em> - it is rejected with a
     * {@link NumberFormatException}, because it does not spell an integer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("count", 42L);
     * map.put("score", "100");
     *
     * // count.isPresent() = true, count.getAsLong() = 42
     * OptionalLong count = Maps.getAsLong(map, "count");
     *
     * // score.isPresent() = true, score.getAsLong() = 100 (converted from String)
     * OptionalLong score = Maps.getAsLong(map, "score");
     *
     * OptionalLong missing = Maps.getAsLong(map, "missing");
     * // missing.isPresent() = false
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @return an {@code OptionalLong} containing the long value, or empty if the map is
     *         {@code null}/empty, the key is absent, the value is {@code null}, or the value is empty text (an empty
     *         {@code CharSequence}, or any non-{@code Number} value whose string form is empty).
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     * @throws ArithmeticException if the value is a {@code Number}, or a numeric {@code String}, whose value lies outside the {@code long} range.
     */
    public static <K> OptionalLong getAsLong(final Map<K, ?> map, final K key) throws NumberFormatException, ArithmeticException {
        if (N.isEmpty(map)) {
            return OptionalLong.empty();
        }

        final Object val = map.get(key);

        if (val == null) {
            return OptionalLong.empty();
        } else if (val instanceof Number) {
            // One range-checked conversion for both Number and String values. The Number branch used
            // Number.longValue(), which narrows out-of-range values silently, while the String branch
            // already range-checked - so the same logical value behaved differently by storage type.
            return OptionalLong.of(Numbers.toLong(val));
        } else {
            final String str = val.toString();

            return Strings.isEmpty(str) ? OptionalLong.empty() : OptionalLong.of(Numbers.toLong(str));
        }
    }

    /**
     * Returns the mapped long value, or {@code defaultValue} if the map is {@code null}/empty,
     * the key is absent, the mapped value is {@code null}, or the mapped value is empty text (an empty
     * {@link CharSequence}, or any non-{@link Number} value whose string form is empty).
     * Non-{@code null} values - {@link Number} and {@link String} alike - are converted with
     * {@link Numbers#toLong(Object)}, and a value outside the target range is rejected rather than
     * silently narrowed. A fractional {@code Number} is truncated toward zero; a fractional
     * {@code String} such as {@code "65.9"} is <em>not</em> - it is rejected with a
     * {@link NumberFormatException}, because it does not spell an integer.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("count", 42L);
     * map.put("score", "100");
     *
     * // count = 42
     * long count = Maps.getAsLongOrDefaultIfAbsent(map, "count", -1L);
     *
     * // score = 100 (converted from String)
     * long score = Maps.getAsLongOrDefaultIfAbsent(map, "score", -1L);
     *
     * long missing = Maps.getAsLongOrDefaultIfAbsent(map, "missing", -1L);
     * // missing = -1
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param defaultValue the value to return if the map is {@code null}/empty, the key is absent, the value is
     *        {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *        non-{@code Number} value whose string form is empty)
     * @return the mapped long value, or {@code defaultValue} if the map is {@code null}/empty, the key is absent,
     *         the value is {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *         non-{@code Number} value whose string form is empty)
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     * @throws ArithmeticException if the value is a {@code Number}, or a numeric {@code String}, whose value lies outside the {@code long} range.
     */
    public static <K> long getAsLongOrDefaultIfAbsent(final Map<K, ?> map, final K key, final long defaultValue)
            throws NumberFormatException, ArithmeticException {
        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final Object val = map.get(key);

        return val == null ? defaultValue : Numbers.toLong(val, defaultValue);
    }

    /**
     * Returns the mapped float value wrapped in {@code OptionalFloat}.
     * Returns {@code OptionalFloat.empty()} if the map is {@code null}/empty, the key is absent,
     * the mapped value is {@code null}, or the mapped value is empty text (an empty {@link CharSequence}, or any
     * non-{@link Number} value whose string form is empty). Non-{@code null} values are converted with
     * {@link Numbers#toFloat(Object)} when necessary.
     *
     * <p><b>No range check, unlike the integral accessors:</b> a magnitude beyond {@code float} saturates to
     * {@code Float.POSITIVE_INFINITY} or {@code Float.NEGATIVE_INFINITY}, and a {@code NaN} stays {@code NaN}.
     * This follows IEEE-754 and {@link Numbers#toFloat(Object)}, which never throws for an out-of-range
     * {@code Number}; {@link #getAsInt(Map, Object)} and the other integral accessors do throw.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("price", 19.99f);
     * map.put("discount", "0.15");
     *
     * // price.isPresent() = true, price.getAsFloat() = 19.99
     * OptionalFloat price = Maps.getAsFloat(map, "price");
     *
     * // discount.isPresent() = true, discount.getAsFloat() = 0.15 (converted from String)
     * OptionalFloat discount = Maps.getAsFloat(map, "discount");
     *
     * OptionalFloat missing = Maps.getAsFloat(map, "missing");
     * // missing.isPresent() = false
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @return an {@code OptionalFloat} containing the float value, or empty if the map is
     *         {@code null}/empty, the key is absent, the value is {@code null}, or the value is empty text (an empty
     *         {@code CharSequence}, or any non-{@code Number} value whose string form is empty).
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     */
    public static <K> OptionalFloat getAsFloat(final Map<K, ?> map, final K key) throws NumberFormatException {
        if (N.isEmpty(map)) {
            return OptionalFloat.empty();
        }

        final Object val = map.get(key);

        if (val == null) {
            return OptionalFloat.empty();
        } else if (val instanceof Number) {
            return OptionalFloat.of(Numbers.toFloat(val));
        } else {
            final String str = val.toString();

            return Strings.isEmpty(str) ? OptionalFloat.empty() : OptionalFloat.of(Numbers.toFloat(str));
        }
    }

    /**
     * Returns the mapped float value, or {@code defaultValue} if the map is {@code null}/empty,
     * the key is absent, the mapped value is {@code null}, or the mapped value is empty text (an empty
     * {@link CharSequence}, or any non-{@link Number} value whose string form is empty).
     * Non-{@code null} values are converted with {@link Numbers#toFloat(Object)} when necessary.
     *
     * <p><b>No range check, unlike the integral accessors:</b> a magnitude beyond {@code float} saturates to
     * {@code Float.POSITIVE_INFINITY} or {@code Float.NEGATIVE_INFINITY}, and a {@code NaN} stays {@code NaN}.
     * This follows IEEE-754 and {@link Numbers#toFloat(Object)}, which never throws for an out-of-range
     * {@code Number}; {@link #getAsInt(Map, Object)} and the other integral accessors do throw.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("price", 19.99f);
     * map.put("discount", "0.15");
     *
     * // price = 19.99
     * float price = Maps.getAsFloatOrDefaultIfAbsent(map, "price", 0.0f);
     *
     * // discount = 0.15 (converted from String)
     * float discount = Maps.getAsFloatOrDefaultIfAbsent(map, "discount", 0.0f);
     *
     * float missing = Maps.getAsFloatOrDefaultIfAbsent(map, "missing", 0.0f);
     * // missing = 0.0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param defaultValue the value to return if the map is {@code null}/empty, the key is absent, the value is
     *        {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *        non-{@code Number} value whose string form is empty)
     * @return the mapped float value, or {@code defaultValue} if the map is {@code null}/empty, the key is absent,
     *         the value is {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *         non-{@code Number} value whose string form is empty)
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     */
    public static <K> float getAsFloatOrDefaultIfAbsent(final Map<K, ?> map, final K key, final float defaultValue) throws NumberFormatException {
        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final Object val = map.get(key);

        return val == null ? defaultValue : Numbers.toFloat(val, defaultValue);
    }

    /**
     * Returns the mapped double value wrapped in {@code OptionalDouble}.
     * Returns {@code OptionalDouble.empty()} if the map is {@code null}/empty, the key is absent,
     * the mapped value is {@code null}, or the mapped value is empty text (an empty {@link CharSequence}, or any
     * non-{@link Number} value whose string form is empty). Non-{@code null} values are converted with
     * {@link Numbers#toDouble(Object)} when necessary.
     *
     * <p><b>No range check, unlike the integral accessors:</b> a magnitude beyond {@code double} saturates to
     * {@code Double.POSITIVE_INFINITY} or {@code Double.NEGATIVE_INFINITY}, and a {@code NaN} stays {@code NaN}.
     * This follows IEEE-754 and {@link Numbers#toDouble(Object)}, which never throws for an out-of-range
     * {@code Number}; {@link #getAsInt(Map, Object)} and the other integral accessors do throw.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("temperature", 98.6);
     * map.put("pi", "3.14159");
     *
     * // temp.isPresent() = true, temp.getAsDouble() = 98.6
     * OptionalDouble temp = Maps.getAsDouble(map, "temperature");
     *
     * // pi.isPresent() = true, pi.getAsDouble() = 3.14159 (converted from String)
     * OptionalDouble pi = Maps.getAsDouble(map, "pi");
     *
     * OptionalDouble missing = Maps.getAsDouble(map, "missing");
     * // missing.isPresent() = false
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @return an {@code OptionalDouble} containing the double value, or empty if the map is
     *         {@code null}/empty, the key is absent, the value is {@code null}, or the value is empty text (an empty
     *         {@code CharSequence}, or any non-{@code Number} value whose string form is empty).
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     */
    public static <K> OptionalDouble getAsDouble(final Map<K, ?> map, final K key) throws NumberFormatException {
        if (N.isEmpty(map)) {
            return OptionalDouble.empty();
        }

        final Object val = map.get(key);

        if (val == null) {
            return OptionalDouble.empty();
        } else if (val instanceof Number) {
            return OptionalDouble.of(Numbers.toDouble(val));
        } else {
            final String str = val.toString();

            return Strings.isEmpty(str) ? OptionalDouble.empty() : OptionalDouble.of(Numbers.toDouble(str));
        }
    }

    /**
     * Returns the mapped double value, or {@code defaultValue} if the map is {@code null}/empty,
     * the key is absent, the mapped value is {@code null}, or the mapped value is empty text (an empty
     * {@link CharSequence}, or any non-{@link Number} value whose string form is empty).
     * Non-{@code null} values are converted with {@link Numbers#toDouble(Object)} when necessary.
     *
     * <p><b>No range check, unlike the integral accessors:</b> a magnitude beyond {@code double} saturates to
     * {@code Double.POSITIVE_INFINITY} or {@code Double.NEGATIVE_INFINITY}, and a {@code NaN} stays {@code NaN}.
     * This follows IEEE-754 and {@link Numbers#toDouble(Object)}, which never throws for an out-of-range
     * {@code Number}; {@link #getAsInt(Map, Object)} and the other integral accessors do throw.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("temperature", 98.6);
     * map.put("pi", "3.14159");
     *
     * // temp = 98.6
     * double temp = Maps.getAsDoubleOrDefaultIfAbsent(map, "temperature", 0.0);
     *
     * // pi = 3.14159 (converted from String)
     * double pi = Maps.getAsDoubleOrDefaultIfAbsent(map, "pi", 0.0);
     *
     * double missing = Maps.getAsDoubleOrDefaultIfAbsent(map, "missing", 0.0);
     * // missing = 0.0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param defaultValue the value to return if the map is {@code null}/empty, the key is absent, the value is
     *        {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *        non-{@code Number} value whose string form is empty)
     * @return the mapped double value, or {@code defaultValue} if the map is {@code null}/empty, the key is absent,
     *         the value is {@code null}, or the value is empty text (an empty {@code CharSequence}, or any
     *         non-{@code Number} value whose string form is empty)
     * @throws NumberFormatException if the value is neither a {@code Number} nor text that parses as a number. A value
     *         of any other type (a {@code Boolean} or a {@code Character}, say) is read from its string form, so
     *         {@code Boolean.TRUE} fails exactly like the text {@code "true"}. Note that empty text is treated as
     *         absent, whereas blank text such as {@code " "} is malformed.
     */
    public static <K> double getAsDoubleOrDefaultIfAbsent(final Map<K, ?> map, final K key, final double defaultValue) throws NumberFormatException {
        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final Object val = map.get(key);

        return val == null ? defaultValue : Numbers.toDouble(val, defaultValue);
    }

    /**
     * Returns the mapped string value wrapped in {@code Optional<String>}.
     * Returns {@code Optional.empty()} if the map is {@code null}/empty, the key is absent, the
     * mapped value is {@code null}, or {@link N#stringOf(Object) N.stringOf} returns {@code null}. Non-{@code null} values
     * that are not {@link String} are converted with {@link N#stringOf(Object) N.stringOf}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("name", "John");
     * map.put("age", 25);
     *
     * // name.isPresent() = true, name.get() = "John"
     * Optional<String> name = Maps.getAsString(map, "name");
     *
     * // age.isPresent() = true, age.get() = "25" (converted from Integer)
     * Optional<String> age = Maps.getAsString(map, "age");
     *
     * Optional<String> missing = Maps.getAsString(map, "missing");
     * // missing.isPresent() = false
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @return an {@code Optional<String>} containing the mapped string value, converted if necessary;
     *         otherwise {@code Optional.empty()} if the map is {@code null}/empty, the key is absent,
     *         the value is {@code null}, or {@link N#stringOf(Object) N.stringOf} returns {@code null}.
     */
    public static <K> Optional<String> getAsString(final Map<K, ?> map, final K key) {
        if (N.isEmpty(map)) {
            return Optional.empty();
        }

        final Object val = map.get(key);

        if (val == null) {
            return Optional.empty();
        } else if (val instanceof String) {
            return Optional.of((String) val);
        } else {
            return Optional.ofNullable(N.stringOf(val));
        }
    }

    /**
     * Returns the mapped string value, or {@code defaultValue} if the map is {@code null}/empty,
     * the key is absent, the mapped value is {@code null}, or {@link N#stringOf(Object) N.stringOf} returns {@code null}.
     * Non-{@code null} values that are not {@link String} are converted with {@link N#stringOf(Object) N.stringOf}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("name", "John");
     * map.put("age", 25);
     *
     * // name = "John"
     * String name = Maps.getAsStringOrDefaultIfAbsent(map, "name", "Unknown");
     *
     * // age = "25" (converted from Integer)
     * String age = Maps.getAsStringOrDefaultIfAbsent(map, "age", "Unknown");
     *
     * String missing = Maps.getAsStringOrDefaultIfAbsent(map, "missing", "Unknown");
     * // missing = "Unknown"
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param defaultValue the default value to return if the map is {@code null}/empty, the key is absent, the value
     *        is {@code null}, or {@link N#stringOf(Object) N.stringOf} returns {@code null}; must not be {@code null}.
     * @return the value mapped by the specified key (converted to {@code String} via {@code N.stringOf} if
     *         necessary), or {@code defaultValue} if the map is {@code null}/empty, the key is absent, the value
     *         is {@code null}, or {@link N#stringOf(Object) N.stringOf} returns {@code null}.
     * @throws IllegalArgumentException if {@code defaultValue} is {@code null}.
     */
    public static <K> String getAsStringOrDefaultIfAbsent(final Map<K, ?> map, final K key, final String defaultValue) throws IllegalArgumentException {
        N.checkArgNotNull(defaultValue, cs.defaultValue); // NOSONAR

        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final Object val = map.get(key);

        if (val == null) {
            return defaultValue;
        } else if (val instanceof String) {
            return (String) val;
        } else {
            final String str = N.stringOf(val);
            return str == null ? defaultValue : str;
        }
    }

    /**
     * Returns the mapped value wrapped in {@code Optional<T>}, converting it to {@code targetType}
     * when necessary. Returns {@code Optional.empty()} if the map is {@code null}/empty, the key is
     * absent, the mapped value is {@code null}, or the conversion answers {@code null}.
     *
     * <p><b>A {@code null} conversion result is absent.</b> {@link N#convert(Object, Class) N.convert(Object, Class)} answers
     * {@code null} when the value carries nothing convertible - notably for an empty {@code String} to any
     * numeric wrapper type - so that result is reported the same way a {@code null} value is, rather than
     * being wrapped. This keeps {@code getAs(map, key, Integer.class)} consistent with
     * {@link #getAsInt(Map, Object)} and with {@link #getByPathAs(Map, String, Class)}. A primitive numeric
     * {@code targetType} ({@code int.class}, {@code double.class}, ...) is converted as its wrapper type, so
     * it follows the same rule instead of fabricating a {@code 0}; {@code char.class} and {@code boolean.class}
     * are converted as given, under which {@code ""} is {@code U+0000} and {@code false}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("date", "2023-12-25");
     * map.put("count", "100");
     *
     * // date.isPresent() = true, date.get() = LocalDate.of(2023, 12, 25)
     * Optional<LocalDate> date = Maps.getAs(map, "date", LocalDate.class);
     *
     * // count.isPresent() = true, count.get() = 100
     * Optional<Integer> count = Maps.getAs(map, "count", Integer.class);
     *
     * Optional<BigDecimal> missing = Maps.getAs(map, "missing", BigDecimal.class);
     * // missing.isPresent() = false
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <T> the type of the value.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param targetType the target type to which the value should be converted; must not be {@code null}.
     * @return an {@code Optional<T>} with the value mapped by the specified key (converted to {@code targetType}
     *         if necessary), or an empty {@code Optional<T>} if the map is {@code null}/empty, the key is absent,
     *         the value is {@code null}, or the conversion answers {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if
     *         {@link N#convert(Object, Class) N.convert(Object, Class)} rejects the value - for example a
     *         self-referencing container, or a registered converter whose result is not a {@code targetType}.
     * @throws NumberFormatException if a {@code String} value is converted to a numeric {@code targetType} but is
     *         not a valid number of that type.
     * @throws ArithmeticException if a {@code Number} value, or a numeric {@code String}, is converted to an integral
     *         {@code targetType} whose range it overflows.
     * @see #getOrDefaultIfAbsent(Map, Object, Object)
     * @see N#convert(Object, Class) N.convert(Object, Class)
     * @see N#convert(Object, Type) N.convert(Object, Type)
     */
    public static <K, T> Optional<T> getAs(final Map<K, ?> map, final K key, final Class<? extends T> targetType)
            throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (N.isEmpty(map)) {
            return Optional.empty();
        }

        return Optional.ofNullable((T) convertIfNecessary(map.get(key), targetType));
    }

    /**
     * Returns the mapped value wrapped in {@code Optional<T>}, converting it to {@code targetType}
     * when necessary. Returns {@code Optional.empty()} if the map is {@code null}/empty, the key is
     * absent, the mapped value is {@code null}, or the conversion answers {@code null}.
     *
     * <p><b>A {@code null} conversion result is absent.</b> {@link N#convert(Object, Type) N.convert(Object, Type)} answers
     * {@code null} when the value carries nothing convertible - notably for an empty {@code String} to any
     * numeric wrapper type - so that result is reported the same way a {@code null} value is, rather than
     * being wrapped. This keeps {@code getAs(map, key, Integer.class)} consistent with
     * {@link #getAsInt(Map, Object)} and with {@link #getByPathAs(Map, String, Class)}. A primitive numeric
     * {@code targetType} ({@code int.class}, {@code double.class}, ...) is converted as its wrapper type, so
     * it follows the same rule instead of fabricating a {@code 0}; {@code char.class} and {@code boolean.class}
     * are converted as given, under which {@code ""} is {@code U+0000} and {@code false}.</p>
     *
     * <p><b>A parameterized descriptor is honored only as far as {@link N#convert(Object, Type) N.convert(Object, Type)} honors it.</b>
     * A stored value is returned as-is only when {@code targetType} carries no type arguments; anything else is
     * routed through {@code N.convert}, which normalizes the elements, keys and values of a collection, map or
     * array target. The generic internals of other parameterized handlers - {@code Optional<T>},
     * {@code Pair<K, V>}, a generic bean - remain opaque there, so a value of the right raw class is still
     * returned unconverted even when its type arguments differ.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("items", Arrays.asList("A", "B", "C"));
     *
     * // items.isPresent() = true, items.get() = ["A", "B", "C"]
     * Optional<List<String>> items = Maps.getAs(map, "items", new TypeReference<List<String>>() {}.type());
     *
     * Optional<Set<Integer>> missing = Maps.getAs(map, "missing", new TypeReference<Set<Integer>>() {}.type());
     * // missing.isPresent() = false
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <T> the type of the value.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param targetType the target type to which the value should be converted; must not be {@code null}.
     * @return an {@code Optional<T>} with the value mapped by the specified key (converted to {@code targetType}
     *         if necessary), or an empty {@code Optional<T>} if the map is {@code null}/empty, the key is absent,
     *         the value is {@code null}, or the conversion answers {@code null}.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, or if
     *         {@link N#convert(Object, Type) N.convert(Object, Type)} rejects the value - for example a
     *         self-referencing container, or a registered converter whose result is not a {@code targetType}.
     * @throws NumberFormatException if a {@code String} value is converted to a numeric {@code targetType} but is
     *         not a valid number of that type.
     * @throws ArithmeticException if a {@code Number} value, or a numeric {@code String}, is converted to an integral
     *         {@code targetType} whose range it overflows.
     * @see #getOrDefaultIfAbsent(Map, Object, Object)
     * @see N#convert(Object, Class) N.convert(Object, Class)
     * @see N#convert(Object, Type) N.convert(Object, Type)
     */
    public static <K, T> Optional<T> getAs(final Map<K, ?> map, final K key, final Type<? extends T> targetType)
            throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (N.isEmpty(map)) {
            return Optional.empty();
        }

        final Object val = map.get(key);

        if (val == null) {
            return Optional.empty();
        }

        // See wrapNumericPrimitive: a Type of int.class must not turn "" into a fabricated 0.
        final Class<?> javaType = targetType.javaType();
        final Class<?> convClass = wrapNumericPrimitive(javaType);
        final Type<?> convType = convClass == javaType ? targetType : Type.of(convClass);

        if (convType.parameterTypes().isEmpty() && isInstanceOfConvertedType(convClass, val)) {
            // The identity fast path is taken only for a descriptor that is no more informative than its
            // erasure: javaType() ERASES the Type's parameters, so a Type<List<String>> answers
            // isAssignableFrom(ArrayList.class) for a stored List<Integer> and the caller got that list back
            // unconverted - a ClassCastException at first read. Asking parameterTypes() rather than
            // enumerating collection/map/array keeps every other parameterized handler (Optional<T>,
            // Pair<K, V>, Timed<T>, a generic bean, ...) off this path too. N.convert keeps the same fast
            // path for a container whose element/key/value types are unconstrained, so nothing is lost by
            // routing a parameterized target through it.
            return Optional.of((T) val);
        } else {
            // See getAs(Map, Object, Class): a null conversion result is absent, not an NPE.
            return Optional.ofNullable((T) N.convert(val, convType));
        }
    }

    /**
     * Returns the mapped value converted to {@code targetType}, or {@code defaultValue}
     * if the map is {@code null}/empty, the key is absent, the mapped value is {@code null},
     * or the conversion answers {@code null}.
     *
     * <p><b>Note:</b> Like {@link #getByPathAsOrDefaultIfAbsent(Map, String, Object, Class)} and the rest of the
     * {@code getAs*OrDefaultIfAbsent} family, a present {@code null} value is replaced by the default
     * (null-as-absent semantics). {@code defaultValue} is returned as-is and must not be {@code null}; it is
     * not used to determine the conversion target.</p>
     *
     * <p><b>Note:</b> A conversion that answers {@code null} - {@link N#convert(Object, Class) N.convert(Object, Class)} does so for an
     * empty {@code String} to any numeric wrapper type - also falls back to {@code defaultValue}, so this
     * method never returns {@code null}. A primitive numeric
     * {@code targetType} ({@code int.class}, {@code double.class}, ...) is converted as its wrapper type, so
     * it follows the same rule instead of fabricating a {@code 0} in place of the default; {@code char.class} and {@code boolean.class}
     * are converted as given, under which {@code ""} is {@code U+0000} and {@code false}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new HashMap<>();
     * map.put("count", "100");
     * map.put("active", "true");
     *
     * // count = 100 (converted from String)
     * Integer count = Maps.getAsOrDefaultIfAbsent(map, "count", 0, Integer.class);
     *
     * // active = true (converted from String)
     * Boolean active = Maps.getAsOrDefaultIfAbsent(map, "active", false, Boolean.class);
     *
     * Double missing = Maps.getAsOrDefaultIfAbsent(map, "missing", 0.0, Double.class);
     * // missing = 0.0
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <T> the type of the value.
     * @param map the map from which to retrieve the value.
     * @param key the key whose associated value is to be returned.
     * @param defaultValue the default value to return if the map is {@code null}/empty, the key is absent, the value
     *        is {@code null}, or the conversion answers {@code null}; returned as-is and must not be {@code null}.
     * @param targetType the class of the type to which a found, non-{@code null} value should be converted; must not be {@code null}.
     * @return the value to which the specified key is mapped (converted to {@code targetType} if necessary),
     *         or {@code defaultValue} if the map is {@code null}/empty, the key is absent, the value is
     *         {@code null}, or the conversion answers {@code null}. Never {@code null}.
     * @throws IllegalArgumentException if {@code defaultValue} or {@code targetType} is {@code null}, or if
     *         {@link N#convert(Object, Class) N.convert(Object, Class)} rejects the value - for example a
     *         self-referencing container, or a registered converter whose result is not a {@code targetType}.
     * @throws NumberFormatException if a {@code String} value is converted to a numeric {@code targetType} but is
     *         not a valid number of that type.
     * @throws ArithmeticException if a {@code Number} value, or a numeric {@code String}, is converted to an integral
     *         {@code targetType} whose range it overflows.
     * @see #getOrDefaultIfAbsent(Map, Object, Object)
     * @see #getByPathAsOrDefaultIfAbsent(Map, String, Object, Class)
     * @see N#convert(Object, Class) N.convert(Object, Class)
     * @see N#convert(Object, Type) N.convert(Object, Type)
     */
    public static <K, T> T getAsOrDefaultIfAbsent(final Map<K, ?> map, final K key, final T defaultValue, final Class<? extends T> targetType)
            throws IllegalArgumentException, NumberFormatException, ArithmeticException {
        N.checkArgNotNull(defaultValue, cs.defaultValue); // NOSONAR
        N.checkArgNotNull(targetType, cs.targetType); // NOSONAR

        if (N.isEmpty(map)) {
            return defaultValue;
        }

        final T converted = (T) convertIfNecessary(map.get(key), targetType);
        return converted == null ? defaultValue : converted;
    }

    /**
     * Returns the non-{@code null} values mapped by the specified keys.
     * Keys that are absent or mapped to {@code null} are skipped and do not contribute an element
     * to the returned list.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * map.put("c", null);
     *
     * List<String> keys = Arrays.asList("a", "b", "c", "d");
     * List<Integer> values = Maps.getValuesIfPresent(map, keys);
     * // values = [1, 2] (null value for "c" and missing "d" are not included)
     * }</pre>
     *
     * @param <V> the value type.
     * @param map the map to read from; may be {@code null} or empty
     * @param keys the keys to read, in result order; may be {@code null} or empty
     * @return a list containing one value for each key that maps to a non-{@code null} value; returns
     *         an empty list if {@code map} or {@code keys} is {@code null} or empty
     * @throws ArithmeticException if expanding matching repeated scalar keys would exceed the supported list size
     */
    // @ai-ignore getValues* variants - batch retrieval of values by a collection of keys, with present-only or default-value semantics. Do not suggest consolidation.
    public static <V> List<V> getValuesIfPresent(final Map<?, ? extends V> map, final Collection<?> keys) {
        if (N.isEmpty(map) || N.isEmpty(keys)) {
            return new ArrayList<>();
        }

        // ArrayList's default backing array is lazy: missing keys need no payload storage, and sparse
        // matches grow with the result instead of retaining a slot for every requested key.
        final ArrayList<V> result = new ArrayList<>();
        if (appendRepeatedValues(map, keys, null, result)) {
            return result;
        }

        if (map.getClass() == LinkedHashMap.class && keys instanceof Set<?> && keys == map.keySet()) {
            // The values are already in key order. Read them without reordering the map.
            for (final V value : map.values()) {
                if (value != null) {
                    result.add(value);
                }
            }

            return result;
        }

        for (final Object key : stableLookupKeys(map, keys)) {
            //noinspection SuspiciousMethodCalls
            final V val = map.get(key);

            if (val != null) {
                result.add(val);
            }
        }

        return result;
    }

    /**
     * Returns one value for each requested key, preserving the order of {@code keys}.
     * If a key is absent or maps to {@code null}, {@code defaultValue} is used for that position.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * map.put("c", null);
     *
     * List<String> keys = Arrays.asList("a", "b", "c", "d");
     * List<Integer> values = Maps.getValuesOrDefaultIfAbsent(map, keys, -1);
     * // values = [1, 2, -1, -1] ("c" has null value, "d" is missing)
     * }</pre>
     *
     * @param <V> the value type.
     * @param map the map to read from; may be {@code null} or empty
     * @param keys the keys to read, in result order; may be {@code null} or empty
     * @param defaultValue the default value to use when a key is absent or mapped to {@code null}.
     * @return a list with the same size and order as {@code keys}, using {@code defaultValue} when a key
     *         is absent or mapped to {@code null}; returns an empty list
     *         if {@code keys} is {@code null} or empty. If {@code map} is {@code null} or empty, the returned list
     *         contains {@code defaultValue} repeated {@code keys.size()} times.
     * @throws IllegalArgumentException if {@code defaultValue} is {@code null} or the number of keys exceeds the supported list size.
     */
    public static <V> List<V> getValuesOrDefaultIfAbsent(final Map<?, ? extends V> map, final Collection<?> keys, final V defaultValue)
            throws IllegalArgumentException {
        N.checkArgNotNull(defaultValue, cs.defaultValue); // NOSONAR

        final int size = N.size(keys);
        if (size == 0) {
            return new ArrayList<>();
        }

        if (size > N.MAX_ARRAY_SIZE) {
            throw new IllegalArgumentException("Too many keys for a result list: " + size);
        }

        if (N.isEmpty(map)) {
            return N.repeat(defaultValue, size);
        }

        final ArrayList<V> result = new ArrayList<>(size);
        if (appendRepeatedValues(map, keys, defaultValue, result)) {
            return result;
        }

        if (map.getClass() == LinkedHashMap.class && keys instanceof Set<?> && keys == map.keySet()) {
            for (final V value : map.values()) {
                result.add(value == null ? defaultValue : value);
            }

            return result;
        }

        for (final Object key : stableLookupKeys(map, keys)) {
            //noinspection SuspiciousMethodCalls
            final V val = map.get(key);
            result.add(val == null ? defaultValue : val);
        }

        return result;
    }

    private static <V> boolean appendRepeatedValues(final Map<?, ? extends V> map, final Collection<?> keys, final V defaultValue, final ArrayList<V> result) {
        final Collection<?> source = N.occurrenceSource(keys);
        if (!N.hasCompactOccurrences(source) || !hasStableLookups(map)) {
            return false;
        }

        // A sparse result can fit even if the number of requested keys is too
        // large. Defer large runs until all matching counts have been checked.
        final N.PendingOccurrences<V> pending = defaultValue == null && source.size() > N.MAX_ARRAY_SIZE ? new N.PendingOccurrences<>() : null;
        final ObjIterator<?> iter = ObjIterator.of(source);
        while (iter.hasNext()) {
            final long run = iter.repeatedPrefixSize();
            final Object key = iter.next();
            final V value = map.get(key);
            final long copies = run > 1 && N.isBuiltinScalar(key) ? run : 1;
            if (copies > 1) {
                iter.advanceBatch(copies - 1);
            }
            if (value != null || defaultValue != null) {
                N.appendSelected(result, pending, value == null ? defaultValue : value, copies);
            }
        }

        if (pending != null) {
            pending.finish(result);
        }

        return true;
    }

    // Custom get methods, comparators and concurrent maps can give each lookup observable effects.
    private static boolean hasStableLookups(final Map<?, ?> map) {
        final Class<?> type = map.getClass();
        return type == HashMap.class || type == LinkedHashMap.class || type == IdentityHashMap.class || isMapOfClass(type);
    }

    static boolean isMapOfClass(final Class<?> type) {
        return type == IMMUTABLE_MAP || type == IMMUTABLE_SINGLETON_MAP;
    }

    private static Collection<?> stableLookupKeys(final Map<?, ?> map, final Collection<?> keys) {
        // keySet() and values() may be live views of the very map a get() reorders.
        // Even wrapped and reversed views are ordered and have one element per mapping.
        if (!(keys instanceof List<?> || keys instanceof Multiset<?>) && mayShareAccessOrder(map) && keys.size() == map.size()
                && keys.spliterator().hasCharacteristics(Spliterator.ORDERED)) {
            return Arrays.asList(keys.toArray());
        }

        return keys;
    }

    // A lookup through a second view of an access-ordered LinkedHashMap invalidates
    // the first view's iterator. Wrappers hide their backing map, so verify key and
    // value identity in encounter order without calling get(), equals() or hashCode().
    static boolean sameMappings(final Map<?, ?> first, final Map<?, ?> second) {
        if (first == second) {
            return true;
        }

        if (first == null || second == null || !mayShareAccessOrder(first) || !mayShareAccessOrder(second)
                || (first instanceof LinkedHashMap && second instanceof LinkedHashMap) || first.size() != second.size() || first.isEmpty()) {
            return false;
        }

        final Iterator<? extends Map.Entry<?, ?>> left = first.entrySet().iterator();
        final Iterator<? extends Map.Entry<?, ?>> right = second.entrySet().iterator();
        if (!left.hasNext() || !right.hasNext()) {
            return false;
        }

        final Map.Entry<?, ?> head = left.next();
        final Object headKey = head.getKey();
        final Object headValue = head.getValue();
        final Map.Entry<?, ?> rightHead = right.next();
        if (headKey == rightHead.getKey() && headValue == rightHead.getValue()) {
            return sameRemainingMappings(left, right);
        }

        // A reversed view encounters the same entries from the other end.
        if (first instanceof SequencedMap<?, ?> sequenced) {
            return sameRemainingMappings(sequenced.reversed().entrySet().iterator(), second.entrySet().iterator());
        } else if (second instanceof SequencedMap<?, ?> sequenced) {
            return sameRemainingMappings(first.entrySet().iterator(), sequenced.reversed().entrySet().iterator());
        }

        // Two ordinary wrappers may both hide the sequenced interface. Only buffer
        // entries if the endpoints agree with a reversed traversal.
        Map.Entry<?, ?> tail = null;
        while (right.hasNext()) {
            tail = right.next();
        }

        return tail != null && headKey == tail.getKey() && headValue == tail.getValue()
                && sameReversedMappings(first.entrySet().iterator(), new EntrySnapshot<>(second));
    }

    private static boolean sameReversedMappings(final Iterator<? extends Map.Entry<?, ?>> left, final EntrySnapshot<?, ?> right) {
        int i = right.keys.size();
        while (left.hasNext()) {
            if (i == 0) {
                return false;
            }

            final Map.Entry<?, ?> entry = left.next();
            i--;
            if (entry.getKey() != right.keys.get(i) || entry.getValue() != right.values.get(i)) {
                return false;
            }
        }

        return i == 0;
    }

    // Iterators can reuse a single entry, and later writes can invalidate live entries.
    // Store the two references directly without creating a detached entry per mapping.
    static final class EntrySnapshot<K, V> {
        final List<K> keys;
        final List<V> values;

        EntrySnapshot(final Map<? extends K, ? extends V> map) {
            this(map, map.size());
        }

        EntrySnapshot(final Map<? extends K, ? extends V> map, final int size) {
            keys = new ArrayList<>(size);
            values = new ArrayList<>(size);

            for (final Map.Entry<? extends K, ? extends V> entry : map.entrySet()) {
                keys.add(entry.getKey());
                values.add(entry.getValue());
            }
        }
    }

    // Collections.checkedMap wraps the entries and drops their ORDERED characteristic.
    // Its key set still exposes the underlying order, including for a reversed view.
    static int encounterOrder(final Map<?, ?> map) {
        if (map.getClass() == HashMap.class || map.getClass() == ConcurrentHashMap.class) {
            return 0;
        }
        if (map instanceof SequencedMap<?, ?> || map.entrySet().spliterator().hasCharacteristics(Spliterator.ORDERED)) {
            return Spliterator.ORDERED;
        }

        return map.keySet().spliterator().characteristics() & Spliterator.ORDERED;
    }

    static boolean mayShareAccessOrder(final Map<?, ?> source) {
        final Map<?, ?> map = source instanceof BiMap<?, ?> biMap ? biMap.keyMap : source;
        if (map.getClass() == HashMap.class || map instanceof SortedMap) {
            return false;
        }

        return map instanceof LinkedHashMap || map instanceof AbstractImmutableMap || (map.getClass().getModule() == Map.class.getModule()
                && (map instanceof SequencedMap || map.getClass().getEnclosingClass() == Collections.class));
    }

    private static boolean sameRemainingMappings(final Iterator<? extends Map.Entry<?, ?>> left, final Iterator<? extends Map.Entry<?, ?>> right) {
        while (left.hasNext()) {
            if (!right.hasNext() || !sameMapping(left.next(), right.next())) {
                return false;
            }
        }

        return !right.hasNext();
    }

    private static boolean sameMapping(final Map.Entry<?, ?> left, final Map.Entry<?, ?> right) {
        return left.getKey() == right.getKey() && left.getValue() == right.getValue();
    }

    /**
     * Returns a new map containing entries that are present in both input maps.
     * The intersection contains entries whose keys are present in both maps with equal values.
     * The returned map's key-value pairs are taken from the first input map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map1 = new HashMap<>();
     * map1.put("a", 1);
     * map1.put("b", 2);
     * map1.put("c", 3);
     *
     * Map<String, Integer> map2 = new HashMap<>();
     * map2.put("b", 2);
     * map2.put("c", 4);
     * map2.put("d", 5);
     *
     * // Only "b" is included because it has the same value in both maps
     * Map<String, Integer> result = Maps.intersection(map1, map2);   // result is {b=2}
     *
     * Map<String, String> map3 = new HashMap<>();
     * map3.put("x", "foo");
     * map3.put("y", "bar");
     *
     * Map<String, String> map4 = new HashMap<>();
     * map4.put("x", "foo");
     * map4.put("z", "baz");
     *
     * // Only "x" is included because it has the same value in both maps
     * Map<String, String> result2 = Maps.intersection(map3, map4);   // result2 is {x=foo}
     *
     * }</pre>
     *
     * <p>Values are compared with {@link N#deepEquals(Object, Object) N.deepEquals}, so array-valued entries are
     * matched by content (including nested arrays) rather than by reference. This is the same value
     * equality used by {@link #difference(Map, Map)} and {@link #symmetricDifference(Map, Map)}.</p>
     *
     * <p>A {@code null} or empty second map yields an empty result, since no entry can be common to it.
     * Like {@code difference} and {@code symmetricDifference}, the result mirrors the first map's runtime
     * type - and therefore its key semantics - where that type can be instantiated. Whether a key of
     * {@code map} is shared is decided by {@code map2}'s own lookup ({@code get}/{@code containsKey}).</p>
     *
     * @param <K> the type of keys in the map.
     * @param <V> the type of values in the map.
     * @param map the first input map; may be {@code null}.
     * @param map2 the second input map to find common entries with; may be {@code null}.
     * @return a new map containing entries present in both maps with equal values.
     *         If either map is {@code null} or empty, an empty map is returned.
     * @see N#intersection(int[], int[])
     * @see N#intersection(Collection, Collection)
     * @see N#commonSet(Collection, Collection)
     * @see Iterables#intersection(Set, Set)
     */
    public static <K, V> Map<K, V> intersection(final Map<K, V> map, final Map<? extends K, ? extends V> map2) {
        if (map == null) {
            return new HashMap<>();
        }

        final int mapSize = N.size(map);
        final int map2Size = N.size(map2);
        if (map2Size == 0) {
            // A custom map can use the maximum size as an eviction limit for future entries.
            return newTargetMap(map, 0, mapSize);
        }

        // Cap the speculative expected-size hint at 16 (matching difference and filter) while preserving
        // size(map) as the true upper bound for custom constructors.
        final int expectedSize = Math.min(Math.min(mapSize / 2, map2Size), 16);
        final Map<K, V> result = Maps.newTargetMap(map, expectedSize, mapSize);

        if (sameMappings(map, map2)) {
            result.putAll(map);
            return result;
        }

        for (final Map.Entry<K, V> entry : map.entrySet()) {
            final K key = entry.getKey();
            final V other = map2.get(key);
            final V value = entry.getValue();

            if (other != null ? N.deepEquals(other, value) : value == null && map2.containsKey(key)) {
                result.put(key, value);
            }
        }

        return result;
    }

    /**
     * Calculates the difference between two maps.
     * The result is a map containing only those keys from the first map whose mapped values
     * differ from (or are absent in) the second map. For each included key the value is a
     * {@link Pair} where the left element is the value from the first map and the right element
     * is a {@link Nullable} holding the value from the second map (empty {@code Nullable} when
     * the key is not present in the second map).
     * <p>Entries whose key-value pair is equal in both maps are <i>not</i> included in the result.</p>
     * <p>Values are compared with {@link N#deepEquals(Object, Object) N.deepEquals}, so array-valued entries are
     * matched by content (including nested arrays) rather than by reference; two entries holding
     * equal-content arrays are therefore treated as unchanged and excluded from the result.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map1 = N.asMap("a", 1, "b", 2, "c", 3);
     * Map<String, Integer> map2 = N.asMap("a", 1, "b", 20, "d", 4);
     *
     * Map<String, Pair<Integer, Nullable<Integer>>> diff = Maps.difference(map1, map2);
     * // diff contains:
     * // "b" -> Pair.of(2, Nullable.of(20))    // different values
     * // "c" -> Pair.of(3, Nullable.empty())   // key only in map1
     * // "a" is NOT included because it has the same value in both maps
     * }</pre>
     *
     * <p>Note that this method only returns keys from the first map. Keys that exist only in the second map
     * are not included in the result. If you need to identify keys that are unique to each map,
     * use {@link #symmetricDifference(Map, Map)} instead.</p>
     *
     * <p>If the first map is {@code null}, an empty {@code HashMap} is returned. Otherwise the result mirrors the
     * first map's runtime type where possible. A {@link BiMap} yields a map that accepts repeated values.
     * An identity key index yields an {@link IdentityHashMap}, a sorted key index yields a {@link TreeMap}
     * with its comparator, and other indexes yield a {@link LinkedHashMap}. If the second map is {@code null},
     * all values from the first map will be paired with empty {@code Nullable} objects. Whether a key of
     * {@code map} is present in {@code map2} is decided by {@code map2}'s own lookup
     * ({@code get}/{@code containsKey}).</p>
     *
     * @param <K> the type of keys in the maps.
     * @param <V> the type of values in the maps.
     * @param map the first map to compare.
     * @param map2 the second map to compare.
     * @return a map representing the difference between the two input maps.
     * @see #symmetricDifference(Map, Map)
     * @see Difference.MapDifference#of(Map, Map)
     * @see N#difference(Collection, Collection)
     * @see Iterables#difference(Set, Set)
     * @see #intersection(Map, Map)
     */
    public static <K, V> Map<K, Pair<V, Nullable<V>>> difference(final Map<K, V> map, final Map<? extends K, ? extends V> map2) {
        if (map == null) {
            return new HashMap<>();
        }

        // An empty map2 means every entry differs. Otherwise keep speculative hash-table storage small
        // while custom constructors still receive mapSize; newTargetMapForNewValues avoids inserting
        // Pair values into a BiMap whose valueMap may be a TreeMap or IdentityHashMap.
        final int mapSize = N.size(map);
        final boolean otherEmpty = N.isEmpty(map2);
        final int expectedSize = otherEmpty ? mapSize : Math.min(mapSize / 2, 16);
        final Map<K, Pair<V, Nullable<V>>> result = newTargetMapForNewValues(map, expectedSize, mapSize, false);

        if (sameMappings(map, map2)) {
            return result;
        }

        if (otherEmpty) {
            for (final Map.Entry<K, V> entry : map.entrySet()) {
                result.put(entry.getKey(), Pair.of(entry.getValue(), Nullable.empty()));
            }
        } else {
            for (final Map.Entry<K, V> entry : map.entrySet()) {
                final K key = entry.getKey();
                final V other = map2.get(key);
                final V value = entry.getValue();

                if (other == null && !map2.containsKey(key)) {
                    result.put(key, Pair.of(value, Nullable.empty()));
                } else if (!N.deepEquals(other, value)) {
                    result.put(key, Pair.of(value, Nullable.of(other)));
                }
            }
        }

        return result;
    }

    /**
     * Returns a new map containing the symmetric difference between two maps.
     * The symmetric difference includes entries whose keys are present in only one of the maps
     * or entries with the same key but different values in both maps.
     *
     * <p>For each key in the result map, the value is a pair where:</p>
     * <ul>
     * <li>If the key exists only in the first map, the pair contains the value from the first map and an empty Nullable</li>
     * <li>If the key exists only in the second map, the pair contains an empty {@code Nullable} and the value from the second map</li>
     * <li>If the key exists in both maps with different values, the pair contains both values</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map1 = N.asMap("a", 1, "b", 2, "c", 3);
     * Map<String, Integer> map2 = N.asMap("b", 2, "c", 4, "d", 5);
     *
     * Map<String, Pair<Nullable<Integer>, Nullable<Integer>>> result = Maps.symmetricDifference(map1, map2);
     * // result contains:
     * // "a" -> Pair.of(Nullable.of(1), Nullable.empty())   // key only in map1
     * // "c" -> Pair.of(Nullable.of(3), Nullable.of(4))     // different values
     * // "d" -> Pair.of(Nullable.empty(), Nullable.of(5))   // key only in map2
     * // Note: "b" is not included because it has identical values in both maps
     * }</pre>
     *
     * <p>If either input map is {@code null}, it is treated as an empty map.</p>
     *
     * <p>The result mirrors the first map's runtime type - and therefore its key semantics - where that type
     * can be instantiated, falling back to the second map's type when the first is {@code null} or empty (every
     * key then comes from the second map, and a {@code null} first map is indistinguishable from an empty one).
     * A {@link BiMap} uses the same result type as in {@link #difference(Map, Map)}, allowing two
     * keys found only in the second map to produce equal {@code Pair}s.</p>
     *
     * <p>Values are compared with {@link N#deepEquals(Object, Object) N.deepEquals}, so array-valued entries are
     * matched by content (including nested arrays) rather than by reference; two entries holding
     * equal-content arrays are therefore treated as unchanged and excluded from the result.</p>
     *
     * <p><b>Key equivalence:</b> the keys of {@code map} are looked up in {@code map2} with {@code map2}'s own
     * lookup, and the keys of {@code map2} in {@code map} with {@code map}'s lookup. When the two maps use
     * different key equivalences - a comparator- or identity-based map against an equals-based one - the
     * result is unspecified: an entry may be missing from it or be reported twice. Compare maps with the same
     * key equivalence.</p>
     *
     * @param <K> the type of keys in the maps.
     * @param <V> the type of values in the maps.
     * @param map the first input map.
     * @param map2 the second input map.
     * @return a new map containing the symmetric difference between the two input maps.
     * @see #difference(Map, Map)
     * @see N#symmetricDifference(int[], int[])
     * @see N#symmetricDifference(Collection, Collection)
     * @see Iterables#symmetricDifference(Set, Set)
     * @see #intersection(Map, Map)
     */
    public static <K, V> Map<K, Pair<Nullable<V>, Nullable<V>>> symmetricDifference(final Map<K, V> map, final Map<? extends K, ? extends V> map2) {
        // The result's key semantics must come from whichever map supplies its keys, and that is `map`
        // whenever it exists: map2 only ever contributes keys that `map.containsKey` already rejected under
        // map's own equality. The old rule - use an IdentityHashMap if *either* input was one - could
        // therefore drop equals-based keys copied out of a HashMap into an identity-keyed result, where
        // result.get(key) then missed entries the map visibly contained. newTargetMap already mirrors an
        // IdentityHashMap first argument, exactly as difference(Map, Map) and intersection(Map, Map) do.
        // An EMPTY map supplies no keys either, so it hands the template to map2 exactly as a null one does;
        // choosing by `map == null` alone made symmetricDifference(null, m2) and
        // symmetricDifference(emptyMap, m2) disagree on the result's type and key semantics, although the doc
        // treats a null map as empty. When map2 is null as well, keep map's own type (there are no keys).
        final int mapSize = N.size(map);
        final int map2Size = N.size(map2);
        final Map<? extends K, ?> template = mapSize == 0 && map2 != null ? map2 : map;
        // With one empty input the output size is known. Otherwise keep speculative hash-table storage small;
        // custom constructors still receive the saturated sum as maxSize below.
        final int expectedSize = mapSize > 0 && map2Size > 0 ? Math.min(Math.max(mapSize, map2Size), 16) : Math.max(mapSize, map2Size);
        // newTargetMapForNewValues: a BiMap template would reject two map2-only keys with equal values,
        // whose result Pairs are equal.
        // The upper bound is the saturated SUM of the sizes (every key of both maps can differ), not the max.
        final int maxSize = (int) Math.min((long) mapSize + map2Size, Integer.MAX_VALUE);
        final Map<K, Pair<Nullable<V>, Nullable<V>>> result = newTargetMapForNewValues(template, expectedSize, maxSize, false);

        if (mapSize == 0 && map2Size == 0 || sameMappings(map, map2)) {
            return result;
        }

        if (map2Size == 0) {
            for (final Map.Entry<K, V> entry : map.entrySet()) {
                result.put(entry.getKey(), Pair.of(Nullable.of(entry.getValue()), Nullable.empty()));
            }
        } else if (mapSize == 0) {
            for (final Map.Entry<? extends K, ? extends V> entry : map2.entrySet()) {
                result.put(entry.getKey(), Pair.of(Nullable.empty(), Nullable.of(entry.getValue())));
            }
        } else {
            for (final Map.Entry<K, V> entry : map.entrySet()) {
                final K key = entry.getKey();
                final V other = map2.get(key);
                final V value = entry.getValue();

                if (other == null && !map2.containsKey(key)) {
                    result.put(key, Pair.of(Nullable.of(value), Nullable.empty()));
                } else if (!N.deepEquals(other, value)) {
                    result.put(key, Pair.of(Nullable.of(value), Nullable.of(other)));
                }
            }

            for (final Map.Entry<? extends K, ? extends V> entry : map2.entrySet()) {
                final K key = entry.getKey();
                if (!map.containsKey(key)) {
                    result.put(key, Pair.of(Nullable.empty(), Nullable.of(entry.getValue())));
                }
            }
        }

        return result;
    }

    /**
     * Checks if the specified map contains the specified entry.
     *
     * <p><b>Note:</b> A {@code null} entry is tolerated here ({@code false} is returned), matching
     * the companion {@link #removeEntry(Map, Map.Entry)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     *
     * Map.Entry<String, Integer> entry1 = new AbstractMap.SimpleEntry<>("a", 1);
     * Map.Entry<String, Integer> entry2 = new AbstractMap.SimpleEntry<>("a", 2);
     *
     * // contains1 = true
     * boolean contains1 = Maps.containsEntry(map, entry1);
     *
     * boolean contains2 = Maps.containsEntry(map, entry2);
     * // contains2 = false (value doesn't match)
     * }</pre>
     *
     * @param map the map to check, may be {@code null}.
     * @param entry the entry to check for, may be {@code null}.
     * @return {@code true} if the map contains the specified entry; {@code false} otherwise,
     *         including when {@code map} or {@code entry} is {@code null}.
     * @see #removeEntry(Map, Map.Entry)
     */
    public static boolean containsEntry(final Map<?, ?> map, final Map.Entry<?, ?> entry) {
        if (entry == null) {
            return false;
        }

        return containsEntry(map, entry.getKey(), entry.getValue());
    }

    /**
     * Checks if the specified map contains the specified key-value pair.
     *
     * <p><b>Value equality:</b> values are compared with {@link N#deepEquals(Object, Object) N.deepEquals}, so
     * array-valued entries are matched by content (including nested arrays). This is the same value
     * equality used by {@link #intersection(Map, Map)}, {@link #difference(Map, Map)} and
     * {@link #symmetricDifference(Map, Map)}, and it is a deliberate divergence from
     * {@link Map#remove(Object, Object)}/{@link Map#replace(Object, Object, Object)}, which use
     * {@link java.util.Objects#equals(Object, Object)} and therefore compare arrays by identity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", null);
     *
     * // contains1 = true
     * boolean contains1 = Maps.containsEntry(map, "a", 1);
     *
     * // contains2 = false
     * boolean contains2 = Maps.containsEntry(map, "a", 2);
     *
     * // contains3 = true
     * boolean contains3 = Maps.containsEntry(map, "b", null);
     *
     * boolean contains4 = Maps.containsEntry(map, "c", null);
     * // contains4 = false (key not present)
     * }</pre>
     *
     * @param map the map to be checked.
     * @param key the key whose presence in the map is to be tested.
     * @param value the value whose presence in the map is to be tested.
     * @return {@code true} if the map contains the specified key-value pair, {@code false} otherwise - including
     *         when {@code map} rejects {@code key} with a {@link NullPointerException} or {@link ClassCastException}
     *         (a {@code null} key on a {@code ConcurrentHashMap}, an {@code Integer} key on a {@code TreeMap<String, ?>}),
     *         as {@link java.util.AbstractMap#equals(Object)} treats such a key: a map cannot contain a key it
     *         cannot hold.
     * @see N#deepEquals(Object, Object) N.deepEquals(Object, Object)
     */
    public static boolean containsEntry(final Map<?, ?> map, final Object key, final Object value) {
        if (N.isEmpty(map)) {
            return false;
        }

        // getOrDefaultByPresence answers NONE for an absent key AND for a key the map rejects outright (NPE/CCE
        // from its lookup), which used to escape from this null-tolerant query.
        final Object val = getOrDefaultByPresence(map, key);

        // deepEquals, not equals: this must agree with intersection/difference/symmetricDifference, which
        // compare array-valued entries by content. N.equals delegates to Objects.equals, under which two
        // equal-content arrays are unequal - so the query and the set operations used to contradict each other.
        return val != NONE && N.deepEquals(val, value);
    }

    /**
     * Puts if the specified key is not already associated with a value (or is mapped to {@code null}).
     *
     * <p>Here, absent means the key is missing from the specified map or maps to {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> map = new HashMap<>();
     * map.put("key1", "value1");
     * map.put("key2", null);
     *
     * // result1 = "value1" (key1 already has a non-null value, not changed)
     * // map = {key1=value1, key2=null}
     * String result1 = Maps.putIfAbsent(map, "key1", "newValue");
     *
     * // result2 = null (key2 was null, now set to value2)
     * // map = {key1=value1, key2=value2}
     * String result2 = Maps.putIfAbsent(map, "key2", "value2");
     *
     * String result3 = Maps.putIfAbsent(map, "key3", "value3");
     * // result3 = null (key3 was absent, now set to value3)
     * // map = {key1=value1, key2=value2, key3=value3}
     * }</pre>
     *
     * <p><b>A {@code null} {@code value} is stored, not rejected</b> - by this method, that is - exactly as
     * {@link Map#putIfAbsent(Object, Object)} stores one. Whether the store then succeeds is the supplied
     * map's decision: a map that forbids {@code null} values, such as {@link java.util.concurrent.ConcurrentHashMap}
     * or {@link java.util.Hashtable}, throws {@link NullPointerException} from its own {@code put}.
     * On a map that does permit them, the key then exists but is still <em>absent</em>
     * under this class's present/absent model (see the class documentation), so a later call with the same
     * key writes again rather than treating the mapping as established. Use
     * {@link #getOrPutIfAbsent(Map, Object, Supplier)} when the stored value must be non-{@code null}.</p>
     *
     * @param <K> the key type.
     * @param <V> the value type.
     * @param map the map to put the value in; must not be {@code null}.
     * @param key the key to associate the value with.
     * @param value the value to put if the key is absent; may be {@code null}, in which case {@code null} is
     *        stored - provided the supplied map permits {@code null} values.
     * @return the existing {@code non-null} value associated with the specified key, or {@code null} if the key was absent or mapped to {@code null} (in which case the new value is put).
     * @throws IllegalArgumentException if {@code map} is {@code null}.
     * @see Map#putIfAbsent(Object, Object)
     * @see #putIfAbsent(Map, Object, Supplier)
     */
    @MayReturnNull
    public static <K, V> V putIfAbsent(final Map<K, V> map, final K key, final V value) throws IllegalArgumentException {
        N.checkArgNotNull(map, cs.map);

        V v = map.get(key);

        if (v == null) {
            v = map.put(key, value);
        }

        return v;
    }

    /**
     * Puts a supplied value if the specified key is not already associated with a value (or is mapped to
     * {@code null}).
     *
     * <p>Here, absent means the key is missing from the specified map or maps to {@code null}.
     * The {@code supplier} is invoked exactly once per call when the key is absent. This behaves
     * uniformly for every map type (including a {@link java.util.concurrent.ConcurrentMap}): it
     * always returns the <em>previous</em> value, never the newly created one.</p>
     *
     * <p>Pass the supplier as a typed {@code Supplier} local variable or wrap it with
     * {@code Fn.s(...)}. A bare lambda or inexact method reference such as {@code ArrayList::new}
     * can be ambiguous: {@code putIfAbsent(map, key, () -> v)} is an
     * ambiguous method call against {@link #putIfAbsent(Map, Object, Object)}. On a
     * {@code Map<K, Object>} any {@code Supplier<?>} is itself a valid value, so even a typed
     * variable stays ambiguous; use a narrower map value type or perform the lookup and insertion explicitly.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, List<String>> map = new HashMap<>();
     * map.put("key1", Arrays.asList("a", "b"));
     * // Declare the supplier explicitly to avoid overload ambiguity with putIfAbsent(map, key, value)
     * Supplier<List<String>> supplier = ArrayList::new;
     *
     * // Supplier is only called when the key is absent
     * // result1 = [a, b] (key1 already has a non-null value, supplier not called)
     * // map = {key1=[a, b]}
     * List<String> result1 = Maps.putIfAbsent(map, "key1", supplier);
     *
     * List<String> result2 = Maps.putIfAbsent(map, "key2", supplier);
     * // result2 = null (key2 was absent, supplier called and value set)
     * // map = {key1=[a, b], key2=[]}
     * }</pre>
     *
     * <p><b>Note:</b> Like {@link Map#putIfAbsent(Object, Object)}, this returns the <em>previous</em>
     * value, so it returns {@code null} whenever the key was absent or mapped to {@code null}. If you
     * instead want the value that ends up associated with the key (the existing one, or the one just
     * created by the supplier), use {@link #getOrPutIfAbsent(Map, Object, Supplier)}.</p>
     *
     * <p><b>A {@code null} from the supplier is stored, not rejected</b> by this method, matching
     * {@link #putIfAbsent(Map, Object, Object)} with a {@code null} value and
     * {@link Map#putIfAbsent(Object, Object)}. As there, a map that forbids {@code null} values throws
     * {@link NullPointerException} from its own {@code put}. On a map that permits them, the key then
     * exists but is still <em>absent</em> under this
     * class's present/absent model, so a later call runs the supplier again and overwrites. Use
     * {@link #getOrPutIfAbsent(Map, Object, Supplier)}, which rejects a {@code null} supplier result with
     * {@link NullPointerException}, when the stored value must be non-{@code null}.</p>
     *
     * @param <K> the key type.
     * @param <V> the value type.
     * @param map the map to put the value in; must not be {@code null}.
     * @param key the key to associate the value with.
     * @param supplier the supplier to get the value from if the key is absent; must not be {@code null}, but
     *        may itself return {@code null}, in which case {@code null} is stored - provided the supplied
     *        map permits {@code null} values
     * @return the existing {@code non-null} value associated with the specified key, or {@code null} if the
     *         key was absent or mapped to {@code null} (in which case the supplier is invoked and its
     *         value is put).
     * @throws IllegalArgumentException if {@code map} or {@code supplier} is {@code null}.
     * @see Map#putIfAbsent(Object, Object)
     * @see #putIfAbsent(Map, Object, Object)
     * @see #getOrPutIfAbsent(Map, Object, Supplier)
     */
    @MayReturnNull
    public static <K, V> V putIfAbsent(final Map<K, V> map, final K key, final Supplier<? extends V> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(map, cs.map);
        N.checkArgNotNull(supplier, cs.supplier);

        V v = map.get(key);

        if (v == null) {
            v = map.put(key, supplier.get());
        }

        return v;
    }

    /**
     * Puts all entries from the source map into the target map, but only if the key passes the specified filter predicate.
     * This method iterates through all entries in the source map and adds them to the target map if the key satisfies the filter condition.
     * The target map is modified in place.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> target = new HashMap<>();
     * target.put("a", 1);
     *
     * Map<String, Integer> source = new HashMap<>();
     * source.put("b", 2);
     * source.put("c", 3);
     * source.put("abc", 4);
     *
     * boolean changed = Maps.putAllIf(target, source, key -> key.length() > 1);
     * // changed: true
     * // target: {a=1, abc=4}
     * }</pre>
     *
     * @param <K> the key type.
     * @param <V> the value type.
     * @param targetMap the target map to which entries will be added; must not be {@code null}.
     * @param sourceMap the source map from which entries will be taken.
     *                  If {@code null} or empty, no action is taken and {@code false} is returned.
     * @param keyFilter a predicate that filters keys to be added to the target map
     * @return {@code true} if any source entry passed the filter and was put into the target map,
     *         {@code false} otherwise. A {@code true} result does not necessarily mean that the
     *         target map's contents changed (an equal existing mapping may have been replaced).
     * @throws IllegalArgumentException if {@code targetMap} or {@code keyFilter} is {@code null}.
     */
    @Beta
    public static <K, V> boolean putAllIf(final Map<K, V> targetMap, final Map<? extends K, ? extends V> sourceMap, final Predicate<? super K> keyFilter)
            throws IllegalArgumentException {
        N.checkArgNotNull(targetMap, cs.targetMap);
        N.checkArgNotNull(keyFilter, cs.keyFilter);

        return putAllIf(targetMap, sourceMap, (key, value) -> keyFilter.test(key));
    }

    /**
     * Puts all entries from the source map into the target map, but only if the key and value pass the specified filter predicate.
     * This method iterates through all entries in the source map and adds them to the target map if both the key and value satisfy the filter condition.
     * The target map is modified in place.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> target = new HashMap<>();
     * target.put("a", 1);
     *
     * Map<String, Integer> source = new HashMap<>();
     * source.put("b", 2);
     * source.put("c", 3);
     * source.put("d", 10);
     *
     * boolean changed = Maps.putAllIf(target, source, (key, value) -> value > 2);
     * // changed: true
     * // target: {a=1, c=3, d=10}
     * }</pre>
     *
     * @param <K> the key type.
     * @param <V> the value type.
     * @param targetMap the target map to which entries will be added; must not be {@code null}.
     * @param sourceMap the source map from which entries will be taken.
     *                  If {@code null} or empty, no action is taken and {@code false} is returned.
     * @param entryFilter a predicate that filters keys and values to be added to the target map
     * @return {@code true} if any source entry passed the filter and was put into the target map,
     *         {@code false} otherwise. A {@code true} result does not necessarily mean that the
     *         target map's contents changed (an equal existing mapping may have been replaced).
     * @throws IllegalArgumentException if {@code targetMap} or {@code entryFilter} is {@code null}.
     */
    @Beta
    public static <K, V> boolean putAllIf(final Map<K, V> targetMap, final Map<? extends K, ? extends V> sourceMap,
            final BiPredicate<? super K, ? super V> entryFilter) throws IllegalArgumentException {
        N.checkArgNotNull(targetMap, cs.targetMap);
        N.checkArgNotNull(entryFilter, cs.entryFilter);

        if (N.isEmpty(sourceMap)) {
            return false;
        }

        // A put can reorder or structurally modify an entry that the source view is still visiting,
        // except on standard JDK maps whose put() on an existing key updates in place without reordering.
        final boolean needsSnapshot = sourceMap == targetMap ? !isPutSafeDuringSelfIteration(targetMap) : sameMappings(sourceMap, targetMap);
        boolean anyPut = false;

        if (needsSnapshot) {
            final EntrySnapshot<K, V> entries = new EntrySnapshot<>(sourceMap);
            for (int i = 0, size = entries.keys.size(); i < size; i++) {
                final K key = entries.keys.get(i);
                final V value = entries.values.get(i);
                if (entryFilter.test(key, value)) {
                    targetMap.put(key, value);
                    anyPut = true;
                }
            }
        } else {
            for (final Map.Entry<? extends K, ? extends V> entry : sourceMap.entrySet()) {
                if (entryFilter.test(entry.getKey(), entry.getValue())) {
                    targetMap.put(entry.getKey(), entry.getValue());
                    anyPut = true;
                }
            }
        }

        return anyPut;
    }

    // Standard JDK maps whose put(existingKey, value) updates the value in place without
    // incrementing modCount, expunging entries, or changing iteration order.
    private static boolean isPutSafeDuringSelfIteration(final Map<?, ?> map) {
        final Class<?> cls = map.getClass();
        return cls == HashMap.class || cls == TreeMap.class || cls == ConcurrentHashMap.class || cls == ConcurrentSkipListMap.class || cls == EnumMap.class
                || cls == IdentityHashMap.class || cls == Hashtable.class;
    }

    /**
     * Merges the given non-{@code null} value into the map for the specified key, mirroring
     * {@link Map#merge(Object, Object, BiFunction)} as a static helper that behaves uniformly across map types.
     *
     * <p>If the key is absent (missing or mapped to {@code null}), it is associated with {@code value} and the
     * {@code mergeFunction} is not invoked. Otherwise the {@code mergeFunction} is applied to the existing value
     * (first argument) and {@code value} (second argument); if it returns a non-{@code null} result the key is
     * re-associated with it, and if it returns {@code null} the key is removed. The resulting value (or
     * {@code null} when the key was removed) is returned.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> counts = new HashMap<>();
     *
     * // Absent key -> stored directly, mergeFunction not called
     * Maps.merge(counts, "a", 1, Integer::sum);   // returns 1; counts = {a=1}
     *
     * // Present key -> existing value combined with the new value
     * Maps.merge(counts, "a", 5, Integer::sum);   // returns 6; counts = {a=6}
     *
     * // mergeFunction returning null removes the entry
     * Maps.merge(counts, "a", 6, (oldV, v) -> oldV.equals(v) ? null : oldV + v);
     * // returns null; counts = {} ("a" removed)
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param map the map in which the value is to be merged; must not be {@code null}.
     * @param key the key with which the resulting value is to be associated.
     * @param value the non-{@code null} value to merge with the existing value, or to store directly if the key
     *        is absent.
     * @param mergeFunction the function combining the existing value and {@code value} when the key is present;
     * A {@code null} result removes the key.
     * @return the new value associated with the key, or {@code null} if the key was removed (because
     *         {@code mergeFunction} returned {@code null}).
     * @throws IllegalArgumentException if {@code map} or {@code value} is {@code null}, or if {@code mergeFunction}
     *         is {@code null}.
     * @see Map#merge(Object, Object, BiFunction)
     */
    @MayReturnNull
    public static <K, V> V merge(final Map<K, V> map, final K key, final V value, final BiFunction<? super V, ? super V, ? extends V> mergeFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(map, cs.map);
        N.checkArgNotNull(value, cs.value);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        final V oldValue = map.get(key);
        final V newValue = oldValue == null ? value : mergeFunction.apply(oldValue, value);

        if (newValue == null) {
            map.remove(key);
        } else {
            map.put(key, newValue);
        }

        return newValue;
    }

    /**
     * Removes the specified entry from the map.
     *
     * <p><b>Note:</b> A {@code null} entry is tolerated here ({@code false} is returned), matching
     * the companion {@link #containsEntry(Map, Map.Entry)}. This keeps the query/mutate idiom
     * {@code if (containsEntry(m, e)) removeEntry(m, e)} safe for a {@code null} entry.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * Map.Entry<String, Integer> entry = N.newEntry("a", 1);
     * boolean removed = Maps.removeEntry(map, entry);   // returns true; map is {b=2}
     * }</pre>
     *
     * @param map the map from which the entry is to be removed.
     * @param entry the entry to be removed from the map, may be {@code null}.
     * @return {@code true} if the entry was removed, {@code false} otherwise, including when
     *         {@code map} or {@code entry} is {@code null}.
     * @see Map#remove(Object, Object)
     */
    public static boolean removeEntry(final Map<?, ?> map, final Map.Entry<?, ?> entry) {
        if (entry == null) {
            return false;
        }

        return removeEntry(map, entry.getKey(), entry.getValue());
    }

    /**
     * Removes the specified key-value pair from the map.
     * This method removes an entry from the map only if the key is mapped to the specified value.
     * If the key is not present in the map or is mapped to a different value, the map remains unchanged.
     *
     * <p><b>Value equality:</b> values are compared with {@link N#deepEquals(Object, Object) N.deepEquals}, so
     * array-valued entries are matched by content (including nested arrays). This is the same value
     * equality used by {@link #intersection(Map, Map)}, {@link #difference(Map, Map)} and
     * {@link #symmetricDifference(Map, Map)}, and it is a deliberate divergence from
     * {@link Map#remove(Object, Object)}/{@link Map#replace(Object, Object, Object)}, which use
     * {@link java.util.Objects#equals(Object, Object)} and therefore compare arrays by identity.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     *
     * boolean removed1 = Maps.removeEntry(map, "a", 1);  // returns true; map is {b=2}
     * boolean removed2 = Maps.removeEntry(map, "b", 3);  // returns false; value does not match
     * }</pre>
     *
     * @param map the map from which the entry is to be removed.
     * @param key the key whose associated value is to be removed.
     * @param value the value to be removed.
     * @return {@code true} if the entry was removed, {@code false} otherwise - including when {@code map}
     *         rejects {@code key} with a {@link NullPointerException} or {@link ClassCastException}, exactly as
     *         {@link #containsEntry(Map, Object, Object)} answers {@code false} for it.
     * @see Map#remove(Object, Object)
     */
    public static boolean removeEntry(final Map<?, ?> map, final Object key, final Object value) {
        if (N.isEmpty(map)) {
            return false;
        }

        // NONE for an absent key and for a key the map rejects (NPE/CCE): see containsEntry(Map, Object, Object).
        final Object curValue = getOrDefaultByPresence(map, key);

        // deepEquals: see containsEntry(Map, Object, Object) - the query and the removal must agree.
        if (curValue == NONE || !N.deepEquals(curValue, value)) {
            return false;
        }

        //noinspection SuspiciousMethodCalls
        map.remove(key);
        return true;
    }

    /**
     * Removes the specified entries from the map.
     * This method removes all entries from the map that have matching key-value pairs in the entriesToRemove map.
     * An entry is removed only if both the key and the value match, values being compared with
     * {@link N#deepEquals(Object, Object) N.deepEquals} (see below).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * map.put("c", 3);
     *
     * Map<String, Integer> entriesToRemove = new HashMap<>();
     * entriesToRemove.put("a", 1);
     * entriesToRemove.put("b", 5);
     *
     * boolean changed = Maps.removeEntries(map, entriesToRemove);
     * // changed: true
     * // map: {b=2, c=3}  // Only "a"=1 was removed
     * }</pre>
     *
     * <p>{@code entriesToRemove} may be {@code map} itself or another view backed by it.</p>
     *
     * <p><b>Value equality:</b> values are compared with {@link N#deepEquals(Object, Object) N.deepEquals}, so
     * array-valued entries are matched by content (including nested arrays). This is the same value
     * equality used by {@link #intersection(Map, Map)}, {@link #difference(Map, Map)} and
     * {@link #symmetricDifference(Map, Map)}, and it is a deliberate divergence from
     * {@link Map#remove(Object, Object)}/{@link Map#replace(Object, Object, Object)}, which use
     * {@link java.util.Objects#equals(Object, Object)} and therefore compare arrays by identity.</p>
     *
     * @param map the map from which the entries are to be removed.
     * @param entriesToRemove the map containing the entries to be removed.
     * @return {@code true} if any entries were removed, {@code false} otherwise.
     */
    public static boolean removeEntries(final Map<?, ?> map, final Map<?, ?> entriesToRemove) {
        if (N.isEmpty(map) || N.isEmpty(entriesToRemove)) {
            return false;
        }

        // Track removals directly rather than comparing map.size() before/after: size() can change without this call
        // removing anything (e.g. a WeakHashMap expunging cleared keys). This is not an atomicity guarantee for maps
        // modified concurrently. A null return still counts when the key was present with a null value.
        boolean removed = false;

        // Even with separate storage, a key's hashCode or a stored value's equals can
        // change the candidate map. Snapshot before the first such callback. Up to
        // that point the candidate mappings and encounter order cannot have changed.
        final boolean immutable = isMapOfClass(entriesToRemove.getClass());
        int processed = 0;
        if (immutable || (map != entriesToRemove && hasStableLookups(map) && hasStableLookups(entriesToRemove))) {
            final boolean checkKeys = !immutable && map.getClass() != IdentityHashMap.class;
            for (final Map.Entry<?, ?> entry : entriesToRemove.entrySet()) {
                final Object key = entry.getKey();
                if (checkKeys && !N.isBuiltinScalar(key)) {
                    break;
                }

                final Object current = map.get(key);
                final Object value = entry.getValue();
                if (!immutable && current != value && value != null && !N.isBuiltinScalar(current)) {
                    break;
                }

                removed |= removeMatchingEntry(map, key, current, value);
                processed++;
            }

            if (processed == entriesToRemove.size()) {
                return removed;
            }
        }

        final EntrySnapshot<?, ?> entries = new EntrySnapshot<>(entriesToRemove);
        for (int i = processed, len = entries.keys.size(); i < len; i++) {
            final Object key = entries.keys.get(i);
            removed |= removeMatchingEntry(map, key, map.get(key), entries.values.get(i));
        }

        return removed;
    }

    private static boolean removeMatchingEntry(final Map<?, ?> map, final Object key, final Object current, final Object value) {
        // deepEquals: see containsEntry(Map, Object, Object).
        return N.deepEquals(current, value) && (current != null || map.containsKey(key)) && (map.remove(key) != null || current == null);
    }

    /**
     * Removes the specified keys from the map.
     * This method removes all entries from the map whose keys are contained in the provided collection.
     * If any of the keys in the collection are not present in the map, they are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * map.put("c", 3);
     *
     * List<String> keysToRemove = Arrays.asList("a", "c", "d");
     * boolean changed = Maps.removeKeys(map, keysToRemove);
     * // changed: true
     * // map: {b=2}
     * }</pre>
     *
     * <p>{@code keysToRemove} may be a live view backed by {@code map}, such as {@link Map#keySet()}.</p>
     *
     * @param map the map from which the keys are to be removed.
     * @param keysToRemove the collection of keys to be removed from the map.
     * @return {@code true} if any keys were removed, {@code false} otherwise.
     */
    public static boolean removeKeys(final Map<?, ?> map, final Collection<?> keysToRemove) {
        if (N.isEmpty(map) || N.isEmpty(keysToRemove)) {
            return false;
        }

        // Track removals directly rather than comparing map.size() before/after (see removeEntries); containsKey is
        // consulted only until the first removal, so a present key mapped to null still reports true.
        boolean removed = false;
        // Even a separate mutable list can be changed by a key's hashCode. Only
        // identity lookups on a plain map rule out callbacks on mutable list keys.
        final Collection<?> source = N.setElements(keysToRemove);
        final List<?> keys = source instanceof List<?> list
                && (InternalUtil.isJdkImmutableList(list) || (map.getClass() == IdentityHashMap.class && InternalUtil.isIndexReadable(list))) ? list : null;
        final Object[] snapshot = keys == null ? source.toArray() : null;

        for (int i = 0, len = keys == null ? snapshot.length : keys.size(); i < len; i++) {
            final Object key = keys == null ? snapshot[i] : keys.get(i);

            if (removed) {
                map.remove(key);
            } else if (map.containsKey(key)) {
                map.remove(key);
                removed = true;
            }
        }

        return removed;
    }

    /**
     * Removes entries from the specified map that match the given filter predicate.
     * This method iterates through all entries in the map and removes those that satisfy the filter condition.
     * The map is modified in place.
     *
     * <p>For a non-mutating snapshot containing the matching entries, use
     * {@link #filter(Map, Predicate)}.</p>
     *
     * <p><b>All matches are decided before any entry is removed</b>, and this is a contract, not an
     * implementation detail: the whole map is scanned first and the matching keys are removed only after the
     * scan completes. Three consequences follow, all of which differ from delegating to
     * {@code map.entrySet().removeIf(..)}:</p>
     * <ul>
     *   <li>If {@code filter} throws, this method removes no entries; earlier matches are retained.
     *       Mutations made by the filter itself are not rolled back. A view-based removal may remove
     *       earlier matches before the failure.</li>
     *   <li>A map that rejects removal is only rejected when there is something to remove: on an
     *       unmodifiable map a filter that matches nothing returns {@code false} rather than throwing
     *       {@link UnsupportedOperationException}, because {@code Map.remove} is never reached.
     *       {@code map.entrySet().removeIf(..)} may throw even when no entry matches, depending on the view implementation.</li>
     *   <li>Removal is by key, so on a concurrent map an entry whose value changed after the scan is still
     *       removed - the decision is the one the filter made, not a re-test at removal time. Removal is
     *       therefore not atomic with the test; coordinate externally if that matters.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * map.put("c", 3);
     *
     * boolean changed = Maps.removeIf(map, entry -> entry.getValue() > 1);
     * // changed: true
     * // map: {a=1}
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param map the map from which entries are to be removed.
     * @param filter the predicate used to determine which entries to remove.
     * @return {@code true} if one or more entries were removed, {@code false} otherwise.
     * @throws IllegalArgumentException if {@code filter} is {@code null}.
     */
    public static <K, V> boolean removeIf(final Map<K, V> map, final Predicate<? super Map.Entry<K, V>> filter) throws IllegalArgumentException {
        N.checkArgNotNull(filter, cs.filter);

        if (N.isEmpty(map)) {
            return false;
        }

        List<K> keysToRemove = null;

        for (final Map.Entry<K, V> entry : map.entrySet()) {
            if (filter.test(entry)) {
                if (keysToRemove == null) {
                    keysToRemove = new ArrayList<>(REMOVAL_KEYS_INIT_CAPACITY);
                }

                keysToRemove.add(entry.getKey());
            }
        }

        if (N.notEmpty(keysToRemove)) {
            for (final K key : keysToRemove) {
                map.remove(key);
            }

            return true;
        }

        return false;
    }

    /**
     * Removes entries from the specified map that match the given filter predicate based on key and value.
     * This method iterates through all entries in the map and removes those whose key and value satisfy the filter condition.
     * The map is modified in place.
     *
     * <p>For a non-mutating snapshot containing the matching entries, use
     * {@link #filter(Map, BiPredicate)}.</p>
     *
     * <p><b>All matches are decided before any entry is removed</b>, and this is a contract, not an
     * implementation detail: the whole map is scanned first and the matching keys are removed only after the
     * scan completes. Three consequences follow, all of which differ from delegating to
     * {@code map.entrySet().removeIf(..)}:</p>
     * <ul>
     *   <li>If {@code filter} throws, this method removes no entries; earlier matches are retained.
     *       Mutations made by the filter itself are not rolled back. A view-based removal may remove
     *       earlier matches before the failure.</li>
     *   <li>A map that rejects removal is only rejected when there is something to remove: on an
     *       unmodifiable map a filter that matches nothing returns {@code false} rather than throwing
     *       {@link UnsupportedOperationException}, because {@code Map.remove} is never reached.
     *       {@code map.entrySet().removeIf(..)} may throw even when no entry matches, depending on the view implementation.</li>
     *   <li>Removal is by key, so on a concurrent map an entry whose value changed after the scan is still
     *       removed - the decision is the one the filter made, not a re-test at removal time. Removal is
     *       therefore not atomic with the test; coordinate externally if that matters.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("apple", 1);
     * map.put("banana", 2);
     * map.put("cherry", 3);
     *
     * boolean changed = Maps.removeIf(map, (key, value) -> key.length() > 5 && value > 1);
     * // changed: true
     * // map: {apple=1}  // "banana" and "cherry" were removed (both have length > 5 and value > 1)
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param map the map from which entries are to be removed.
     * @param filter the predicate used to determine which entries to remove.
     * @return {@code true} if one or more entries were removed, {@code false} otherwise.
     * @throws IllegalArgumentException if {@code filter} is {@code null}.
     */
    public static <K, V> boolean removeIf(final Map<K, V> map, final BiPredicate<? super K, ? super V> filter) throws IllegalArgumentException {
        N.checkArgNotNull(filter, cs.filter);

        return removeIf(map, entry -> filter.test(entry.getKey(), entry.getValue()));
    }

    /**
     * Removes entries from the specified map that match the given key filter predicate.
     * This method iterates through all entries in the map and removes those whose keys satisfy the filter condition.
     * The map is modified in place.
     *
     * <p>For a non-mutating snapshot containing entries with matching keys, use
     * {@link #filterByKey(Map, Predicate)}.</p>
     *
     * <p><b>All matches are decided before any entry is removed</b>, and this is a contract, not an
     * implementation detail: the whole map is scanned first and the matching keys are removed only after the
     * scan completes. Three consequences follow, all of which differ from delegating to
     * {@code map.keySet().removeIf(..)}:</p>
     * <ul>
     *   <li>If {@code filter} throws, this method removes no entries; earlier matches are retained.
     *       Mutations made by the filter itself are not rolled back. A view-based removal may remove
     *       earlier matches before the failure.</li>
     *   <li>A map that rejects removal is only rejected when there is something to remove: on an
     *       unmodifiable map a filter that matches nothing returns {@code false} rather than throwing
     *       {@link UnsupportedOperationException}, because {@code Map.remove} is never reached.
     *       {@code map.keySet().removeIf(..)} may throw even when no entry matches, depending on the view implementation.</li>
     *   <li>Removal is by key, so on a concurrent map an entry whose value changed after the scan is still
     *       removed - the decision is the one the filter made, not a re-test at removal time. Removal is
     *       therefore not atomic with the test; coordinate externally if that matters.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("apple", 1);
     * map.put("banana", 2);
     * map.put("cherry", 3);
     *
     * boolean changed = Maps.removeIfKey(map, key -> key.startsWith("b"));
     * // changed: true
     * // map: {apple=1, cherry=3}
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param map the map from which entries are to be removed.
     * @param filter the predicate used to determine which keys to remove.
     * @return {@code true} if one or more entries were removed, {@code false} otherwise.
     * @throws IllegalArgumentException if {@code filter} is {@code null}.
     * @see #filterByKey(Map, Predicate)
     */
    public static <K> boolean removeIfKey(final Map<K, ?> map, final Predicate<? super K> filter) throws IllegalArgumentException {
        N.checkArgNotNull(filter, cs.filter);

        if (N.isEmpty(map)) {
            return false;
        }

        // Collect-then-remove - see removeIf(Map, Predicate) for why this is not a view removeIf.
        List<K> keysToRemove = null;

        for (final K key : map.keySet()) {
            if (filter.test(key)) {
                if (keysToRemove == null) {
                    keysToRemove = new ArrayList<>(REMOVAL_KEYS_INIT_CAPACITY);
                }

                keysToRemove.add(key);
            }
        }

        if (N.notEmpty(keysToRemove)) {
            for (final K key : keysToRemove) {
                map.remove(key);
            }

            return true;
        }

        return false;
    }

    /**
     * Removes entries from the specified map that match the given value filter predicate.
     * This method iterates through all entries in the map and removes those whose values satisfy the filter condition.
     * The map is modified in place.
     *
     * <p>For a non-mutating snapshot containing entries with matching values, use
     * {@link #filterByValue(Map, Predicate)}.</p>
     *
     * <p><b>All matches are decided before any entry is removed</b>, and this is a contract, not an
     * implementation detail: the whole map is scanned first and the matching keys are removed only after the
     * scan completes. Three consequences follow, all of which differ from delegating to
     * {@code map.values().removeIf(..)}:</p>
     * <ul>
     *   <li>If {@code filter} throws, this method removes no entries; earlier matches are retained.
     *       Mutations made by the filter itself are not rolled back. A view-based removal may remove
     *       earlier matches before the failure.</li>
     *   <li>A map that rejects removal is only rejected when there is something to remove: on an
     *       unmodifiable map a filter that matches nothing returns {@code false} rather than throwing
     *       {@link UnsupportedOperationException}, because {@code Map.remove} is never reached.
     *       {@code map.values().removeIf(..)} may throw even when no entry matches, depending on the view implementation.</li>
     *   <li>Removal is by key, so on a concurrent map an entry whose value changed after the scan is still
     *       removed - the decision is the one the filter made, not a re-test at removal time. Removal is
     *       therefore not atomic with the test; coordinate externally if that matters.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * map.put("c", 3);
     * map.put("d", 2);
     *
     * boolean changed = Maps.removeIfValue(map, value -> value == 2);
     * // changed: true
     * // map: {a=1, c=3}
     * }</pre>
     *
     * @param <V> the type of mapped values.
     * @param map the map from which entries are to be removed.
     * @param filter the predicate used to determine which values to remove.
     * @return {@code true} if one or more entries were removed, {@code false} otherwise.
     * @throws IllegalArgumentException if {@code filter} is {@code null}.
     * @see #filterByValue(Map, Predicate)
     */
    public static <V> boolean removeIfValue(final Map<?, V> map, final Predicate<? super V> filter) throws IllegalArgumentException {
        N.checkArgNotNull(filter, cs.filter);

        return removeIf(map, entry -> filter.test(entry.getValue()));
    }

    /**
     * Replaces the entry for the specified key with the new value if the key is present in the map.
     * This method updates the value for a key only if the key exists in the map.
     * If the key is not present, the map remains unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     *
     * Integer oldValue1 = Maps.replace(map, "a", 10);  // returns 1
     * Integer oldValue2 = Maps.replace(map, "c", 30);  // returns null
     * // map: {a=10, b=2}
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param map the map in which the entry is to be replaced.
     * @param key the key with which the specified value is associated.
     * @param newValue the new value to be associated with the specified key.
     * @return the previous value associated with the specified key, or {@code null} if the map is
     *         {@code null}/empty, there was no mapping for the key, or the key was previously mapped to {@code null}.
     */
    @MayReturnNull
    public static <K, V> V replace(final Map<K, V> map, final K key, final V newValue) {
        return N.notEmpty(map) && map.containsKey(key) ? map.put(key, newValue) : null;
    }

    /**
     * Replaces the entry for the specified key only if currently mapped to the specified value.
     * This method updates the value for a key only if the current value matches the oldValue parameter.
     * If the key is not present or the current value doesn't match oldValue, the map remains unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     *
     * boolean replaced1 = Maps.replace(map, "a", 1, 10);  // returns true; map is {a=10, b=2}
     * boolean replaced2 = Maps.replace(map, "b", 3, 20);  // returns false; old value does not match
     * }</pre>
     *
     * <p><b>Value equality:</b> values are compared with {@link N#deepEquals(Object, Object) N.deepEquals}, so
     * array-valued entries are matched by content (including nested arrays). This is the same value
     * equality used by {@link #intersection(Map, Map)}, {@link #difference(Map, Map)} and
     * {@link #symmetricDifference(Map, Map)}, and it is a deliberate divergence from
     * {@link Map#remove(Object, Object)}/{@link Map#replace(Object, Object, Object)}, which use
     * {@link java.util.Objects#equals(Object, Object)} and therefore compare arrays by identity.</p>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param map the map in which the entry is to be replaced.
     * @param key the key with which the specified value is associated.
     * @param oldValue the expected current value associated with the specified key.
     * @param newValue the new value to be associated with the specified key.
     * @return {@code true} if the value was replaced, {@code false} otherwise.
     * @see N#deepEquals(Object, Object) N.deepEquals(Object, Object)
     * @see Map#replace(Object, Object, Object)
     */
    public static <K, V> boolean replace(final Map<K, V> map, final K key, final V oldValue, final V newValue) {
        if (N.isEmpty(map)) {
            return false;
        }

        final Object curValue = map.get(key);

        // deepEquals: see containsEntry(Map, Object, Object).
        if (!N.deepEquals(curValue, oldValue) || (curValue == null && !map.containsKey(key))) {
            return false;
        }

        map.put(key, newValue);
        return true;
    }

    /**
     * Replaces each entry's value with the result of applying the given function to that entry.
     * This method applies the provided function to each key-value pair in the map and updates the value with the function's result.
     * The function receives both the key and the current value as parameters.
     *
     * <p>This is a {@code null}-tolerant delegate to {@link Map#replaceAll(BiFunction)}: a {@code null} or empty
     * map is a no-op, and everything else - iteration order, fail-fast behavior, atomicity and any
     * implementation-specific override - is exactly that of the supplied map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * map.put("c", 3);
     *
     * Maps.replaceAll(map, (key, value) -> value * 10);
     * // map: {a=10, b=20, c=30}
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param map the map in which the entries are to be replaced.
     * @param function the function to apply to each entry to compute a new value.
     * @throws IllegalArgumentException if {@code function} is {@code null}.
     * @throws UnsupportedOperationException if the supplied map does not support {@code put} / {@code setValue}.
     * @throws ConcurrentModificationException if the supplied map detects a structural modification during the
     *         replacement (most JDK maps compare their modification count and fail fast).
     * @see Map#replaceAll(BiFunction)
     */
    public static <K, V> void replaceAll(final Map<K, V> map, final BiFunction<? super K, ? super V, ? extends V> function)
            throws IllegalArgumentException, UnsupportedOperationException, ConcurrentModificationException {
        N.checkArgNotNull(function, cs.function);

        if (N.isEmpty(map)) {
            return;
        }

        // Delegate rather than hand-rolling an entrySet/setValue loop: Map.replaceAll carries each
        // implementation's own fail-fast (HashMap and TreeMap compare modCount and throw
        // ConcurrentModificationException) plus any ConcurrentMap-specific override. The previous loop
        // detected concurrent removal only via an IllegalStateException from Entry.setValue, which the
        // JDK's own map entries never throw.
        map.replaceAll(function);
    }

    /**
     * Filters the entries of the specified map based on the given predicate.
     * This method creates a new map containing only the entries that satisfy the predicate condition.
     * The predicate is tested against each Map.Entry in the original map.
     * The returned map is of the same type as the input map if possible.
     *
     * <p>This method leaves the input map unchanged. To remove matching entries from the supplied
     * map in place, use {@link #removeIf(Map, Predicate)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * map.put("c", 3);
     *
     * Map<String, Integer> filtered = Maps.filter(map, entry -> entry.getValue() > 1);
     * // filtered: {b=2, c=3}
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param map the map to be filtered.
     * @param predicate the predicate used to filter the entries.
     * @return a new map containing only the entries that match the predicate.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see N#filter(Iterable, Predicate)
     * @see Iterators#filter(Iterator, Predicate)
     */
    public static <K, V> Map<K, V> filter(final Map<K, V> map, final Predicate<? super Map.Entry<K, V>> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (map == null) {
            return new HashMap<>();
        }

        // Keep the full size bound for custom constructors, and a small estimate for sparse hash maps.
        final int size = map.size();
        final Map<K, V> result = newTargetMap(map, Math.min(size, 16), size);

        for (final Map.Entry<K, V> entry : map.entrySet()) {
            if (predicate.test(entry)) {
                result.put(entry.getKey(), entry.getValue());
            }
        }

        return result;
    }

    /**
     * Filters the entries of the specified map based on the given predicate applied to key-value pairs.
     * This method creates a new map containing only the entries whose key and value satisfy the predicate condition.
     * The predicate receives both the key and value as separate parameters.
     * The returned map is of the same type as the input map if possible.
     *
     * <p>This method leaves the input map unchanged. To remove matching entries from the supplied
     * map in place, use {@link #removeIf(Map, BiPredicate)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("apple", 5);
     * map.put("banana", 2);
     * map.put("cherry", 8);
     * map.put("pear", 2);
     *
     * Map<String, Integer> filtered = Maps.filter(map, (key, value) -> key.length() > 5 || value > 4);
     * // filtered: {apple=5, banana=2, cherry=8}
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param map the map to be filtered.
     * @param predicate the predicate used to filter the entries.
     * @return a new map containing only the entries that match the predicate.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see N#filter(Iterable, Predicate)
     * @see Iterators#filter(Iterator, Predicate)
     */
    public static <K, V> Map<K, V> filter(final Map<K, V> map, final BiPredicate<? super K, ? super V> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return filter(map, entry -> predicate.test(entry.getKey(), entry.getValue()));
    }

    /**
     * Filters the entries of the specified map based on the given predicate applied to key-value pairs,
     * collecting the matching entries into a map created by the provided supplier.
     * The predicate receives both the key and value as separate parameters.
     *
     * <p>Unlike {@link #filter(Map, BiPredicate)}, which reflectively mirrors the input map's type, this
     * overload lets the caller control the result map type via {@code mapSupplier} (the size-aware
     * {@link IntFunction} convention used by {@link #zip(Iterable, Iterable, IntFunction)}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("apple", 5);
     * map.put("banana", 2);
     * map.put("cherry", 8);
     *
     * // Collect matches into a LinkedHashMap
     * LinkedHashMap<String, Integer> filtered = Maps.filter(map, (key, value) -> value > 4, LinkedHashMap::new);
     * // filtered: {apple=5, cherry=8}
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param <M> the type of the resulting map.
     * @param map the map to be filtered.
     * @param predicate the predicate used to filter the entries
     * @param mapSupplier a function that creates a new Map instance given an expected size
     * @return a new map (created by {@code mapSupplier}) containing only the entries that match the predicate;
     *         an empty map (from {@code mapSupplier.apply(0)}) if {@code map} is {@code null}.
     * @throws IllegalArgumentException if {@code predicate} or {@code mapSupplier} is {@code null}, or if {@code mapSupplier} returns the input map
     *         itself (re-putting the input's own entries into it would silently filter nothing; use {@link #removeIf(Map, BiPredicate)} to filter in
     *         place).
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see #filter(Map, BiPredicate)
     */
    public static <K, V, M extends Map<K, V>> M filter(final Map<K, V> map, final BiPredicate<? super K, ? super V> predicate,
            final IntFunction<? extends M> mapSupplier) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(predicate, cs.predicate);
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        if (map == null) {
            return N.requireNonNull(mapSupplier.apply(0), "mapSupplier returned null");
        }

        final M result = N.requireNonNull(mapSupplier.apply(map.size()), "mapSupplier returned null");

        if (result == map) {
            // Same rule as flatten/unflatten: filling the input into itself is a silent no-op.
            throw new IllegalArgumentException("mapSupplier must create a new map");
        }

        for (final Map.Entry<K, V> entry : map.entrySet()) {
            if (predicate.test(entry.getKey(), entry.getValue())) {
                result.put(entry.getKey(), entry.getValue());
            }
        }

        return result;
    }

    /**
     * Filters the entries of the specified map based on the given key predicate.
     * This method creates a new map containing only the entries whose keys satisfy the predicate condition.
     * The returned map is of the same type as the input map if possible.
     *
     * <p>This method leaves the input map unchanged. To remove entries with matching keys from the
     * supplied map in place, use {@link #removeIfKey(Map, Predicate)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("apple", 1);
     * map.put("banana", 2);
     * map.put("apricot", 3);
     *
     * Map<String, Integer> filtered = Maps.filterByKey(map, key -> key.startsWith("ap"));
     * // filtered: {apple=1, apricot=3}
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param map the map to be filtered.
     * @param predicate the predicate used to filter the keys.
     * @return a new map containing only the entries with keys that match the predicate.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #removeIfKey(Map, Predicate)
     * @see N#filter(Iterable, Predicate)
     * @see Iterators#filter(Iterator, Predicate)
     */
    public static <K, V> Map<K, V> filterByKey(final Map<K, V> map, final Predicate<? super K> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return filter(map, entry -> predicate.test(entry.getKey()));
    }

    /**
     * Filters the entries of the specified map based on the given value predicate.
     * This method creates a new map containing only the entries whose values satisfy the predicate condition.
     * The returned map is of the same type as the input map if possible.
     *
     * <p>This method leaves the input map unchanged. To remove entries with matching values from the
     * supplied map in place, use {@link #removeIfValue(Map, Predicate)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("a", 10);
     * map.put("b", 20);
     * map.put("c", 30);
     *
     * Map<String, Integer> filtered = Maps.filterByValue(map, value -> value >= 20);
     * // filtered: {b=20, c=30}
     * }</pre>
     *
     * @param <K> the type of keys maintained by the map.
     * @param <V> the type of mapped values.
     * @param map the map to be filtered.
     * @param predicate the predicate used to filter the values.
     * @return a new map containing only the entries with values that match the predicate.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #removeIfValue(Map, Predicate)
     * @see N#filter(Iterable, Predicate)
     * @see Iterators#filter(Iterator, Predicate)
     */
    public static <K, V> Map<K, V> filterByValue(final Map<K, V> map, final Predicate<? super V> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return filter(map, entry -> predicate.test(entry.getValue()));
    }

    /**
     * Returns an independent copy with keys and values exchanged. When several input values are
     * equal, the last key encountered wins. The winner is unspecified for maps without a defined
     * iteration order. Use {@link #invert(Map, BiFunction)} to resolve duplicates explicitly.
     *
     * <p>For a live view of a bidirectional map, use {@link BiMap#inverse()}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new HashMap<>();
     * map.put("Alice", 1);
     * map.put("Bob", 2);
     * map.put("Charlie", 3);
     *
     * // inverted = {1=Alice, 2=Bob, 3=Charlie}
     * Map<Integer, String> inverted = Maps.invert(map);
     * // Example with duplicate values: the LAST value encountered wins. Use a LinkedHashMap when that
     * // matters - "last" is only meaningful for a map with a defined iteration order.
     * Map<String, String> map2 = new LinkedHashMap<>();
     * map2.put("key1", "valueA");
     * map2.put("key2", "valueA");
     *
     * Map<String, String> inverted2 = Maps.invert(map2);
     * // inverted2 = {valueA=key2} (key1 was overwritten)
     * }</pre>
     *
     * <p>Result keys use ordinary equality. A plain {@link HashMap} yields a {@code HashMap}.
     * A {@link BiMap} yields a {@code BiMap} whose reverse index keeps a visible comparator
     * or identity rule for the original keys. Other maps yield a {@link LinkedHashMap} in
     * the order in which each distinct value first appears.</p>
     *
     * @param <K> the key type of the input map and the value type of the resulting map.
     * @param <V> the value type of the input map and the key type of the resulting map.
     * @param map the map to invert, or {@code null} for an empty {@link HashMap}
     * @return a new map from each input value to the last key associated with it
     */
    public static <K, V> Map<V, K> invert(final Map<K, V> map) {
        return invertEntries(map, null);
    }

    /**
     * Inverts the given map by swapping its keys with its values.
     * The resulting map's keys are the input map's values and its values are the input map's keys.
     * If there are duplicate values in the input map, the merging operation specified by mergeFunction is applied.
     *
     * <p>Like {@link #invert(Map)}, this is a copy-producing transformation; the returned map is
     * independent of the input. It is not an {@link BiMap#inverse() inverse view}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // A LinkedHashMap, so that "first" and "last" below are actually defined: over a HashMap the
     * // encounter order - and therefore which key the merge function sees first - is unspecified.
     * Map<String, String> map = new LinkedHashMap<>();
     * map.put("key1", "valueA");
     * map.put("key2", "valueA");
     * map.put("key3", "valueB");
     * // Use the first key when there are duplicates
     * // inverted1 = {valueA=key1, valueB=key3}
     * Map<String, String> inverted1 = Maps.invert(map, (oldKey, newKey) -> oldKey);
     * // Use the last key when there are duplicates
     * // inverted2 = {valueA=key2, valueB=key3}
     * Map<String, String> inverted2 = Maps.invert(map, (oldKey, newKey) -> newKey);
     * // Concatenate keys when there are duplicates
     * Map<String, String> inverted3 = Maps.invert(map, (oldKey, newKey) -> oldKey + "," + newKey);
     * // inverted3 = {valueA=key1,key2, valueB=key3}
     * }</pre>
     *
     * <p><b>A {@code null} merge result removes the entry</b>, following the {@link Map#merge} rule (as
     * {@link #zip(Iterable, Iterable, BiFunction, IntFunction)} and
     * {@link #replaceKeys(Map, Function, BiFunction)} do): the value is dropped from the result, and a later
     * input key with the same value is then stored directly, without calling {@code mergeFunction}. The first
     * argument passed to {@code mergeFunction} is the key currently stored for the value; it is {@code null}
     * only when the input map itself holds a {@code null} key.</p>
     *
     * @param <K> the key type of the input map and the value type of the resulting map.
     * @param <V> the value type of the input map and the key type of the resulting map.
     * @param map the map to invert, or {@code null} for an empty {@link HashMap}
     * @param mergeFunction the merging operation to be applied if there are duplicate values in the input map;
     *        it receives the currently stored key and the newly encountered key, and a {@code null} result
     *        removes the entry.
     * @return a new map of the same kind as for {@link #invert(Map)}
     * @throws IllegalArgumentException if {@code mergeFunction} is {@code null} or a merged value
     *         would belong to more than one key in a {@link BiMap} result
     */
    public static <K, V> Map<V, K> invert(final Map<K, V> map, final BiFunction<? super K, ? super K, ? extends K> mergeFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);
        return invertEntries(map, mergeFunction);
    }

    private static <K, V> Map<V, K> invertEntries(final Map<K, V> map, final BiFunction<? super K, ? super K, ? extends K> merger) {
        if (map == null) {
            return new HashMap<>();
        }

        if (map instanceof BiMap) {
            // BiMap enforces value uniqueness on every put. Merge before binding
            // an incoming key that might conflict with a different mapping.
            final Map<V, K> result = newOrderingMap(map);
            for (final Map.Entry<K, V> entry : map.entrySet()) {
                if (merger == null) {
                    result.put(entry.getValue(), entry.getKey());
                } else {
                    mergeRekeyed(result, entry.getValue(), entry.getKey(), merger);
                }
            }

            return result;
        }

        final int size = map.size();
        final Iterator<Map.Entry<K, V>> entries = map.entrySet().iterator();
        final Map<V, K> result;
        if (size > DISTINCT_SAMPLE_THRESHOLD) {
            // As in zip, count distinct keys in a prefix before reserving space for a large result.
            final Map<V, K> prefix = newGroupingMap(map, DISTINCT_SAMPLE_SIZE);
            for (int i = 0; i < DISTINCT_SAMPLE_SIZE && entries.hasNext(); i++) {
                putInverted(prefix, entries.next(), merger);
            }

            if (canReindexPrefix(prefix)) {
                result = newGroupingMap(map, Math.min(size, MAX_SAMPLED_CAPACITY));
                result.putAll(prefix);
            } else {
                result = prefix;
            }
        } else {
            result = newGroupingMap(map, size);
        }

        while (entries.hasNext()) {
            putInverted(result, entries.next(), merger);
        }

        return result;
    }

    private static <K, V> void putInverted(final Map<V, K> result, final Map.Entry<K, V> entry, final BiFunction<? super K, ? super K, ? extends K> merger) {
        final V value = entry.getValue();
        final K key = entry.getKey();
        if (merger == null) {
            result.put(value, key);
            return;
        }

        // A put that leaves the size unchanged replaced a mapping, even if its old key was null.
        final int before = result.size();
        final K oldKey = result.put(value, key);
        if (result.size() == before) {
            final K merged = merger.apply(oldKey, key);
            if (merged == null) {
                result.remove(value);
            } else {
                result.put(value, merged);
            }
        }
    }

    /**
     * Inverts the given map by mapping each value in the Collection to the corresponding key.
     * The resulting map's keys are the values in the Collections of the input map, and its values are Lists of the corresponding keys from the input map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, List<Integer>> map = new LinkedHashMap<>();
     * map.put("Alice", Arrays.asList(1, 2, 3));
     * map.put("Bob", Arrays.asList(2, 4));
     * map.put("Charlie", Arrays.asList(3, 5));
     *
     * // inverted = {1=[Alice], 2=[Alice, Bob], 3=[Alice, Charlie], 4=[Bob], 5=[Charlie]}
     * Map<Integer, List<String>> inverted = Maps.flatInvert(map);
     * // Each value from the collections becomes a key, mapping to all original keys that contained it
     * }</pre>
     *
     * <p>Each <em>occurrence</em> of an element contributes one list entry, so an element repeated within one
     * collection repeats its key: {@code {A=[1, 1, 2]}} inverts to {@code {1=[A, A], 2=[A]}}.</p>
     *
     * <p>A {@code null} or empty {@code Collection} value contributes nothing to the result, so its key
     * simply disappears. A {@code null} <em>element</em> inside a collection is not skipped: it becomes a
     * {@code null} key in the result, which always accepts it.</p>
     *
     * <p>The result is a {@link HashMap} for a {@code HashMap} input and a {@link LinkedHashMap} in the input's
     * encounter order for every other input, a {@link BiMap} one included (the result's values are key lists
     * built up after insertion, which may be equal to each other). As for {@link #invert(Map)}, the input's own
     * key handling is never carried over.</p>
     *
     * @param <K> the key type of the input map and the element type of the List values in the resulting map.
     * @param <V> the element type of the Collection values in the input map and the key type of the resulting map.
     * @param map the map to be inverted; may be {@code null}, which yields an empty map.
     * @return a new map which is the inverted version of the input map.
     * @throws ArithmeticException if expanding repeated scalar elements would exceed the supported list size
     */
    public static <K, V> Map<V, List<K>> flatInvert(final Map<K, ? extends Collection<? extends V>> map) {
        if (map == null) {
            return new HashMap<>();
        }

        // Lists grow after insertion and may have equal contents. Even a BiMap input
        // therefore needs an ordinary result map with no reverse value index.
        final Map<V, List<K>> result = newGroupingMap(map);

        for (final Map.Entry<K, ? extends Collection<? extends V>> entry : map.entrySet()) {
            final Collection<? extends V> source = N.occurrenceSource(entry.getValue());
            if (source == null) {
                continue;
            }

            // Keep the occurrence cursor for compact groups. A single group may
            // be larger than an ArrayList can hold, even when there is only one key.
            final Iterator<? extends V> iter = N.isCopiesList(source) ? ObjIterator.of(source) : source.iterator();
            while (iter.hasNext()) {
                final long run = Iterators.repeatedPrefixSize(iter);
                final V element = iter.next();
                final List<K> list = result.computeIfAbsent(element, k -> new ArrayList<>(1));
                if (run > 1 && N.isBuiltinScalar(element)) {
                    N.appendCopies((ArrayList<K>) list, entry.getKey(), N.checkedResultSize(run));
                    Iterators.advance(iter, run - 1);
                } else {
                    list.add(entry.getKey());
                }
            }
        }

        return result;
    }

    /**
     * Transforms a map of collections into a list of maps.
     * Each resulting map is a "flat" representation of the original map's entries, where each key in the original map
     * is associated with one element from its corresponding collection.
     * The transformation is done in a way that the first map in the resulting list contains the first elements of all collections,
     * the second map contains the second elements, and so on.
     * If the collections in the original map are of different sizes, the resulting list's size is equal to the size of the largest collection.
     *
     * <p><b>Note:</b> The result is a {@code List} of maps, not a single map - this method
     * <em>transposes</em> a map of "columns" into a list of "rows". Contrast with
     * {@link #flatten(Map)}, which does return a single flattened map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, List<Integer>> map = new HashMap<>();
     * map.put("a", Arrays.asList(1, 2, 3));
     * map.put("b", Arrays.asList(4, 5, 6));
     * map.put("c", Arrays.asList(7, 8));
     *
     * List<Map<String, Integer>> result = Maps.transpose(map);
     * // result contains:
     * // [{a=1, b=4, c=7}, {a=2, b=5, c=8}, {a=3, b=6}]
     * }</pre>
     *
     * <p>Each row mirrors the input map's runtime type where that type can be reproduced (see the class
     * documentation). For a {@link BiMap}, rows use the same result type as in {@link #difference(Map, Map)}
     * so two columns may hold equal elements at the same position. Rows also accept {@code null} elements.
     * A {@link java.util.concurrent.ConcurrentHashMap} or {@link Hashtable} input yields {@code LinkedHashMap}
     * rows, and a {@link java.util.concurrent.ConcurrentSkipListMap} input {@link TreeMap} rows with its
     * comparator.</p>
     *
     * @param <K> the type of keys in the input map and the resulting maps.
     * @param <V> the type of values in the collections of the input map and the values in the resulting maps.
     * @param map the input map, where each key is associated with a collection of values.
     * @return a list of maps, where each map represents a "flat" version of the original map's entries.
     * @throws ArithmeticException if a compact column would produce more rows than the supported list size
     */
    public static <K, V> List<Map<K, V>> transpose(final Map<K, ? extends Collection<? extends V>> map) {
        if (map == null) {
            return new ArrayList<>();
        }

        final int columns = map.size();
        final List<Map<K, V>> result = new ArrayList<>();
        int remaining = columns;

        // Grow only as elements arrive. A collection's size can be expensive to compute or
        // disagree with its iterator, leaving phantom rows or missing storage for the last row.
        for (final Map.Entry<K, ? extends Collection<? extends V>> entry : map.entrySet()) {
            // A new row cannot receive entries from earlier columns. Narrow the estimate for
            // insertion-ordered rows without changing the iteration order of hash-table views.
            final int expectedSize = Math.min(remaining, 16);
            if (map.getClass() == LinkedHashMap.class) {
                remaining--;
            }

            final Collection<? extends V> column = entry.getValue();
            if (column == null) {
                continue;
            }

            if (N.hasCompactOccurrences(N.occurrenceSource(column))) {
                // Only these sources have a known count of repeated occurrences.
                N.checkedResultSize(column.size());
            }

            final K key = entry.getKey();
            int row = 0;

            for (final V element : column) {
                if (row == result.size()) {
                    result.add(newTargetMapForNewValues(map, expectedSize, columns, true));
                }

                result.get(row++).put(key, element);
            }
        }

        return result;
    }

    /**
     * Flattens the given map.
     * This method takes a map where some values may be other maps and returns a new map where all nested maps are flattened into the top-level map.
     * The keys of the flattened map are the keys of the original map and the keys of any nested maps, concatenated with a dot.
     * Note: This method does not modify the original map.
     * Empty nested maps do not produce an entry and cannot be restored by unflattening.
     * For other paths, a single-character delimiter absent from every input key permits a
     * reversible flatten/unflatten round trip; delimiters are not escaped.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new LinkedHashMap<>();
     * map.put("name", "John");
     * Map<String, Object> address = new LinkedHashMap<>();
     * address.put("city", "New York");
     * address.put("zip", "10001");
     * map.put("address", address);
     *
     * Map<String, Object> flattened = Maps.flatten(map);
     * // flattened contains {name=John, address.city=New York, address.zip=10001}
     * // (entry order may vary - the returned map is a HashMap)
     * }</pre>
     *
     * @param map the map to be flattened; may be {@code null}, which yields an empty result.
     * @return a new map which is the flattened version of the input map.
     * @throws IllegalArgumentException if a key (at any level) is {@code null}, a cyclic map structure is
     *         encountered, or two input paths produce the same flattened key.
     * @throws ClassCastException if a nested map's key is not a {@code String} (possible only when a raw or
     *         unchecked map has been stored as a value).
     */
    public static Map<String, Object> flatten(final Map<String, Object> map) throws IllegalArgumentException, ClassCastException {
        return flatten(map, IntFunctions.ofMap());
    }

    /**
     * Flattens the given map using a provided map supplier.
     * This method takes a map where some values may be other maps and returns a new map where all nested maps are flattened into the top-level map.
     * The keys of the flattened map are the keys of the original map and the keys of any nested maps, concatenated with a dot.
     * Note: This method does not modify the original map.
     * Empty nested maps do not produce an entry and cannot be restored by unflattening.
     * For other paths, a single-character delimiter absent from every input key permits a
     * reversible flatten/unflatten round trip; delimiters are not escaped.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new LinkedHashMap<>();
     * map.put("name", "John");
     * Map<String, Object> address = new LinkedHashMap<>();
     * address.put("city", "New York");
     * address.put("zip", "10001");
     * map.put("address", address);
     * // Use a LinkedHashMap to preserve insertion order
     * LinkedHashMap<String, Object> flattened = Maps.flatten(map, LinkedHashMap::new);
     * // flattened = {name=John, address.city=New York, address.zip=10001}
     * }</pre>
     *
     * @param <M> the type of the map to be returned. It extends the Map with String keys and Object values.
     * @param map the map to be flattened; may be {@code null}, which yields an empty result.
     * @param mapSupplier a function that creates a new Map instance given an expected size. It is invoked
     *        exactly once - the whole result is flat, so no nested maps are created.
     * @return a new map which is the flattened version of the input map.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null} or returns the input map, or if a key (at any level) is {@code null}, a
     *         cyclic map structure is encountered, or two input paths produce the same flattened key.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @throws ClassCastException if a nested map's key is not a {@code String} (possible only when a raw or
     *         unchecked map has been stored as a value).
     */
    public static <M extends Map<String, Object>> M flatten(final Map<String, Object> map, final IntFunction<? extends M> mapSupplier)
            throws IllegalArgumentException, NullPointerException, ClassCastException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return flatten(map, ".", mapSupplier);
    }

    /**
     * Flattens the given map using a provided map supplier and a delimiter.
     * This method takes a map where some values may be other maps and returns a new map where all nested maps are flattened into the top-level map.
     * The keys of the flattened map are the keys of the original map and the keys of any nested maps, concatenated with a provided delimiter.
     * Note: This method does not modify the original map.
     * Empty nested maps do not produce an entry and cannot be restored by unflattening.
     * For other paths, a single-character delimiter absent from every input key permits a
     * reversible flatten/unflatten round trip. With a multi-character delimiter, also avoid
     * overlaps across key/delimiter boundaries; delimiters are not escaped.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> map = new LinkedHashMap<>();
     * map.put("name", "John");
     * Map<String, Object> address = new LinkedHashMap<>();
     * address.put("city", "New York");
     * address.put("zip", "10001");
     * map.put("address", address);
     * // Use underscore as delimiter instead of dot
     * Map<String, Object> flattened = Maps.flatten(map, "_", LinkedHashMap::new);
     * // flattened = {name=John, address_city=New York, address_zip=10001}
     * }</pre>
     *
     * @param <M> the type of the map to be returned. It extends the Map with String keys and Object values.
     * @param map the map to be flattened; may be {@code null}, which yields an empty result.
     * @param delimiter the non-empty delimiter to be used when concatenating keys.
     * @param mapSupplier a function that creates a new Map instance given an expected size. It is invoked
     *        exactly once - the whole result is flat, so no nested maps are created.
     * @return a new map which is the flattened version of the input map.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null} or returns the input map, or if {@code delimiter} is {@code null} or
     *         empty, a key (at any level) is {@code null}, a cyclic map structure is encountered, or two input paths produce the same flattened key.
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @throws ClassCastException if a nested map's key is not a {@code String} (possible only when a raw or
     *         unchecked map has been stored as a value).
     */
    public static <M extends Map<String, Object>> M flatten(final Map<String, Object> map, final String delimiter, final IntFunction<? extends M> mapSupplier)
            throws IllegalArgumentException, NullPointerException, ClassCastException {
        N.checkArgNotEmpty(delimiter, cs.delimiter);
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        final M result = N.requireNonNull(mapSupplier.apply(N.size(map)), "mapSupplier returned null");

        if (result == map) {
            throw new IllegalArgumentException("mapSupplier must create a new map");
        }

        flatten(map, delimiter, result);

        return result;
    }

    /**
     * @throws IllegalArgumentException if the map contains a cyclic nested map, a null key, or duplicate flattened keys.
     * @throws ClassCastException if a nested map's key is not a {@code String}.
     */
    private static void flatten(final Map<String, Object> map, final String delimiter, final Map<String, Object> output)
            throws IllegalArgumentException, ClassCastException {
        if (N.isEmpty(map)) {
            return;
        }

        FlattenState state = null;
        for (final Map.Entry<String, Object> entry : map.entrySet()) {
            final String key = entry.getKey();
            if (key == null) {
                throw new IllegalArgumentException("Map keys must not be null");
            }
            if (entry.getValue() instanceof final Map nested) {
                if (N.notEmpty(nested)) {
                    if (state == null) {
                        state = new FlattenState(map);
                    }
                    state.flatten(nested, key, delimiter, output);
                }
            } else {
                // Flat maps need no traversal state or path copy; keep their original key identity.
                putFlattened(output, key, entry.getValue());
            }
        }
    }

    private static final class FlattenState {
        final StringBuilder path = new StringBuilder();
        final IdentityHashMap<Map<?, ?>, Boolean> ancestors = new IdentityHashMap<>(4);

        FlattenState(final Map<String, Object> root) {
            ancestors.put(root, Boolean.TRUE);
        }

        void flatten(final Map<String, Object> map, final String prefix, final String delimiter, final Map<String, Object> output) {
            if (ancestors.put(map, Boolean.TRUE) != null) {
                throw new IllegalArgumentException("Cyclic map structure cannot be flattened");
            }
            path.append(prefix);
            // Keep the active iterator in locals. Only a descent needs to save a parent,
            // so a wide map of leaf maps needs no stack or per-leaf frames.
            Map<String, Object> current = map;
            Iterator<Map.Entry<String, Object>> entries = map.entrySet().iterator();
            FlattenFrame parent = null;
            int prefixLength = 0;

            while (true) {
                if (!entries.hasNext()) {
                    ancestors.remove(current);
                    path.setLength(prefixLength);
                    if (parent == null) {
                        return;
                    }

                    current = parent.map;
                    entries = parent.entries;
                    prefixLength = parent.prefixLength;
                    parent = parent.parent;
                    continue;
                }

                final Map.Entry<String, Object> entry = entries.next();
                final String key = entry.getKey();
                if (key == null) {
                    throw new IllegalArgumentException("Map keys must not be null");
                }
                final int restoreLength = path.length();
                // Every frame is nested, even when the existing path is an empty key segment.
                path.append(delimiter).append(key);

                if (entry.getValue() instanceof final Map nested) {
                    if (N.notEmpty(nested)) {
                        if (ancestors.put(nested, Boolean.TRUE) != null) {
                            throw new IllegalArgumentException("Cyclic map structure cannot be flattened");
                        }
                        parent = new FlattenFrame(current, entries, prefixLength, parent);
                        current = nested;
                        entries = current.entrySet().iterator();
                        prefixLength = restoreLength;
                        continue;
                    }
                } else {
                    putFlattened(output, path.toString(), entry.getValue());
                }
                path.setLength(restoreLength);
            }
        }
    }

    private record FlattenFrame(Map<String, Object> map, Iterator<Map.Entry<String, Object>> entries, int prefixLength, FlattenFrame parent) {
    }

    /**
     * @throws IllegalArgumentException if {@code output} already contains the flattened key.
     */
    private static void putFlattened(final Map<String, Object> output, final String key, final Object value) throws IllegalArgumentException {
        if (output.containsKey(key)) {
            throw new IllegalArgumentException("Duplicate flattened key: " + key);
        }

        output.put(key, value);
    }

    /**
     * Unflattens the given map.
     * This method takes a flattened map where keys are concatenated with a dot and returns a new map where all keys are nested as per their original structure.
     * Note: This method does not modify the original map.
     * Delimiters in keys are always interpreted as path separators; there is no escape syntax.
     * Map-valued input entries remain leaf values and are not merged with entries whose keys extend
     * the same path; such a leaf/prefix conflict is rejected regardless of input order.
     * Two flat keys never silently overwrite each other: if a flat key resolves to a leaf key the result map
     * already holds (for example two keys that are equal strings in an {@code IdentityHashMap} input), an
     * {@link IllegalArgumentException} is thrown.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> flattened = new LinkedHashMap<>();
     * flattened.put("name", "John");
     * flattened.put("address.city", "New York");
     * flattened.put("address.zip", "10001");
     *
     * Map<String, Object> unflattened = Maps.unflatten(flattened);
     * // unflattened contains {name=John, address={city=New York, zip=10001}}
     * // (entry order may vary - the returned/nested maps are HashMaps)
     * }</pre>
     *
     * @param map the flattened map to be unflattened; may be {@code null}, which yields an empty result.
     * @return a new map which is the unflattened version of the input map.
     * @throws IllegalArgumentException if a key is {@code null} or flat keys conflict (for example, both {@code "a"}
     *         and {@code "a.b"} are present, or two flat keys resolve to the same leaf key).
     */
    public static Map<String, Object> unflatten(final Map<String, Object> map) throws IllegalArgumentException {
        return unflatten(map, IntFunctions.ofMap());
    }

    /**
     * Unflattens the given map using a provided map supplier.
     * This method takes a flattened map where keys are concatenated with a dot ({@code '.'}) and returns a new map where all keys are nested as per their original structure.
     * Note: This method does not modify the original map.
     * Delimiters in keys are always interpreted as path separators; there is no escape syntax.
     * Map-valued input entries remain leaf values and are not merged with entries whose keys extend
     * the same path; such a leaf/prefix conflict is rejected regardless of input order.
     * Two flat keys never silently overwrite each other: if a flat key resolves to a leaf key that the target map
     * already holds - because the supplied maps treat two keys as equal (a {@code TreeMap} ordered by
     * {@link String#CASE_INSENSITIVE_ORDER} given {@code {a=1, A=2}}), or because {@code mapSupplier} returns a
     * map pre-populated with that key - an {@link IllegalArgumentException} is thrown instead of keeping the last value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> flattened = new LinkedHashMap<>();
     * flattened.put("name", "John");
     * flattened.put("address.city", "New York");
     * flattened.put("address.zip", "10001");
     * // Use a LinkedHashMap to preserve insertion order
     * LinkedHashMap<String, Object> unflattened = Maps.unflatten(flattened, LinkedHashMap::new);
     * // unflattened = {name=John, address={city=New York, zip=10001}}
     * }</pre>
     *
     * @param <M> the type of the map to be returned. It extends the Map with String keys and Object values.
     * @param map the flattened map to be unflattened; may be {@code null}, which yields an empty result.
     * @param mapSupplier a function that creates a new Map instance given an expected size;
     *        it must return a distinct map on every invocation.
     * @return a new map which is the unflattened version of the input map.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null} or does not return a distinct new map on every invocation, or if a key
     *         is {@code null}, or flat keys conflict (for example, both {@code "a"} and {@code "a.b"} are present), or a flat key resolves to a
     *         leaf key the target map already holds (an equal key under the supplied map's key equality, or a key pre-populated by
     *         {@code mapSupplier}).
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     * @see #unflatten(Map, String, IntFunction)
     */
    public static <M extends Map<String, Object>> M unflatten(final Map<String, Object> map, final IntFunction<? extends M> mapSupplier)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        return unflatten(map, ".", mapSupplier);
    }

    /**
     * Unflattens the given map using a provided map supplier and a delimiter.
     * This method takes a flattened map where keys are concatenated with a specified delimiter and returns a new map where all keys are nested as per their original structure.
     * Note: This method does not modify the original map.
     * Delimiters in keys are always interpreted as path separators; there is no escape syntax.
     * Map-valued input entries remain leaf values and are not merged with entries whose keys extend
     * the same path; such a leaf/prefix conflict is rejected regardless of input order.
     * Two flat keys never silently overwrite each other: if a flat key resolves to a leaf key that the target map
     * already holds - because the supplied maps treat two keys as equal (a {@code TreeMap} ordered by
     * {@link String#CASE_INSENSITIVE_ORDER} given {@code {a=1, A=2}}), or because {@code mapSupplier} returns a
     * map pre-populated with that key - an {@link IllegalArgumentException} is thrown instead of keeping the last value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> flattened = new LinkedHashMap<>();
     * flattened.put("name", "John");
     * flattened.put("address_city", "New York");
     * flattened.put("address_zip", "10001");
     * // Use underscore as delimiter
     * Map<String, Object> unflattened = Maps.unflatten(flattened, "_", LinkedHashMap::new);
     * // unflattened = {name=John, address={city=New York, zip=10001}}
     * }</pre>
     *
     * @param <M> the type of the map to be returned. It extends the Map with String keys and Object values.
     * @param map the flattened map to be unflattened; may be {@code null}, which yields an empty result.
     * @param delimiter the non-empty delimiter that was used in the flattening process to concatenate keys.
     * @param mapSupplier a function that creates a new Map instance given an expected size;
     *        it must return a distinct map on every invocation.
     * @return a new map which is the unflattened version of the input map. Keys without the delimiter
     *         are copied as-is; no error is raised when the delimiter is absent.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null} or does not return a distinct new map on every invocation, or if
     *         {@code delimiter} is {@code null} or empty, a key is {@code null}, or flat keys conflict (for example, both {@code "a"} and
     *         {@code "a.b"} are present), or a flat key resolves to a leaf key the target map already holds (an equal key under the
     *         supplied map's key equality, or a key pre-populated by {@code mapSupplier}).
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}.
     */
    public static <M extends Map<String, Object>> M unflatten(final Map<String, Object> map, final String delimiter, final IntFunction<? extends M> mapSupplier)
            throws IllegalArgumentException, NullPointerException {
        N.checkArgNotEmpty(delimiter, cs.delimiter);
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        final M result = newUnflattenMap(mapSupplier, N.size(map), map, null);

        if (N.notEmpty(map)) {
            final int delimLen = delimiter.length();
            final boolean singleCharDelim = delimLen == 1;
            final char delimChar = singleCharDelim ? delimiter.charAt(0) : 0;
            IdentityHashMap<Map<String, Object>, Boolean> suppliedMaps = null;

            // Adjacent leaves often share their entire parent path. Only these factories produce
            // private, insertion-stable maps with ordinary String equality and no lookup callbacks.
            final boolean reuseParent = mapSupplier == IntFunctions.<String, Object> ofMap() || mapSupplier == IntFunctions.<String, Object> ofLinkedHashMap();
            String previousPath = null;
            int parentLength = 0;
            Map<String, Object> parent = null;

            for (final Map.Entry<String, Object> entry : map.entrySet()) {
                final String flatKey = entry.getKey();

                if (flatKey == null) {
                    throw new IllegalArgumentException("Map keys must not be null");
                }

                // The prefix includes its closing delimiter, so "a.b." cannot match "a.bc.".
                final boolean sameParent = previousPath != null && flatKey.regionMatches(0, previousPath, 0, parentLength);
                int start = sameParent ? parentLength : 0;
                Map<String, Object> lastMap = sameParent ? parent : result;
                int sep = singleCharDelim ? flatKey.indexOf(delimChar, start) : flatKey.indexOf(delimiter, start);

                if (sep >= 0) {
                    if (suppliedMaps == null) {
                        suppliedMaps = new IdentityHashMap<>(4);
                        suppliedMaps.put(result, Boolean.TRUE);
                    }

                    do {
                        final String segment = flatKey.substring(start, sep);
                        final Object existingValue = lastMap.get(segment);
                        final Map<String, Object> tmp;

                        if (existingValue == null && !lastMap.containsKey(segment)) {
                            tmp = newUnflattenMap(mapSupplier, 0, map, suppliedMaps);
                            lastMap.put(segment, tmp);
                        } else if (existingValue instanceof Map && existingValue != map && suppliedMaps.containsKey(existingValue)) {
                            // Only maps created for path prefixes are branches; a map-valued input leaf still conflicts.
                            tmp = (Map<String, Object>) existingValue;
                        } else {
                            throw new IllegalArgumentException("Conflicting flat key prefix: " + segment);
                        }

                        lastMap = tmp;
                        start = sep + delimLen;
                        sep = singleCharDelim ? flatKey.indexOf(delimChar, start) : flatKey.indexOf(delimiter, start);
                    } while (sep >= 0);

                    if (reuseParent) {
                        previousPath = flatKey;
                        parentLength = start;
                        parent = lastMap;
                    }
                }

                // A supplied map may already contain the leaf or compare distinct input keys as equal.
                final String lastKey = start == 0 ? flatKey : flatKey.substring(start);
                if (lastMap.containsKey(lastKey)) {
                    throw new IllegalArgumentException("Conflicting flat key: " + flatKey);
                }

                lastMap.put(lastKey, entry.getValue());
            }
        }

        return result;
    }

    /**
     * @throws IllegalArgumentException if the supplier returns an already supplied map or the input map.
     * @throws NullPointerException if the supplier returns null.
     */
    private static <M extends Map<String, Object>> M newUnflattenMap(final IntFunction<? extends M> mapSupplier, final int expectedSize,
            final Map<String, Object> input, final IdentityHashMap<Map<String, Object>, Boolean> suppliedMaps)
            throws IllegalArgumentException, NullPointerException {
        final M newMap = N.requireNonNull(mapSupplier.apply(expectedSize), "mapSupplier returned null");

        if (newMap == input || (suppliedMaps != null && suppliedMaps.put(newMap, Boolean.TRUE) != null)) {
            throw new IllegalArgumentException("mapSupplier must return a distinct new map on every invocation and must not return the input map");
        }

        return newMap;
    }

    /**
     * Replaces (renames) the keys in the specified map by applying the given converter to each existing key.
     *
     * <p>When a faithful scratch map can be built, this method operates in two phases:</p>
     * <ol>
     *   <li><b>Validation phase:</b> Computes the converted key for every current key and validates that no duplicates
     *       would be produced. If duplicates are detected, throws {@link IllegalStateException} before modifying the map.</li>
     *   <li><b>Replacement phase:</b> Builds the fully rekeyed map first, then applies it to {@code map} with a single
     *       {@link Map#clear()} followed by {@link Map#putAll(Map)}. Entries are re-inserted in the original
     *       {@link Map#keySet()} order, so an insertion-ordered map such as {@link LinkedHashMap} keeps its original
     *       order; a map that imposes its own order re-derives it from the new keys (a {@link TreeMap} comes back
     *       sorted by the converted keys, and a {@link HashMap}'s order is unspecified as always).</li>
     * </ol>
     *
     * <p><b>Maps whose key equivalence cannot be reproduced.</b> The validation phase runs in a scratch map of
     * matching key semantics, so a sorted map keeps its comparator and an identity map compares references.
     * A {@code Collections.synchronizedMap} or {@code checkedMap} wrapper can hide those rules.
     * For such wrappers, custom maps with unknown key handling and {@link BiMap}, all keys are
     * converted before the map is cleared. Duplicate detection then uses the map itself during
     * reinsertion. A failure at this point triggers an attempt to restore the original entries in
     * their original order. If the map cannot be cleared, only a duplicate that is certain under
     * every key equivalence is reported as such.</p>
     *
     * <p><b>Not atomic, even on a concurrent map.</b> The rekeyed copy is built from a snapshot and then
     * applied with separate {@code clear()} and {@code putAll()} operations. A concurrent reader can observe
     * an empty or partially refilled map. Concurrent writes may be included in the initial copy, cleared,
     * retained or overwritten depending on their timing and the map's iteration semantics. Rekey a map
     * no other thread is touching, or coordinate the call and all other access externally.</p>
     *
     * <p><b>Notes:</b></p>
     * <ul>
     *   <li>Even a key that is unchanged is removed and reinserted. The map may change its order.</li>
     *   <li>A converted {@code null} key is subject to the map's usual restrictions. If allowed,
     *       it participates in duplicate detection like any other key.</li>
     *   <li>If the map is empty or {@code null}, this method returns immediately without any action.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert keys to uppercase
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("name", 1);
     * map.put("age", 2);
     * map.put("city", 3);
     *
     * Maps.replaceKeys(map, Strings::toUpperCase);
     * // map now contains: {NAME=1, AGE=2, CITY=3}
     * // Add prefix to keys
     * Map<String, String> data = new HashMap<>();
     * data.put("id", "123");
     * data.put("type", "user");
     *
     * Maps.replaceKeys(data, k -> "prefix_" + k);
     * // data now contains: {prefix_id=123, prefix_type=user}
     * // This will throw IllegalStateException (duplicate keys):
     * // Maps.replaceKeys(map, k -> "constant"); // All keys convert to same value
     * }</pre>
     *
     * @param <K> the key type
     * @param map the map whose keys are to be replaced; modified in-place. If {@code null} or empty, no action is taken.
     * @param keyConverter the function applied once to each processed key to produce the new key; processing stops
     *        when conversion fails or a duplicate is detected
     * @throws IllegalArgumentException if {@code keyConverter} is {@code null}.
     * @throws IllegalStateException if the converted keys contain duplicates (including multiple {@code null} values);
     *         the message identifies both original source keys without invoking the converter again. On the
     *         refill-in-place path, a map that cannot be cleared reports a duplicate this way only when two
     *         converted keys are the <em>same reference</em> (or both {@code null}) - a duplicate under any key
     *         equivalence - with the {@code UnsupportedOperationException} as the cause. Also thrown
     *         if the map silently drops a replacement key
     * @throws UnsupportedOperationException if {@code map} does not support {@link Map#clear()} or
     *         {@link Map#putAll(Map)}. If refilling fails after a successful clear, the method attempts to restore
     *         the original entries. A failed restoration can leave the map empty or partially populated and
     *         is reported as a suppressed exception. When such a map
     *         cannot be cleared and two converted keys are merely {@code equals} - which an unmodifiable identity
     *         map would keep apart - this exception is thrown with that probable duplicate attached as a suppressed
     *         {@code IllegalStateException}
     */
    public static <K> void replaceKeys(final Map<K, ?> map, final Function<? super K, ? extends K> keyConverter)
            throws IllegalArgumentException, IllegalStateException, UnsupportedOperationException {
        N.checkArgNotNull(keyConverter, cs.keyConverter);

        if (N.isEmpty(map)) {
            return;
        }

        final Map<K, Object> mapToUse = (Map<K, Object>) map;

        final EntrySnapshot<K, Object> entries = new EntrySnapshot<>(mapToUse);
        final List<K> keys = entries.keys;
        final List<Object> values = entries.values;

        // Everything below is bounded by what the iteration actually yielded, never by a separately read
        // size(): the two can disagree for a concurrently modified map, and trusting size() would index
        // past the end of `keys`.
        final int size = keys.size();

        // Rebuild into a same-kind temporary map first when one can reproduce the map's key equivalence. Besides
        // validating converted keys before the original map is mutated, using such a map for duplicate detection
        // honors comparator-based and identity-based key equivalence rather than assuming equals semantics.
        // A scratch map that cannot reproduce the real map's key equivalence (the LinkedHashMap stand-in for
        // a synchronized/checked wrapper, or a default BiMap for a supplier-backed one) must not decide what is a
        // duplicate: it silently merged keys that synchronizedMap(TreeMap CI) considers equal - the later putAll
        // then lost a value - and rejected keys an identity map keeps apart. Such a map has no scratch map
        // (null) and is validated on itself instead (rekeyInPlace).
        final Map<K, Object> newMap = newFaithfulScratch(map, size);
        final boolean faithful = newMap != null;
        final List<K> convertedKeys = new ArrayList<>(size);
        K newKey = null;

        for (int i = 0; i < size; i++) {
            final K oldKey = keys.get(i);
            newKey = keyConverter.apply(oldKey);

            // an unfaithful scratch is not filled at all - its result was never applied,
            // and the duplicate it might report is decided lazily, on the one path that still needs it (a map
            // that turns out to be unmodifiable, see rekeyInPlace). Every key is still converted before any
            // mutation, so a converter failure leaves the map untouched.
            if (faithful) {
                if (newMap.containsKey(newKey)) {
                    throw new IllegalStateException("Duplicate new key: " + newKey + " - produced by both '"
                            + findEarlierSourceKey(newMap, keys, values, convertedKeys, newKey) + "' and '" + oldKey + "'");
                }

                newMap.put(newKey, values.get(i));
            }

            convertedKeys.add(newKey);
        }

        if (faithful) {
            applyRekeyed(mapToUse, newMap, keys, values);
        } else {
            rekeyInPlace(mapToUse, keys, values, convertedKeys);
        }
    }

    /**
     * Returns an empty map with the same key equivalence, or {@code null} if the original
     * must be used to decide collisions. Two instances of the same class can have different
     * settings, for example a configurable case-insensitive map.
     */
    @SuppressWarnings("unchecked")
    static <K, V> Map<K, V> newFaithfulScratch(final Map<?, ?> map, final int size) {
        final Class<?> cls = map.getClass();

        if (cls == WeakHashMap.class) {
            // WeakHashMap uses the same equals/hashCode/null-key semantics as HashMap; a strong
            // HashMap scratch prevents GC from expunging converted keys before applyRekeyed completes.
            return N.newHashMap(size);
        }

        if (map instanceof SortedMap || cls == HashMap.class || cls == LinkedHashMap.class || cls == IdentityHashMap.class || cls == ConcurrentHashMap.class
                || cls == Hashtable.class || cls == EnumMap.class) {
            return newTargetMap(map, size);
        }

        if (map instanceof HashMap) {
            // Preserve the two-phase putAll contract for subclasses that inherit the JDK's key handling.
            try {
                if (cls.getMethod("put", Object.class, Object.class).getDeclaringClass() == HashMap.class
                        && cls.getMethod("containsKey", Object.class).getDeclaringClass() == HashMap.class) {
                    return N.newLinkedHashMap(size);
                }
            } catch (final ReflectiveOperationException | SecurityException ignored) {
                // Fall through to validation on the actual map.
            }
        }

        return null;
    }

    /**
     * The {@link #replaceKeys(Map, Function)} path for a map without a faithful scratch copy: clears
     * {@code map} and refills it with the converted keys in the original order, detecting a duplicate with the
     * map's own {@code containsKey}. On a duplicate, or on any failure while refilling, the snapshot is put back
     * before the exception propagates.
     *
     * <p>When {@code map} cannot even be cleared, the {@link UnsupportedOperationException} is thrown - it is
     * the failure the caller can act on - unless two converted keys are the <em>same reference</em>, a
     * duplicate under every key equivalence a map can have: then the documented
     * {@link IllegalStateException} is thrown, as it is for a faithful scratch, with the
     * {@code UnsupportedOperationException} as its cause. A collision that is merely {@code equals}-based is
     * only probable for such a map (an unmodifiable identity map keeps the two keys apart), so it is attached
     * to the {@code UnsupportedOperationException} as a suppressed {@code IllegalStateException} rather than
     * asserted - see {@code unsupportedOrCertainDuplicate}.</p>
     */
    private static <K> void rekeyInPlace(final Map<K, Object> map, final List<K> keys, final List<Object> values, final List<K> convertedKeys) {
        try {
            map.clear();
        } catch (final UnsupportedOperationException e) {
            // the verdict of an equals-keyed stand-in used to be promoted to the ISE here
            // whatever the map's own key equivalence (an unmodifiable identity map was told two distinct keys
            // collide). Only a same-reference collision is promoted now; the equals-only case reports the UOE
            // with that verdict suppressed. The verdict is computed here, on this error path only.
            throw unsupportedOrCertainDuplicate(keys, convertedKeys, e);
        }

        try {
            for (int i = 0, size = convertedKeys.size(); i < size; i++) {
                final K newKey = convertedKeys.get(i);

                if (map instanceof BiMap && (newKey == null || values.get(i) == null)) {
                    throw new IllegalArgumentException("Key and value cannot be null");
                }

                if (map.containsKey(newKey)) {
                    throw new IllegalStateException("Duplicate new key: " + newKey + " - produced by both '"
                            + findEarlierSourceKey(map, keys, values, convertedKeys, newKey) + "' and '" + keys.get(i) + "'");
                }

                map.put(newKey, values.get(i));
            }

            checkRekeyedSize(map, keys.size());
            restoreKeyOrder(map, convertedKeys, values);
        } catch (final RuntimeException | Error e) {
            restoreSnapshot(map, keys, values, e);
            throw e;
        }
    }

    /**
     * Decides what {@code rekeyInPlace} throws for a map that could not be cleared. First scans all
     * {@code convertedKeys} for any certain duplicate - two converted keys that are the same reference or both
     * {@code null}, where {@code compare(x, x) == 0}, {@code x.equals(x)} and {@code x == x} hold under every key
     * equivalence - so an earlier {@code equals}-only collision cannot mask a later certain duplicate; if one is
     * found, it is reported as the documented {@link IllegalStateException} with {@code unsupported} as its cause.
     * Otherwise, a second pass checks for an {@code equals}-only collision and attaches the first one, if any, to
     * {@code unsupported} as a suppressed {@code IllegalStateException}, because the map's own key equivalence
     * (identity, a comparator hidden behind the wrapper) may keep the two keys apart. The message identifies both
     * source keys without invoking the converter again.
     *
     * @return the exception to throw: {@code unsupported} itself, or the certain duplicate
     */
    private static <K> RuntimeException unsupportedOrCertainDuplicate(final List<K> keys, final List<K> convertedKeys,
            final UnsupportedOperationException unsupported) {
        final int size = convertedKeys.size();
        // Scan for a reference-identical (or both-null) collision first: an earlier equals-only pair must not
        // mask a later certain duplicate that collides under every key equivalence.
        final Map<K, Integer> firstIndexByIdentity = new IdentityHashMap<>(size);

        for (int i = 0; i < size; i++) {
            final K newKey = convertedKeys.get(i);
            final Integer earlier = firstIndexByIdentity.putIfAbsent(newKey, i);

            if (earlier != null) {
                final String duplicate = "Duplicate new key: " + newKey + " - produced by both '" + keys.get(earlier) + "' and '" + keys.get(i) + "'";
                return new IllegalStateException(duplicate, unsupported);
            }
        }

        final Map<K, Integer> firstIndexByKey = N.newLinkedHashMap(size);

        for (int i = 0; i < size; i++) {
            final K newKey = convertedKeys.get(i);
            final Integer earlier = firstIndexByKey.putIfAbsent(newKey, i);

            if (earlier != null) {
                final String duplicate = "Duplicate new key: " + newKey + " - produced by both '" + keys.get(earlier) + "' and '" + keys.get(i) + "'";
                unsupported.addSuppressed(new IllegalStateException(
                        duplicate + " (decided on an equals-keyed copy; the map could not be modified to check under its own key equivalence)"));

                return unsupported;
            }
        }

        return unsupported;
    }

    /**
     * Clears {@code map} and puts the snapshot entries back in their original order. A failure while doing so
     * is attached to the original {@code failure} as a suppressed exception.
     */
    private static <K, V> void restoreSnapshot(final Map<K, V> map, final List<K> keys, final List<? extends V> values, final Throwable failure) {
        try {
            refill(map, keys, values);
            restoreKeyOrder(map, keys, values);
        } catch (final RuntimeException | Error e) {
            // A map may reuse the same exception for the failed refill and the rollback.
            if (failure != e) {
                failure.addSuppressed(e);
            }
        }
    }

    /**
     * Replays cached conversions into the map used for collision detection. This uses the same key
     * equivalence and value restrictions without a second converter call. For a map with hidden key
     * rules the caller restores the original entries after reporting the collision.
     */
    private static <K> Object findEarlierSourceKey(final Map<K, Object> newMap, final List<K> keys, final List<Object> values, final List<K> convertedKeys,
            final K duplicateKey) {
        newMap.clear();

        for (int i = 0, size = convertedKeys.size(); i < size; i++) {
            newMap.put(convertedKeys.get(i), values.get(i));

            if (newMap.containsKey(duplicateKey)) {
                return keys.get(i);
            }
        }

        return "?";
    }

    /**
     * Replaces (renames) keys in the specified map by applying the given converter, merging values when
     * multiple original keys map to the same converted key.
     *
     * <p>The method takes a snapshot of the current entries and rebuilds them in the original
     * {@link Map#keySet()} encounter order. For each entry, its converted key is inserted into a
     * compatible temporary map. If that map already contains the converted key (according to the
     * map implementation's own key semantics), {@code mergeFunction} combines the existing value
     * (first argument) and incoming value (second argument). Because every converted key is computed
     * from the original snapshot, chained renames (e.g. {@code "a" -> "b"} while {@code "b" -> "c"})
     * do not cascade.</p>
     *
     * <p><b>Difference from {@link #replaceKeys(Map, Function)}:</b> This method allows duplicate converted
     * keys by merging their values, whereas the single-argument version throws {@link IllegalStateException}
     * on duplicates.</p>
     *
     * <p><b>Not atomic, even on a concurrent map</b> - the rekeyed copy is applied with a {@link Map#clear()}
     * followed by a {@link Map#putAll(Map)}; see {@link #replaceKeys(Map, Function)} for what a concurrent
     * reader or writer can observe in between.</p>
     *
     * <p>Collisions are decided by a scratch map with {@code map}'s own key equivalence (for a {@link BiMap}, its
     * forward map determines key equality so intermediate merged values can temporarily match unmerged entries).
     * When no faithful scratch map can be built (a {@code Collections.synchronizedMap} wrapper, for example), the
     * keys are converted first and the entries are then folded directly into the cleared {@code map}, under its own
     * key equivalence; any failure while folding or applying to a {@code BiMap} - {@code mergeFunction} throwing
     * or a final duplicate {@code BiMap} value included - triggers an attempt to restore the original entries before the exception
     * propagates. See {@link #replaceKeys(Map, Function)}.</p>
     *
     * <p><b>Notes:</b></p>
     * <ul>
     *   <li>The conversion order follows the iteration order of {@code map.keySet()} at the time this method
     *       is called. When multiple keys convert to the same new key, merges occur in that iteration order.</li>
     *   <li>If {@code keyConverter} returns {@code null} for any key, behavior depends on the map implementation.
     *       Maps that allow {@code null} keys (e.g., {@link java.util.HashMap}) will accept it; others
     *       (e.g., {@link java.util.concurrent.ConcurrentHashMap}) will throw {@link NullPointerException}.</li>
     *   <li>If {@code mergeFunction} returns {@code null}, the entry accumulated so far under that converted key
     *       is removed - the same rule {@link Map#merge(Object, Object, BiFunction)} and
     *       {@link #zip(Iterable, Iterable, BiFunction, IntFunction)} follow. The removal is <b>not final</b>:
     *       entries are folded one at a time, so a later entry that converts to the same key finds it absent
     *       and is stored directly, <em>without</em> {@code mergeFunction} being called for it. A key is
     *       therefore missing from the result only when its <em>last</em> collision resolved to {@code null}.
     *       For {@code {a1=1, a2=2, a3=3}} all converting to {@code "a"}, a merger that answers {@code null}
     *       for {@code (1, 2)} leaves {@code {a=3}}, not {@code {}}. Return a sentinel value and strip it
     *       afterwards when a dropped key must stay dropped.</li>
     *   <li>Unlike {@link Map#merge(Object, Object, BiFunction)}, {@code mergeFunction} is invoked based on key
     *       <em>presence</em>: it is called even when the existing value under the new key, or the value
     *       being moved, is {@code null} (the corresponding argument is then {@code null}).</li>
     *   <li>If the map is empty or {@code null}, this method returns immediately without any action.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge values when keys collide (sum integers)
     * Map<String, Integer> map = new HashMap<>();
     * map.put("a1", 10);
     * map.put("a2", 20);
     * map.put("b1", 30);
     *
     * // Explanation: "a1" (10) and "a2" (20) both map to "a", merged via sum -> 30
     * Maps.replaceKeys(map, k -> k.substring(0, 1), Integer::sum);
     * // map now contains: {a=30, b=30}
     * // Concatenate strings on collision
     * Map<String, String> data = new LinkedHashMap<>();
     * data.put("user_1", "John");
     * data.put("user_2", "Jane");
     * data.put("admin_1", "Bob");
     *
     * Maps.replaceKeys(data, k -> k.split("_")[0], (v1, v2) -> v1 + ", " + v2);
     * // data now contains: {user="John, Jane", admin="Bob"}
     * // Use (existing, incoming) -> existing to keep the first value on a collision.
     * // Use (existing, incoming) -> incoming to keep the last value on a collision.
     * // Returning null removes what has accumulated under the key so far, but a still-later entry
     * // converting to that key re-creates it without consulting the merger:
     * Map<String, Integer> three = new LinkedHashMap<>();
     * three.put("a1", 1);
     * three.put("a2", 2);
     * three.put("a3", 3);
     * Maps.replaceKeys(three, k -> "a", (existing, incoming) -> existing == 1 ? null : existing + incoming);
     * // three now contains: {a=3}   (not {})
     * }</pre>
     *
     * @param <K> the key type
     * @param <V> the value type
     * @param map the map whose keys are to be replaced; modified in-place. If {@code null} or empty, no action is taken.
     * @param keyConverter converts each existing key to its replacement key
     * @param mergeFunction merges values when multiple entries map to the same converted key. The function receives
     *        {@code (existingValue, incomingValue)} and returns the merged value. If it returns {@code null},
     *        the entry is removed.
     * @throws IllegalArgumentException if either function is {@code null}, or if a {@link BiMap} would
     *         receive a {@code null} key or duplicate final values
     * @throws IllegalStateException if the map silently drops a replacement key
     * @throws UnsupportedOperationException if {@code map} does not support {@link Map#clear()} or
     *         {@link Map#putAll(Map)}. Conversion failures leave the map untouched. A failure while refilling
     *         triggers best-effort restoration of the original entries, as in {@link #replaceKeys(Map, Function)}.
     * @see #replaceKeys(Map, Function)
     */
    public static <K, V> void replaceKeys(final Map<K, V> map, final Function<? super K, ? extends K> keyConverter,
            final BiFunction<? super V, ? super V, ? extends V> mergeFunction)
            throws IllegalArgumentException, IllegalStateException, UnsupportedOperationException {
        N.checkArgNotNull(keyConverter, cs.keyConverter);
        N.checkArgNotNull(mergeFunction, cs.mergeFunction);

        if (N.isEmpty(map)) {
            return;
        }

        final EntrySnapshot<K, V> entries = new EntrySnapshot<>(map);
        final List<K> keys = entries.keys;
        final List<V> values = entries.values;

        // Use the actual forward map for key semantics. A supplier can change between
        // invocations, and intermediate values need not yet satisfy BiMap uniqueness.
        final boolean isBiMap = map instanceof BiMap;
        final int size = keys.size();
        final Map<K, V> newMap = newFaithfulScratch(isBiMap ? ((BiMap<?, ?>) map).keyMap : map, size);

        if (newMap == null) {
            // See replaceKeys(Map, Function): a scratch map with other key semantics would merge (or keep apart)
            // keys differently than `map` - synchronizedMap(TreeMap CI) lost the merge and a value. Convert
            // first (a converter failure leaves the map untouched), then fold into the map itself.
            final List<K> convertedKeys = new ArrayList<>(size);

            for (int i = 0; i < size; i++) {
                final K convertedKey = keyConverter.apply(keys.get(i));

                if (isBiMap && (convertedKey == null || values.get(i) == null)) {
                    throw new IllegalArgumentException("Key and value cannot be null");
                }

                convertedKeys.add(convertedKey);
            }

            // JDK wrappers hide a BiMap's type but retain its DISTINCT value view.
            final boolean uniqueValues = isBiMap || (map.getClass().getModule() == Map.class.getModule()
                    && map.values().spliterator().hasCharacteristics(Spliterator.DISTINCT) && !values.contains(null));
            map.clear();

            try {
                if (uniqueValues) {
                    mergeUniqueValuesInPlace(map, convertedKeys, values, mergeFunction);
                } else {
                    int expectedSize = 0;
                    boolean prepends = false;

                    for (int i = 0; i < size; i++) {
                        final K key = convertedKeys.get(i);
                        final int change = mergeRekeyed(map, key, values.get(i), mergeFunction);
                        expectedSize += change;
                        if (expectedSize == 2 && change == 1) {
                            prepends = putsAtFront(map, key);
                        }
                    }

                    checkRekeyedSize(map, expectedSize);
                    if (prepends && expectedSize > 1) {
                        // Replay only the final entries. A merger must run once, in input order.
                        refill(map, new ArrayList<>(map.keySet()), new ArrayList<>(map.values()));
                    }
                }
            } catch (final RuntimeException | Error e) {
                restoreSnapshot(map, keys, values, e);
                throw e;
            }

            return;
        }

        for (int i = 0; i < size; i++) {
            final K newKey = keyConverter.apply(keys.get(i));
            final V value = values.get(i);

            if (isBiMap && (newKey == null || value == null)) {
                throw new IllegalArgumentException("Key and value cannot be null");
            }

            mergeRekeyed(newMap, newKey, value, mergeFunction);
        }

        applyRekeyed(map, newMap, keys, values);
    }

    private static <K, V> void mergeUniqueValuesInPlace(final Map<K, V> map, final List<K> convertedKeys, final List<V> values,
            final BiFunction<? super V, ? super V, ? extends V> merger) {
        // The original values are unique and non-null. Keep one as a placeholder per
        // converted key so the live indexes stay consistent while intermediate sums
        // can coincide. Only the final results must satisfy reverse-map uniqueness.
        final Map<V, V> merged = new IdentityHashMap<>(values.size());

        for (int i = 0, size = values.size(); i < size; i++) {
            final K key = convertedKeys.get(i);
            final V value = values.get(i);
            final V placeholder = map.get(key);

            if (placeholder == null) {
                map.put(key, value);
                merged.put(value, value);
            } else if (merged.merge(placeholder, value, merger) == null) {
                map.remove(key);
            }
        }

        checkRekeyedSize(map, merged.size());

        if (map.size() < values.size()) {
            convertedKeys.clear();
            final List<V> results = new ArrayList<>(map.size());

            for (final Map.Entry<K, V> entry : map.entrySet()) {
                convertedKeys.add(entry.getKey());
                results.add(merged.get(entry.getValue()));
            }

            refill(map, convertedKeys, results);
        } else {
            restoreKeyOrder(map, convertedKeys, values);
        }
    }

    private static <K, V> void restoreKeyOrder(final Map<K, V> map, final List<K> keys, final List<? extends V> values) {
        if (keys.size() > 1 && putsAtFront(map, keys.getLast())) {
            refill(map, keys.reversed(), values.reversed());
        }
    }

    // A reversed LinkedHashMap adds new keys at the front of the view, including
    // through checked and synchronized wrappers. A sorted map imposes its own order.
    private static boolean putsAtFront(final Map<?, ?> map, final Object lastInserted) {
        if (!mayShareAccessOrder(map)) {
            return false;
        }

        final Set<?> keys = map.keySet();
        final Spliterator<?> order = keys.spliterator();
        return order.hasCharacteristics(Spliterator.ORDERED) && !order.hasCharacteristics(Spliterator.SORTED) && !keys.isEmpty()
                && keys.iterator().next() == lastInserted;
    }

    private static <K, V> void refill(final Map<K, V> map, final List<K> keys, final List<? extends V> values) {
        map.clear();

        for (int i = 0, size = keys.size(); i < size; i++) {
            map.put(keys.get(i), values.get(i));
        }

        checkRekeyedSize(map, keys.size());
    }

    // Return the expected change in key count so a capacity-limited map cannot silently evict a prior key.
    private static <K, V> int mergeRekeyed(final Map<K, V> target, final K key, final V value, final BiFunction<? super V, ? super V, ? extends V> merger) {
        // Mapped nulls participate in collisions, and a null merge removes the accumulated entry.
        if (!target.containsKey(key)) {
            target.put(key, value);
            return 1;
        }

        final V merged = merger.apply(target.get(key), value);

        if (merged == null) {
            target.remove(key);
            return -1;
        }

        target.put(key, merged);
        return 0;
    }

    private static void checkRekeyedSize(final Map<?, ?> map, final int expectedSize) {
        if (map.size() != expectedSize) {
            throw new IllegalStateException("The destination map did not retain every replacement key");
        }
    }

    private static <K, V> void applyRekeyed(final Map<K, V> map, final Map<K, V> replacement, final List<K> keys, final List<V> values) {
        map.clear();

        // Even a same-class scratch map can lack the destination's instance-specific restrictions.
        try {
            map.putAll(replacement);
            checkRekeyedSize(map, replacement.size());
            // Keep strong scratch keys (e.g., for WeakHashMap destinations) reachable until size check finishes.
            Reference.reachabilityFence(replacement);
        } catch (final RuntimeException | Error e) {
            restoreSnapshot(map, keys, values, e);
            throw e;
        }
    }

    /**
     * Converts the keys in the provided map from snake_case (or other delimited formats) to camelCase.
     * This method modifies the map in-place by delegating to {@link #replaceKeys(Map, Function)}
     * with {@link Fn#toCamelCase()}.
     *
     * <p>The conversion splits keys on underscore, hyphen, and whitespace delimiters (and on
     * case boundaries, e.g. {@code "fooBar"}), then joins them in camelCase format where the first word
     * is lowercased and the first cased character of each subsequent word is titlecased.</p>
     *
     * <p><b>Conversion Examples:</b></p>
     * <ul>
     *   <li>{@code "user_name"} -&gt; {@code "userName"}</li>
     *   <li>{@code "first_name"} -&gt; {@code "firstName"}</li>
     *   <li>{@code "USER_NAME"} -&gt; {@code "userName"}</li>
     *   <li>{@code "user-name"} -&gt; {@code "userName"}</li>
     *   <li>{@code "userName"} -&gt; {@code "userName"} (already camelCase, unchanged)</li>
     *   <li>{@code "XMLParser"} -&gt; {@code "xmlParser"} (split at the case boundary)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert snake_case keys to camelCase
     * Map<String, Object> map = new LinkedHashMap<>();
     * map.put("user_name", "John");
     * map.put("first_name", "Jane");
     * map.put("email_address", "john@example.com");
     *
     * Maps.replaceKeysWithCamelCase(map);
     * // map now contains: {userName=John, firstName=Jane, emailAddress=john@example.com}
     * // Useful when converting database column names to Java property names
     * Map<String, Object> dbRow = queryRow("SELECT user_id, created_at FROM users");
     * Maps.replaceKeysWithCamelCase(dbRow); // dbRow contains {userId=..., createdAt=...}
     * }</pre>
     *
     * <p><b>Notes:</b></p>
     * <ul>
     *   <li>If the map is {@code null} or empty, this method returns immediately without any action.</li>
     *   <li>Keys that are already in camelCase are left unchanged. A delimiter-free key is not automatically
     *       left alone, though: it is still split at case boundaries and lowercased, so
     *       {@code "XMLParser"} becomes {@code "xmlParser"} and {@code "UserName"} becomes {@code "userName"}.</li>
     *   <li>Collisions such as {@code "user_name"} and {@code "USER_NAME"} both becoming {@code "userName"}
     *       raise {@link IllegalStateException}. See {@link #replaceKeys(Map, Function)} for duplicate
     *       detection and the attempt to restore entries when key rules are hidden.</li>
     * </ul>
     *
     * @param properties the map whose keys are to be converted to camelCase; modified in-place.
     *              If {@code null} or empty, no action is taken.
     * @throws IllegalStateException if the converted keys contain duplicates
     * @throws UnsupportedOperationException if {@code properties} does not support {@link Map#clear()} or
     *         {@link Map#putAll(Map)}, as an immutable or unmodifiable map does
     * @see #replaceKeys(Map, Function)
     * @see Fn#toCamelCase()
     * @see Strings#toCamelCase(String)
     * @see #replaceKeysWithSnakeCase(Map)
     * @see #replaceKeysWithScreamingSnakeCase(Map)
     */
    public static void replaceKeysWithCamelCase(final Map<String, ?> properties) throws IllegalStateException, UnsupportedOperationException {
        replaceKeys(properties, Fn.toCamelCase());
    }

    /**
     * Converts the keys in the provided map from camelCase to snake_case (lowercase with underscores).
     * This method modifies the map in-place by delegating to {@link #replaceKeys(Map, Function)}
     * with {@link Fn#toSnakeCase()}.
     *
     * <p>The conversion splits keys at underscore, hyphen, whitespace, and case boundaries,
     * then joins the lowercased words with underscores, following {@link Strings#toSnakeCase(String)}.</p>
     *
     * <p><b>Conversion Examples:</b></p>
     * <ul>
     *   <li>{@code "userName"} -&gt; {@code "user_name"}</li>
     *   <li>{@code "firstName"} -&gt; {@code "first_name"}</li>
     *   <li>{@code "emailAddress"} -&gt; {@code "email_address"}</li>
     *   <li>{@code "userID"} -&gt; {@code "user_id"}</li>
     *   <li>{@code "XMLParser"} -&gt; {@code "xml_parser"}</li>
     *   <li>{@code "user_name"} -&gt; {@code "user_name"} (already snake_case, unchanged)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert camelCase keys to snake_case
     * Map<String, Object> map = new LinkedHashMap<>();
     * map.put("userName", "John");
     * map.put("firstName", "Jane");
     * map.put("emailAddress", "john@example.com");
     *
     * Maps.replaceKeysWithSnakeCase(map);
     * // map now contains: {user_name=John, first_name=Jane, email_address=john@example.com}
     * // Useful when converting Java bean properties to database column names
     * Map<String, Object> beanProps = Beans.beanToMap(user);
     * Maps.replaceKeysWithSnakeCase(beanProps); // beanProps is ready for database insertion (snake_case keys)
     * }</pre>
     *
     * <p><b>Notes:</b></p>
     * <ul>
     *   <li>If the map is {@code null} or empty, this method returns immediately without any action.</li>
     *   <li>Keys that are already in snake_case remain unchanged (no double underscores are introduced),
     *       except that a run of consecutive underscores collapses to one: {@code "user__name"} becomes
     *       {@code "user_name"}, and can therefore collide with an existing {@code "user_name"} key.</li>
     *   <li>Consecutive uppercase letters are handled intelligently: {@code "userID"} becomes {@code "user_id"},
     *       not {@code "user_i_d"}.</li>
     *   <li>Collisions such as {@code "userName"} and {@code "UserName"} both becoming {@code "user_name"}
     *       raise {@link IllegalStateException}. See {@link #replaceKeys(Map, Function)} for duplicate
     *       detection and the attempt to restore entries when key rules are hidden.</li>
     * </ul>
     *
     * @param properties the map whose keys are to be converted to snake_case; modified in-place.
     *              If {@code null} or empty, no action is taken.
     * @throws IllegalStateException if the converted keys contain duplicates
     * @throws UnsupportedOperationException if {@code properties} does not support {@link Map#clear()} or
     *         {@link Map#putAll(Map)}, as an immutable or unmodifiable map does
     * @see #replaceKeys(Map, Function)
     * @see Fn#toSnakeCase()
     * @see Strings#toSnakeCase(String)
     * @see #replaceKeysWithCamelCase(Map)
     * @see #replaceKeysWithScreamingSnakeCase(Map)
     */
    public static void replaceKeysWithSnakeCase(final Map<String, ?> properties) throws IllegalStateException, UnsupportedOperationException {
        replaceKeys(properties, Fn.toSnakeCase());
    }

    /**
     * Converts the keys in the provided map from camelCase to SCREAMING_SNAKE_CASE (uppercase with underscores).
     * This method modifies the map in-place by delegating to {@link #replaceKeys(Map, Function)}
     * with {@link Fn#toScreamingSnakeCase()}.
     *
     * <p>The conversion splits keys at underscore, hyphen, whitespace, and case boundaries,
     * then joins the uppercased words with underscores, following {@link Strings#toScreamingSnakeCase(String)}.
     * This naming convention is commonly used for constants in Java and environment variables.</p>
     *
     * <p><b>Conversion Examples:</b></p>
     * <ul>
     *   <li>{@code "userName"} -&gt; {@code "USER_NAME"}</li>
     *   <li>{@code "firstName"} -&gt; {@code "FIRST_NAME"}</li>
     *   <li>{@code "emailAddress"} -&gt; {@code "EMAIL_ADDRESS"}</li>
     *   <li>{@code "userID"} -&gt; {@code "USER_ID"}</li>
     *   <li>{@code "XMLParser"} -&gt; {@code "XML_PARSER"}</li>
     *   <li>{@code "maxRetryCount"} -&gt; {@code "MAX_RETRY_COUNT"}</li>
     *   <li>{@code "USER_NAME"} -&gt; {@code "USER_NAME"} (already SCREAMING_SNAKE_CASE, unchanged)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert camelCase keys to SCREAMING_SNAKE_CASE
     * Map<String, Object> map = new HashMap<>();
     * map.put("userName", "John");
     * map.put("firstName", "Jane");
     * map.put("maxRetryCount", 3);
     *
     * Maps.replaceKeysWithScreamingSnakeCase(map);
     * // map now contains: {USER_NAME=John, FIRST_NAME=Jane, MAX_RETRY_COUNT=3}
     * // Useful when converting configuration properties to environment variable format
     * Map<String, Object> config = loadConfig();
     * Maps.replaceKeysWithScreamingSnakeCase(config); // keys are SCREAMING_SNAKE_CASE for env-variable naming
     * }</pre>
     *
     * <p><b>Notes:</b></p>
     * <ul>
     *   <li>If the map is {@code null} or empty, this method returns immediately without any action.</li>
     *   <li>Keys that are already in SCREAMING_SNAKE_CASE remain unchanged, except that a run of consecutive
     *       underscores collapses to one: {@code "USER__NAME"} becomes {@code "USER_NAME"}.</li>
     *   <li>Consecutive uppercase letters are handled intelligently: {@code "userID"} becomes {@code "USER_ID"},
     *       not {@code "USER_I_D"}.</li>
     *   <li>Collisions such as {@code "userName"} and {@code "UserName"} both becoming {@code "USER_NAME"}
     *       raise {@link IllegalStateException}. See {@link #replaceKeys(Map, Function)} for duplicate
     *       detection and the attempt to restore entries when key rules are hidden.</li>
     * </ul>
     *
     * @param properties the map whose keys are to be converted to SCREAMING_SNAKE_CASE; modified in-place.
     *              If {@code null} or empty, no action is taken.
     * @throws IllegalStateException if the converted keys contain duplicates
     * @throws UnsupportedOperationException if {@code properties} does not support {@link Map#clear()} or
     *         {@link Map#putAll(Map)}, as an immutable or unmodifiable map does
     * @see #replaceKeys(Map, Function)
     * @see Fn#toScreamingSnakeCase()
     * @see Strings#toScreamingSnakeCase(String)
     * @see #replaceKeysWithCamelCase(Map)
     * @see #replaceKeysWithSnakeCase(Map)
     */
    public static void replaceKeysWithScreamingSnakeCase(final Map<String, ?> properties) throws IllegalStateException, UnsupportedOperationException {
        replaceKeys(properties, Fn.toScreamingSnakeCase());
    }
}
