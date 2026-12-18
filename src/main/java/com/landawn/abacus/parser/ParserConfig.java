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

package com.landawn.abacus.parser;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.util.IdentityHashSet;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.cs;

/**
 * Abstract base class for parser configuration that provides common settings
 * shared by both serialization and deserialization configurations.
 *
 * <p>This class provides functionality for managing ignored properties during
 * parsing operations. A class-specific set replaces the global set, even when it is empty.
 * The native JSON and XML parsers support both forms. Other formats have their own options.</p>
 *
 * <p>Serialization and deserialization configurations compare option maps by their literal entries.
 * A {@link SortedMap} or {@link SortedSet} with a non-null comparator must also have an equal comparator.
 * {@link IdentityHashMap} and {@link IdentityHashSet} options compare by reference within their own kind.
 * Wrappers that hide these lookup policies compare by their exposed contents. Configurations and their
 * supplied collections must remain unchanged while used as hash keys.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * JsonSerConfig config = new JsonSerConfig()
 *     .setIgnoredPropNames(Set.of("password", "internalId"))
 *     .setIgnoredPropNames(User.class, Set.of("temporaryToken"));
 * }</pre>
 *
 * @param <C> the concrete configuration type for method chaining
 * @see JsonXmlField
 * @see SerializationConfig
 * @see DeserializationConfig
 */
public abstract class ParserConfig<C extends ParserConfig<C>> implements Cloneable {

    /**
     * Protected constructor for subclasses.
     */
    protected ParserConfig() {
    }

    /** Map of ignored property names organized by class. */
    Map<Class<?>, Set<String>> ignoredBeanPropNameMap = null;

    /**
     * Gets the complete map of ignored property names organized by class.
     *
     * <p>The returned map contains entries where:</p>
     * <ul>
     *   <li>Keys are class types</li>
     *   <li>Values are sets of property names to ignore for that class</li>
     *   <li>The special key {@code Object.class} contains globally ignored properties</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonSerConfig config = new JsonSerConfig();
     * Map<Class<?>, Set<String>> none = config.getIgnoredPropNames();  // returns null (none configured)
     *
     * config.setIgnoredPropNames(Set.of("password", "version"));
     * Map<Class<?>, Set<String>> map = config.getIgnoredPropNames();
     * Set<String> global = map.get(Object.class);  // returns ["password", "version"] (global ignores)
     * }</pre>
     *
     * @return the live map of ignored properties by class, or {@code null} if none are configured
     */
    @MayReturnNull
    public Map<Class<?>, Set<String>> getIgnoredPropNames() {
        return ignoredBeanPropNameMap;
    }

    /**
     * Gets the ignored property names for a specific class.
     *
     * <p>This method first looks for class-specific ignored properties. If none
     * are found (no entry for the class, or an entry set to {@code null}), it returns the globally
     * ignored properties (those registered for {@code Object.class}). An empty class-specific set is
     * found and returned as-is, so it overrides the global set.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<String> ignoredProps = config.getIgnoredPropNames(User.class);
     * if (ignoredProps != null) {
     *     // Process ignored properties
     * }
     * }</pre>
     *
     * @param targetClass the class to get ignored properties for (must not be {@code null})
     * @return collection of ignored property names, or {@code null} if none are configured
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     */
    @MayReturnNull
    public Collection<String> getIgnoredPropNames(final Class<?> targetClass) {
        N.checkArgNotNull(targetClass, cs.targetClass);

        if (ignoredBeanPropNameMap == null) {
            return null; // NOSONAR
        }

        Collection<String> result = ignoredBeanPropNameMap.get(targetClass);

        if (result == null) {
            result = ignoredBeanPropNameMap.get(Object.class);
        }

        return result;
    }

    /**
     * Sets globally ignored property names that apply to all classes.
     *
     * <p>These properties will be ignored during parsing for any class type
     * unless overridden by class-specific settings.</p>
     *
     * <p>This is a shortcut for {@code setIgnoredPropNames(Object.class, ignoredPropNames)}. Passing
     * {@code null} therefore does not remove the map: it stores a {@code null} entry under
     * {@code Object.class}, after which {@link #getIgnoredPropNames()} returns a (non-null) map containing
     * {@code {Object.class=null}} and no property is ignored globally. To clear everything (so that
     * {@link #getIgnoredPropNames()} returns {@code null} again) use {@link #setIgnoredPropNames(Map)} with
     * {@code null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * config.setIgnoredPropNames(Set.of("internalId", "version", "deleted"));
     *
     * config.setIgnoredPropNames((Set<String>) null);                 // no global ignores, but getIgnoredPropNames() is {Object.class=null}
     * config.setIgnoredPropNames((Map<Class<?>, Set<String>>) null);  // getIgnoredPropNames() is null again
     * }</pre>
     *
     * @param ignoredPropNames set of property names to ignore globally; {@code null} stores a {@code null} entry under {@code Object.class} (so no property is ignored globally)
     * @return this configuration instance for method chaining
     * @throws UnsupportedOperationException if the previously supplied ignored-property map does not support adding or replacing the entry.
     */
    public C setIgnoredPropNames(final Set<String> ignoredPropNames) throws UnsupportedOperationException {
        return setIgnoredPropNames(Object.class, ignoredPropNames);
    }

