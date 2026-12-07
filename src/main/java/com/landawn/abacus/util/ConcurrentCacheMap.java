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

import java.util.AbstractMap;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.Internal;
import com.landawn.abacus.annotation.MayReturnNull;

/**
 * A thread-safe {@link Map} implementation backed by a {@link ConcurrentHashMap},
 * providing lock-free concurrent reads and thread-safe writes.
 *
 * <p>ConcurrentCacheMap is designed as a lightweight caching map for scenarios where:</p>
 * <ul>
 *   <li>Read operations vastly outnumber write operations</li>
 *   <li>Thread safety is required without external synchronization</li>
 *   <li>The approximate number of entries is known in advance (for sizing the initial table)</li>
 * </ul>
 *
 * <p><b>Null handling:</b> Neither {@code null} keys nor {@code null} values are permitted.
 * Write operations ({@link #put}, {@link #putAll}) throw {@link NullPointerException} for
 * {@code null} keys or values, consistent with the underlying {@link ConcurrentHashMap}.
 * Read and query operations are null-safe: {@link #get(Object)} and {@link #remove(Object)}
 * return {@code null}, {@link #getOrDefault(Object, Object)} returns {@code defaultValue} for a
 * {@code null} key, while {@link #containsKey(Object)}, {@link #containsValue(Object)}, and
 * {@link #remove(Object, Object)} return {@code false} for {@code null} arguments instead of throwing.
 * The compound update and bulk traversal operations ({@link #putIfAbsent(Object, Object)},
 * {@link #replace(Object, Object, Object)},
 * {@link #replace(Object, Object)}, {@link #computeIfAbsent(Object, Function)},
 * {@link #computeIfPresent(Object, BiFunction)}, {@link #compute(Object, BiFunction)},
 * {@link #merge(Object, Object, BiFunction)}, {@link #replaceAll(BiFunction)}, and
 * {@link #forEach(BiConsumer)}) are not null-tolerant: like the write operations they throw
 * {@link NullPointerException}, so {@link #remove(Object, Object)} is the only conditional method
 * that accepts {@code null} arguments.</p>
 *
 * <p><b>View collections:</b> The {@link #keySet()}, {@link #values()}, and {@link #entrySet()}
 * methods return live views backed directly by the underlying {@link ConcurrentHashMap}. Changes
 * to the map are reflected in the views, and vice versa where supported. Because these views
 * delegate directly to {@link ConcurrentHashMap}, they do not inherit this map's null-tolerant
 * query/remove behavior: {@code keySet().contains(null)}, {@code keySet().remove(null)} and
 * {@code values().contains(null)} throw {@link NullPointerException}, and {@code keySet().removeAll(c)} may throw it
 * when {@code c} contains {@code null}: {@link ConcurrentHashMap} removes {@code c}'s elements one by one, which throws
 * at the {@code null}, unless no entry has ever been stored (its table is not allocated yet) or {@code c} is a
 * {@link Set} larger than its internal table, where it tests each key with {@code c.contains} instead.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a cache for values by name
 * ConcurrentCacheMap<String, Integer> cache = new ConcurrentCacheMap<>(128);
 *
 * // Cache a value
 * cache.put("answer", 42);
 *
 * // Look up the cached value
 * Integer value = cache.get("answer");
 * }</pre>
 *
 * <p><b>Thread safety note:</b> Compound update operations such as {@link #putIfAbsent(Object, Object)},
 * {@link #computeIfAbsent(Object, Function)}, {@link #compute(Object, BiFunction)},
 * {@link #merge(Object, Object, BiFunction)}, and the conditional remove/replace methods delegate
 * directly to the underlying {@link ConcurrentHashMap} and retain its atomicity guarantees.</p>
 *
 * @param <K> the type of keys maintained by this map
 * @param <V> the type of mapped values
 * @see ConcurrentHashMap
 * @see Map
 */
@Internal
@Beta
@SuppressWarnings("java:S2160")
public final class ConcurrentCacheMap<K, V> extends AbstractMap<K, V> implements ConcurrentMap<K, V> {
    private final ConcurrentHashMap<K, V> map;

