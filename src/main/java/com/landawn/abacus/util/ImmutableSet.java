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

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

import com.landawn.abacus.annotation.Beta;

/**
 * An immutable implementation of the {@link Set} interface.
 * Elements cannot be added or removed through the {@code ImmutableSet} API.
 * All mutating operations ({@code add}, {@code remove}, {@code clear}, etc.) throw {@link UnsupportedOperationException}.
 *
 * <p>Instances created via {@link #wrap(Set)} reflect external changes to the backing set.
 * Copies are shallow. As with other sets, keep element equality and hash codes stable while
 * an element belongs to a set.</p>
 *
 * <p>This class provides several static factory methods for creating instances:</p>
 * <ul>
 *   <li>{@link #empty()} - returns an empty set</li>
 *   <li>{@link #of(Object)} (and arity-overloads up to ten elements) - creates sets with specific elements</li>
 *   <li>{@link #copyOf(Object[])} / {@link #copyOf(Collection)} - creates a defensive copy from an array or collection</li>
 *   <li>{@link #wrap(Set)} - wraps an existing set (changes to the underlying set will be reflected)</li>
 *   <li>{@link #builder()} - provides a builder for constructing sets incrementally</li>
 * </ul>
 *
 * <p>The {@code of(...)} and {@code copyOf(...)} methods preserve the order of first
 * occurrence, as does the no-argument {@link #builder()}. A builder created with
 * {@link #builder(Set)} uses the supplied set's iteration order.</p>
 *
 * <p>Null elements are supported if the underlying set implementation supports them.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create using factory methods
 * ImmutableSet<String> colors = ImmutableSet.of("red", "green", "blue");
 *
 * // Create from existing collection
 * Set<Integer> mutable = new HashSet<>(Arrays.asList(1, 2, 3));
 * ImmutableSet<Integer> numbers = ImmutableSet.copyOf(mutable);
 *
 * // Create using builder
 * Set<String> otherNames = new LinkedHashSet<>(Arrays.asList("Dave", "Erin"));
 * ImmutableSet<String> names = ImmutableSet.<String>builder()
 *     .add("Alice")
 *     .add("Bob", "Charlie")
 *     .addAll(otherNames)
 *     .build();
 * }</pre>
 *
 * @param <E> the type of elements maintained by this set
 * @see Set
 * @see ImmutableCollection
 */
@com.landawn.abacus.annotation.Immutable
public class ImmutableSet<E> extends ImmutableCollection<E> implements Set<E> {

    // Collections.emptySet()'s spliterator is Spliterators.emptySpliterator(), which reports only
    // SIZED|SUBSIZED and so drops the DISTINCT that Set.spliterator() promises and the ORDERED that every
    // other ImmutableSet built by of(...)/copyOf(...)/builder() reports. Stream.concat intersects these
    // characteristics, so losing ORDERED here also affects nonempty results. Set.of() rejects contains(null).
    // Neither alternative meets both contracts.
    @SuppressWarnings("rawtypes")
    private static final ImmutableSet EMPTY = new ImmutableSet(Collections.unmodifiableSet(new LinkedHashSet<>(0)), true, true);

    /**
     * Constructs a non-owning ImmutableSet backed by the provided set.
     * The backing set is always exposed through an unmodifiable view; its concrete class name
     * is not treated as evidence that it is immutable.
     *
     * @param set the set of elements to be included in this ImmutableSet.
     * @throws NullPointerException if {@code set} is {@code null}
     */
    ImmutableSet(final Set<? extends E> set) throws NullPointerException {
        this(set, false, false);
    }