    /**
     * Sets ignored property names for a specific class.
     *
     * <p>These properties will be ignored during parsing only for the specified
     * class type. A non-null set overrides the global settings for this class - including an
     * <i>empty</i> set, which makes the class ignore nothing even when a global set exists.
     * Passing {@code null} does not override anything: it removes the effect of any previous
     * class-specific entry and lets the global set apply to this class again
     * (see {@link #getIgnoredPropNames(Class)}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * config.setIgnoredPropNames(User.class, Set.of("password", "salt"));
     * config.setIgnoredPropNames(Order.class, Set.of("internalNotes"));
     *
     * config.setIgnoredPropNames(Set.of("version"));      // global
     * config.setIgnoredPropNames(Audit.class, Set.of());  // Audit ignores nothing (overrides the global set)
     * config.setIgnoredPropNames(User.class, null);       // User falls back to the global set: ["version"]
     * }</pre>
     *
     * @param targetClass the class to set ignored properties for (must not be {@code null})
     * @param ignoredPropNames set of property names to ignore for this class; an empty set overrides the global set with "nothing", {@code null} removes the class-specific override so the global set applies again
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if {@code targetClass} is {@code null}
     * @throws UnsupportedOperationException if the previously supplied ignored-property map does not support adding or replacing the entry.
     */
    public C setIgnoredPropNames(final Class<?> targetClass, final Set<String> ignoredPropNames) throws UnsupportedOperationException {
        N.checkArgNotNull(targetClass, cs.targetClass);

        if (ignoredBeanPropNameMap == null) {
            ignoredBeanPropNameMap = HashMap.newHashMap(3);
        }

        ignoredBeanPropNameMap.put(targetClass, ignoredPropNames);

        return (C) this;
    }

    /**
     * Sets the complete map of ignored property names by class.
     *
     * <p>The configuration retains the supplied map by reference. Use {@code Object.class} as
     * the global key, or pass a null map to clear both global and class-specific settings.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<Class<?>, Set<String>> ignoredMap = new HashMap<>();
     * ignoredMap.put(Object.class, Set.of("version"));
     * ignoredMap.put(User.class, Set.of("password"));
     * config.setIgnoredPropNames(ignoredMap);
     * }</pre>
     *
     * @param ignoredPropNames complete map of ignored properties by class (keys must not be {@code null})
     * @return this configuration instance for method chaining
     * @throws IllegalArgumentException if {@code ignoredPropNames} contains a {@code null} key
     */
    public C setIgnoredPropNames(final Map<Class<?>, Set<String>> ignoredPropNames) {
        if (ignoredPropNames != null) {
            for (final Class<?> key : ignoredPropNames.keySet()) {
                N.checkArgument(key != null, "'ignoredPropNames' map must not contain null keys");
            }
        }

        ignoredBeanPropNameMap = ignoredPropNames;

        return (C) this;
    }

    /**
     * Creates a copy of this configuration.
     *
     * <p>The ignored-property map is copied, so {@link #setIgnoredPropNames(Class, Set)} /
     * {@link #setIgnoredPropNames(Set)} / {@link #setIgnoredPropNames(Map)} on the copy never affects the
     * original (and vice versa), regardless of whether the original already had ignored properties when it
     * was copied. The sets it holds are shared, but the setters replace an entry rather than mutate a set,
     * so a shared set only changes if the caller mutates it directly. Subclasses copy further maps:
     * {@link DeserializationConfig#copy()} copies the value-type map and {@link JsonDeserConfig#copy()}
     * additionally copies the property-handler map.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * JsonSerConfig original = new JsonSerConfig().setPrettyFormat(true);
     * JsonSerConfig copy = original.copy();
     * // copy has the same settings as original
     *
     * copy.setIgnoredPropNames(User.class, Set.of("password"));
     * original.getIgnoredPropNames(User.class);   // returns null - the original is untouched
     * }</pre>
     *
     * @return a copy of this configuration with its own ignored-property map
     */
    @SuppressWarnings("unchecked")
    public C copy() {
        try {
            final C copy = (C) super.clone();

            if (ignoredBeanPropNameMap != null) {
                copy.ignoredBeanPropNameMap = copyStorage(ignoredBeanPropNameMap);
            }

            return copy;
        } catch (final CloneNotSupportedException e) {
            throw new RuntimeException(e); // should never happen.
        }
    }