    /**
     * Constructs a ConcurrentCacheMap with the specified initial capacity.
     * The {@code capacity} parameter is used as the initial capacity hint
     * for the underlying {@link ConcurrentHashMap}, helping to avoid rehashing
     * when the approximate number of entries is known in advance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ConcurrentCacheMap<String, Integer> cache = new ConcurrentCacheMap<>(128);
     * boolean empty = cache.isEmpty();   // returns true
     * cache.put("a", 1);
     * int size = cache.size();           // returns 1
     * }</pre>
     *
     * @param capacity the initial capacity hint; used to size the underlying hash table
     * @throws IllegalArgumentException if {@code capacity} is negative.
     */
    public ConcurrentCacheMap(final int capacity) throws IllegalArgumentException {
        this.map = new ConcurrentHashMap<>(capacity);
    }

    /**
     * Returns the value to which the specified key is mapped, or {@code null}
     * if this map contains no mapping for the key.
     *
     * <p>This operation is lock-free and safe for concurrent use.
     * Unlike {@link ConcurrentHashMap#get(Object)}, this method returns
     * {@code null} for a {@code null} key instead of throwing
     * {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ConcurrentCacheMap<String, Integer> cache = new ConcurrentCacheMap<>(16);
     * cache.put("answer", 42);
     * Integer value = cache.get("answer");
     * Object result = cache.get(null);   // returns null instead of throwing
     * }</pre>
     *
     * @param key the key whose associated value is to be returned
     * @return the value mapped to {@code key}, or {@code null} if the key is {@code null}
     *         or no mapping exists
     */
    @MayReturnNull
    @Override
    public V get(final Object key) {
        if (key == null) {
            return null;
        }

        return map.get(key);
    }

    /**
     * Returns the value to which the specified key is mapped, or {@code defaultValue}
     * if this map contains no mapping for the key.
     *
     * <p>Unlike {@link ConcurrentHashMap#getOrDefault(Object, Object)}, this method returns
     * {@code defaultValue} for a {@code null} key instead of throwing
     * {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ConcurrentCacheMap<String, Integer> cache = new ConcurrentCacheMap<>(16);
     * cache.put("answer", 42);
     * Integer hit = cache.getOrDefault("answer", 0);   // returns 42
     * Integer miss = cache.getOrDefault("absent", 0);  // returns 0
     * Integer nil = cache.getOrDefault(null, 0);       // returns 0 instead of throwing
     * }</pre>
     *
     * @param key the key whose associated value is to be returned
     * @param defaultValue the default mapping of the key, which may be {@code null}
     * @return the value mapped to {@code key}, or {@code defaultValue} if the key is {@code null}
     *         or no mapping exists
     */
    @MayReturnNull
    @Override
    public V getOrDefault(final Object key, final V defaultValue) {
        if (key == null) {
            return defaultValue;
        }

        return map.getOrDefault(key, defaultValue);
    }

    /**
     * Associates the specified value with the specified key in this map.
     * If the map previously contained a mapping for the key, the old value is replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ConcurrentCacheMap<String, Integer> cache = new ConcurrentCacheMap<>(16);
     * cache.put("answer", 42);
     * Integer oldValue = cache.put("answer", 43);  // returns 42
     * }</pre>
     *
     * @param key   key with which the specified value is to be associated
     * @param value value to be associated with the specified key
     * @return the previous value associated with {@code key},
     *         or {@code null} if there was no mapping for the key
     * @throws NullPointerException if the specified key or value is {@code null}
     */
    @MayReturnNull
    @Override
    public V put(final K key, final V value) throws NullPointerException {
        return map.put(key, value);
    }