    /**
     * Constructs an ImmutableSet backed by the provided set.
     * If {@code isUnmodifiable} is {@code false}, the set is wrapped in an unmodifiable view.
     *
     * <p>There is deliberately no two-argument {@code (Set, boolean)} form. {@link ImmutableSortedSet}
     * declares one whose flag is {@code ownsBacking}, so a two-argument {@code super(...)} call from there
     * would once have bound to a {@code (Set, boolean isUnmodifiable)} overload here and silently skipped the
     * unmodifiable wrapper while dropping the ownership flag. Subclasses must pass all three arguments.</p>
     *
     * @param set the set of elements to be included in this ImmutableSet.
     * @param isUnmodifiable {@code true} if the provided set is already unmodifiable and does not need wrapping.
     * @param ownsBacking {@code true} only if no other modifiable reference to {@code set} survives this call;
     *        see {@link ImmutableCollection#ownsBacking}.
     * @throws NullPointerException if {@code set} is {@code null}
     */
    ImmutableSet(final Set<? extends E> set, final boolean isUnmodifiable, final boolean ownsBacking) throws NullPointerException {
        super(isUnmodifiable ? set : Collections.unmodifiableSet(set), ownsBacking);
    }

    /**
     * Returns an empty ImmutableSet. This method always returns the same cached instance,
     * making it memory efficient for representing empty sets.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<String> empty = ImmutableSet.empty();
     * System.out.println(empty.size());     // prints 0
     * System.out.println(empty.isEmpty());  // prints true
     * }</pre>
     *
     * @param <E> the type of elements in the set.
     * @return an empty ImmutableSet instance.
     */
    public static <E> ImmutableSet<E> empty() {
        return EMPTY;
    }

    /**
     * Returns an ImmutableSet containing a single element.
     * The returned set is immutable and will have a size of 1.
     * The iteration order is guaranteed for this single element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<Integer> single = ImmutableSet.of(42);
     * // single.add(43);   // Would throw UnsupportedOperationException
     * }</pre>
     *
     * @param <E> the type of the element.
     * @param e1 the single element to be contained in the ImmutableSet, which may be {@code null}.
     * @return an ImmutableSet containing only the specified element.
     */
    public static <E> ImmutableSet<E> of(final E e1) {
        // A singleton preserves null support and encounter order without a hash table.
        return new ImmutableSet<>(Collections.singleton(e1), true, true);
    }

    /**
     * Returns an ImmutableSet containing up to two distinct elements.
     * If the two elements are equal according to their equals() method, the resulting set
     * will contain only one element. The iteration order is guaranteed to match the order
     * of the first occurrence of each distinct element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<String> pair = ImmutableSet.of("first", "second");
     * System.out.println(pair.size());   // prints 2
     *
     * ImmutableSet<String> duplicate = ImmutableSet.of("same", "same");
     * System.out.println(duplicate.size());   // prints 1
     * }</pre>
     *
     * @param <E> the type of elements.
     * @param e1 the first element.
     * @param e2 the second element.
     * @return an ImmutableSet containing the specified distinct elements.
     */
    public static <E> ImmutableSet<E> of(final E e1, final E e2) {
        final Set<E> set = LinkedHashSet.newLinkedHashSet(2);

        set.add(e1);
        set.add(e2);

        return new ImmutableSet<>(set, false, true);
    }

    /**
     * Returns an ImmutableSet containing up to three distinct elements.
     * Duplicate elements (as determined by equals()) are included only once in the set.
     * The iteration order is guaranteed to match the order of the first occurrence of each distinct element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<String> trio = ImmutableSet.of("red", "green", "blue");
     * System.out.println(trio.size());   // prints 3
     * }</pre>
     *
     * @param <E> the type of elements.
     * @param e1 the first element.
     * @param e2 the second element.
     * @param e3 the third element.
     * @return an ImmutableSet containing the specified distinct elements.
     */
    public static <E> ImmutableSet<E> of(final E e1, final E e2, final E e3) {
        final Set<E> set = LinkedHashSet.newLinkedHashSet(3);

        set.add(e1);
        set.add(e2);
        set.add(e3);

        return new ImmutableSet<>(set, false, true);
    }

