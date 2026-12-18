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

import java.util.AbstractSet;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Spliterator;
import java.util.function.Consumer;

/**
 * A Set implementation that uses reference-equality ({@code ==}) instead of object-equality ({@code equals()})
 * when comparing elements. This set is backed by an {@link IdentityHashMap}, which means that
 * two elements {@code e1} and {@code e2} are considered equal if and only if {@code (e1 == e2)}.
 *
 * <p>This class is useful when you need to track object instances rather than logical equality.
 * For example, it can be used to detect circular references or to maintain a collection of
 * unique object instances regardless of their {@code equals()} implementation.</p>
 *
 * <p>This implementation is not synchronized. If multiple threads access an identity hash set
 * concurrently, and at least one of the threads modifies the set, it must be synchronized
 * externally. Likewise, input collections passed to bulk operations (such as {@link #addAll(Collection)},
 * {@link #removeAll(Collection)}, {@link #retainAll(Collection)}, or {@link #containsAll(Collection)}) are
 * not defensively snapshotted and should not be modified during the call (including through live views
 * backed by this set, other than direct self-reference {@code c == this}); otherwise, unexpected behavior
 * or results may occur.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * IdentityHashSet<String> set = new IdentityHashSet<>();
 * String s1 = new String("hello");
 * String s2 = new String("hello");
 * set.add(s1);
 * set.add(s2);
 * // set.size() == 2, because s1 != s2 (different instances)
 * }</pre>
 *
 * @param <T> the type of elements maintained by this set
 * @see IdentityHashMap
 * @see AbstractSet
 */
public final class IdentityHashSet<T> extends AbstractSet<T> {

    private static final Object VAL = Boolean.TRUE;

    private final IdentityHashMap<T, Object> map;

    /**
     * Constructs a new, empty identity hash set with the default initial capacity of the
     * backing {@link IdentityHashMap}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<Object> set = new IdentityHashSet<>();
     * }</pre>
     */
    public IdentityHashSet() {
        map = new IdentityHashMap<>();
    }

    /**
     * Constructs a new, empty identity hash set sized to hold approximately the specified
     * number of elements. The given value is treated as the expected maximum size; the
     * backing {@link IdentityHashMap} chooses an appropriate internal capacity from it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>(100);
     * }</pre>
     *
     * @param initialCapacity the initial capacity of the identity hash set
     * @throws IllegalArgumentException if the initial capacity is negative.
     */
    public IdentityHashSet(final int initialCapacity) throws IllegalArgumentException {
        map = N.newIdentityHashMap(initialCapacity);
    }

    /**
     * Constructs a new identity hash set containing the elements in the specified collection.
     * For a {@link Multiset}, each stored reference is visited once regardless of its count.
     * A large collection with repeated references can occupy far less space than its size suggests.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "c");
     * IdentityHashSet<String> set = new IdentityHashSet<>(list);
     * }</pre>
     *
     * @param c the collection whose elements are to be placed into this set; a {@code null}
     *          collection results in an empty set
     */
    public IdentityHashSet(final Collection<? extends T> c) {
        if (c == null) {
            map = new IdentityHashMap<>();
            return;
        }

        final Collection<? extends T> elements = N.setElements(c);
        final int size = elements.size();
        if (size == 0) {
            map = new IdentityHashMap<>();
            return;
        }

        // IdentityHashMap allocates its entire table eagerly. Estimate diversity for duplicate-heavy
        // sources without invoking user-defined equals or hashCode on the elements.
        map = new IdentityHashMap<>(elements instanceof IdentityHashSet ? size : N.distinctCapacity(elements, size));
        addElements(elements);
    }

    /**
     * Adds the specified element to this set if it is not already present using
     * reference-equality comparison. More formally, adds the specified element {@code e} to
     * this set if the set contains no element {@code e2} such that {@code (e == e2)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * String s = "hello";
     * boolean added = set.add(s);       // returns true
     * boolean addedAgain = set.add(s);  // returns false
     * }</pre>
     *
     * @param e element to be added to this set
     * @return {@code true} if this set did not already contain the specified element
     */
    @Override
    public boolean add(final T e) {
        return map.put(e, VAL) == null;
    }

