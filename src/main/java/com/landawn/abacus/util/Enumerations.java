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
import java.util.concurrent.CopyOnWriteArrayList;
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
        return N.isEmpty(a) ? empty() : new ArrayEnumeration<>(a);
    }

    private static final class ArrayEnumeration<T> implements Enumeration<T> {
        private T[] arr;
        private final int len;
        private int cursor;

        ArrayEnumeration(final T[] arr) {
            this.arr = arr;
            len = arr.length;
        }

        @Override
        public boolean hasMoreElements() {
            return cursor < len;
        }

        @Override
        public T nextElement() {
            if (cursor >= len) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final T result = arr[cursor++];
            if (cursor == len) {
                arr = null;
            }

            return result;
        }

        void drainTo(final Collection<? super T> target) {
            if (cursor < len) {
                N.copyArrayElements(arr, cursor, len, target);
                cursor = len;
                arr = null;
            }
        }
    }

    /**
     * Creates an Enumeration from a Collection.
     * The enumeration order depends on the collection's iterator order. Lists from
     * {@link java.util.Collections#nCopies(int, Object)} keep their compact representation when converted
     * back to an iterator with {@link #toIterator(Enumeration)}.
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

        return create(N.isCopiesList(c) ? ObjIterator.of(c) : c.iterator());
    }

    /**
     * Creates an Enumeration from an Iterator.
     * This provides a bridge from the Iterator interface to the Enumeration interface.
     *
     * <p>Note: The returned Enumeration is backed by the Iterator, so any modifications
     * to the underlying collection during enumeration may cause undefined behavior.</p>
     *
     * <p>Converting the result back with {@link #toIterator(Enumeration)} or {@link Enumeration#asIterator()}
     * returns a read-only iterator sharing the original position. Repeated conversions keep a bounded call stack.</p>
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

        return new IteratorEnumeration<>(iterator);
    }

    private static final class IteratorEnumeration<T> implements Enumeration<T> {
        private final Iterator<? extends T> iterator;

        IteratorEnumeration(final Iterator<? extends T> iterator) {
            this.iterator = iterator;
        }

        @Override
        public boolean hasMoreElements() {
            return iterator.hasNext();
        }

        @Override
        public T nextElement() throws NoSuchElementException {
            return iterator.next();
        }

        @Override
        public ObjIterator<T> asIterator() {
            // ObjIterator.of flattens its own adapters and still hides a mutable source's remove().
            return ObjIterator.of(iterator);
        }
    }

    /**
     * Enumerates the inputs in order, skipping null entries. Nested concatenations
     * are traversed iteratively and share their input positions. If an input's
     * {@code hasMoreElements()} consumes a value through this concatenation, the
     * outer probe checks the updated position before returning.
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
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenation, or an empty enumeration for a {@code null} or empty array
     * @see #concat(Collection)
     */
    @SafeVarargs
    public static <T> Enumeration<T> concat(final Enumeration<? extends T>... a) {
        return N.isEmpty(a) ? empty() : new Joined<>(a.clone(), null);
    }

    /**
     * Enumerates the inputs in collection order. The call obtains the collection's
     * iterator immediately and requests each source only after its predecessor has
     * run out. Nested concatenations are traversed iteratively.
     *
     * <p>A live final enumeration can supply more elements after reporting
     * that it was empty. It is polled again as long as it remains current.</p>
     *
     * <p>Reading recursively while the collection iterator selects a source
     * throws {@link IllegalStateException}. This also applies to intermediate
     * concatenations involved in that selection.</p>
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
     * @param c the sources in traversal order, with {@code null} enumerations skipped
     * @return the concatenation, or an empty enumeration for a {@code null} or empty collection
     * @see #concat(Enumeration...)
     */
    public static <T> Enumeration<T> concat(final Collection<? extends Enumeration<? extends T>> c) {
        return c == null ? empty() : new Joined<>(null, c.iterator());
    }

    private static final class Joined<T> extends Iterators.ConcatCursor<Enumeration<? extends T>>
            implements Enumeration<T>, Iterators.Concatenated<Enumeration<? extends T>> {
        private Enumeration<? extends T>[] sources;
        private int index;
        private Iterator<? extends Enumeration<? extends T>> iterator;

        Joined(final Enumeration<? extends T>[] sources, final Iterator<? extends Enumeration<? extends T>> iterator) {
            this.sources = sources;
            this.iterator = iterator;
        }

        @Override
        public Iterators.ConcatCursor<Enumeration<? extends T>> concatCursor() {
            return this;
        }

        @Override
        boolean pollCurrent() {
            return current.hasMoreElements();
        }

        @Override
        boolean advanceSource() {
            if (sources != null) {
                current = sources[index];
                sources[index++] = null;

                if (index == sources.length) {
                    sources = null;
                }

                return true;
            }

            // Even hasNext() can evaluate a lazy collection's next source. Only call
            // it after the current enumeration has run out.
            if (iterator != null) {
                // Temporarily hide even a live tail while choosing its successor.
                // A recursive probe hits the cursor's normal self-reference check.
                final Enumeration<? extends T> previous = current;
                final Enumeration<? extends T> next;
                resumeAt(this);
                try {
                    if (!iterator.hasNext()) {
                        iterator = null;
                        return false;
                    }
                    next = iterator.next();
                } finally {
                    resumeAt(previous);
                }
                current = next;
                return true;
            }
            return false;
        }

        @Override
        public boolean hasMoreElements() {
            for (Enumeration<? extends T> input = direct(); input != null; input = direct()) {
                final int version = readVersion;
                final boolean available = input.hasMoreElements();
                if (version == readVersion && input == direct()) {
                    return available || advance();
                }
            }
            return advance();
        }

        @Override
        public T nextElement() throws NoSuchElementException {
            if (!hasMoreElements()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final T result = currentSource().nextElement();
            recordRead();
            return result;
        }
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
        } else if (e instanceof IteratorEnumeration<? extends T> view) {
            return ObjIterator.of(view.iterator);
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
        return copyElements(e, new ArrayList<>());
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
        return copyElements(e, new HashSet<>());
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
     * @param supplier creates a new empty collection independent of the enumeration's source
     * @return the collection created by {@code supplier} containing all elements from the Enumeration; an empty collection if {@code e} is {@code null}
     * @throws IllegalArgumentException if {@code supplier} is null or returns a nonempty collection
     * @throws NullPointerException if {@code supplier} supplies a {@code null} collection.
     * @throws UnsupportedOperationException if the enumeration has an element and the supplied collection does not support adding it
     * @see #toList(Enumeration)
     * @see #toSet(Enumeration)
     */
    public static <T, C extends Collection<T>> C toCollection(final Enumeration<? extends T> e, final Supplier<? extends C> supplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        return copyElements(e, N.checkCopyDestination(supplier.get(), e));
    }

    private static <T, C extends Collection<T>> C copyElements(final Enumeration<? extends T> e, final C c) {
        if (e instanceof ArrayEnumeration<? extends T> array && (c.getClass() == ArrayList.class || c.getClass() == CopyOnWriteArrayList.class)) {
            // Other destinations may run user code or reject a value. They must advance one item at a time.
            array.drainTo(c);
        } else if (e != null && c.getClass() == CopyOnWriteArrayList.class) {
            // One bulk write avoids copying the entire destination for every element.
            c.addAll(toList(e));
        } else if (e != null) {
            while (e.hasMoreElements()) {
                c.add(e.nextElement());
            }
        }

        return c;
    }
}