    /**
     * Atomically associates the specified value with the specified key only if the key is
     * not already present.
     *
     * <p>Unlike the default {@link Map#putIfAbsent(Object, Object)} inherited from
     * {@link AbstractMap}, this implementation delegates directly to the underlying
     * {@link ConcurrentHashMap#putIfAbsent(Object, Object)} and is therefore genuinely
     * atomic and safe for concurrent use as a check-then-insert primitive.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ConcurrentCacheMap<String, Integer> cache = new ConcurrentCacheMap<>(16);
     * Integer prior = cache.putIfAbsent("answer", 42);
     * if (prior != null) {
     *     // a mapping already existed for "answer"; it was left unchanged
     * }
     * }</pre>
     *
     * @param key   key with which the specified value is to be associated
     * @param value value to be associated with the specified key
     * @return the previous value associated with {@code key},
     *         or {@code null} if there was no mapping for the key
     * @throws NullPointerException if the specified key or value is {@code null}
     */
    @MayReturnNull
    @Override
    public V putIfAbsent(final K key, final V value) throws NullPointerException {
        return map.putIfAbsent(key, value);
    }

    /**
     * Copies all of the mappings from the specified map to this map.
     * These mappings will replace any mappings that this map had for
     * any of the keys currently in the specified map.
     *
     * @param m mappings to be stored in this map
     * @throws NullPointerException if the specified map is {@code null},
     *         or if any key or value in the specified map is {@code null}
     */
    @Override
    public void putAll(final Map<? extends K, ? extends V> m) throws NullPointerException {
        map.putAll(m);
    }

    /**
     * Removes the mapping for the specified key from this map if present.
     *
     * <p>Unlike {@link ConcurrentHashMap#remove(Object)}, this method returns
     * {@code null} for a {@code null} key instead of throwing
     * {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ConcurrentCacheMap<String, Integer> cache = new ConcurrentCacheMap<>(16);
     * cache.put("answer", 42);
     * Integer removed = cache.remove("answer");
     * cache.remove(null);   // returns null instead of throwing
     * }</pre>
     *
     * @param key key whose mapping is to be removed from the map
     * @return the removed value, or {@code null} if the key is {@code null} or no mapping existed
     */
    @MayReturnNull
    @Override
    public V remove(final Object key) {
        if (key == null) {
            return null;
        }

        return map.remove(key);
    }

    /**
     * Atomically removes the mapping for {@code key} only when it is currently mapped to
     * {@code value}. Delegating to {@link ConcurrentHashMap#remove(Object, Object)} prevents a
     * concurrent replacement from being removed by a non-atomic get-then-remove sequence.
     *
     * <p>For consistency with this class's other null-safe query operations, this method returns
     * {@code false} when either argument is {@code null}.</p>
     *
     * @param key key whose mapping is to be conditionally removed
     * @param value value expected to be associated with {@code key}
     * @return {@code true} if the matching mapping was removed; {@code false} if either argument
     *         is {@code null}, the key was absent, or it was mapped to a different value
     */
    @Override
    public boolean remove(final Object key, final Object value) {
        if (key == null || value == null) {
            return false;
        }

        return map.remove(key, value);
    }

    /**
     * Atomically replaces the entry for {@code key} only when it is currently mapped to {@code oldValue}.
     * Delegates to {@link ConcurrentHashMap#replace(Object, Object, Object)} and retains its atomicity.
     *
     * <p>Unlike {@link #remove(Object, Object)}, which returns {@code false} for a {@code null} argument,
     * this method throws {@link NullPointerException}.</p>
     *
     * @param key key whose mapping is to be conditionally replaced
     * @param oldValue value expected to be associated with {@code key}
     * @param newValue value to be associated with {@code key}
     * @return {@code true} if the value was replaced; {@code false} if the key was absent or was
     *         mapped to a different value
     * @throws NullPointerException if {@code key}, {@code oldValue} or {@code newValue} is {@code null}
     */
    @Override
    public boolean replace(final K key, final V oldValue, final V newValue) throws NullPointerException {
        return map.replace(key, oldValue, newValue);
    }