    /**
     * Removes the specified element from this set if it is present using reference-equality
     * comparison. More formally, removes an element {@code e} such that {@code (o == e)}, if this set contains
     * such an element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * String s = "hello";
     * set.add(s);
     * boolean removed = set.remove(s);   // returns true
     * }</pre>
     *
     * @param o object to be removed from this set, if present
     * @return {@code true} if the set contained the specified element
     */
    @Override
    public boolean remove(final Object o) {
        return map.remove(o) != null;
    }

    /**
     * Returns {@code true} if this set contains all of the elements in the specified collection.
     * The comparison uses reference-equality ({@code ==}) rather than the {@code equals()} method.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * String s1 = "a", s2 = "b";
     * set.add(s1);
     * set.add(s2);
     * boolean result = set.containsAll(Arrays.asList(s1, s2));   // returns true
     * }</pre>
     *
     * @param c collection to be checked for containment in this set; {@code null} is treated as empty
     * @return {@code true} if this set contains all of the elements in the specified collection;
     *         {@code true} if {@code c} is {@code null} or empty
     */
    @Override
    public boolean containsAll(final Collection<?> c) {
        if (c == this || N.isEmpty(c)) {
            return true;
        }

        for (final Object e : N.setElements(c)) {
            //noinspection SuspiciousMethodCalls
            if (!map.containsKey(e)) {
                return false;
            }
        }

        return true;
    }

    /**
     * Adds all of the elements in the specified collection to this set using reference-equality
     * comparison. For each element {@code e} in the collection, it is added if the set contains no
     * element {@code e2} such that {@code (e == e2)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * List<String> list = Arrays.asList("a", "b", "c");
     * boolean changed = set.addAll(list);   // returns true
     * }</pre>
     *
     * @param c collection containing elements to be added to this set; {@code null} is treated as empty
     * @return {@code true} if this set changed as a result of the call
     */
    @Override
    public boolean addAll(final Collection<? extends T> c) {
        return c != this && N.notEmpty(c) && addElements(N.setElements(c));
    }

    private boolean addElements(final Collection<? extends T> elements) {
        final int oldSize = map.size();
        for (final T e : elements) {
            map.put(e, VAL);
        }

        return map.size() != oldSize;
    }

    /**
     * Removes from this set all of its elements that are contained in the specified collection
     * using reference-equality comparison. For each element {@code e} in the collection, removes from
     * this set any element {@code e2} such that {@code (e == e2)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * String s1 = "a", s2 = "b";
     * set.add(s1);
     * set.add(s2);
     * boolean changed = set.removeAll(Arrays.asList(s1));   // returns true, removes s1
     * }</pre>
     *
     * @param c collection containing elements to be removed from this set; {@code null} is treated as empty
     * @return {@code true} if this set changed as a result of the call
     */
    @Override
    public boolean removeAll(final Collection<?> c) {
        if (isEmpty() || N.isEmpty(c)) {
            return false;
        }

        if (c == this) {
            clear();
            return true;
        }

        if (c instanceof IdentityHashSet<?> other && other.size() > map.size()) {
            // other uses reference equality, so keySet().removeAll's contains-based scan is exact
            return map.keySet().removeAll(other);
        }

        boolean modified = false;

        for (final Object e : N.setElements(c)) {
            if (remove(e)) {
                modified = true;

                if (isEmpty()) {
                    break;
                }
            }
        }

        return modified;
    }

    /**
     * Retains only the elements in this set that are contained in the specified collection
     * using reference-equality comparison. In other words, removes from this set all of its
     * elements that are not contained in the specified collection based on reference equality.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * String s1 = "a", s2 = "b", s3 = "c";
     * set.add(s1);
     * set.add(s2);
     * set.add(s3);
     * boolean changed = set.retainAll(Arrays.asList(s1, s2));   // returns true, keeps only s1 and s2
     * }</pre>
     *
     * @param c collection containing elements to be retained in this set; {@code null} is treated as
     *          empty, which clears this set
     * @return {@code true} if this set changed as a result of the call
     */
    @Override
    public boolean retainAll(final Collection<?> c) {
        if (c == this || map.isEmpty()) {
            return false;
        }

        if (N.isEmpty(c)) {
            map.clear();
            return true;
        }

        if (c instanceof IdentityHashSet<?> other && other.size() >= map.size()) {
            // other uses reference equality, so in-place retention avoids allocating a temporary set
            return map.keySet().retainAll(other);
        }

        final int thisSize = map.size();
        final Collection<?> elements = N.setElements(c);
        final IdentityHashSet<T> kept = new IdentityHashSet<>(N.distinctCapacity(elements, Math.min(elements.size(), thisSize)));

        for (final Object e : elements) {
            if (contains(e)) {
                @SuppressWarnings("unchecked")
                final T elem = (T) e;

                if (kept.add(elem) && kept.size() == thisSize) {
                    return false;
                }
            }
        }

        // Matching all references already returned from the loop.
        clear();
        addElements(kept);
        return true;
    }