    /**
     * Returns an ImmutableSet containing up to four distinct elements.
     * Duplicate elements (as determined by equals()) are included only once in the set.
     * The iteration order is guaranteed to match the order of the first occurrence of each distinct element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<Integer> numbers = ImmutableSet.of(1, 2, 3, 4);
     * System.out.println(numbers.contains(3));   // prints true
     * }</pre>
     *
     * @param <E> the type of elements.
     * @param e1 the first element.
     * @param e2 the second element.
     * @param e3 the third element.
     * @param e4 the fourth element.
     * @return an ImmutableSet containing the specified distinct elements.
     */
    public static <E> ImmutableSet<E> of(final E e1, final E e2, final E e3, final E e4) {
        final Set<E> set = LinkedHashSet.newLinkedHashSet(4);

        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);

        return new ImmutableSet<>(set, false, true);
    }

    /**
     * Returns an ImmutableSet containing up to five distinct elements.
     * Duplicate elements (as determined by equals()) are included only once in the set.
     * The iteration order is guaranteed to match the order of the first occurrence of each distinct element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<String> days = ImmutableSet.of("Mon", "Tue", "Wed", "Thu", "Fri");
     * System.out.println(days.size());   // prints 5
     * }</pre>
     *
     * @param <E> the type of elements.
     * @param e1 the first element.
     * @param e2 the second element.
     * @param e3 the third element.
     * @param e4 the fourth element.
     * @param e5 the fifth element.
     * @return an ImmutableSet containing the specified distinct elements.
     */
    public static <E> ImmutableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5) {
        final Set<E> set = LinkedHashSet.newLinkedHashSet(5);

        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);

        return new ImmutableSet<>(set, false, true);
    }

    /**
     * Returns an ImmutableSet containing up to six distinct elements.
     * Duplicate elements (as determined by equals()) are included only once in the set.
     * The iteration order is guaranteed to match the order of the first occurrence of each distinct element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<Integer> dice = ImmutableSet.of(1, 2, 3, 4, 5, 6);
     * System.out.println(dice.size());   // prints 6
     * }</pre>
     *
     * @param <E> the type of elements.
     * @param e1 the first element.
     * @param e2 the second element.
     * @param e3 the third element.
     * @param e4 the fourth element.
     * @param e5 the fifth element.
     * @param e6 the sixth element.
     * @return an ImmutableSet containing the specified distinct elements.
     */
    public static <E> ImmutableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5, final E e6) {
        final Set<E> set = LinkedHashSet.newLinkedHashSet(6);

        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);
        set.add(e6);

        return new ImmutableSet<>(set, false, true);
    }

    /**
     * Returns an ImmutableSet containing up to seven distinct elements.
     * Duplicate elements (as determined by equals()) are included only once in the set.
     * The iteration order is guaranteed to match the order of the first occurrence of each distinct element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<String> week = ImmutableSet.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");
     * System.out.println(week.size());   // prints 7
     * }</pre>
     *
     * @param <E> the type of elements.
     * @param e1 the first element.
     * @param e2 the second element.
     * @param e3 the third element.
     * @param e4 the fourth element.
     * @param e5 the fifth element.
     * @param e6 the sixth element.
     * @param e7 the seventh element.
     * @return an ImmutableSet containing the specified distinct elements.
     */
    public static <E> ImmutableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5, final E e6, final E e7) {
        final Set<E> set = LinkedHashSet.newLinkedHashSet(7);

        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);
        set.add(e6);
        set.add(e7);

        return new ImmutableSet<>(set, false, true);
    }

    /**
     * Returns an ImmutableSet containing up to eight distinct elements.
     * Duplicate elements (as determined by equals()) are included only once in the set.
     * The iteration order is guaranteed to match the order of the first occurrence of each distinct element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<Integer> octave = ImmutableSet.of(1, 2, 3, 4, 5, 6, 7, 8);
     * System.out.println(octave.size());   // prints 8
     * }</pre>
     *
     * @param <E> the type of elements.
     * @param e1 the first element.
     * @param e2 the second element.
     * @param e3 the third element.
     * @param e4 the fourth element.
     * @param e5 the fifth element.
     * @param e6 the sixth element.
     * @param e7 the seventh element.
     * @param e8 the eighth element.
     * @return an ImmutableSet containing the specified distinct elements.
     */
    public static <E> ImmutableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5, final E e6, final E e7, final E e8) {
        final Set<E> set = LinkedHashSet.newLinkedHashSet(8);

        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);
        set.add(e6);
        set.add(e7);
        set.add(e8);

        return new ImmutableSet<>(set, false, true);
    }

    /**
     * Returns an ImmutableSet containing up to nine distinct elements.
     * Duplicate elements (as determined by equals()) are included only once in the set.
     * The iteration order is guaranteed to match the order of the first occurrence of each distinct element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<Integer> digits = ImmutableSet.of(1, 2, 3, 4, 5, 6, 7, 8, 9);
     * System.out.println(digits.size());   // prints 9
     * }</pre>
     *
     * @param <E> the type of elements.
     * @param e1 the first element.
     * @param e2 the second element.
     * @param e3 the third element.
     * @param e4 the fourth element.
     * @param e5 the fifth element.
     * @param e6 the sixth element.
     * @param e7 the seventh element.
     * @param e8 the eighth element.
     * @param e9 the ninth element.
     * @return an ImmutableSet containing the specified distinct elements.
     */
    public static <E> ImmutableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5, final E e6, final E e7, final E e8, final E e9) {
        final Set<E> set = LinkedHashSet.newLinkedHashSet(9);

        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);
        set.add(e6);
        set.add(e7);
        set.add(e8);
        set.add(e9);

        return new ImmutableSet<>(set, false, true);
    }

    /**
     * Returns an ImmutableSet containing up to ten distinct elements.
     * Duplicate elements (as determined by equals()) are included only once in the set.
     * The iteration order is guaranteed to match the order of the first occurrence of each distinct element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<Integer> digits = ImmutableSet.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9);
     * System.out.println(digits.size());   // prints 10
     * }</pre>
     *
     * @param <E> the type of elements.
     * @param e1 the first element.
     * @param e2 the second element.
     * @param e3 the third element.
     * @param e4 the fourth element.
     * @param e5 the fifth element.
     * @param e6 the sixth element.
     * @param e7 the seventh element.
     * @param e8 the eighth element.
     * @param e9 the ninth element.
     * @param e10 the tenth element.
     * @return an ImmutableSet containing the specified distinct elements.
     */
    public static <E> ImmutableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5, final E e6, final E e7, final E e8, final E e9,
            final E e10) {
        final Set<E> set = LinkedHashSet.newLinkedHashSet(10);

        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);
        set.add(e6);
        set.add(e7);
        set.add(e8);
        set.add(e9);
        set.add(e10);

        return new ImmutableSet<>(set, false, true);
    }

    /**
     * Returns an {@code ImmutableSet} containing the elements of the specified array.
     * If the array is {@code null} or empty, an empty {@code ImmutableSet} is returned.
     *
     * <p>Duplicate elements in the input array are eliminated according to set semantics; each distinct
     * element keeps the position of its first occurrence, so the resulting set iterates in array index
     * order.</p>
     *
     * <p>Subsequent modifications to the original array do not affect the returned set.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = { "a", "b", "a" };
     * ImmutableSet<String> set = ImmutableSet.copyOf(array);
     *
     * // set contains: ["a", "b"]
     *
     * array[0] = "x";   // Does not affect set
     * }</pre>
     *
     * @param <E> the element type
     * @param elements the array whose elements are to be placed into the {@code ImmutableSet};
     *        may be {@code null} or empty
     * @return an {@code ImmutableSet} containing the unique elements of {@code elements},
     *         or an empty set if {@code elements} is {@code null} or empty
     * @see #copyOf(Collection)
     */
    public static <E> ImmutableSet<E> copyOf(final E[] elements) {
        if (N.isEmpty(elements)) {
            return empty();
        } else if (elements.length == 1) {
            return of(elements[0]);
        } else if (elements.length > N.SET_COPY_THRESHOLD) {
            return copyOf(Arrays.asList(elements));
        } else {
            final LinkedHashSet<E> set = LinkedHashSet.newLinkedHashSet(elements.length);

            for (final E e : elements) {
                set.add(e);
            }

            return fromCopy(set);
        }
    }

    /**
     * Returns an ImmutableSet containing all distinct elements from the provided collection.
     * If the collection is {@code null} or empty, an empty ImmutableSet is returned.
     * Otherwise, a new ImmutableSet is created with a defensive copy of the collection's distinct elements.
     *
     * <p>The source collection's encounter order is always preserved (each distinct element keeps the
     * position of its first occurrence), whatever the source's concrete type - including an ordered source
     * presented through a wrapper such as {@code Collections.unmodifiableSet(aLinkedHashSet)}, whose
     * concrete class reveals nothing about its ordering.</p>
     *
     * <p>Only the elements and their order are copied. The result uses ordinary
     * {@code equals}/{@code hashCode} semantics. A source that uses some other rule - a {@link java.util.SortedSet}
     * with a {@link java.util.Comparator}, or a set built over
     * {@code Collections.newSetFromMap(new IdentityHashMap<>())} - therefore yields a copy that can answer
     * {@link #contains(Object)} differently from the source, and that silently drops elements the source
     * considered distinct (two {@code equals}-equal elements held apart by an identity-based source collapse
     * into one). Use {@link ImmutableSortedSet#copyOf(Collection)} to keep a comparator.</p>
     *
     * <p>A plain {@code ImmutableSet} that owns its backing storage can be reused. Examples include
     * {@code of(...)}, {@code copyOf(...)}, {@link #empty()} and the result of the no-argument
     * {@link #builder()}. A live view over caller-owned storage is always copied, as are subtypes
     * such as {@link ImmutableSortedSet} and {@link ImmutableNavigableSet}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 2, 1);
     * ImmutableSet<Integer> uniqueNumbers = ImmutableSet.copyOf(numbers);
     * System.out.println(uniqueNumbers);   // order preserved from list: [1, 2, 3]
     *
     * Set<String> mutableSet = new HashSet<>();
     * mutableSet.add("apple");
     * ImmutableSet<String> immutableCopy = ImmutableSet.copyOf(mutableSet);
     * mutableSet.add("banana");   // Does not affect immutableCopy
     * }</pre>
     *
     * @param <E> the type of elements in the collection.
     * @param c the collection whose distinct elements are to be placed into the {@code ImmutableSet}.
     * @return an {@code ImmutableSet} containing all distinct elements from the collection, in the
     *         collection's encounter order; the same instance if it is already a plain {@code ImmutableSet}
     *         that owns its backing storage; or an empty instance if {@code c} is {@code null} or empty.
     * @see #wrap(Set)
     */
    public static <E> ImmutableSet<E> copyOf(final Collection<? extends E> c) {
        if (c != null && c.getClass() == ImmutableSet.class && ((ImmutableSet<E>) c).ownsBacking) {
            return (ImmutableSet<E>) c;
        } else if (c == null) {
            return empty();
        }

        final Collection<? extends E> elements = N.setElements(c);
        final int size = elements.size();

        if (size > N.SET_COPY_THRESHOLD) {
            return fromCopy(N.copyWithDistinctCapacity(elements, size, LinkedHashSet::newLinkedHashSet));
        }

        final Iterator<? extends E> iter = elements.iterator();

        if (!iter.hasNext()) {
            return empty();
        }

        final E first = iter.next();

        if (!iter.hasNext()) {
            return of(first);
        }

        final LinkedHashSet<E> set = LinkedHashSet.newLinkedHashSet(size);
        set.add(first);

        do {
            set.add(iter.next());
        } while (iter.hasNext());

        return fromCopy(set);
    }

    private static <E> ImmutableSet<E> fromCopy(final LinkedHashSet<E> set) {
        // A large-hint or concurrently cleared source can yield zero elements after allocating a set.
        if (set.isEmpty()) {
            return empty();
        }

        return set.size() == 1 ? of(set.getFirst()) : new ImmutableSet<>(set, false, true);
    }

    /**
     * Wraps the provided set into an ImmutableSet without copying the elements.
     * If the provided set is already an ImmutableSet, it is returned directly.
     * If the set is {@code null}, an empty ImmutableSet is returned.
     *
     * <p><b>Warning:</b> This method does not create a defensive copy. Changes to the
     * underlying Set will be reflected in the returned ImmutableSet, which
     * violates the immutability contract. For a truly independent immutable copy, use
     * {@link #copyOf(Collection)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<String> mutableSet = new HashSet<>();
     * mutableSet.add("initial");
     *
     * ImmutableSet<String> wrapped = ImmutableSet.wrap(mutableSet);
     * mutableSet.add("added later");                        // This WILL be visible in wrapped!
     * System.out.println(wrapped.contains("added later"));  // prints true
     * }</pre>
     *
     * @param <E> the type of elements in the set.
     * @param set the set to be wrapped into an {@code ImmutableSet}.
     * @return an {@code ImmutableSet} view backed by the provided set, or the same instance if it is already an {@code ImmutableSet}, or an empty instance if {@code set} is {@code null}.
     * @see #copyOf(Collection)
     */
    @Beta
    public static <E> ImmutableSet<E> wrap(final Set<? extends E> set) {
        if (set instanceof ImmutableSet) {
            return (ImmutableSet<E>) set;
        } else if (set == null) {
            return empty();
        } else {
            return new ImmutableSet<>(set, false, false);
        }
    }

    /**
     * This method is deprecated and will always throw an UnsupportedOperationException.
     * Use {@link #wrap(Set)} or {@link #copyOf(Collection)} instead.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<String> c = Arrays.asList("a", "b");
     * ImmutableSet.wrap(c);   // throws UnsupportedOperationException
     * }</pre>
     *
     * @param <E> the type of elements.
     * @param c the collection to wrap.
     * @return never returns normally.
     * @throws UnsupportedOperationException always.
     * @deprecated Use {@link #wrap(Set)} for sets or {@link #copyOf(Collection)} for general collections.
     */
    @Deprecated
    public static <E> ImmutableCollection<E> wrap(final Collection<? extends E> c) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Creates a new Builder for constructing an ImmutableSet.
     * The builder allows adding elements one by one and then creating an immutable set.
     * This is useful when the number of elements is not known at compile time.
     * The builder uses a {@code LinkedHashSet} internally, so duplicate elements are automatically
     * removed and insertion order is preserved. To use a different backing set type, supply it
     * via {@link #builder(Set)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableSet<String> names = ImmutableSet.<String>builder()
     *     .add("Alice")
     *     .add("Bob")
     *     .add("Charlie", "David")
     *     .addAll(Arrays.asList("Eve", "Frank"))
     *     .build();
     * }</pre>
     *
     * <p>The builder uses its own private storage, so the set returned by {@link Builder#build()} is an
     * independent, stable value once the builder has been consumed.</p>
     *
     * @param <E> the type of elements to be maintained by the set.
     * @return a new Builder instance for creating an ImmutableSet.
     */
    public static <E> Builder<E> builder() {
        return new Builder<>(new LinkedHashSet<>(), true);
    }

    /**
     * Creates a new Builder for constructing an ImmutableSet using the provided set as storage.
     * The builder will add elements to the provided set and then create an immutable view of it.
     * This allows reusing an existing set instance as the backing storage.
     * Note that the provided set should not be modified outside the builder after this call.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<Integer> backingSet = new LinkedHashSet<>();
     * ImmutableSet<Integer> numbers = ImmutableSet.builder(backingSet)
     *     .add(1)
     *     .add(2, 3, 4)
     *     .build();
     * }</pre>
     *
     * <p><b>Warning:</b> the caller keeps a reference to {@code holder}, so the set returned by
     * {@link Builder#build()} is a live view over storage the caller can still modify. It is treated as
     * such: {@link #copyOf(Collection)} will copy it rather than return it unchanged. Use the no-arg
     * {@link #builder()} when an independent value is wanted.</p>
     *
     * @param <E> the type of elements to be maintained by the set.
     * @param holder the set to be used as the backing storage for the Builder; must not be {@code null}.
     * @return a new Builder instance that will use the provided set.
     * @throws IllegalArgumentException if holder is {@code null}.
     */
    public static <E> Builder<E> builder(final Set<E> holder) throws IllegalArgumentException {
        N.checkArgNotNull(holder, cs.holder);

        return new Builder<>(holder, false);
    }

    /**
     * A builder for creating ImmutableSet instances.
     * The builder pattern allows for flexible construction of immutable sets,
     * especially useful when elements are added conditionally or in loops.
     * The builder automatically handles duplicates - each distinct element is included only once.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Collection<String> otherCollection = Arrays.asList("four", "five");
     * ImmutableSet<String> set = ImmutableSet.<String>builder()
     *     .add("one")
     *     .add("two", "three")
     *     .addAll(otherCollection)
     *     .build();
     * }</pre>
     *
     * @param <E> the type of elements in the set being built.
     */
    public static final class Builder<E> extends ImmutableCollection.BuilderSupport {
        private final Set<E> set;

        /** Whether {@link #set} is the builder's own storage, unreachable to any caller. */
        private final boolean ownsStorage;

        Builder(final Set<E> holder, final boolean ownsStorage) {
            set = holder;
            this.ownsStorage = ownsStorage;
        }

        /**
         * Adds a single element to the set being built.
         * If the element is already present according to the backing set's comparison rules,
         * it is not added again. Null elements are permitted if the backing set supports them.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ImmutableSet.Builder<String> builder = ImmutableSet.builder();
         * builder.add("hello")
         *        .add("world")
         *        .add("hello");
         * }</pre>
         *
         * @param element the element to add, may be {@code null}.
         * @return this builder instance for method chaining.
         * @throws IllegalStateException if this builder is already being modified or has been consumed by {@link #build()}.
         */
        public Builder<E> add(final E element) throws IllegalStateException {
            beginMutation();

            try {
                set.add(element);
            } finally {
                endMutation();
            }

            return this;
        }

        /**
         * Adds all provided elements to the set being built.
         * Duplicate elements (including duplicates within the array and duplicates of elements
         * already in the set) are included only once. The order of addition may affect the
         * iteration order depending on the underlying set implementation.
         * If the array is {@code null} or empty, no elements are added.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * builder.add("one", "two", "three");
         * }</pre>
         *
         * @param elements the elements to add, may be {@code null} or empty.
         * @return this builder instance for method chaining.
         * @throws IllegalStateException if this builder is already being modified or has been consumed by {@link #build()}.
         */
        @SafeVarargs
        public final Builder<E> add(final E... elements) throws IllegalStateException {
            beginMutation();

            try {
                if (N.notEmpty(elements)) {
                    for (final E e : elements) {
                        set.add(e);
                    }
                }
            } finally {
                endMutation();
            }

            return this;
        }

        /**
         * Adds all elements from the specified collection to the set being built.
         * Duplicate elements (including duplicates within the collection and duplicates of elements
         * already in the set) are included only once. The order of addition may affect the
         * iteration order depending on the underlying set implementation.
         * If the collection is {@code null} or empty, no elements are added.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<String> moreElements = Arrays.asList("four", "five");
         * builder.addAll(moreElements);
         * }</pre>
         *
         * @param c the collection containing elements to add, may be {@code null} or empty.
         * @return this builder instance for method chaining.
         * @throws IllegalStateException if this builder is already being modified or has been consumed by {@link #build()}.
         */
        public Builder<E> addAll(final Collection<? extends E> c) throws IllegalStateException {
            beginMutation();

            try {
                if (N.notEmpty(c)) {
                    // Caller-provided storage may observe each attempted insertion.
                    set.addAll(ownsStorage ? N.setElements(c) : N.membershipElements(c));
                }
            } finally {
                endMutation();
            }

            return this;
        }

        /**
         * Adds all elements from the specified iterator to the set being built.
         * Duplicate elements (including duplicates from the iterator and duplicates of elements
         * already in the set) are included only once. The iterator is consumed by this operation.
         * If the iterator is {@code null} or has no elements, no elements are added.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * List<String> source = Arrays.asList("six", "seven");
         * Iterator<String> iter = source.iterator();
         * builder.addAll(iter);
         * }</pre>
         *
         * @param iterator the iterator over elements to add, may be {@code null}.
         * @return this builder instance for method chaining.
         * @throws IllegalStateException if this builder is already being modified or has been consumed by {@link #build()}.
         */
        public Builder<E> addAll(final Iterator<? extends E> iterator) throws IllegalStateException {
            beginMutation();

            try {
                final ImmutableIterator<?> runs = ownsStorage && iterator instanceof ImmutableIterator<?> cursor ? cursor : null;
                // Asking a view for a run walks its whole chain. Ask the cheap leaf first, which must
                // have a run for the view to have one; with no possible run use the plain loop.
                final ImmutableIterator<?> probe = runs == null ? null : ImmutableList.runSource(runs);

                if (probe == null) {
                    if (iterator != null) {
                        while (iterator.hasNext()) {
                            set.add(iterator.next());
                        }
                    }
                } else {
                    while (iterator.hasNext()) {
                        final long copies = probe != runs && probe.repeatedPrefixSize() <= 1 ? -1 : runs.repeatedPrefixSize();
                        final E value = iterator.next();
                        // Insertion can rebalance existing keys and run user code. Only skip
                        // repetitions after an ordinary scalar duplicate left the set unchanged.
                        if (!set.add(value) && copies > 1 && N.isBuiltinScalar(value)) {
                            Iterators.advance(iterator, copies - 1);
                        }
                    }
                }
            } finally {
                endMutation();
            }

            return this;
        }

        /**
         * Builds and returns an ImmutableSet containing all distinct elements added to this builder.
         * The returned set is backed by the builder's storage rather than by a copy, so this method
         * consumes the builder: any subsequent {@code add}/{@code addAll} call throws
         * {@link IllegalStateException}. {@code build()} itself may be called more than once and returns
         * an equal set each time.
         *
         * <p>The returned set is immutable and will throw UnsupportedOperationException
         * for any modification attempts. The iteration order depends on the type of set
         * used internally by the builder. When the builder was created by {@link ImmutableSet#builder()}
         * its storage is private and the result is an independent value; when it was created by
         * {@link ImmutableSet#builder(Set)} the caller can still modify the holder it supplied, so the
         * result stays a live view and {@link ImmutableSet#copyOf(Collection)} will copy it.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ImmutableSet<String> finalSet = builder.build();
         * System.out.println(finalSet.size());   // prints the number of distinct elements
         * // builder.add("more");   // throws IllegalStateException
         * }</pre>
         *
         * @return a new ImmutableSet containing all distinct elements added to the builder.
         * @throws IllegalStateException if called while this builder is being modified.
         */
        public ImmutableSet<E> build() {
            markBuilt();

            return new ImmutableSet<>(set, false, ownsStorage);
        }
    }
}