    // These maps are used only for options without a public live-map getter. A parser can
    // snapshot them for each nested value without copying every unrelated option entry.
    static <K, V> Map<K, V> newConfigMap() {
        // A few property overrides fit in four buckets. Larger configurations grow on demand.
        return new ConfigMap<>(HashMap.newHashMap(3));
    }

    @SuppressWarnings("unchecked")
    static <K, V> Map<K, V> copyConfigMap(final Map<K, V> source) {
        if (source instanceof ConfigMap<?, ?> owned) {
            return ((ConfigMap<K, V>) owned).snapshot();
        }

        // setValueTypes(Map) keeps an external alias: mutations cannot be intercepted,
        // so each snapshot must still copy that map before adopting its private storage.
        return new ConfigMap<>(copyStorage(source));
    }

    private static <K, V> Map<K, V> copyStorage(final Map<K, V> source) {
        // Nested parsing snapshots the configuration. Replacing a case-insensitive comparator
        // or identity lookup with ordinary key equality can silently change the selected type.
        if (source instanceof SortedMap<K, V> sorted) {
            return new TreeMap<>(sorted);
        }
        if (source instanceof IdentityHashMap<?, ?>) {
            return new IdentityHashMap<>(source);
        }
        // Preserve identity-based lookup hidden inside an opaque wrapper over an IdentityHashMap,
        // including single-entry maps where size comparison alone cannot detect identity semantics.
        final Map<K, V> copy = new HashMap<>(source);
        return copy.size() == source.size() && !usesIdentityStringLookup(source) ? copy : new IdentityHashMap<>(source);
    }

    private static boolean usesIdentityStringLookup(final Map<?, ?> map) {
        if (map.isEmpty() || isPlainMap(map.getClass())) {
            return false;
        }
        for (final Object key : map.keySet()) {
            if (key instanceof String s) {
                // Probe via containsKey (never get, which mutates access-ordered LinkedHashMaps):
                // equality-based maps find a fresh equal String copy; identity-based maps do not.
                return !map.containsKey(new String(s));
            }
        }
        return false;
    }

    private static boolean usesIdentityStringLookup(final Set<?> set) {
        if (set.isEmpty() || isPlainSet(set.getClass())) {
            return false;
        }
        for (final Object element : set) {
            if (element instanceof String s) {
                return !set.contains(new String(s));
            }
        }
        return false;
    }

    private static final Class<?> SMALL_JDK_SET = Set.of(1).getClass();
    private static final Class<?> GENERAL_JDK_SET = Set.of().getClass();
    private static final Class<?> SINGLETON_JDK_MAP = Map.of(1, 1).getClass();
    private static final Class<?> GENERAL_JDK_MAP = Map.of().getClass();

    private static boolean isPlainSet(final Class<?> cls) {
        return cls == HashSet.class || cls == LinkedHashSet.class || cls == SMALL_JDK_SET || cls == GENERAL_JDK_SET;
    }

    private static boolean isPlainMap(final Class<?> cls) {
        return cls == HashMap.class || cls == SINGLETON_JDK_MAP || cls == GENERAL_JDK_MAP;
    }

    final int ignoredNamesHash() {
        final Map<Class<?>, Set<String>> map = getIgnoredPropNames();

        if (map == null) {
            return 0;
        }

        if (!isPlainMap(map.getClass())) {
            return optionKey(map).hashCode();
        }

        // The ordinary map hash is the sum of the entry hashes. Inspect nested sets
        // as we go so a configuration with ordinary lookups needs no extra pass or copy.
        int hash = 0;

        for (final Map.Entry<Class<?>, Set<String>> entry : map.entrySet()) {
            hash += N.hashCode(entry.getKey()) ^ N.hashCode(optionValue(entry.getValue()));
        }

        return hash;
    }

    final boolean sameIgnoredNames(final ParserConfig<?> other) {
        final Map<Class<?>, Set<String>> left = getIgnoredPropNames();
        final Map<Class<?>, Set<String>> right = other.getIgnoredPropNames();

        if (left == right) {
            return true;
        }

        if (left == null || right == null || left.size() != right.size()) {
            return false;
        }

        if (!isPlainMap(left.getClass()) || !isPlainMap(right.getClass())) {
            return optionKey(left).equals(optionKey(right));
        }

        for (final Map.Entry<Class<?>, Set<String>> entry : left.entrySet()) {
            final Set<String> names = right.get(entry.getKey());

            if ((names == null && !right.containsKey(entry.getKey())) || !N.equals(optionValue(entry.getValue()), optionValue(names))) {
                return false;
            }
        }

        return true;
    }