    /**
     * Returns {@code true} if this set contains the specified element using reference-equality
     * comparison. More formally, returns {@code true} if and only if this set contains an
     * element {@code e} such that {@code (valueToFind == e)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * String s = "hello";
     * set.add(s);
     * boolean contains = set.contains(s);                       // returns true
     * boolean containsNew = set.contains(new String("hello"));  // returns false
     * }</pre>
     *
     * @param valueToFind element whose presence in this set is to be tested
     * @return {@code true} if this set contains the specified element based on reference equality
     */
    @Override
    public boolean contains(final Object valueToFind) {
        //noinspection SuspiciousMethodCalls
        return map.containsKey(valueToFind);
    }

    /**
     * Returns an iterator over the elements in this set. The elements are returned in no
     * particular order. The iterator is fail-fast on a best-effort basis: structural modification
     * outside the iterator after its creation will generally cause a
     * {@link java.util.ConcurrentModificationException}, but this must not be relied on for correctness.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * set.add("a");
     * set.add("b");
     * Iterator<String> it = set.iterator();
     * while (it.hasNext()) {
     *     String element = it.next();
     *     // process element
     * }
     * }</pre>
     *
     * @return an iterator over the elements in this set
     */
    @Override
    public Iterator<T> iterator() {
        return map.keySet().iterator();
    }

    /**
     * Returns a {@link Spliterator} over the elements in this set. Different references may
     * compare equal, so the spliterator omits {@link Spliterator#DISTINCT}.
     *
     * @return a {@code Spliterator} over the elements in this set
     */
    @Override
    public Spliterator<T> spliterator() {
        return new IdentitySpliterator<>(map.keySet().spliterator());
    }

    // Keep the map's native table splitting, but let Stream.distinct() compare elements using equals.
    record IdentitySpliterator<T>(Spliterator<T> delegate) implements Spliterator<T> {
        private static final Class<?> KEY_SPLITERATOR = new IdentityHashMap<>().keySet().spliterator().getClass();

        // Checked and synchronized JDK maps expose their delegate's key spliterator.
        static boolean isIdentityKeys(final Spliterator<?> keys) {
            return keys.getClass() == KEY_SPLITERATOR;
        }

        @Override
        public boolean tryAdvance(final Consumer<? super T> action) {
            return delegate.tryAdvance(action);
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            delegate.forEachRemaining(action);
        }

        @Override
        public Spliterator<T> trySplit() {
            final Spliterator<T> split = delegate.trySplit();
            return split == null ? null : new IdentitySpliterator<>(split);
        }

        @Override
        public long estimateSize() {
            return delegate.estimateSize();
        }

        @Override
        public int characteristics() {
            return delegate.characteristics() & ~Spliterator.DISTINCT;
        }
    }

    /**
     * Returns an array containing all of the elements in this set. The returned array
     * will be "safe" in that no references to it are maintained by this set. The caller
     * is thus free to modify the returned array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * set.add("a");
     * set.add("b");
     * Object[] array = set.toArray();   // returns array with "a" and "b"
     * }</pre>
     *
     * @return an array containing all of the elements in this set
     */
    @Override
    public Object[] toArray() {
        return map.keySet().toArray();
    }

