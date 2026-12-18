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

import java.util.Collection;
import java.util.NavigableSet;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.annotation.SuppressFBWarnings;

/**
 * An immutable implementation of the {@link NavigableSet} interface.
 * This class extends {@link ImmutableSortedSet} and provides additional navigation methods
 * for accessing elements based on their ordering.
 *
 * <p>A {@code NavigableSet} extends {@code SortedSet} with navigation methods returning the closest
 * matches for given search targets. Methods like {@link #lower}, {@link #floor},
 * {@link #ceiling}, and {@link #higher} return elements respectively less than,
 * less than or equal, greater than or equal, and greater than a given element,
 * returning {@code null} if there is no such element.</p>
 *
 * <p>All mutating operations throw {@link UnsupportedOperationException}. The set maintains
 * elements in sorted order according to their natural ordering or by a {@link java.util.Comparator}
 * provided at creation time.</p>
 *
 * <p>{@link #wrap(NavigableSet)} retains the supplied set as live backing storage, whereas
 * {@link #copyOf(Collection)} creates independent storage. External changes to a wrapped set are
 * therefore visible through the read-only view.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 3, 5, 7, 9);
 *
 * System.out.println(set.floor(6));         // prints 5
 * System.out.println(set.higher(5));        // prints 7
 * System.out.println(set.descendingSet());  // prints [9, 7, 5, 3, 1]
 * }</pre>
 *
 * <p>The natural-order {@code of(...)} factories require {@code E extends Comparable<? super E>}.
 * {@link #copyOf(Collection)} and {@link #wrap(NavigableSet)} remain unbounded so a {@link java.util.Comparator}
 * can order elements that are not comparable. Because this class extends {@link ImmutableSortedSet} (and
 * therefore {@link ImmutableSet}), a call written as {@code ImmutableNavigableSet.of(nonComparableElement)}
 * whose result is not demanded as an {@code ImmutableNavigableSet} can still resolve to
 * {@link ImmutableSet#of(Object)} and return an unsorted set.</p>
 *
 * @param <E> the type of elements maintained by this set
 * @see ImmutableSortedSet
 * @see NavigableSet
 */
@com.landawn.abacus.annotation.Immutable
@SuppressFBWarnings("EQ_DOESNT_OVERRIDE_EQUALS")
public final class ImmutableNavigableSet<E> extends ImmutableSortedSet<E> implements NavigableSet<E> { //NOSONAR

    @SuppressWarnings("rawtypes")
    private static final ImmutableNavigableSet EMPTY = new ImmutableNavigableSet(N.emptyNavigableSet(), true);

    private final NavigableSet<E> navigableSet;

    /**
     * Constructs an ImmutableNavigableSet backed by the provided navigable set.
     * The backing set is always exposed through an unmodifiable view; its concrete class name
     * is not treated as evidence that it is immutable.
     *
     * @param navigableSet the navigable set whose elements are to be included in this ImmutableNavigableSet.
     * @throws NullPointerException if {@code navigableSet} is {@code null}
     */
    ImmutableNavigableSet(final NavigableSet<? extends E> navigableSet) throws NullPointerException {
        this(navigableSet, false);
    }

    /**
     * Constructs an {@code ImmutableNavigableSet} backed by the provided navigableSet.
     *
     * @param navigableSet the navigableSet whose elements are to be included in this ImmutableNavigableSet.
     * @param ownsBacking {@code true} only if no other modifiable reference to {@code navigableSet} survives
     *        this call; see {@link ImmutableCollection#ownsBacking}.
     * @throws NullPointerException if {@code navigableSet} is {@code null}
     */
    ImmutableNavigableSet(final NavigableSet<? extends E> navigableSet, final boolean ownsBacking) throws NullPointerException {
        super(navigableSet, ownsBacking);
        this.navigableSet = (NavigableSet<E>) navigableSet;
    }

    /**
     * Returns an empty ImmutableNavigableSet. This method always returns the same cached instance,
     * making it memory efficient for representing empty navigable sets.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<String> emptySet = ImmutableNavigableSet.empty();
     * System.out.println(emptySet.size());   // prints 0
     * }</pre>
     *
     * @param <E> the type of elements in the set
     * @return an empty ImmutableNavigableSet instance
     */
    public static <E> ImmutableNavigableSet<E> empty() {
        return EMPTY;
    }