    /**
     * Atomically replaces the entry for {@code key} only when it is currently mapped to some value.
     * Delegates to {@link ConcurrentHashMap#replace(Object, Object)} and retains its atomicity.
     *
     * <p>Unlike the null-tolerant query operations of this class, this method throws
     * {@link NullPointerException} for a {@code null} key or value.</p>
     *
     * @param key key whose mapping is to be replaced
     * @param value value to be associated with {@code key}
     * @return the previous value associated with {@code key},
     *         or {@code null} if there was no mapping for the key
     * @throws NullPointerException if the specified key or value is {@code null}
     */
    @MayReturnNull
    @Override
    public V replace(final K key, final V value) throws NullPointerException {
        return map.replace(key, value);
    }

    /**
     * Atomically computes and inserts a value for {@code key} if no mapping is currently present.
     * Delegates to {@link ConcurrentHashMap#computeIfAbsent(Object, Function)} and retains its
     * atomicity, so the mapping function is applied at most once in this invocation when the key is absent.
     *
     * <p>If the mapping function returns {@code null}, no mapping is recorded and {@code null} is
     * returned. Unlike the null-tolerant query operations of this class, this method throws
     * {@link NullPointerException} for a {@code null} key or mapping function.</p>
     *
     * @param key key with which the computed value is to be associated
     * @param mappingFunction the function computing a value for an absent key
     * @return the current (existing or computed) value associated with {@code key},
     *         or {@code null} if the mapping function returned {@code null}
     * @throws NullPointerException if the specified key or mapping function is {@code null}
     * @throws IllegalStateException if the computation detectably attempts a recursive update to this map that would otherwise never complete
     */
    @MayReturnNull
    @Override
    public V computeIfAbsent(final K key, final Function<? super K, ? extends V> mappingFunction) throws NullPointerException, IllegalStateException {
        return map.computeIfAbsent(key, mappingFunction);
    }

    /**
     * Atomically recomputes the value for {@code key} when it is currently mapped to a value.
     * Delegates to {@link ConcurrentHashMap#computeIfPresent(Object, BiFunction)} and retains its atomicity.
     *
     * <p>If the remapping function returns {@code null}, the mapping is removed. Unlike the
     * null-tolerant query operations of this class, this method throws {@link NullPointerException}
     * for a {@code null} key or remapping function.</p>
     *
     * @param key key whose mapped value is to be recomputed
     * @param remappingFunction the function recomputing a value from the key and its current value
     * @return the new value associated with {@code key}, or {@code null} if the key was absent
     *         or the remapping function returned {@code null}
     * @throws NullPointerException if the specified key or remapping function is {@code null}
     * @throws IllegalStateException if the computation detectably attempts a recursive update to this map that would otherwise never complete
     */
    @MayReturnNull
    @Override
    public V computeIfPresent(final K key, final BiFunction<? super K, ? super V, ? extends V> remappingFunction)
            throws NullPointerException, IllegalStateException {
        return map.computeIfPresent(key, remappingFunction);
    }

    /**
     * Atomically computes a new mapping for {@code key}, whether or not it is currently mapped.
     * Delegates to {@link ConcurrentHashMap#compute(Object, BiFunction)} and retains its atomicity.
     *
     * <p>The remapping function receives {@code null} as the current value when no mapping exists;
     * if it returns {@code null}, any existing mapping is removed and no mapping is recorded.
     * Unlike the null-tolerant query operations of this class, this method throws
     * {@link NullPointerException} for a {@code null} key or remapping function.</p>
     *
     * @param key key whose mapping is to be computed
     * @param remappingFunction the function computing a value from the key and its current value
     * @return the new value associated with {@code key}, or {@code null} if the remapping function
     *         returned {@code null}
     * @throws NullPointerException if the specified key or remapping function is {@code null}
     * @throws IllegalStateException if the computation detectably attempts a recursive update to this map that would otherwise never complete
     */
    @MayReturnNull
    @Override
    public V compute(final K key, final BiFunction<? super K, ? super V, ? extends V> remappingFunction) throws NullPointerException, IllegalStateException {
        return map.compute(key, remappingFunction);
    }

