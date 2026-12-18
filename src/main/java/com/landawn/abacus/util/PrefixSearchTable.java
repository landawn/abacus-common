/* ***************************************************************************
 * ------------------------------------------------------------------------- *
 * Licensed under the Apache License, Version 2.0 (the "License");           *
 * you may not use this file except in compliance with the License.          *
 * You may obtain a copy of the License at                                   *
 *                                                                           *
 * http://www.apache.org/licenses/LICENSE-2.0                                *
 *                                                                           *
 * Unless required by applicable law or agreed to in writing, software       *
 * distributed under the License is distributed on an "AS IS" BASIS,         *
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.  *
 * See the License for the specific language governing permissions and       *
 * limitations under the License.                                            *
 *  *****************************************************************************/
package com.landawn.abacus.util;

import static java.util.Objects.requireNonNull;

import java.util.AbstractMap;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.EntryStream;

/**
 * A lookup table that stores prefix (a list of keys of type {@code K}) -&gt; value mappings.
 *
 * <p>For example, if the table maps {@code [a, b]} prefix to a value "foo", when you search by
 * {@code [a, b, c]}, it will find the {@code [a, b] -> foo} mapping.</p>
 *
 * <p>Conceptually it's a "Trie" except it searches by a list of key prefixes instead of string
 * prefixes.</p>
 *
 * <p>The table structure is immutable. Keys and values are shared with the caller. Keep key equality
 * and hash codes stable for the lifetime of the table. Create a table through {@link #builder()}.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * PrefixSearchTable<String, String> table = PrefixSearchTable.<String, String>builder()
 *         .add(Arrays.asList("a", "b"), "foo")
 *         .build();
 *
 * table.get(Arrays.asList("a", "b", "c"));  // returns Optional["foo"]
 * table.get(Arrays.asList("a"));            // returns Optional.empty()
 * }</pre>
 *
 * <p>Note: copied from <a href="https://github.com/google/mug">google mug</a> under Apache License, Version 2.0 and modified.</p>
 *
 * @param <K> the type of key elements in the compound prefix
 * @param <V> the type of values stored in the table
 * @see Builder
 */
@com.landawn.abacus.annotation.Immutable
public final class PrefixSearchTable<K, V> implements Immutable {
    private final Map<K, Node<K, V>> nodes;

    private PrefixSearchTable(Map<K, Node<K, V>> nodes) {
        this.nodes = nodes;
    }

    // Validate every element before invoking key hashing. A JDK copies list (including
    // an immutable wrapper) has a single stable reference, even at Integer.MAX_VALUE.
    private static <K> List<K> snapshotKey(final List<? extends K> key) {
        N.checkArgNotNull(key, cs.compoundKey);

        if (N.isCopiesList(key)) {
            return key.isEmpty() ? List.of() : Collections.nCopies(key.size(), requireNonNull(key.getFirst()));
        }

        return List.copyOf(key);
    }

    /**
     * Searches the table for the longest prefix match of {@code compoundKey}.
     * The entire key is validated before lookup, including elements beyond the last matching prefix.
     * Only the selected value is returned; intermediate prefix lists are not constructed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PrefixSearchTable<String, String> table = PrefixSearchTable.<String, String>builder()
     *         .add(Arrays.asList("a", "b"), "foo")
     *         .add(Arrays.asList("a"), "bar")
     *         .build();
     *
     * table.get(Arrays.asList("a", "b", "c"));  // returns Optional["foo"] (longest match)
     * table.get(Arrays.asList("a"));            // returns Optional["bar"]
     * table.get(Arrays.asList("x"));            // returns Optional.empty()
     * }</pre>
     *
     * @param compoundKey the non-empty compound key to search for; elements must not be {@code null}
     * @return an {@code Optional} holding the value mapped to the longest (non-empty) prefix of
     *         {@code compoundKey}; an empty {@code Optional} if no non-empty prefix is present
     * @throws IllegalArgumentException if {@code compoundKey} is null or empty.
     * @throws NullPointerException if any key element is {@code null}
     * @see #getAll(List)
     */
    public Optional<V> get(final List<? extends K> compoundKey) throws IllegalArgumentException, NullPointerException {
        final List<K> keySnapshot = snapshotKey(compoundKey);
        N.checkArgument(!keySnapshot.isEmpty(), "cannot search by empty key");
        Map<K, Node<K, V>> remaining = nodes;
        V result = null;

        for (final K key : keySnapshot) {
            final Node<K, V> node = remaining.get(key);
            if (node == null) {
                break;
            }
            if (node.value != null) {
                result = node.value;
            }
            remaining = node.children;
        }

        return Optional.ofNullable(result);
    }