    /**
     * Returns an ImmutableNavigableSet containing a single element.
     * The element must implement {@link Comparable} to determine its natural ordering.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(42);
     * set.first();    // returns 42
     * set.lower(42);  // returns null
     * }</pre>
     *
     * @param <E> the element type; must extend {@code Comparable<? super E>}
     * @param e1 the element to be contained in the set
     * @return an ImmutableNavigableSet containing only the specified element
     * @throws NullPointerException if {@code e1} is {@code null}
     * @throws ClassCastException if {@code e1} cannot be compared with itself in natural order
     * @see #of(Comparable, Comparable)
     */
    public static <E extends Comparable<? super E>> ImmutableNavigableSet<E> of(final E e1) throws NullPointerException, ClassCastException {
        final NavigableSet<E> set = new TreeSet<>();
        set.add(e1);
        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * Returns an ImmutableNavigableSet containing up to two distinct elements in sorted order.
     * The elements must implement Comparable to determine their natural ordering.
     * Duplicate elements will be removed, potentially resulting in a set with fewer elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<String> set = ImmutableNavigableSet.of("beta", "alpha");
     * System.out.println(set);   // prints [alpha, beta]
     * }</pre>
     *
     * @param <E> the element type; must extend {@code Comparable<? super E>}
     * @param e1 the first element
     * @param e2 the second element
     * @return an ImmutableNavigableSet containing the specified elements in sorted order
     * @throws NullPointerException if any element is {@code null}
     * @throws ClassCastException if the elements are not mutually comparable
     */
    public static <E extends Comparable<? super E>> ImmutableNavigableSet<E> of(final E e1, final E e2) throws NullPointerException, ClassCastException {
        final NavigableSet<E> set = new TreeSet<>();
        set.add(e1);
        set.add(e2);
        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * Returns an ImmutableNavigableSet containing up to three distinct elements in sorted order.
     * The elements must implement Comparable to determine their natural ordering.
     * Duplicate elements will be removed, potentially resulting in a set with fewer elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(3, 1, 2);
     * set.first();   // returns 1
     * set.last();    // returns 3
     * set.floor(2);  // returns 2
     * }</pre>
     *
     * @param <E> the element type; must extend {@code Comparable<? super E>}
     * @param e1 the first element
     * @param e2 the second element
     * @param e3 the third element
     * @return an ImmutableNavigableSet containing the specified elements in sorted order
     * @throws NullPointerException if any element is {@code null}
     * @throws ClassCastException if the elements are not mutually comparable
     */
    public static <E extends Comparable<? super E>> ImmutableNavigableSet<E> of(final E e1, final E e2, final E e3)
            throws NullPointerException, ClassCastException {
        final NavigableSet<E> set = new TreeSet<>();
        set.add(e1);
        set.add(e2);
        set.add(e3);
        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * Returns an ImmutableNavigableSet containing up to four distinct elements in sorted order.
     * The elements must implement Comparable to determine their natural ordering.
     * Duplicate elements will be removed, potentially resulting in a set with fewer elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4);
     * set.size();      // returns 4
     * set.ceiling(3);  // returns 3
     * set.higher(4);   // returns null
     * }</pre>
     *
     * @param <E> the element type; must extend {@code Comparable<? super E>}
     * @param e1 the first element
     * @param e2 the second element
     * @param e3 the third element
     * @param e4 the fourth element
     * @return an ImmutableNavigableSet containing the specified elements in sorted order
     * @throws NullPointerException if any element is {@code null}
     * @throws ClassCastException if the elements are not mutually comparable
     */
    public static <E extends Comparable<? super E>> ImmutableNavigableSet<E> of(final E e1, final E e2, final E e3, final E e4)
            throws NullPointerException, ClassCastException {
        final NavigableSet<E> set = new TreeSet<>();
        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * Returns an ImmutableNavigableSet containing up to five distinct elements in sorted order.
     * The elements must implement Comparable to determine their natural ordering.
     * Duplicate elements will be removed, potentially resulting in a set with fewer elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5);
     * set.lower(3);  // returns 2
     * set.last();    // returns 5
     * set.lower(1);  // returns null
     * }</pre>
     *
     * @param <E> the element type; must extend {@code Comparable<? super E>}
     * @param e1 the first element
     * @param e2 the second element
     * @param e3 the third element
     * @param e4 the fourth element
     * @param e5 the fifth element
     * @return an ImmutableNavigableSet containing the specified elements in sorted order
     * @throws NullPointerException if any element is {@code null}
     * @throws ClassCastException if the elements are not mutually comparable
     */
    public static <E extends Comparable<? super E>> ImmutableNavigableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5)
            throws NullPointerException, ClassCastException {
        final NavigableSet<E> set = new TreeSet<>();
        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);
        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * Returns an ImmutableNavigableSet containing up to six distinct elements in sorted order.
     * The elements must implement Comparable to determine their natural ordering.
     * Duplicate elements will be removed, potentially resulting in a set with fewer elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5, 6);
     * set.floor(4);    // returns 4
     * set.higher(5);   // returns 6
     * set.ceiling(7);  // returns null
     * }</pre>
     *
     * @param <E> the element type; must extend {@code Comparable<? super E>}
     * @param e1 the first element
     * @param e2 the second element
     * @param e3 the third element
     * @param e4 the fourth element
     * @param e5 the fifth element
     * @param e6 the sixth element
     * @return an ImmutableNavigableSet containing the specified elements in sorted order
     * @throws NullPointerException if any element is {@code null}
     * @throws ClassCastException if the elements are not mutually comparable
     */
    public static <E extends Comparable<? super E>> ImmutableNavigableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5, final E e6)
            throws NullPointerException, ClassCastException {
        final NavigableSet<E> set = new TreeSet<>();
        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);
        set.add(e6);
        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * Returns an ImmutableNavigableSet containing up to seven distinct elements in sorted order.
     * The elements must implement Comparable to determine their natural ordering.
     * Duplicate elements will be removed, potentially resulting in a set with fewer elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5, 6, 7);
     * set.first();    // returns 1
     * set.lower(7);   // returns 6
     * set.higher(7);  // returns null
     * }</pre>
     *
     * @param <E> the element type; must extend {@code Comparable<? super E>}
     * @param e1 the first element
     * @param e2 the second element
     * @param e3 the third element
     * @param e4 the fourth element
     * @param e5 the fifth element
     * @param e6 the sixth element
     * @param e7 the seventh element
     * @return an ImmutableNavigableSet containing the specified elements in sorted order
     * @throws NullPointerException if any element is {@code null}
     * @throws ClassCastException if the elements are not mutually comparable
     */
    public static <E extends Comparable<? super E>> ImmutableNavigableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5, final E e6,
            final E e7) throws NullPointerException, ClassCastException {
        final NavigableSet<E> set = new TreeSet<>();
        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);
        set.add(e6);
        set.add(e7);
        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * Returns an ImmutableNavigableSet containing up to eight distinct elements in sorted order.
     * The elements must implement Comparable to determine their natural ordering.
     * Duplicate elements will be removed, potentially resulting in a set with fewer elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5, 6, 7, 8);
     * set.size();      // returns 8
     * set.floor(8);    // returns 8
     * set.ceiling(9);  // returns null
     * }</pre>
     *
     * @param <E> the element type; must extend {@code Comparable<? super E>}
     * @param e1 the first element
     * @param e2 the second element
     * @param e3 the third element
     * @param e4 the fourth element
     * @param e5 the fifth element
     * @param e6 the sixth element
     * @param e7 the seventh element
     * @param e8 the eighth element
     * @return an ImmutableNavigableSet containing the specified elements in sorted order
     * @throws NullPointerException if any element is {@code null}
     * @throws ClassCastException if the elements are not mutually comparable
     */
    public static <E extends Comparable<? super E>> ImmutableNavigableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5, final E e6,
            final E e7, final E e8) throws NullPointerException, ClassCastException {
        final NavigableSet<E> set = new TreeSet<>();
        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);
        set.add(e6);
        set.add(e7);
        set.add(e8);
        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * Returns an ImmutableNavigableSet containing up to nine distinct elements in sorted order.
     * The elements must implement Comparable to determine their natural ordering.
     * Duplicate elements will be removed, potentially resulting in a set with fewer elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5, 6, 7, 8, 9);
     * set.last();     // returns 9
     * set.lower(5);   // returns 4
     * set.higher(9);  // returns null
     * }</pre>
     *
     * @param <E> the element type; must extend {@code Comparable<? super E>}
     * @param e1 the first element
     * @param e2 the second element
     * @param e3 the third element
     * @param e4 the fourth element
     * @param e5 the fifth element
     * @param e6 the sixth element
     * @param e7 the seventh element
     * @param e8 the eighth element
     * @param e9 the ninth element
     * @return an ImmutableNavigableSet containing the specified elements in sorted order
     * @throws NullPointerException if any element is {@code null}
     * @throws ClassCastException if the elements are not mutually comparable
     */
    public static <E extends Comparable<? super E>> ImmutableNavigableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5, final E e6,
            final E e7, final E e8, final E e9) throws NullPointerException, ClassCastException {
        final NavigableSet<E> set = new TreeSet<>();
        set.add(e1);
        set.add(e2);
        set.add(e3);
        set.add(e4);
        set.add(e5);
        set.add(e6);
        set.add(e7);
        set.add(e8);
        set.add(e9);
        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * Returns an ImmutableNavigableSet containing up to ten distinct elements in sorted order.
     * The elements must implement Comparable to determine their natural ordering.
     * Duplicate elements will be removed, potentially resulting in a set with fewer elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
     * set.size();       // returns 10
     * set.ceiling(10);  // returns 10
     * set.higher(10);   // returns null
     * }</pre>
     *
     * @param <E> the element type; must extend {@code Comparable<? super E>}
     * @param e1 the first element
     * @param e2 the second element
     * @param e3 the third element
     * @param e4 the fourth element
     * @param e5 the fifth element
     * @param e6 the sixth element
     * @param e7 the seventh element
     * @param e8 the eighth element
     * @param e9 the ninth element
     * @param e10 the tenth element
     * @return an ImmutableNavigableSet containing the specified elements in sorted order
     * @throws NullPointerException if any element is {@code null}
     * @throws ClassCastException if the elements are not mutually comparable
     */
    public static <E extends Comparable<? super E>> ImmutableNavigableSet<E> of(final E e1, final E e2, final E e3, final E e4, final E e5, final E e6,
            final E e7, final E e8, final E e9, final E e10) throws NullPointerException, ClassCastException {
        final NavigableSet<E> set = new TreeSet<>();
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
        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * This method is deprecated and will always throw an {@link UnsupportedOperationException}.
     *
     * <p>{@code ImmutableSet.builder()} is a static method and is therefore reachable through this
     * subclass's name, where {@code ImmutableNavigableSet.builder().build()} would silently produce an
     * <i>unsorted</i> {@link ImmutableSet} in insertion order. This overload hides it so the mistake fails
     * loudly. Collect the elements into a {@link java.util.TreeSet} and pass it to
     * {@link #copyOf(Collection)}, or use one of the {@code of(...)} factories.</p>
     *
     * <p>The return type must stay {@code ImmutableSet.Builder} to legally hide the superclass method;
     * it never returns.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet.builder();   // throws UnsupportedOperationException
     *
     * // instead:
     * ImmutableNavigableSet<String> sorted = ImmutableNavigableSet.copyOf(N.asList("b", "a"));
     * }</pre>
     *
     * @param <E> the element type
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated use {@link #copyOf(Collection)}, or an {@code of(...)} factory.
     */
    @Deprecated
    public static <E> ImmutableSet.Builder<E> builder() throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * This method is deprecated and will always throw an {@link UnsupportedOperationException}.
     *
     * <p>See {@link #builder()}: the inherited {@code ImmutableSet.builder(Set)} would silently produce an
     * unsorted {@link ImmutableSet}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet.builder(new TreeSet<String>());   // throws UnsupportedOperationException
     * }</pre>
     *
     * @param <E> the element type
     * @param holder ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated use {@link #copyOf(Collection)}, or an {@code of(...)} factory.
     */
    @Deprecated
    public static <E> ImmutableSet.Builder<E> builder(final Set<E> holder) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Returns an ImmutableNavigableSet containing the elements of the specified array in natural order.
     * Duplicate elements are removed. If the array is {@code null} or empty, the cached empty set is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<String> set = ImmutableNavigableSet.copyOf(new String[] { "charlie", "alpha", "beta", "alpha" });
     * System.out.println(set);               // prints [alpha, beta, charlie]
     * System.out.println(set.ceiling("b"));  // prints beta
     * }</pre>
     *
     * @param <E> the type of elements, which must be mutually comparable
     * @param a the array whose elements are to be copied
     * @return an ImmutableNavigableSet containing the array elements
     * @throws NullPointerException if the array contains a {@code null} element
     * @throws ClassCastException if the elements are not mutually comparable
     * @see #copyOf(Collection)
     */
    public static <E> ImmutableNavigableSet<E> copyOf(final E[] a) throws NullPointerException, ClassCastException {
        if (N.isEmpty(a)) {
            return empty();
        }

        final NavigableSet<E> set = new TreeSet<>();

        for (final E e : a) {
            set.add(e);
        }

        return new ImmutableNavigableSet<>(set, true);
    }

    /**
     * Returns an ImmutableNavigableSet containing the elements of the specified collection.
     * If the provided collection is already an instance of ImmutableNavigableSet that owns its backing storage
     * (one produced by {@code of(...)}, {@code copyOf(...)} or {@link #empty()}), it is directly returned;
     * a {@link #wrap(NavigableSet)}-created view is copied like any other collection.
     * If the provided collection is {@code null} or empty, an empty ImmutableNavigableSet is returned.
     * Otherwise, a new ImmutableNavigableSet is created with the elements of the provided collection.
     *
     * <p>A {@link SortedSet} source retains its comparator, including when it is empty; its elements
     * need not implement {@link Comparable} when that comparator supports them. Other collections use
     * natural ordering and throw {@link ClassCastException} if their elements are not mutually comparable.</p>
     *
     * <p><b>Note:</b> a returned same instance is independent of further <i>modification</i>, not of the
     * source's <i>memory</i>. This holds for every derived view of an owning set, not just a range:
     * {@code subSet}/{@code headSet}/{@code tailSet}/{@code reversed}/{@code descendingSet}, and the
     * {@code navigableKeySet}/{@code descendingKeySet} views of an owning {@link ImmutableNavigableMap}, all
     * own their backing storage too, so they are returned unchanged - and, like every {@code SortedSet}
     * sub-view, each keeps its whole parent reachable. For a key-set view that parent is the entire map, its
     * values included. Wrap the view in a fresh set ({@code copyOf(new TreeSet<>(view))}) when a small view of
     * a large source must stop retaining it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("charlie", "alpha", "beta");
     * ImmutableNavigableSet<String> set = ImmutableNavigableSet.copyOf(list);
     * System.out.println(set);   // prints [alpha, beta, charlie]
     * }</pre>
     *
     * @param <E> the type of elements in the collection
     * @param c the collection whose elements are to be placed into this set
     * @return an {@code ImmutableNavigableSet} containing the elements of the specified collection, or the same instance
     *         if it is already an {@code ImmutableNavigableSet} that owns its backing storage. The comparator of a
     *         {@code SortedSet} source is retained even when the source is empty; a {@code null} source, an empty
     *         non-sorted source, or an empty natural-order {@code SortedSet} returns the shared empty instance.
     * @throws NullPointerException if the collection contains a {@code null} element and natural ordering is used
     * @throws ClassCastException if the elements are not mutually comparable (when the source collection is not a {@code SortedSet})
     * @see #wrap(NavigableSet)
     */
    public static <E> ImmutableNavigableSet<E> copyOf(final Collection<? extends E> c) throws NullPointerException, ClassCastException {
        if (c instanceof ImmutableNavigableSet && ((ImmutableNavigableSet<E>) c).ownsBacking) {
            return (ImmutableNavigableSet<E>) c;
        } else if (c instanceof SortedSet sortedSet) {
            return sortedSet.isEmpty() && sortedSet.comparator() == null ? empty() : new ImmutableNavigableSet<>(new TreeSet<>(sortedSet), true);
        } else if (N.isEmpty(c)) {
            return empty();
        } else {
            return new ImmutableNavigableSet<>(new TreeSet<>(N.setElements(c)), true);
        }
    }

    /**
     * Wraps the provided NavigableSet into an ImmutableNavigableSet. Changes to the specified
     * NavigableSet will be reflected in the ImmutableNavigableSet.
     * If the provided NavigableSet is already an instance of ImmutableNavigableSet, it is directly returned.
     * If the provided NavigableSet is {@code null}, an empty ImmutableNavigableSet is returned.
     * Otherwise, returns a new ImmutableNavigableSet backed by provided NavigableSet.
     *
     * <p><b>Warning:</b> This method does not create a defensive copy. Changes to the underlying
     * NavigableSet will be visible through the returned ImmutableNavigableSet, which violates the
     * immutability contract. Use {@link #copyOf(Collection)} for a truly independent immutable copy.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * NavigableSet<String> mutableSet = new TreeSet<>();
     * ImmutableNavigableSet<String> immutableView = ImmutableNavigableSet.wrap(mutableSet);
     * mutableSet.add("new element");   // this change is visible in immutableView!
     * }</pre>
     *
     * @param <E> the type of elements in the NavigableSet
     * @param navigableSet the NavigableSet to be wrapped into an {@code ImmutableNavigableSet}
     * @return an {@code ImmutableNavigableSet} backed by the provided NavigableSet, or the same instance if it is already an {@code ImmutableNavigableSet}, or an empty instance if {@code navigableSet} is {@code null}
     * @see #copyOf(Collection)
     */
    @Beta
    public static <E> ImmutableNavigableSet<E> wrap(final NavigableSet<? extends E> navigableSet) {
        if (navigableSet instanceof ImmutableNavigableSet) {
            return (ImmutableNavigableSet<E>) navigableSet;
        } else if (navigableSet == null) {
            return empty();
        } else {
            return new ImmutableNavigableSet<>(navigableSet);
        }
    }

    /**
     * This method is deprecated and always throws an {@link UnsupportedOperationException}.
     * Use {@link #wrap(NavigableSet)} for a {@code NavigableSet} or {@link ImmutableSortedSet#wrap(SortedSet)}
     * for a regular {@code SortedSet}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * SortedSet<Integer> sorted = new TreeSet<>();
     * ImmutableNavigableSet.wrap(sorted);   // throws UnsupportedOperationException
     * }</pre>
     *
     * @param <E> the type of elements
     * @param sortedSet the sorted set parameter (ignored)
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated this overload is not supported and always throws {@code UnsupportedOperationException};
     *             use {@link #wrap(NavigableSet)} for a {@code NavigableSet} or
     *             {@link ImmutableSortedSet#wrap(SortedSet)} for a regular {@code SortedSet}
     */
    @Deprecated
    public static <E> ImmutableSortedSet<E> wrap(final SortedSet<? extends E> sortedSet) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Returns the greatest element in this set strictly less than the given element,
     * or {@code null} if there is no such element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 3, 5, 7, 9);
     * System.out.println(set.lower(5));  // prints 3
     * System.out.println(set.lower(6));  // prints 5
     * System.out.println(set.lower(1));  // prints null
     * }</pre>
     *
     * @param e the value to match
     * @return the greatest element less than {@code e}, or {@code null} if there is no such element
     * @throws NullPointerException if {@code e} is null and the backing set rejects null-element queries
     * @throws ClassCastException if the specified element cannot be compared with the elements currently in the set
     */
    @Override
    public E lower(final E e) throws NullPointerException, ClassCastException {
        return navigableSet.lower(e);
    }

    /**
     * Returns the greatest element in this set less than or equal to the given element,
     * or {@code null} if there is no such element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 3, 5, 7, 9);
     * System.out.println(set.floor(5));  // prints 5
     * System.out.println(set.floor(6));  // prints 5
     * System.out.println(set.floor(0));  // prints null
     * }</pre>
     *
     * @param e the value to match
     * @return the greatest element less than or equal to {@code e}, or {@code null} if there is no such element
     * @throws NullPointerException if {@code e} is null and the backing set rejects null-element queries
     * @throws ClassCastException if the specified element cannot be compared with the elements currently in the set
     */
    @Override
    public E floor(final E e) throws NullPointerException, ClassCastException {
        return navigableSet.floor(e);
    }

    /**
     * Returns the least element in this set greater than or equal to the given element,
     * or {@code null} if there is no such element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 3, 5, 7, 9);
     * System.out.println(set.ceiling(5));   // prints 5
     * System.out.println(set.ceiling(6));   // prints 7
     * System.out.println(set.ceiling(10));  // prints null
     * }</pre>
     *
     * @param e the value to match
     * @return the least element greater than or equal to {@code e}, or {@code null} if there is no such element
     * @throws NullPointerException if {@code e} is null and the backing set rejects null-element queries
     * @throws ClassCastException if the specified element cannot be compared with the elements currently in the set
     */
    @Override
    public E ceiling(final E e) throws NullPointerException, ClassCastException {
        return navigableSet.ceiling(e);
    }

    /**
     * Returns the least element in this set strictly greater than the given element,
     * or {@code null} if there is no such element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 3, 5, 7, 9);
     * System.out.println(set.higher(5));  // prints 7
     * System.out.println(set.higher(6));  // prints 7
     * System.out.println(set.higher(9));  // prints null
     * }</pre>
     *
     * @param e the value to match
     * @return the least element greater than {@code e}, or {@code null} if there is no such element
     * @throws NullPointerException if {@code e} is null and the backing set rejects null-element queries
     * @throws ClassCastException if the specified element cannot be compared with the elements currently in the set
     */
    @Override
    public E higher(final E e) throws NullPointerException, ClassCastException {
        return navigableSet.higher(e);
    }

    /**
     * This operation is not supported by ImmutableNavigableSet.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableNavigableSet does not support modification operations
     */
    @Deprecated
    @Override
    public E pollFirst() throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * This operation is not supported by ImmutableNavigableSet.
     * Attempting to call this method will always throw an UnsupportedOperationException.
     *
     * @return never returns normally
     * @throws UnsupportedOperationException always
     * @deprecated ImmutableNavigableSet does not support modification operations
     */
    @Deprecated
    @Override
    public E pollLast() throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Returns a reverse order view of the elements contained in this set.
     * The descending set is backed by this set, so it remains immutable.
     * The returned set has an ordering equivalent to
     * {@link java.util.Collections#reverseOrder(java.util.Comparator) Collections.reverseOrder(comparator())}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 3, 5, 7, 9);
     * ImmutableNavigableSet<Integer> descending = set.descendingSet();
     * System.out.println(descending);   // prints [9, 7, 5, 3, 1]
     * }</pre>
     *
     * @return a reverse order view of this set
     */
    @Override
    public ImmutableNavigableSet<E> descendingSet() {
        // A range/derived view is a window onto this instance's own backing storage, so it is exactly
        // as stable as this instance is: an owning parent yields an owning view, a wrap()-backed one a live view.
        return new ImmutableNavigableSet<>(navigableSet.descendingSet(), ownsBacking);
    }

    /**
     * Returns an immutable view of this set with its elements in reverse order, equivalent to
     * {@link #descendingSet()} and returning the same narrowed type.
     *
     * <p>Required as a covariant re-override: {@link java.util.NavigableSet#reversed()} narrows the return
     * type of {@link java.util.SortedSet#reversed()}, so {@link ImmutableSortedSet#reversed()} alone would
     * not satisfy it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 3, 5, 7, 9);
     * ImmutableNavigableSet<Integer> reversed = set.reversed();
     * System.out.println(reversed);   // prints [9, 7, 5, 3, 1]
     * }</pre>
     *
     * @return a reverse order view of this set
     */
    @Override
    public ImmutableNavigableSet<E> reversed() {
        return descendingSet();
    }

    /**
     * Returns an iterator over the elements in this set, in descending order.
     * The iterator provides read-only access and does not support the remove() operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<String> set = ImmutableNavigableSet.of("a", "b", "c");
     * ObjIterator<String> iter = set.descendingIterator();
     * while (iter.hasNext()) {
     *     System.out.print(iter.next() + " ");   // prints "c b a "
     * }
     * }</pre>
     *
     * @return an iterator over the elements in this set, in descending order
     */
    @Override
    public ObjIterator<E> descendingIterator() {
        return ObjIterator.of(navigableSet.descendingIterator());
    }

    /**
     * Returns a view of the portion of this set whose elements range from {@code fromElement} to {@code toElement}.
     * If {@code fromInclusive} is {@code true}, the returned set includes {@code fromElement} if present.
     * If {@code toInclusive} is {@code true}, the returned set includes {@code toElement} if present.
     * The returned set is backed by this set, so it remains immutable.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5);
     * ImmutableNavigableSet<Integer> sub = set.subSet(2, true, 4, false);
     * System.out.println(sub);   // prints [2, 3]
     * }</pre>
     *
     * @param fromElement low endpoint of the elements in the returned set
     * @param fromInclusive {@code true} if the low endpoint is to be included in the returned view
     * @param toElement high endpoint of the elements in the returned set
     * @param toInclusive {@code true} if the high endpoint is to be included in the returned view
     * @return a view of the portion of this set whose elements range from {@code fromElement} to {@code toElement}
     * @throws NullPointerException if an endpoint is null and the backing set rejects null endpoints
     * @throws ClassCastException if the endpoints cannot be compared with each other, or an endpoint cannot be compared with a backing range bound
     *         using the configured comparator or natural ordering
     * @throws IllegalArgumentException if {@code fromElement} is greater than {@code toElement}; or if this set itself has a restricted range, and
     *         {@code fromElement} or {@code toElement} lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableSet<E> subSet(final E fromElement, final boolean fromInclusive, final E toElement, final boolean toInclusive)
            throws NullPointerException, ClassCastException, IllegalArgumentException {
        // A range/derived view is a window onto this instance's own backing storage, so it is exactly
        // as stable as this instance is: an owning parent yields an owning view, a wrap()-backed one a live view.
        return new ImmutableNavigableSet<>(navigableSet.subSet(fromElement, fromInclusive, toElement, toInclusive), ownsBacking);
    }

    /**
     * Returns a view of the portion of this set whose elements are less than (or equal to, if {@code inclusive} is true) {@code toElement}.
     * The returned set is backed by this set, so it remains immutable.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5);
     * ImmutableNavigableSet<Integer> head = set.headSet(3, false);
     * System.out.println(head);   // prints [1, 2]
     * }</pre>
     *
     * @param toElement high endpoint of the elements in the returned set
     * @param inclusive {@code true} if the high endpoint is to be included in the returned view
     * @return a view of the portion of this set whose elements are less than (or equal to, if {@code inclusive} is true) {@code toElement}
     * @throws NullPointerException if {@code toElement} is null and the backing set rejects null endpoints
     * @throws ClassCastException if the endpoint is incompatible with the ordering, or cannot be compared with a backing range bound
     * @throws IllegalArgumentException if this set itself has a restricted range, and {@code toElement} lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableSet<E> headSet(final E toElement, final boolean inclusive)
            throws NullPointerException, ClassCastException, IllegalArgumentException {
        // A range/derived view is a window onto this instance's own backing storage, so it is exactly
        // as stable as this instance is: an owning parent yields an owning view, a wrap()-backed one a live view.
        return new ImmutableNavigableSet<>(navigableSet.headSet(toElement, inclusive), ownsBacking);
    }

    /**
     * Returns a view of the portion of this set whose elements are greater than (or equal to, if {@code inclusive} is true) {@code fromElement}.
     * The returned set is backed by this set, so it remains immutable.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5);
     * ImmutableNavigableSet<Integer> tail = set.tailSet(3, false);
     * System.out.println(tail);   // prints [4, 5]
     * }</pre>
     *
     * @param fromElement low endpoint of the elements in the returned set
     * @param inclusive {@code true} if the low endpoint is to be included in the returned view
     * @return a view of the portion of this set whose elements are greater than (or equal to, if {@code inclusive} is true) {@code fromElement}
     * @throws NullPointerException if {@code fromElement} is null and the backing set rejects null endpoints
     * @throws ClassCastException if the endpoint is incompatible with the ordering, or cannot be compared with a backing range bound
     * @throws IllegalArgumentException if this set itself has a restricted range, and {@code fromElement} lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableSet<E> tailSet(final E fromElement, final boolean inclusive)
            throws NullPointerException, ClassCastException, IllegalArgumentException {
        // A range/derived view is a window onto this instance's own backing storage, so it is exactly
        // as stable as this instance is: an owning parent yields an owning view, a wrap()-backed one a live view.
        return new ImmutableNavigableSet<>(navigableSet.tailSet(fromElement, inclusive), ownsBacking);
    }

    /**
     * Returns an immutable view of the portion of this set whose elements range from {@code fromElement},
     * inclusive, to {@code toElement}, exclusive. Equivalent to
     * {@code subSet(fromElement, true, toElement, false)}.
     *
     * <p>This override narrows the return type of {@link ImmutableSortedSet#subSet(Object, Object)} so that
     * a range of a navigable set stays navigable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5);
     * ImmutableNavigableSet<Integer> sub = set.subSet(2, 4);
     * System.out.println(sub);             // prints [2, 3]
     * System.out.println(sub.ceiling(3));  // prints 3
     * }</pre>
     *
     * @param fromElement low endpoint (inclusive) of the returned set
     * @param toElement high endpoint (exclusive) of the returned set
     * @return an immutable navigable view of the portion of this set whose elements range from
     *         {@code fromElement}, inclusive, to {@code toElement}, exclusive
     * @throws NullPointerException if an endpoint is null and the backing set rejects null endpoints
     * @throws ClassCastException if the endpoints cannot be compared with each other, or an endpoint cannot be compared with a backing range bound
     *         using the configured comparator or natural ordering
     * @throws IllegalArgumentException if {@code fromElement} is greater than {@code toElement}; or if this set itself has a restricted range, and an
     *         endpoint lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableSet<E> subSet(final E fromElement, final E toElement) throws NullPointerException, ClassCastException, IllegalArgumentException {
        return subSet(fromElement, true, toElement, false);
    }

    /**
     * Returns an immutable view of the portion of this set whose elements are strictly less than
     * {@code toElement}. Equivalent to {@code headSet(toElement, false)}.
     *
     * <p>This override narrows the return type of {@link ImmutableSortedSet#headSet(Object)} so that
     * a range of a navigable set stays navigable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5);
     * System.out.println(set.headSet(3));   // prints [1, 2]
     * }</pre>
     *
     * @param toElement high endpoint (exclusive) of the returned set
     * @return an immutable navigable view of the portion of this set whose elements are strictly less
     *         than {@code toElement}
     * @throws NullPointerException if {@code toElement} is null and the backing set rejects null endpoints
     * @throws ClassCastException if the endpoint is incompatible with the ordering, or cannot be compared with a backing range bound
     * @throws IllegalArgumentException if this set itself has a restricted range, and {@code toElement} lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableSet<E> headSet(final E toElement) throws NullPointerException, ClassCastException, IllegalArgumentException {
        return headSet(toElement, false);
    }

    /**
     * Returns an immutable view of the portion of this set whose elements are greater than or equal to
     * {@code fromElement}. Equivalent to {@code tailSet(fromElement, true)}.
     *
     * <p>This override narrows the return type of {@link ImmutableSortedSet#tailSet(Object)} so that
     * a range of a navigable set stays navigable.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableNavigableSet<Integer> set = ImmutableNavigableSet.of(1, 2, 3, 4, 5);
     * System.out.println(set.tailSet(3));   // prints [3, 4, 5]
     * }</pre>
     *
     * @param fromElement low endpoint (inclusive) of the returned set
     * @return an immutable navigable view of the portion of this set whose elements are greater than or
     *         equal to {@code fromElement}
     * @throws NullPointerException if {@code fromElement} is null and the backing set rejects null endpoints
     * @throws ClassCastException if the endpoint is incompatible with the ordering, or cannot be compared with a backing range bound
     * @throws IllegalArgumentException if this set itself has a restricted range, and {@code fromElement} lies outside the bounds of the range.
     */
    @Override
    public ImmutableNavigableSet<E> tailSet(final E fromElement) throws NullPointerException, ClassCastException, IllegalArgumentException {
        return tailSet(fromElement, true);
    }
}