    /**
     * Atomically associates {@code value} with {@code key} if the key is absent, otherwise replaces
     * the current value with the result of applying {@code remappingFunction} to the current value
     * and {@code value}. Delegates to {@link ConcurrentHashMap#merge(Object, Object, BiFunction)}
     * and retains its atomicity.
     *
     * <p>If the remapping function returns {@code null}, the mapping is removed. Unlike the
     * null-tolerant query operations of this class, this method throws {@link NullPointerException}
     * for a {@code null} key, value or remapping function.</p>
     *
     * @param key key with which the value is to be associated
     * @param value the value to associate with an absent {@code key}, or to merge with the current value
     * @param remappingFunction the function merging the current value with {@code value}
     * @return the new value associated with {@code key}, or {@code null} if the remapping function
     *         returned {@code null}
     * @throws NullPointerException if the specified key, value or remapping function is {@code null}
     * @throws IllegalStateException if the computation detectably attempts a recursive update to this map that would otherwise never complete
     */
    @MayReturnNull
    @Override
    public V merge(final K key, final V value, final BiFunction<? super V, ? super V, ? extends V> remappingFunction)
            throws NullPointerException, IllegalStateException {
        return map.merge(key, value, remappingFunction);
    }

    /**
     * Replaces the value of each entry with the result of applying {@code function} to that entry.
     * Delegates to {@link ConcurrentHashMap#replaceAll(BiFunction)}: each entry is replaced
     * atomically, but the traversal as a whole is not, so entries inserted or removed by other
     * threads while it runs may or may not be visited.
     *
     * @param function the function computing a replacement value from a key and its current value
     * @throws NullPointerException if {@code function} is {@code null}, or if it returns
     *         {@code null} for any entry
     */
    @Override
    public void replaceAll(final BiFunction<? super K, ? super V, ? extends V> function) throws NullPointerException {
        map.replaceAll(function);
    }

    /**
     * Performs the given action for each key-value mapping in this map until all entries
     * have been processed or the action throws an exception. Delegates directly to
     * {@link ConcurrentHashMap#forEach(BiConsumer)} to traverse the backing table without
     * allocating intermediate {@link Map.Entry} objects.
     *
     * @param action the action to be performed for each entry
     * @throws NullPointerException if the specified action is {@code null}
     */
    @Override
    public void forEach(final BiConsumer<? super K, ? super V> action) throws NullPointerException {
        map.forEach(action);
    }

    /**
     * Returns {@code true} if this map contains a mapping for the specified key.
     *
     * <p>Unlike {@link ConcurrentHashMap#containsKey(Object)}, this method
     * returns {@code false} for a {@code null} key instead of throwing
     * {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ConcurrentCacheMap<String, Integer> cache = new ConcurrentCacheMap<>(16);
     * cache.put("answer", 42);
     * if (cache.containsKey("answer")) {
     *     Integer value = cache.get("answer");
     * }
     * cache.containsKey(null);   // returns false instead of throwing
     * }</pre>
     *
     * @param key key whose presence in this map is to be tested
     * @return {@code true} if this map contains a mapping for the specified key;
     *         {@code false} if the key is {@code null} or not present
     */
    @Override
    public boolean containsKey(final Object key) {
        if (key == null) {
            return false;
        }

        return map.containsKey(key);
    }

    /**
     * Returns {@code true} if this map maps one or more keys to the specified value.
     *
     * <p>Unlike {@link ConcurrentHashMap#containsValue(Object)}, this method
     * returns {@code false} for a {@code null} value instead of throwing
     * {@link NullPointerException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ConcurrentCacheMap<String, Integer> cache = new ConcurrentCacheMap<>(16);
     * cache.put("answer", 42);
     * if (cache.containsValue(42)) {
     *     // The value has been cached
     * }
     * cache.containsValue(null);   // returns false instead of throwing
     * }</pre>
     *
     * @param value value whose presence in this map is to be tested
     * @return {@code true} if this map maps one or more keys to the specified value;
     *         {@code false} if the value is {@code null} or not present
     */
    @Override
    public boolean containsValue(final Object value) {
        if (value == null) {
            return false;
        }

        return map.containsValue(value);
    }

