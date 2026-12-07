/*
 * Copyright (c) 2020, Haiyang Li.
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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Utility class providing static methods for working with {@link Enumeration} objects.
 * This class offers functionality to create, transform, and manipulate Enumerations,
 * bridging the gap between the legacy Enumeration interface and modern Java collections.
 *
 * <p>While {@link Enumeration} is a legacy interface, it is still used in some APIs
 * (e.g., servlet API, network interfaces). This utility class makes it easier to work
 * with such APIs in a modern Java context.</p>
 *
 * <p>All methods in this class are static and the class cannot be instantiated.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Convert a Collection to Enumeration
 * List<String> list = Arrays.asList("a", "b", "c");
 * Enumeration<String> enum1 = Enumerations.create(list);
 *
 * // Convert Enumeration to List
 * List<String> result = Enumerations.toList(enum1);
 *
 * // Concatenate multiple fresh Enumerations
 * Enumeration<String> combined = Enumerations.concat(
 *     Enumerations.of("a"), Enumerations.of("b"), Enumerations.of("c"));
 * }</pre>
 *
 * @see com.landawn.abacus.util.ObjIterator
 * @see com.landawn.abacus.util.Iterators
 */
public final class Enumerations {

    /**
     * Singleton instance of an empty Enumeration.
     * This instance is immutable and can be safely shared.
     */
    private static final Enumeration<Object> EMPTY = new Enumeration<>() {
        @Override
        public boolean hasMoreElements() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if the enumeration or source iterator has no remaining element
         */
        @Override
        public Object nextElement() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }
    };

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private Enumerations() {
        // Utility class - prevent instantiation
    }

    /**
     * Returns an empty Enumeration singleton instance.
     * The returned Enumeration has no elements and calling {@code nextElement()} will throw
     * {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Enumeration<String> empty = Enumerations.empty();
     * empty.hasMoreElements();   // returns false
     * }</pre>
     *
     * @param <T> the type of elements (not) enumerated
     * @return an empty Enumeration
     */
    @SuppressWarnings("unchecked")
    public static <T> Enumeration<T> empty() {
        return (Enumeration<T>) EMPTY;
    }

    /**
     * Creates an Enumeration containing a single element.
     * The returned Enumeration will have exactly one element to enumerate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Enumeration<String> single = Enumerations.just("Hello");
     * single.hasMoreElements();  // returns true
     * single.nextElement();      // returns "Hello"
     * single.hasMoreElements();  // returns false
     * }</pre>
     *
     * @param <T> the type of the element
     * @param single the single element to enumerate
     * @return an Enumeration containing only the specified element
     */
    public static <T> Enumeration<T> just(final T single) {
        final class SingleEnumeration implements Enumeration<T> {
            private T element;
            private boolean hasNext = true;

            SingleEnumeration(final T element) {
                this.element = element;
            }

            @Override
            public boolean hasMoreElements() {
                return hasNext;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if the enumeration or source iterator has no remaining element
             */
            @Override
            public T nextElement() throws NoSuchElementException {
                if (!hasNext) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T result = element;
                element = null;
                hasNext = false;

                return result;
            }
        }

        return new SingleEnumeration(single);
    }

    /**
     * Creates an Enumeration from a varargs array of elements.
     * The elements will be enumerated in the order they appear in the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Enumeration<Integer> numbers = Enumerations.of(1, 2, 3, 4, 5);
     * while (numbers.hasMoreElements()) {
     *     System.out.println(numbers.nextElement());
     * }
     * }</pre>
     *
     * @param <T> the type of elements
     * @param a the elements to enumerate; if {@code null} or empty, an empty Enumeration is returned
     * @return an Enumeration over the specified elements, or an empty Enumeration if {@code a} is {@code null} or empty
     */
    @SafeVarargs
    public static <T> Enumeration<T> of(final T... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        final class ArrayEnumeration implements Enumeration<T> {
            private T[] arr;
            private final int len;
            private int cursor = 0;

            ArrayEnumeration(final T[] arr) {
                this.arr = arr;
                len = arr.length;
            }

            @Override
            public boolean hasMoreElements() {
                return cursor < len;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if the enumeration or source iterator has no remaining element
             */
            @Override
            public T nextElement() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T result = arr[cursor++];

                if (cursor == len) {
                    arr = null;
                }

                return result;
            }
        }

        return new ArrayEnumeration(a);
    }

    /**
     * Creates an Enumeration from a Collection.
     * The enumeration order depends on the collection's iterator order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "c");
     * Enumeration<String> enum1 = Enumerations.create(list);
     * }</pre>
     *
     * @param <T> the type of elements
     * @param c the collection to create an Enumeration from
     * @return an Enumeration over the collection's elements, or an empty Enumeration if {@code c} is {@code null} or empty
     * @see #create(Iterator)
     */
    public static <T> Enumeration<T> create(final Collection<? extends T> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        return create(c.iterator());
    }

    /**
     * Creates an Enumeration from an Iterator.
     * This provides a bridge from the Iterator interface to the Enumeration interface.
     *
     * <p>Note: The returned Enumeration is backed by the Iterator, so any modifications
     * to the underlying collection during enumeration may cause undefined behavior.</p>
     *
     * <p>The source iterator is validated before the wrapper is created.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "c");
     * Enumeration<String> enum1 = Enumerations.create(list.iterator());
     * }</pre>
     *
     * @param <T> the type of elements
     * @param iterator the iterator to wrap as an Enumeration; must not be {@code null}
     * @return an Enumeration that delegates to the specified Iterator
     * @throws IllegalArgumentException if {@code iterator} is {@code null}
     * @see #create(Collection)
     */
    public static <T> Enumeration<T> create(final Iterator<? extends T> iterator) throws IllegalArgumentException {
        N.checkArgNotNull(iterator, cs.iterator);

        return new Enumeration<>() {
            /**
             * {@inheritDoc}
             */
            @Override
            public boolean hasMoreElements() {
                return iterator.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if the enumeration or source iterator has no remaining element
             */
            @Override
            public T nextElement() throws NoSuchElementException {
                return iterator.next();
            }
        };
    }

    /**
     * Concatenates multiple Enumerations into a single Enumeration.
     * Elements are enumerated in order: all elements from the first Enumeration,
     * then all elements from the second, and so on. Any {@code null} Enumeration elements
     * in {@code a} are skipped.
     * The final source is polled again on later calls if it is still current. A live final
     * enumeration can therefore supply more elements after reporting that it was empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Enumeration<String> enum1 = Enumerations.of("a", "b");
     * Enumeration<String> enum2 = Enumerations.of("c", "d");
     * Enumeration<String> combined = Enumerations.concat(enum1, enum2);
     * // combined will enumerate: "a", "b", "c", "d"
     * }</pre>
     *
     * @param <T> the type of elements
     * @param a the Enumerations to concatenate; {@code null} elements are skipped
     * @return a single Enumeration containing all elements from all input Enumerations, or an empty Enumeration if {@code a} is {@code null} or empty
     * @see #concat(Collection)
     */
    @SafeVarargs
    public static <T> Enumeration<T> concat(final Enumeration<? extends T>... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        final class ConcatArrayEnumeration implements Enumeration<T> {
            private Enumeration<? extends T>[] sources;
            private final int len;
            private int cursor = 0;
            private Enumeration<? extends T> cur;

            ConcatArrayEnumeration(final Enumeration<? extends T>[] sources) {
                this.sources = sources;
                len = sources.length;
            }

            @Override
            public boolean hasMoreElements() {
                // Poll cur.hasMoreElements() at most once per check so nested concat stays O(k) instead of O(2^k).
                while (cur == null || !cur.hasMoreElements()) {
                    if (sources != null && cursor < len) {
                        cur = sources[cursor];
                        sources[cursor++] = null;

                        if (cursor == len) {
                            sources = null;
                        }
                    } else {
                        return false;
                    }
                }

                return true;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if the enumeration or source iterator has no remaining element
             */
            @Override
            public T nextElement() throws NoSuchElementException {
                if (!hasMoreElements()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextElement();
            }
        }

        return new ConcatArrayEnumeration(a.clone());
    }

    /**
     * Concatenates a collection of Enumerations into a single Enumeration.
     * Elements are enumerated in the order of the Enumerations in the collection,
     * with all elements from each Enumeration being exhausted before moving to the next.
     * Any {@code null} Enumeration elements in {@code c} are skipped.
     * The final source is polled again on later calls if it is still current. A live final
     * enumeration can therefore supply more elements after reporting that it was empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Enumeration<Integer>> enums = new ArrayList<>();
     * enums.add(Enumerations.of(1, 2));
     * enums.add(Enumerations.of(3, 4));
     * enums.add(Enumerations.of(5, 6));
     * Enumeration<Integer> combined = Enumerations.concat(enums);
     * // combined will enumerate: 1, 2, 3, 4, 5, 6
     * }</pre>
     *
     * @param <T> the type of elements
     * @param c a collection of Enumerations to concatenate; {@code null} elements are skipped
     * @return a single Enumeration containing all elements from all input Enumerations, or an empty Enumeration if {@code c} is {@code null} or empty
     * @see #concat(Enumeration...)
     */
    public static <T> Enumeration<T> concat(final Collection<? extends Enumeration<? extends T>> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final class ConcatIteratorEnumeration implements Enumeration<T> {
            private Iterator<? extends Enumeration<? extends T>> iter;
            private Enumeration<? extends T> cur;

            ConcatIteratorEnumeration(final Iterator<? extends Enumeration<? extends T>> iter) {
                this.iter = iter;
            }

            @Override
            public boolean hasMoreElements() {
                while (cur == null || !cur.hasMoreElements()) {
                    // Ask the source iterator for the next enumeration only once the current one is used up (no
                    // look-ahead): a lazily evaluated collection must not compute, or fail on, a later source before
                    // the current one's elements are returned. The iterator is released once it is exhausted.
                    if (iter != null && iter.hasNext()) {
                        cur = iter.next();
                    } else {
                        iter = null;
                        return false;
                    }
                }

                return true;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if the enumeration or source iterator has no remaining element
             */
            @Override
            public T nextElement() throws NoSuchElementException {
                if (!hasMoreElements()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextElement();
            }
        }

        return new ConcatIteratorEnumeration(c.iterator());
    }

    /**
     * Converts an Enumeration to an ObjIterator.
     * This provides a bridge from the legacy Enumeration interface to the modern Iterator-based API.
     * The returned ObjIterator provides additional functional operations like map, filter, etc.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Enumeration<String> enum1 = getEnumeration();
     * ObjIterator<String> iter = Enumerations.toIterator(enum1);
     *
     * // Now can use iterator methods
     * List<String> filtered = iter
     *     .filter(s -> s.length() > 5)
     *     .toList();
     * }</pre>
     *
     * @param <T> the type of elements
     * @param e the Enumeration to convert; may be {@code null}
     * @return an ObjIterator over the Enumeration's elements, or an empty iterator if {@code e} is {@code null}
     */
    public static <T> ObjIterator<T> toIterator(final Enumeration<? extends T> e) {
        if (e == null) {
            return ObjIterator.empty();
        }

        return new ObjIterator<>() {
            @Override
            public boolean hasNext() {
                return e.hasMoreElements();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if the enumeration or source iterator has no remaining element
             */
            @Override
            public T next() throws NoSuchElementException { // NOSONAR
                return e.nextElement();
            }
        };
    }

    /**
     * Converts an Enumeration to a List.
     * All elements from the Enumeration are consumed and added to a new ArrayList
     * in the order they are enumerated.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Enumeration<String> enum1 = getEnumeration();
     * List<String> list = Enumerations.toList(enum1);
     * // list now contains all elements from the enumeration
     * }</pre>
     *
     * @param <T> the type of elements
     * @param e the Enumeration to convert; may be {@code null}
     * @return a new {@link ArrayList} containing all elements from the Enumeration, or an empty list if {@code e} is {@code null}
     */
    public static <T> List<T> toList(final Enumeration<? extends T> e) {
        if (e == null) {
            return new ArrayList<>();
        }

        final List<T> result = new ArrayList<>();

        while (e.hasMoreElements()) {
            result.add(e.nextElement());
        }

        return result;
    }

    /**
     * Converts an Enumeration to a Set.
     * All elements from the Enumeration are consumed and added to a new HashSet.
     * Duplicate elements (according to {@link Object#equals(Object)}) will be removed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Enumeration<String> enum1 = Enumerations.of("a", "b", "a", "c");
     * Set<String> set = Enumerations.toSet(enum1);
     * // set contains: "a", "b", "c" (duplicates removed)
     * }</pre>
     *
     * @param <T> the type of elements
     * @param e the Enumeration to convert; may be {@code null}
     * @return a new {@link HashSet} containing unique elements from the Enumeration, or an empty set if {@code e} is {@code null}
     */
    public static <T> Set<T> toSet(final Enumeration<? extends T> e) {
        if (e == null) {
            return new HashSet<>();
        }

        final Set<T> result = new HashSet<>();

        while (e.hasMoreElements()) {
            result.add(e.nextElement());
        }

        return result;
    }

    /**
     * Converts an Enumeration to a Collection using the provided Supplier.
     * This allows converting to any Collection type by providing an appropriate supplier.
     * All elements from the Enumeration are consumed and added to the collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert to LinkedList
     * Enumeration<String> enum1 = getEnumeration();
     * LinkedList<String> list = Enumerations.toCollection(enum1, LinkedList::new);
     *
     * // Convert to TreeSet
     * TreeSet<String> sorted = Enumerations.toCollection(Enumerations.of("a", "b", "c"), TreeSet::new);
     * }</pre>
     *
     * @param <T> the type of elements
     * @param <C> the type of the Collection to create
     * @param e the Enumeration to convert; may be {@code null}
     * @param supplier the supplier to create the target collection; must not be {@code null} and must not supply a {@code null} collection
     * @return the collection created by {@code supplier} containing all elements from the Enumeration; an empty collection if {@code e} is {@code null}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} supplies a {@code null} collection.
     * @throws UnsupportedOperationException if the enumeration has an element and the supplied collection does not support adding it
     * @see #toList(Enumeration)
     * @see #toSet(Enumeration)
     */
    public static <T, C extends Collection<T>> C toCollection(final Enumeration<? extends T> e, final Supplier<? extends C> supplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        final C c = N.requireNonNull(supplier.get(), "supplier returned null");

        if (e != null) {
            while (e.hasMoreElements()) {
                c.add(e.nextElement());
            }
        }

        return c;
    }
}