    static Object valueTypesKey(final Map<?, ?> options) {
        final Map<?, ?> map = options instanceof ConfigMap<?, ?> owned ? owned.values : options;
        return map == null || isPlainMap(map.getClass()) ? map : optionKey(map);
    }

    // Map.equals can be asymmetric across lookup policies. Even two case-insensitive maps
    // can compare equal for different literal spellings while returning different hashes.
    // Use the same representation for equality and hashing, including in copy-on-write snapshots.
    private static Object optionKey(final Map<?, ?> map) {
        if (map instanceof IdentityHashMap<?, ?>) {
            return new IdentityOptions(map);
        }

        if (map instanceof SortedMap<?, ?> sorted && sorted.comparator() != null) {
            final List<Map.Entry<?, ?>> entries = new ArrayList<>(map.size());

            for (final Map.Entry<?, ?> entry : map.entrySet()) {
                entries.add(new AbstractMap.SimpleImmutableEntry<>(entry.getKey(), optionValue(entry.getValue())));
            }

            return new SortedOptions(sorted.comparator(), entries);
        }

        // An arbitrary wrapper can hide identity or comparator lookup. Snapshot its
        // literal entries without calling get(), which can reorder an access-ordered map.
        final Map<Object, Object> entries = HashMap.newHashMap(map.size());

        for (final Map.Entry<?, ?> entry : map.entrySet()) {
            entries.put(entry.getKey(), optionValue(entry.getValue()));
        }

        // Keep identity semantics if distinct entries have equal keys or a wrapped IdentityHashMap rejects an equal String copy.
        return entries.size() == map.size() && !usesIdentityStringLookup(map) ? entries : new IdentityOptions(new IdentityHashMap<>(map));
    }

    private static Object optionValue(final Object value) {
        if (!(value instanceof Set<?> names) || isPlainSet(names.getClass())) {
            return value;
        }

        if (names instanceof IdentityHashSet<?>) {
            return new IdentityOptions(names);
        }

        if (names instanceof SortedSet<?> sorted && sorted.comparator() != null) {
            return new SortedOptions(sorted.comparator(), new ArrayList<>(names));
        }

        final Set<?> elements = new HashSet<>(names);
        return elements.size() == names.size() && !usesIdentityStringLookup(names) ? elements : new IdentityOptions(new IdentityHashSet<>(names));
    }

    private record IdentityOptions(Object entries) {
    }

    private record SortedOptions(Comparator<?> comparator, List<?> entries) {
    }

    private static final class ConfigMap<K, V> extends AbstractMap<K, V> {
        private Map<K, V> values;
        private volatile boolean shared;

        ConfigMap(final Map<K, V> values) {
            this.values = values;
        }

        ConfigMap<K, V> snapshot() {
            // The flag turns true only here (the writers reset it once they own a private copy of the map), so
            // the volatile store is skipped while it is already set: a configuration shared by many parsing
            // threads is snapshotted for every nested value, and an unconditional store would keep bouncing
            // this cache line (which also holds the lookup map reference) between their cores.
            if (!shared) {
                shared = true;
            }

            final ConfigMap<K, V> copy = new ConfigMap<>(values);
            copy.shared = true;
            return copy;
        }

        private void prepareWrite() {
            if (shared) {
                values = copyStorage(values);
                shared = false;
            }
        }

        @Override
        public V get(final Object key) {
            return values.get(key);
        }

        @Override
        public boolean containsKey(final Object key) {
            return values.containsKey(key);
        }

        @Override
        public int size() {
            return values.size();
        }

        @Override
        public boolean isEmpty() {
            return values.isEmpty();
        }

        @Override
        public boolean equals(final Object o) {
            return o == this || values.equals(o);
        }

        @Override
        public int hashCode() {
            return values.hashCode();
        }

        @Override
        public String toString() {
            return values.toString();
        }

        @Override
        public V put(final K key, final V value) {
            prepareWrite();
            return values.put(key, value);
        }

        @Override
        public void putAll(final Map<? extends K, ? extends V> map) {
            prepareWrite();
            values.putAll(map);
        }

        @Override
        public V remove(final Object key) {
            prepareWrite();
            return values.remove(key);
        }

        @Override
        public void clear() {
            if (shared) {
                // Allocate an empty backing map with the same lookup policy in O(1) instead of
                // copying all shared entries via prepareWrite() only to discard them immediately.
                if (values instanceof SortedMap<K, V> sorted) {
                    values = new TreeMap<>(sorted.comparator());
                } else if (values instanceof IdentityHashMap<?, ?>) {
                    values = new IdentityHashMap<>();
                } else {
                    values = new HashMap<>();
                }
                shared = false;
            } else {
                values.clear();
            }
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            // No mutable view may bypass prepareWrite(). The containing configuration
            // exposes individual option setters, not this internal map or its entries.
            return Collections.unmodifiableMap(values).entrySet();
        }
    }
}