    /**
     * Returns an array containing all of the elements in this set; the runtime type of
     * the returned array is that of the specified array. If the set fits in the specified
     * array, it is returned therein. Otherwise, a new array is allocated with the runtime
     * type of the specified array and the size of this set.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * set.add("a");
     * set.add("b");
     * String[] array = set.toArray(new String[0]);   // returns String array with "a" and "b"
     * }</pre>
     *
     * @param <A> the runtime type of the array to contain the collection
     * @param a the array into which the elements of this set are to be stored, if it is
     *          big enough; otherwise, a new array of the same runtime type is allocated
     * @return an array containing all of the elements in this set
     * @throws NullPointerException if {@code a} is {@code null}
     * @throws ArrayStoreException if the runtime type of the specified array is not a
     *         supertype of the runtime type of every element in this set
     */
    @Override
    public <A> A[] toArray(final A[] a) throws NullPointerException, ArrayStoreException {
        return map.keySet().toArray(a);
    }

    /**
     * Returns the number of elements in this set (its cardinality).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * set.add("a");
     * set.add("b");
     * int count = set.size();   // returns 2
     * }</pre>
     *
     * @return the number of elements in this set
     */
    @Override
    public int size() {
        return map.size();
    }

    /**
     * Returns {@code true} if this set contains no elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * boolean empty = set.isEmpty();   // returns true
     * set.add("a");
     * empty = set.isEmpty();   // returns false
     * }</pre>
     *
     * @return {@code true} if this set contains no elements
     */
    @Override
    public boolean isEmpty() {
        return map.isEmpty();
    }

    /**
     * Removes all of the elements from this set. The set will be empty after this call returns.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * set.add("a");
     * set.add("b");
     * set.clear();
     * // set.isEmpty() == true
     * }</pre>
     */
    @Override
    public void clear() {
        map.clear();
    }

    /**
     * Compares the specified object with this set for equality using reference (identity) semantics.
     * Returns {@code true} only if the specified object is also an {@code IdentityHashSet} and the
     * two sets contain the exact same object references (compared with {@code ==}).
     *
     * <p><b>Note:</b> This intentionally deviates from the {@link java.util.Set#equals(Object)}
     * contract. A non-{@code IdentityHashSet} (for example a {@link java.util.HashSet}) is never
     * considered equal to this set, even if they appear to contain the same elements by
     * {@code equals}. The reference semantics of this set are inherently incompatible with the
     * standard {@code Set} contract, so cross-type equality cannot be guaranteed to be symmetric.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set1 = new IdentityHashSet<>();
     * IdentityHashSet<String> set2 = new IdentityHashSet<>();
     * String s = "hello";
     * set1.add(s);
     * set2.add(s);
     * boolean equal = set1.equals(set2);   // returns true
     * }</pre>
     *
     * @param o object to be compared for equality with this set
     * @return {@code true} if {@code o} is an {@code IdentityHashSet} containing exactly the same
     *         object references as this set; {@code false} otherwise
     */
    @Override
    public boolean equals(final Object o) {
        if (o == this) {
            return true;
        }

        if (o instanceof IdentityHashSet<?> other) {
            return other.map.equals(map);
        }

        return false;
    }

    /**
     * Returns a hash code for this set: the sum of {@link System#identityHashCode(Object)} of each
     * element (as defined by {@code IdentityHashMap}'s key-set view).
     * Note: this uses {@code System.identityHashCode(Object)}, not the elements' own {@code hashCode()},
     * keeping it consistent with this set's reference-equality {@code equals}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * set.add("a");
     * set.add("b");
     * int hash = set.hashCode();   // returns the sum of System.identityHashCode(e) for each element
     * }</pre>
     *
     * @return the hash code value for this set
     */
    @Override
    public int hashCode() {
        return map.keySet().hashCode();
    }

    /**
     * Returns a string representation of this set. The string representation consists of
     * a list of the set's elements in the order they are returned by its iterator, enclosed
     * in square brackets ("[]"). Adjacent elements are separated by the characters ", "
     * (comma and space).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IdentityHashSet<String> set = new IdentityHashSet<>();
     * set.add("a");
     * set.add("b");
     * String str = set.toString();   // returns something like "[a, b]"
     * }</pre>
     *
     * <p>Direct self-references are rendered with the standard collection/map marker; indirect cycles are not detected.</p>
     *
     * @return a string representation of this set
     */
    @Override
    public String toString() {
        // Format through this wrapper so direct self-references use the standard marker.
        return super.toString();
    }
}