    /**
     * Searches the table for prefixes of {@code compoundKey} and returns a <em>lazy</em>
     * {@link EntryStream} of all matching mappings in ascending order of prefix length.
     *
     * <p>The key is validated and copied before this method returns. Traversal then looks up one
     * match at a time, from shortest to longest. A full match reuses the immutable key snapshot.
     * Each shorter prefix is copied so that retaining it does not retain the rest of the key.</p>
     *
     * <p>To get only the longest matched prefix, use {@link #get(List)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PrefixSearchTable<String, String> table = PrefixSearchTable.<String, String>builder()
     *         .add(Arrays.asList("a"), "bar")
     *         .add(Arrays.asList("a", "b"), "foo")
     *         .build();
     *
     * EntryStream<List<String>, String> results = table.getAll(Arrays.asList("a", "b", "c"));
     * // Streams: [a] -> "bar", then [a, b] -> "foo"
     * }</pre>
     *
     * @param compoundKey the non-empty compound key to search for; elements must not be {@code null}
     * @return a lazy {@code EntryStream} pairing each matched prefix of {@code compoundKey}
     *         (as an immutable snapshot) with its mapped value, in ascending order of
     *         prefix length; empty if no non-empty prefix is present
     * @throws IllegalArgumentException if {@code compoundKey} is null or empty (thrown eagerly by this method).
     * @throws NullPointerException if any key element is {@code null} (thrown eagerly by this method)
     * @see #get(List)
     */
    public EntryStream<List<K>, V> getAll(final List<? extends K> compoundKey) throws IllegalArgumentException, NullPointerException {
        final List<K> keySnapshot = snapshotKey(compoundKey);
        N.checkArgument(!keySnapshot.isEmpty(), "cannot search by empty key");

        return EntryStream.of(new PrefixIterator<>(nodes, keySnapshot));
    }

    // Only the current subtree is needed. Avoid capturing the entire table in the lazy stream.
    private static final class PrefixIterator<K, V> implements Iterator<Map.Entry<List<K>, V>> {
        private Map<K, Node<K, V>> remaining;
        private List<K> key;
        private int cursor;
        private Map.Entry<List<K>, V> next;

        PrefixIterator(final Map<K, Node<K, V>> nodes, final List<K> key) {
            remaining = nodes;
            this.key = key;
        }

        @Override
        public boolean hasNext() {
            while (next == null && remaining != null) {
                final Node<K, V> node = remaining.get(key.get(cursor));

                if (node == null) {
                    remaining = null;
                    key = null;
                    break;
                }

                cursor++;
                final boolean fullMatch = cursor == key.size();
                if (node.value != null) {
                    // A subList view would pin the suffix and would not be serializable.
                    final List<K> prefix = fullMatch ? key : snapshotKey(key.subList(0, cursor));
                    next = new AbstractMap.SimpleImmutableEntry<>(prefix, node.value);
                }

                if (fullMatch || node.children.isEmpty()) {
                    remaining = null;
                    key = null;
                } else {
                    remaining = node.children;
                }
            }

            return next != null;
        }

        @Override
        public Map.Entry<List<K>, V> next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }

            final Map.Entry<List<K>, V> result = next;
            next = null;
            return result;
        }
    }

    /**
     * Returns a new {@link Builder} pre-populated with all prefix-to-value mappings in this table.
     * The returned builder can be used to add further mappings and produce a new table
     * without modifying this instance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PrefixSearchTable<String, String> table = PrefixSearchTable.<String, String>builder()
     *         .add(Arrays.asList("a"), "foo")
     *         .build();
     *
     * PrefixSearchTable<String, String> extended = table.toBuilder()
     *         .add(Arrays.asList("a", "b"), "bar")
     *         .build();
     * }</pre>
     *
     * <p>Copying traverses compound keys iteratively without a recursive depth limit.</p>
     *
     * @return a new builder containing all current mappings of this table
     */
    public Builder<K, V> toBuilder() {
        return new Builder<>(copyNodes(nodes));
    }

    /**
     * Returns a string representation of this table derived from its internal node map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PrefixSearchTable<String, String> table = PrefixSearchTable.<String, String>builder()
     *         .add(Arrays.asList("a", "b"), "foo")
     *         .build();
     *
     * System.out.println(table);
     * // Prints the internal node-map structure of the table.
     * }</pre>
     *
     * <p>Rendering traverses the table iteratively without a recursive depth limit, so a table built
     * from very long compound keys can also be printed.</p>
     *
     * @return a string representation of this table
     */
    @Override
    public String toString() {
        // Keep one iterator per level. A recursive walk can exhaust the stack, while pushing
        // all siblings in reverse uses space proportional to the width and renders keys too early.
        final StringBuilder sb = new StringBuilder("{");
        final ArrayDeque<Iterator<Map.Entry<K, Node<K, V>>>> levels = new ArrayDeque<>();
        levels.push(nodes.entrySet().iterator());

        while (!levels.isEmpty()) {
            final Iterator<Map.Entry<K, Node<K, V>>> level = levels.peek();
            if (level.hasNext()) {
                final Map.Entry<K, Node<K, V>> entry = level.next();
                final Node<K, V> node = entry.getValue();
                sb.append(entry.getKey()).append("=Node[value=").append(node.value).append(", children={");
                levels.push(node.children.entrySet().iterator());
            } else {
                levels.pop();
                sb.append('}');
                if (!levels.isEmpty()) {
                    sb.append(']');
                    if (levels.peek().hasNext()) {
                        sb.append(", ");
                    }
                }
            }
        }

        return sb.toString();
    }

    /**
     * Returns a new builder.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * PrefixSearchTable<String, Integer> table = PrefixSearchTable.<String, Integer>builder()
     *         .add(Arrays.asList("a", "b"), 1)
     *         .build();
     * }</pre>
     *
     * @param <K> the type of key elements in the compound prefix
     * @param <V> the type of values stored in the table
     * @return a new builder instance
     */
    public static <K, V> Builder<K, V> builder() {
        return new Builder<>();
    }

    /**
     * Builder of {@link PrefixSearchTable}.
     *
     * @param <K> the type of key elements in the compound prefix
     * @param <V> the type of values stored in the table
     */
    public static final class Builder<K, V> {
        private final Map<K, Node<K, V>> nodes;

        /**
         * Adds the mapping from {@code compoundKey} to {@code value}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * PrefixSearchTable<String, String> table = PrefixSearchTable.<String, String>builder()
         *         .add(Arrays.asList("a", "b"), "foo")
         *         .add(Arrays.asList("a", "b", "c"), "bar")
         *         .build();
         * }</pre>
         *
         * @param compoundKey the non-empty compound key to add
         * @param value the non-{@code null} value to associate with the compound key
         * @return this builder
         * @throws IllegalArgumentException if {@code compoundKey} is null or empty, {@code value} is null,
         *         or the key has already been mapped to a value that is not equal to {@code value}
         * @throws NullPointerException if any key element is {@code null}
         */
        public Builder<K, V> add(final List<? extends K> compoundKey, final V value) throws IllegalArgumentException, NullPointerException {
            final List<K> validatedKey = snapshotKey(compoundKey);
            final int size = validatedKey.size();
            N.checkArgument(size > 0, "empty key not allowed");

            N.checkArgNotNull(value, cs.value);

            Node<K, V> node = nodes.computeIfAbsent(validatedKey.get(0), k -> new Node<>());

            for (int i = 1; i < size; i++) {
                node = node.child(validatedKey.get(i));
            }

            if (node.value == null) {
                node.value = value;
            } else {
                N.checkArgument(value.equals(node.value), "conflicting key: %s", validatedKey);
            }

            return this;
        }

        /**
         * Adds all mappings from {@code mappings} into this builder.
         * Each entry's key becomes the compound key and its value becomes the associated value.
         *
         * <p>A {@code null} or empty {@code mappings} map is treated as a no-op; no entry is added.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<List<String>, String> mappings = new HashMap<>();
         * mappings.put(Arrays.asList("a", "b"), "foo");
         * mappings.put(Arrays.asList("x", "y"), "bar");
         *
         * PrefixSearchTable<String, String> table = PrefixSearchTable.<String, String>builder()
         *         .addAll(mappings)
         *         .build();
         * }</pre>
         *
         * @param mappings the mappings to add; an empty compound key, or a {@code null} compound key
         *     element or value within an entry, is not permitted
         * @return this builder
         * @throws IllegalArgumentException if an entry has a null or empty compound key, a null value,
         *         or conflicts with an existing mapping
         * @throws NullPointerException if an entry has a null key element
         */
        public Builder<K, V> addAll(Map<? extends List<? extends K>, ? extends V> mappings) throws IllegalArgumentException, NullPointerException {
            if (N.notEmpty(mappings)) {
                for (final Map.Entry<? extends List<? extends K>, ? extends V> entry : mappings.entrySet()) {
                    add(entry.getKey(), entry.getValue());
                }
            }
            return this;
        }

        /**
         * Builds an immutable {@link PrefixSearchTable} from the accumulated mappings.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * PrefixSearchTable<String, String> table = PrefixSearchTable.<String, String>builder()
         *         .add(Arrays.asList("a", "b"), "foo")
         *         .add(Arrays.asList("c"), "bar")
         *         .build();
         * }</pre>
         *
         * <p>Construction traverses compound keys iteratively without a recursive depth limit.
         * Leaf nodes share an empty child map. Extending a key in this builder after a build
         * leaves previously built tables unchanged.</p>
         *
         * @return a new {@code PrefixSearchTable} containing all mappings added to this builder
         */
        public PrefixSearchTable<K, V> build() {
            return new PrefixSearchTable<>(nodes.isEmpty() ? Map.of() : copyNodes(nodes));
        }

        /**
         * Package-private constructor; use {@link PrefixSearchTable#builder()} to obtain an instance.
         */
        Builder() {
            this(new HashMap<>());
        }

        private Builder(final Map<K, Node<K, V>> nodes) {
            this.nodes = nodes;
        }
    }

    // Only a builder mutates nodes. Both build() and toBuilder() copy the entire structure
    // before handing it to a different owner. No writable node is shared with a published table.
    private static <K, V> Map<K, Node<K, V>> copyNodes(final Map<K, Node<K, V>> nodes) {
        record Branch<K, V>(Map<K, Node<K, V>> source, Map<K, Node<K, V>> target) {
        }

        final Map<K, Node<K, V>> result = N.newHashMap(nodes.size());
        final ArrayDeque<Branch<K, V>> pending = new ArrayDeque<>();
        pending.push(new Branch<>(nodes, result));

        while (!pending.isEmpty()) {
            final Branch<K, V> branch = pending.pop();

            for (final var entry : branch.source.entrySet()) {
                Node<K, V> source = entry.getValue();
                Node<K, V> target = new Node<>(source.value);
                branch.target.put(entry.getKey(), target);

                // Copy unbranched paths inline. Only a fork needs another traversal frame.
                while (!source.children.isEmpty()) {
                    if (source.children.size() > 1) {
                        target.children = N.newHashMap(source.children.size());
                        pending.push(new Branch<>(source.children, target.children));
                        break;
                    }

                    final var child = source.children.entrySet().iterator().next();
                    source = child.getValue();
                    final Node<K, V> next = new Node<>(source.value);
                    target.children = Map.of(child.getKey(), next);
                    target = next;
                }
            }
        }

        return result;
    }

    private static final class Node<K, V> {
        private V value;
        private Map<K, Node<K, V>> children = Map.of();

        Node() {
        }

        Node(final V value) {
            this.value = value;
        }

        Node<K, V> child(final K key) {
            final int count = children.size();

            if (count == 0) {
                final Node<K, V> first = new Node<>();
                children = Map.of(key, first);
                return first;
            } else if (count == 1) {
                final Node<K, V> existing = children.get(key);

                if (existing != null) {
                    return existing;
                }

                // Upgrade only at the first fork. The old single child stays reachable.
                final Map<K, Node<K, V>> branch = N.newHashMap(2);
                branch.putAll(children);
                children = branch;
            }

            return children.computeIfAbsent(key, k -> new Node<>());
        }
    }
}