    /**
     * Returns a {@link Set} view of the keys contained in this map.
     * The set is backed directly by the underlying {@link ConcurrentHashMap}, so changes to the map are
     * reflected in the set, and vice versa. Unlike {@link #containsKey(Object)} and {@link #remove(Object)},
     * this view does not accept {@code null} arguments: {@code contains(null)} and {@code remove(null)} throw
     * {@link NullPointerException}, and {@code removeAll(c)} may throw it when {@code c} contains {@code null} - it does
     * unless no entry has ever been stored in this map or {@code c} is a {@link Set} larger than the underlying
     * {@link ConcurrentHashMap}'s internal table (which then tests each key with {@code c.contains}).
     *
     * @return a set view of the keys contained in this map
     * @see ConcurrentHashMap#keySet()
     */
    @Override
    public Set<K> keySet() {
        return map.keySet();
    }

    /**
     * Returns a {@link Collection} view of the values contained in this map.
     * The collection is backed directly by the underlying {@link ConcurrentHashMap}, so changes to the map are
     * reflected in the collection, and vice versa. Unlike {@link #containsValue(Object)},
     * {@code contains(null)} on this view throws {@link NullPointerException}.
     *
     * @return a collection view of the values contained in this map
     * @see ConcurrentHashMap#values()
     */
    @Override
    public Collection<V> values() {
        return map.values();
    }

    /**
     * Returns a {@link Set} view of the mappings contained in this map.
     * The set is backed by the map, so changes to the map are
     * reflected in the set, and vice versa. Entries support
     * {@link Map.Entry#setValue(Object)} which writes through to this map.
     *
     * @return a set view of the mappings contained in this map
     * @see ConcurrentHashMap#entrySet()
     */
    @Override
    public Set<Map.Entry<K, V>> entrySet() {
        return map.entrySet();
    }

    /**
     * Returns the number of key-value mappings in this map.
     *
     * @return the number of key-value mappings in this map
     */
    @Override
    public int size() {
        return map.size();
    }

    /**
     * Returns {@code true} if this map contains no key-value mappings.
     *
     * @return {@code true} if this map contains no key-value mappings
     */
    @Override
    public boolean isEmpty() {
        return map.isEmpty();
    }

    /**
     * Removes all of the mappings from this map.
     * The map will be empty after this call returns.
     */
    @Override
    public void clear() {
        map.clear();
    }

    /**
     * Returns the hash code value for this map, computed as the sum of the
     * hash codes of each entry in the map's {@link #entrySet()} view.
     *
     * @return the hash code value for this map
     */
    @Override
    public int hashCode() {
        return map.hashCode();
    }

    /**
     * Compares the specified object with this map for equality.
     * Returns {@code true} if the given object is also a {@link Map} and the two maps
     * represent the same mappings, as defined by the {@link Map#equals(Object)} contract.
     *
     * <p>If {@code other} is also a {@code ConcurrentCacheMap}, the comparison is performed
     * directly between the backing {@link ConcurrentHashMap} instances for efficiency.</p>
     *
     * @param other object to be compared for equality with this map
     * @return {@code true} if the specified object is equal to this map
     */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }

        if (other instanceof ConcurrentCacheMap op) {
            return map.equals(op.map);
        }

        // ConcurrentHashMap.equals does not catch ClassCastException when other is a sorted Map with incompatible keys.
        try {
            return map.equals(other);
        } catch (final ClassCastException unused) {
            return false;
        }
    }

    /**
     * Returns a string representation of this map. The string representation
     * consists of a list of key-value mappings in the order returned by the
     * map's {@link #entrySet()} view's iterator, enclosed in braces ({@code "{}"}).
     *
     * <p>Direct self-references are rendered with the standard collection/map marker; indirect cycles are not detected.</p>
     *
     * @return a string representation of this map
     */
    @Override
    public String toString() {
        // Format through this wrapper so direct self-references use the standard marker.
        return super.toString();
    }
}
