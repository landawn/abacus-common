/*
 * Copyright (c) 2017, Haiyang Li.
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
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.stream.Stream;

/**
 * An abstract iterator implementation that provides additional functional operations
 * beyond the standard Iterator interface; the class adds methods for transformation,
 * filtering, and collection operations.
 *
 * <p>Element removal is not supported: every iterator returned by this class's factory methods
 * throws {@link UnsupportedOperationException} from {@link #remove()}. Because the class is
 * extensible (the constructor is {@code protected}), a subclass may override {@code remove()}, so an
 * API that requires a guaranteed read-only iterator must wrap an untrusted implementation
 * (see {@link #of(Iterator)}) rather than return it directly.</p>
 *
 * <p>ObjIterator is designed to be a lightweight, functional alternative to streams
 * for simple iteration scenarios. It provides lazy evaluation and can be more
 * efficient than streams for simple operations.</p>
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Lazy evaluation of operations like map, filter, skip, and limit</li>
 *   <li>Convenient factory methods for creating iterators from various sources</li>
 *   <li>Additional utility methods like toList(), toArray(), etc.</li>
 *   <li>Support for indexed iteration</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create an iterator from an array
 * ObjIterator<String> iter = ObjIterator.of("a", "b", "c", "d");
 *
 * // Transform and filter
 * List<Integer> lengths = iter
 *     .map(String::length)
 *     .filter(len -> len > 0)
 *     .toList();
 *
 * // Generate values
 * int[] count = {0};
 * ObjIterator<Integer> counter = ObjIterator.generate(
 *     () -> count[0] < 10,
 *     () -> count[0]++
 * );
 * }</pre>
 *
 * @param <T> the type of elements returned by this iterator
 * @see ObjListIterator
 * @see com.landawn.abacus.util.Iterators
 * @see com.landawn.abacus.util.Enumerations
 * @see Throwables.Iterator
 */
@SuppressWarnings("java:S6548")
public abstract class ObjIterator<T> extends ImmutableIterator<T> {

    /**
     * Protected constructor for subclasses.
     */
    protected ObjIterator() {
    }

    private static final ObjIterator<?> EMPTY = new ObjIterator<>() {
        @Override
        public boolean hasNext() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if this iterator has no remaining element
         */
        @Override
        public Object next() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public ObjIterator<Object> skipNulls() {
            return this;
        }

        @Override
        public Object[] toArray() {
            return N.EMPTY_OBJECT_ARRAY;
        }

        @Override
        public <A> A[] toArray(final A[] a) throws NullPointerException {
            N.requireNonNull(a, cs.a);

            if (a.length > 0) {
                a[0] = null;
            }

            return a;
        }

        @Override
        public List<Object> toList() {
            return new ArrayList<>(0);
        }

        @Override
        public long count() {
            return 0;
        }
    };

    /**
     * Returns an empty {@code ObjIterator} that has no elements.
     * The returned iterator's {@code hasNext()} method always returns {@code false},
     * and {@code next()} always throws {@link NoSuchElementException}. A shared
     * singleton instance is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.empty();
     * boolean has = iter.hasNext();  // returns false
     * iter.next();                   // throws NoSuchElementException
     * }</pre>
     *
     * @param <T> the type of elements (not) returned by the iterator
     * @return an empty {@code ObjIterator}
     */
    @SuppressWarnings("unchecked")
    public static <T> ObjIterator<T> empty() {
        return (ObjIterator<T>) EMPTY;
    }

    /**
     * Returns an {@code ObjIterator} containing exactly one element.
     * The given value (which may be {@code null}) is returned by the first call
     * to {@code next()}; thereafter the iterator is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> single = ObjIterator.just("Hello");
     * single.next();     // returns "Hello"
     * single.hasNext();  // returns false
     * }</pre>
     *
     * @param <T> the type of the element
     * @param value the single element to be returned by the iterator
     * @return an {@code ObjIterator} containing exactly one element
     */
    public static <T> ObjIterator<T> just(final T value) {
        // A local class with an explicit constructor, not an anonymous class: an anonymous class whose field
        // initializer reads 'value' also keeps it in a synthetic final field (val$value), so nulling 'val'
        // on exhaustion released nothing. Here 'val' is the only reference; the body must not name 'value'.
        final class SingletonIterator extends ObjIterator<T> {
            private T val;
            private boolean done = false;

            SingletonIterator(final T element) {
                this.val = element;
            }

            @Override
            public boolean hasNext() {
                return !done;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws NoSuchElementException {
                if (done) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                done = true;
                final T ret = val;
                val = null;
                return ret;
            }

            @Override
            public long count() {
                if (done) {
                    return 0;
                }

                done = true;
                val = null;
                return 1;
            }
        }

        return new SingletonIterator(value);
    }

    /**
     * Returns an {@code ObjIterator} over the specified array.
     * The iterator traverses all elements of the array in order.
     * If the array is {@code null} or empty, an empty iterator is returned.
     * A non-empty iterator reads elements directly from the supplied array; changes made to an
     * element before that element is consumed are visible to the iteration.
     *
     * <p>Beware the usual varargs pitfall: {@code of((String) null)} yields a one-element iterator
     * over {@code null}, whereas {@code of((String[]) null)} yields an empty iterator.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] array = {"one", "two", "three"};
     * ObjIterator<String> iter = ObjIterator.of(array);
     * while (iter.hasNext()) {
     *     System.out.println(iter.next());
     * }
     * }</pre>
     *
     * @param <T> the type of elements in the array
     * @param a the array whose elements are to be iterated
     * @return an {@code ObjIterator} over the array elements
     */
    @SafeVarargs
    public static <T> ObjIterator<T> of(final T... a) {
        return N.isEmpty(a) ? empty() : of(a, 0, a.length);
    }

    /**
     * Returns an {@code ObjIterator} over a portion of the specified array.
     * The iterator traverses elements from {@code fromIndex} (inclusive) to
     * {@code toIndex} (exclusive). If the array is empty or the range is empty,
     * an empty iterator is returned. A {@code null} array is treated as length 0
     * for range validation, so only {@code fromIndex == toIndex == 0} is valid.
     * A non-empty iterator reads elements directly from the supplied array; changes made to an
     * element before that element is consumed are visible to the iteration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] numbers = {1, 2, 3, 4, 5};
     * ObjIterator<Integer> iter = ObjIterator.of(numbers, 1, 4);
     * // Iterates over: 2, 3, 4
     * }</pre>
     *
     * @param <T> the type of elements in the array
     * @param a the array whose elements are to be iterated
     * @param fromIndex the index of the first element to iterate (inclusive)
     * @param toIndex the index after the last element to iterate (exclusive)
     * @return an {@code ObjIterator} over the specified range of array elements
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0},
     *         {@code toIndex > (a == null ? 0 : a.length)}, or {@code fromIndex > toIndex}
     */
    public static <T> ObjIterator<T> of(final T[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (N.isEmpty(a) || fromIndex == toIndex) {
            return empty();
        }

        // A local class with an explicit constructor, not an anonymous class: an anonymous class whose field
        // initializer reads 'a' also keeps the array in a synthetic final field (val$a), so nulling 'arr' on
        // exhaustion released nothing. Here 'arr' is the only reference to the array; the body must not name
        // the method parameter 'a', and 'toIndex' below is this class's own field (it hides the parameter).
        final class ArrayIterator extends ObjIterator<T> {
            private T[] arr;
            private int cursor;
            private final int toIndex;

            ArrayIterator(final T[] array, final int startIndex, final int endIndex) {
                this.arr = array;
                this.cursor = startIndex;
                this.toIndex = endIndex;
            }

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = arr[cursor++];

                if (cursor == toIndex) {
                    arr = null;
                }

                return ret;
            }

            @Override
            public ObjIterator<T> skip(final long n) throws IllegalArgumentException {
                N.checkArgNotNegative(n, cs.n);

                if (n == 0) {
                    return this;
                }

                final ArrayIterator parent = this;

                return new ObjIterator<>() {
                    private long remaining = n;

                    private void skipRemaining() {
                        if (remaining > 0) {
                            final int avail = parent.toIndex - parent.cursor;

                            if (avail > 0) {
                                final int toSkip = (int) Math.min(remaining, avail);
                                parent.cursor += toSkip;
                                remaining -= toSkip;

                                if (parent.cursor >= parent.toIndex) {
                                    parent.arr = null;
                                }
                            } else {
                                remaining = 0;
                            }
                        }
                    }

                    @Override
                    public boolean hasNext() {
                        skipRemaining();
                        return parent.hasNext();
                    }

                    @Override
                    public T next() throws NoSuchElementException {
                        skipRemaining();
                        return parent.next();
                    }

                    @Override
                    public Object[] toArray() {
                        skipRemaining();
                        return parent.toArray();
                    }

                    @Override
                    public <A> A[] toArray(final A[] output) throws NullPointerException, ArrayStoreException {
                        N.requireNonNull(output, cs.a);
                        skipRemaining();
                        return parent.toArray(output);
                    }

                    @Override
                    public List<T> toList() {
                        skipRemaining();
                        return parent.toList();
                    }

                    @Override
                    public long count() {
                        skipRemaining();
                        return parent.count();
                    }

                    @Override
                    public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachRemaining(action);
                    }

                    @Override
                    public <E extends Exception> void foreachIndexed(final Throwables.IntObjConsumer<? super T, E> action)
                            throws IllegalArgumentException, IllegalStateException, E {
                        N.checkArgNotNull(action, cs.action);
                        skipRemaining();
                        parent.foreachIndexed(action);
                    }
                };
            }

            @Override
            public Object[] toArray() {
                if (cursor >= toIndex) {
                    return N.EMPTY_OBJECT_ARRAY;
                }

                final Object[] ret = Arrays.copyOfRange(arr, cursor, toIndex, Object[].class);
                cursor = toIndex;
                arr = null;
                return ret;
            }

            @Override
            public <A> A[] toArray(A[] output) throws NullPointerException, ArrayStoreException {
                N.requireNonNull(output, cs.a); // match the base implementation's named check, not a bare JVM NPE

                final int remaining = toIndex - cursor;

                if (remaining == 0) {
                    if (output.length > 0) {
                        output[0] = null;
                    }

                    return output;
                }

                if (output.length < remaining) {
                    @SuppressWarnings("unchecked")
                    final A[] ret = (A[]) Arrays.copyOfRange(arr, cursor, toIndex, output.getClass());
                    cursor = toIndex; // Move cursor to the end after copying.
                    arr = null;
                    return ret;
                }

                N.copy(arr, cursor, output, 0, remaining);

                if (output.length > remaining) {
                    output[remaining] = null;
                }

                cursor = toIndex; // Move cursor to the end after copying.
                arr = null;

                return output;
            }

            @Override
            public List<T> toList() {
                if (cursor >= toIndex) {
                    return new ArrayList<>(0);
                }

                // N.toList(a, from, to) builds the ArrayList in a single copy; going through
                // toArray() would allocate three (range copy -> Arrays.asList -> new ArrayList).
                final List<T> ret = N.toList(arr, cursor, toIndex);

                cursor = toIndex; // Mark as exhausted; the helper does not advance the cursor.
                arr = null;

                return ret;
            }

            @Override
            public long count() {
                final int ret = toIndex - cursor;
                cursor = toIndex;
                arr = null;
                return ret;
            }
        }

        return new ArrayIterator(a, fromIndex, toIndex);
    }

    /**
     * Returns an {@code ObjIterator} that wraps the specified {@code Iterator}.
     * If the iterator is {@code null}, an empty {@code ObjIterator} is returned.
     * An existing {@code ObjIterator} is also wrapped so that an untrusted subclass cannot expose
     * a mutating {@link #remove()} implementation through the result.
     *
     * <p>This method is useful for converting a standard Java {@code Iterator}
     * to an {@code ObjIterator} to access the additional functional operations.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> src = Arrays.asList("a", "b", "c").iterator();
     * ObjIterator<String> iter = ObjIterator.of(src);
     * String first = iter.next();    // returns "a"
     * boolean has = iter.hasNext();  // returns true
     *
     * ObjIterator<String> empty = ObjIterator.of((Iterator<String>) null);
     * boolean none = empty.hasNext();   // returns false (null -> empty iterator)
     * }</pre>
     *
     * <p>Exhaustion is deliberately <b>not</b> normalised: {@code next()} delegates straight to the wrapped
     * iterator, so whatever it raises reaches the caller unchanged - a message-less
     * {@link NoSuchElementException} from the JDK collections, or {@code IllegalStateException} /
     * {@link java.util.ConcurrentModificationException} from other sources. Only the iterators this class
     * builds itself, {@link #empty()} among them, report {@code InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX}. Do not
     * match on the message or cause of an exhausted wrapper; test {@code hasNext()} instead.</p>
     *
     * @param <T> the type of elements in the iterator
     * @param iterator the {@code Iterator} to wrap
     * @return an {@code ObjIterator} wrapping the given iterator
     */
    public static <T> ObjIterator<T> of(final Iterator<? extends T> iterator) {
        if (iterator == null) {
            return empty();
        }

        return new ObjIterator<>() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public T next() {
                // No hasNext() guard: exhaustion is reported by the wrapped iterator, not normalised to
                // ERROR_MSG_FOR_NO_SUCH_EX. Pinned by ObjIteratorTest; see of(Iterator) before re-adding one.
                return iterator.next();
            }
        };
    }

    /**
     * Returns an {@code ObjIterator} over the elements in the specified {@code Collection}.
     * If the collection is {@code null}, an empty {@code ObjIterator} is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("apple", "banana", "cherry");
     * ObjIterator<String> iter = ObjIterator.of(list);
     * iter.toList();   // returns ["apple", "banana", "cherry"]
     *
     * Set<Integer> set = new HashSet<>(Arrays.asList(1, 2, 3));
     * ObjIterator<Integer> setIter = ObjIterator.of(set);
     * }</pre>
     *
     * @param <T> the type of elements in the collection
     * @param iterable the {@code Collection} whose elements are to be iterated
     * @return an {@code ObjIterator} over the collection elements
     */
    public static <T> ObjIterator<T> of(final Collection<? extends T> iterable) {
        return iterable == null ? ObjIterator.empty() : of(iterable.iterator());
    }

    /**
     * Returns an {@code ObjIterator} over the elements in the specified {@code Iterable}.
     * If the iterable is {@code null}, an empty {@code ObjIterator} is returned.
     *
     * <p>Note that an argument whose static type is a {@code Collection} resolves to the more
     * specific {@link #of(Collection)} overload instead; declare the variable as
     * {@code Iterable} (as below) to select this one.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterable<String> iterable = Arrays.asList("a", "b", "c");
     * ObjIterator<String> iter = ObjIterator.of(iterable);
     * iter.toList();   // returns ["a", "b", "c"]
     * }</pre>
     *
     * @param <T> the type of elements in the iterable
     * @param iterable the {@code Iterable} whose elements are to be iterated
     * @return an {@code ObjIterator} over the iterable elements
     * @see #of(Collection)
     */
    public static <T> ObjIterator<T> of(final Iterable<? extends T> iterable) {
        return iterable == null ? ObjIterator.empty() : of(iterable.iterator());
    }

    /**
     * Returns an {@code ObjIterator} that defers creation of the underlying
     * iterator until the first traversal operation (such as {@code hasNext()}, {@code next()},
     * {@code toArray()}, {@code toList()}, or {@code count()}).
     * This is useful for lazy initialization. If the supplier returns
     * {@code null}, an empty iterator is used - note that this differs from the primitive siblings
     * ({@code IntIterator.defer(..)} and friends), which reject a {@code null} result with an
     * {@link IllegalStateException}.
     * If initialization throws an exception or error (including a checked exception the supplier throws
     * without declaring it), that failure is cached and rethrown as it is on every subsequent access; the
     * supplier is never invoked more than once.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> lazy = ObjIterator.defer(() -> {
     *     System.out.println("Creating iterator");
     *     return Arrays.asList("a", "b", "c").iterator();
     * });
     * // "Creating iterator" is printed only when hasNext() or next() is called
     * }</pre>
     *
     * <p>Initialization happens on the returned iterator. Recursive access during initialization throws {@link IllegalStateException}; supplier exceptions (including undeclared checked ones) and errors are cached and rethrown by every later iterator access.</p>
     *
     * <p>Any non-null source returned by the supplier must be distinct from this deferred iterator and must not
     * create a cycle through other delegating iterators. Returning this iterator directly throws a cached
     * {@link IllegalStateException}; indirect delegation cycles are not detected.</p>
     *
     * @param <T> the type of elements returned by this iterator
     * @param iteratorSupplier a {@code Supplier} that produces the {@code Iterator} when needed
     * @return an {@code ObjIterator} that lazily initializes using the supplier
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}.
     */
    public static <T> ObjIterator<T> defer(final Supplier<? extends Iterator<? extends T>> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        // Capture only this clearable holder, not the factory itself in a synthetic final field.
        final Holder<Supplier<? extends Iterator<? extends T>>> supplierHolder = Holder.of(iteratorSupplier);

        return new ObjIterator<>() {
            private Iterator<? extends T> iter = null;
            private volatile boolean isInitialized = false;
            private boolean isInitializing = false;
            private Throwable initializationFailure = null;

            @Override
            public boolean hasNext() {
                init();

                return iter.hasNext();
            }

            @Override
            public T next() {
                init();

                return iter.next();
            }

            @Override
            public Object[] toArray() {
                init();

                if (iter instanceof ObjIterator<?> objIter) {
                    return objIter.toArray();
                }

                return super.toArray();
            }

            @Override
            public <A> A[] toArray(final A[] a) throws NullPointerException, ArrayStoreException {
                N.requireNonNull(a, cs.a);
                init();

                if (iter instanceof ObjIterator<?> objIter) {
                    return objIter.toArray(a);
                }

                return super.toArray(a);
            }

            @Override
            public List<T> toList() {
                init();

                if (iter instanceof ObjIterator<?> objIter) {
                    @SuppressWarnings("unchecked")
                    final List<T> ret = (List<T>) objIter.toList();
                    return ret;
                }

                return super.toList();
            }

            @Override
            public long count() {
                init();

                if (iter instanceof ImmutableIterator<?> immIter) {
                    return immIter.count();
                }

                return super.count();
            }

            @SuppressWarnings("removal") // ThreadDeath: a fatal error, as VirtualMachineError
            private void init() {
                if (!isInitialized) {
                    synchronized (this) {
                        if (!isInitialized) {
                            if (isInitializing) {
                                if (initializationFailure == null) {
                                    initializationFailure = new IllegalStateException("Recursive initialization of deferred iterator");
                                }

                                throw (IllegalStateException) initializationFailure;
                            }

                            isInitializing = true;

                            try {
                                iter = supplierHolder.value().get();

                                if (iter == this) {
                                    throw new IllegalStateException("Iterator supplier returned the deferred iterator itself");
                                }

                                if (iter == null) {
                                    iter = ObjIterator.empty();
                                }
                            } catch (final Throwable e) { // review 2026-11-26: also cache a sneaky checked exception; catching only RuntimeException|Error left iter == null with no cached failure, so a 2nd call threw NPE
                                if (initializationFailure == null) {
                                    initializationFailure = e;
                                } else if (e != initializationFailure) {
                                    // The supplier caught the recursive-access failure and then failed otherwise (review
                                    // 2026-11-27): the first failure stays the cached one, with the later one suppressed on
                                    // it - except a fatal error, which is never buried: it is cached and thrown instead, with
                                    // the earlier failure suppressed on it.
                                    if (e instanceof VirtualMachineError || e instanceof ThreadDeath) {
                                        try {
                                            e.addSuppressed(initializationFailure);
                                        } catch (final Throwable ignored) { //NOSONAR
                                            // Recording context must not replace the fatal error, even if it runs out of memory.
                                        }

                                        initializationFailure = e;
                                    } else if (!Arrays.asList(initializationFailure.getSuppressed()).contains(e)) {
                                        initializationFailure.addSuppressed(e);
                                    }
                                }
                            } finally {
                                // A supplier can catch recursive-access failure and return a source.
                                // Failed initialization never uses that source, so release its backing data.
                                if (initializationFailure != null) {
                                    iter = null;
                                }

                                supplierHolder.setValue(null);
                                isInitializing = false;
                                isInitialized = true;
                            }
                        }
                    }

                    // The volatile publication above makes both the iterator and any failure
                    // visible to callers that observe initialization as complete.
                }

                if (initializationFailure != null) {
                    // review 2026-11-26: rethrow the cached failure as it is, including a sneaky checked exception.
                    throw ObjIterator.<RuntimeException> rethrowDeferredFailure(initializationFailure);
                }
            }
        };
    }

    /**
     * Rethrows a failure cached by a {@link #defer(Supplier)} iterator as it is: the same {@code RuntimeException},
     * {@code Error} or checked exception (one the supplier threw without declaring it) instance.
     *
     * <p>The declared {@code RuntimeException} return only lets call sites write {@code throw rethrowDeferredFailure(t);};
     * this method never returns normally.</p>
     *
     * @param <X> the type the caller pretends {@code failure} has; erased, so nothing is checked at run time
     * @param failure the cached failure; must not be {@code null}
     * @return never returns
     * @throws X always - {@code failure} itself
     */
    @SuppressWarnings("unchecked")
    private static <X extends Throwable> RuntimeException rethrowDeferredFailure(final Throwable failure) throws X {
        // review 2026-11-26: same as StreamBase.rethrowCachedFailure (package-private in util.stream, so not reachable here).
        throw (X) failure;
    }

    /**
     * Returns an infinite {@code ObjIterator} that generates elements using the
     * provided supplier. The iterator's {@code hasNext()} always returns
     * {@code true}, and {@code next()} returns {@code supplier.get()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Random random = new Random();
     * ObjIterator<Integer> randomNumbers = ObjIterator.generate(random::nextInt);
     * // Generates infinite random numbers
     * }</pre>
     *
     * @param <T> the type of elements returned by this iterator
     * @param supplier a {@code Supplier} that produces the next element on each call
     * @return an infinite {@code ObjIterator}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @see #generate(BooleanSupplier, Supplier)
     */
    public static <T> ObjIterator<T> generate(final Supplier<? extends T> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        return new ObjIterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public T next() { // NOSONAR
                return supplier.get();
            }
        };
    }

    /**
     * Returns an {@code ObjIterator} that generates elements while the
     * {@code hasNext} condition evaluates to {@code true}. This allows for
     * finite generated sequences. Calling {@code next()} when {@code hasNext}
     * is {@code false} throws {@link NoSuchElementException}.
     * The {@code hasNext} supplier is called at most once per element; its result is cached
     * until {@code next()} produces an element. Once {@code hasNext} has returned {@code false} the
     * iterator is permanently exhausted: the condition is never re-evaluated, so the iterator does not
     * resume even if the state it inspects changes later.
     *
     * <p><b>When {@code supplier} throws:</b> the answer of {@code hasNext} is cached until {@code next()} has
     * produced an element, so the next call asks {@code supplier} again for the same slot without consulting
     * {@code hasNext} again. That suits a stateful {@code hasNext} combined with a supplier that fails transiently.
     * It also means that a supplier which advances a source of its own and then throws leaves {@code hasNext()}
     * reporting {@code true} although that source may be exhausted, and a caller that swallows the exception and
     * loops on {@code hasNext()} may never terminate: the failure of such a supplier should not be retried. This
     * differs from {@link BiIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer)} and
     * {@link TriIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer)}, where a failing
     * call consumes the slot and {@code hasNext} is asked again.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] counter = {0};
     * ObjIterator<Integer> counting = ObjIterator.generate(
     *     () -> counter[0] < 10,
     *     () -> counter[0]++
     * );
     * // Generates: 0, 1, 2, 3, 4, 5, 6, 7, 8, 9
     * }</pre>
     *
     * @param <T> the type of elements returned by this iterator
     * @param hasNext a {@code BooleanSupplier} that returns {@code true} if more elements should be generated
     * @param supplier a {@code Supplier} that produces the next element
     * @return an {@code ObjIterator} that generates elements conditionally
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code supplier} is {@code null}.
     */
    public static <T> ObjIterator<T> generate(final BooleanSupplier hasNext, final Supplier<? extends T> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends ObjIterator<T> {
            private BooleanSupplier hasNextSupplier;
            private Supplier<? extends T> valueSupplier;
            private boolean hasNextCached = false;
            private boolean hasNextValue = false;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final Supplier<? extends T> valueSupplier) {
                this.hasNextSupplier = hasNextSupplier;
                this.valueSupplier = valueSupplier;
            }

            @Override
            public boolean hasNext() {
                if (!hasNextCached) {
                    hasNextValue = hasNextSupplier.getAsBoolean();
                    hasNextCached = true;

                    if (!hasNextValue) {
                        hasNextSupplier = null;
                        valueSupplier = null;
                    }
                }
                return hasNextValue;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Clear the cached flag only after the supplier produces a value, so a transient failure
                // from supplier.get() does not force a stateful hasNext predicate to run twice.
                // (It used to be cleared first, which discarded the approved slot when the supplier threw.)
                final T val = valueSupplier.get();
                hasNextCached = false;
                return val;
            }
        }

        return new ConditionalGeneratorIterator(hasNext, supplier);
    }

    /**
     * Returns an {@code ObjIterator} that generates elements using stateful
     * generation. The {@code init} state value is passed to the {@code hasNext}
     * predicate and the {@code supplier} function on each step. Calling
     * {@code next()} when {@code hasNext} returns {@code false} throws
     * {@link NoSuchElementException}.
     * The predicate result is cached until {@code next()} produces an element, so repeated
     * {@code hasNext()} calls do not repeat predicate side effects. Once {@code hasNext} has returned
     * {@code false} the iterator is permanently exhausted: the predicate is never re-evaluated, so the
     * iterator does not resume even if the state it inspects changes later.
     *
     * <p><b>When {@code supplier} throws:</b> the answer of {@code hasNext} is cached until {@code next()} has
     * produced an element, so the next call asks {@code supplier} again for the same slot without consulting
     * {@code hasNext} again. That suits a stateful {@code hasNext} combined with a supplier that fails transiently.
     * It also means that a supplier which advances a source of its own and then throws leaves {@code hasNext()}
     * reporting {@code true} although that source may be exhausted, and a caller that swallows the exception and
     * loops on {@code hasNext()} may never terminate: the failure of such a supplier should not be retried. This
     * differs from {@link BiIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer)} and
     * {@link TriIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer)}, where a failing
     * call consumes the slot and {@code hasNext} is asked again.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate Fibonacci numbers
     * ObjIterator<Integer> fib = ObjIterator.generate(
     *     new int[] {0, 1},
     *     state -> state[1] < 100,
     *     state -> {
     *         int next = state[0] + state[1];
     *         state[0] = state[1];
     *         state[1] = next;
     *         return state[0];
     *     }
     * );
     * }</pre>
     *
     * @param <T> the type of elements returned by this iterator
     * @param <U> the type of the state/seed value
     * @param init the initial state value (may be {@code null})
     * @param hasNext a {@code Predicate} that tests the state to determine if more elements exist
     * @param supplier a {@code Function} that generates the next element from the state
     * @return an {@code ObjIterator} that generates elements based on state
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code supplier} is {@code null}.
     */
    public static <T, U> ObjIterator<T> generate(final U init, final Predicate<? super U> hasNext, final Function<? super U, ? extends T> supplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        final class StatefulGeneratorIterator extends ObjIterator<T> {
            private U state;
            private Predicate<? super U> hasNextPredicate;
            private Function<? super U, ? extends T> valueSupplier;
            private boolean hasNextCached = false;
            private boolean hasNextValue = false;

            StatefulGeneratorIterator(final U state, final Predicate<? super U> hasNextPredicate, final Function<? super U, ? extends T> valueSupplier) {
                this.state = state;
                this.hasNextPredicate = hasNextPredicate;
                this.valueSupplier = valueSupplier;
            }

            @Override
            public boolean hasNext() {
                if (!hasNextCached) {
                    hasNextValue = hasNextPredicate.test(state);
                    hasNextCached = true;

                    if (!hasNextValue) {
                        state = null;
                        hasNextPredicate = null;
                        valueSupplier = null;
                    }
                }

                return hasNextValue;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Same rule as generate(BooleanSupplier, Supplier): clear the cached flag only after the
                // supplier produces a value, so a supplier failure neither discards the approved slot
                // nor re-runs a stateful hasNext predicate.
                final T val = valueSupplier.apply(state);
                hasNextCached = false;
                return val;
            }
        }

        return new StatefulGeneratorIterator(init, hasNext, supplier);
    }

    /**
     * Returns an {@code ObjIterator} that generates elements using both the
     * state value and the previously generated element. This allows for
     * complex stateful generation patterns. The previous value is {@code null}
     * before the first element is generated (and is also {@code null} after an actual
     * {@code null} element is generated). Calling {@code next()} when
     * {@code hasNext} returns {@code false} throws {@link NoSuchElementException}.
     * The predicate result is cached until {@code next()} produces an element. Once {@code hasNext}
     * has returned {@code false} the iterator is permanently exhausted: the predicate is never
     * re-evaluated, so the iterator does not resume even if the state it inspects changes later.
     *
     * <p><b>When {@code supplier} throws:</b> the answer of {@code hasNext} is cached until {@code next()} has
     * produced an element, so the next call asks {@code supplier} again for the same slot without consulting
     * {@code hasNext} again. That suits a stateful {@code hasNext} combined with a supplier that fails transiently.
     * It also means that a supplier which advances a source of its own and then throws leaves {@code hasNext()}
     * reporting {@code true} although that source may be exhausted, and a caller that swallows the exception and
     * loops on {@code hasNext()} may never terminate: the failure of such a supplier should not be retried. This
     * differs from {@link BiIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer)} and
     * {@link TriIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer)}, where a failing
     * call consumes the slot and {@code hasNext} is asked again.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate a sequence where each element depends on the previous
     * ObjIterator<String> iter = ObjIterator.generate(
     *     "",
     *     (state, prev) -> prev == null || prev.length() < 5,
     *     (state, prev) -> prev == null ? "a" : prev + "a"     // generate the next element
     * );
     * // Generates: "a", "aa", "aaa", "aaaa", "aaaaa"
     * }</pre>
     *
     * @param <T> the type of elements returned by this iterator
     * @param <U> the type of the state/seed value
     * @param init the initial state value (may be {@code null})
     * @param hasNext a {@code BiPredicate} that tests the state and previously generated value;
     *                its second argument is {@code null} before the first element has been generated
     * @param supplier a {@code BiFunction} that generates the next element from the state and previous value;
     *                 its second argument is {@code null} before the first element has been generated
     * @return an {@code ObjIterator} that generates elements based on state and previous values
     * @throws IllegalArgumentException if any of {@code hasNext}, {@code supplier} is {@code null}.
     */
    public static <T, U> ObjIterator<T> generate(final U init, final BiPredicate<? super U, ? super T> hasNext,
            final BiFunction<? super U, ? super T, ? extends T> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        final class BiStatefulGeneratorIterator extends ObjIterator<T> {
            private U state;
            private BiPredicate<? super U, ? super T> hasNextPredicate;
            private BiFunction<? super U, ? super T, ? extends T> valueSupplier;
            private T prev = null;
            private boolean hasNextCached = false;
            private boolean hasNextValue = false;

            BiStatefulGeneratorIterator(final U state, final BiPredicate<? super U, ? super T> hasNextPredicate,
                    final BiFunction<? super U, ? super T, ? extends T> valueSupplier) {
                this.state = state;
                this.hasNextPredicate = hasNextPredicate;
                this.valueSupplier = valueSupplier;
            }

            @Override
            public boolean hasNext() {
                if (!hasNextCached) {
                    hasNextValue = hasNextPredicate.test(state, prev);
                    hasNextCached = true;

                    if (!hasNextValue) {
                        state = null;
                        hasNextPredicate = null;
                        valueSupplier = null;
                        prev = null;
                    }
                }

                return hasNextValue;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Same rule as generate(BooleanSupplier, Supplier): clear the cached flag only after the
                // supplier produces a value, so a supplier failure neither discards the approved slot
                // nor re-runs a stateful hasNext predicate ('prev' is likewise left untouched on failure).
                final T val = valueSupplier.apply(state, prev);
                prev = val;
                hasNextCached = false;
                return val;
            }
        }

        return new BiStatefulGeneratorIterator(init, hasNext, supplier);
    }

    /**
     * Returns a new {@code ObjIterator} that skips the first {@code n} elements
     * of this iterator. If {@code n} is greater than or equal to the number of
     * remaining elements, the returned iterator will be empty. The skipping is
     * performed lazily on the first traversal operation on the returned iterator.
     * If {@code n == 0} or this iterator is {@link #EMPTY}, this iterator is returned unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<Integer> iter = ObjIterator.of(1, 2, 3, 4, 5);
     * ObjIterator<Integer> skipped = iter.skip(2);
     * // Iterates over: 3, 4, 5
     * }</pre>
     *
     * @param n the number of elements to skip
     * @return a new {@code ObjIterator} that skips the first {@code n} elements
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public ObjIterator<T> skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        final ObjIterator<T> iter = this;

        return new ObjIterator<>() {
            private boolean skipped = false;
            private long remaining = n;

            @Override
            public boolean hasNext() {
                if (!skipped) {
                    skip();
                }

                return iter.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.next();
            }

            @Override
            public Object[] toArray() {
                if (!skipped) {
                    skip();
                }

                return iter.toArray();
            }

            @Override
            public <A> A[] toArray(final A[] output) throws NullPointerException, ArrayStoreException {
                N.requireNonNull(output, cs.a);

                if (!skipped) {
                    skip();
                }

                return iter.toArray(output);
            }

            @Override
            public List<T> toList() {
                if (!skipped) {
                    skip();
                }

                return iter.toList();
            }

            @Override
            public long count() {
                if (!skipped) {
                    skip();
                }

                return iter.count();
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                if (!skipped) {
                    skip();
                }

                iter.foreachRemaining(action);
            }

            @Override
            public <E extends Exception> void foreachIndexed(final Throwables.IntObjConsumer<? super T, E> action)
                    throws IllegalArgumentException, IllegalStateException, E {
                N.checkArgNotNull(action, cs.action);

                if (!skipped) {
                    skip();
                }

                iter.foreachIndexed(action);
            }

            private void skip() {
                while (remaining > 0 && iter.hasNext()) {
                    iter.next();
                    remaining--;
                }

                skipped = true;
            }
        };
    }

    /**
     * Returns a new {@code ObjIterator} that yields at most the first
     * {@code count} elements of this iterator. If {@code count} is {@code 0},
     * an empty iterator is returned. If {@code count} is greater than the
     * number of remaining elements, all remaining elements are returned. This
     * is a lazy operation; elements are consumed from this iterator only as
     * requested.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c", "d", "e");
     * ObjIterator<String> limited = iter.limit(3);
     * // Iterates over: "a", "b", "c"
     * }</pre>
     *
     * @param count the maximum number of elements to return
     * @return a new {@code ObjIterator} limited to {@code count} elements
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    public ObjIterator<T> limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        if (count == 0 || this == EMPTY) {
            return ObjIterator.empty();
        }

        return limit(this, count);
    }

    private static <T> ObjIterator<T> limit(final ObjIterator<T> source, final long count) {
        final class LimitIterator extends ObjIterator<T> {
            private ObjIterator<T> iter;
            private long cnt;

            LimitIterator(final ObjIterator<T> iter, final long cnt) {
                this.iter = iter;
                this.cnt = cnt;
            }

            @Override
            public boolean hasNext() {
                return cnt > 0 && iter.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T result = iter.next();
                if (--cnt == 0) {
                    iter = null;
                }
                return result;
            }
        }

        return new LimitIterator(source, count);
    }

    /**
     * Returns a new {@code ObjIterator} that skips the first {@code offset}
     * elements and then yields at most {@code count} elements.
     *
     * <p>This is equivalent to {@code skip(offset).limit(count)}, avoiding an intermediate
     * skip wrapper when {@code count == 0} or this iterator is empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<Integer> iter = ObjIterator.of(1, 2, 3, 4, 5, 6, 7);
     * ObjIterator<Integer> sliced = iter.skipAndLimit(2, 3);
     * // Iterates over: 3, 4, 5
     * }</pre>
     *
     * @param offset the number of elements to skip
     * @param count the maximum number of elements to return after skipping
     * @return a new {@code ObjIterator} with skip and limit applied
     * @throws IllegalArgumentException if {@code offset} or {@code count} is negative.
     * @see #skip(long)
     * @see #limit(long)
     */
    public ObjIterator<T> skipAndLimit(final long offset, final long count) throws IllegalArgumentException {
        Iterators.checkOffsetCount(offset, count);

        if (count == 0 || this == EMPTY) {
            return empty();
        }

        return skip(offset).limit(count);
    }

    /**
     * Returns a new {@code ObjIterator} that yields only the elements matching
     * the given predicate. This is a lazy operation; the predicate is applied
     * to elements as they are requested.
     *
     * <p>Exhaustion is latched: once {@code hasNext()} of the returned iterator has returned {@code false},
     * it stays exhausted and this iterator is not polled again, even if this iterator would later yield
     * more elements (for example a wrapped queue-backed iterator that is refilled after it ran dry).
     * This differs from {@link Iterators#filter(Iterator, Predicate)}, which asks its source
     * again on every {@code hasNext()} call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<Integer> numbers = ObjIterator.of(1, 2, 3, 4, 5, 6);
     * ObjIterator<Integer> evens = numbers.filter(n -> n % 2 == 0);
     * // Iterates over: 2, 4, 6
     * }</pre>
     *
     * @param predicate the predicate to apply to each element
     * @return a new {@code ObjIterator} yielding only the matching elements
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see Iterators#filter(Iterator, Predicate)
     */
    public ObjIterator<T> filter(final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return empty();
        }

        return filter(this, predicate);
    }

    // A static factory prevents the compiler from retaining the source in a synthetic enclosing-instance field.
    private static <T> ObjIterator<T> filter(final ObjIterator<T> source, final Predicate<? super T> predicate) {
        final class FilterIterator extends ObjIterator<T> {
            private ObjIterator<T> iter;
            private Predicate<? super T> pred;
            private Object next = N.NULL_SENTINEL;
            private boolean exhausted = false;

            FilterIterator(final ObjIterator<T> iter, final Predicate<? super T> pred) {
                this.iter = iter;
                this.pred = pred;
            }

            @Override
            public boolean hasNext() {
                if (exhausted) {
                    return false;
                }

                if (next == N.NULL_SENTINEL) {
                    while (iter.hasNext()) {
                        final T e = iter.next();

                        if (pred.test(e)) {
                            next = e;
                            return true;
                        }
                    }

                    exhausted = true;
                    iter = null;
                    pred = null;
                    return false;
                }

                return true;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            @SuppressWarnings("unchecked")
            public T next() throws NoSuchElementException {
                if (next == N.NULL_SENTINEL && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T result = (T) next;
                next = N.NULL_SENTINEL;
                return result;
            }
        }

        return new FilterIterator(source, predicate);
    }

    /**
     * Returns a new {@code ObjIterator} that transforms each element using the
     * provided mapping function. This is a lazy operation; the function is
     * applied to elements as they are requested.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> words = ObjIterator.of("hello", "world");
     * ObjIterator<Integer> lengths = words.map(String::length);
     * // Iterates over: 5, 5
     * }</pre>
     *
     * @param <U> the type of elements in the returned iterator
     * @param mapper the function to apply to each element
     * @return a new {@code ObjIterator} with transformed elements
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see Iterators#map(Iterator, Function)
     */
    public <U> ObjIterator<U> map(final Function<? super T, ? extends U> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        if (this == EMPTY) {
            return empty();
        }

        return Iterators.map(this, mapper);
    }

    /**
     * Returns a new {@code ObjIterator} containing only the distinct elements
     * of this iterator. Elements are compared using {@link Object#equals(Object)}
     * and {@link Object#hashCode()}; the first occurrence of each element is
     * retained and subsequent duplicates are skipped. This is a lazy operation;
     * seen elements are accumulated in memory during iteration and released once
     * the iterator is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "a", "c", "b");
     * ObjIterator<String> distinct = iter.distinct();
     * // Iterates over: "a", "b", "c"
     * }</pre>
     *
     * @return a new {@code ObjIterator} with distinct elements
     * @see #distinctBy(Function)
     */
    public ObjIterator<T> distinct() {
        if (this == EMPTY) {
            return empty();
        }

        return distinct(this);
    }

    private static <T> ObjIterator<T> distinct(final ObjIterator<T> source) {
        final class DistinctIterator extends ObjIterator<T> {
            private ObjIterator<T> iter;
            private Set<T> seen = new HashSet<>();
            private Object next = N.NULL_SENTINEL;
            private boolean exhausted = false;

            DistinctIterator(final ObjIterator<T> iter) {
                this.iter = iter;
            }

            @Override
            public boolean hasNext() {
                if (exhausted) {
                    return false;
                }

                if (next == N.NULL_SENTINEL) {
                    while (iter.hasNext()) {
                        final T e = iter.next();

                        if (seen.add(e)) {
                            next = e;
                            return true;
                        }
                    }

                    exhausted = true;
                    iter = null;
                    seen = null;
                    return false;
                }

                return true;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            @SuppressWarnings("unchecked")
            public T next() throws NoSuchElementException {
                if (next == N.NULL_SENTINEL && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T result = (T) next;
                next = N.NULL_SENTINEL;
                return result;
            }
        }

        return new DistinctIterator(source);
    }

    /**
     * Returns a new {@code ObjIterator} containing only the elements whose
     * extracted keys are distinct. The key for each element is produced by
     * {@code keyExtractor}; keys are compared using {@link Object#equals(Object)}
     * and {@link Object#hashCode()}. The first element with each distinct key is
     * retained. This is a lazy operation; seen keys are accumulated in memory
     * during iteration and released once the iterator is exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * record Person(String name, int age) {}
     *
     * ObjIterator<Person> people = ObjIterator.of(
     *     new Person("Alice", 30),
     *     new Person("Bob", 25),
     *     new Person("Alice", 35)
     * );
     * ObjIterator<Person> uniqueNames = people.distinctBy(Person::name);
     * // Iterates over: Person[name=Alice, age=30], Person[name=Bob, age=25]
     * }</pre>
     *
     * @param keyExtractor the function to extract the comparison key from each element
     * @return a new {@code ObjIterator} with elements distinct by the extracted key
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     * @see #distinct()
     */
    public ObjIterator<T> distinctBy(final Function<? super T, ?> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        if (this == EMPTY) {
            return empty();
        }

        return distinctBy(this, keyExtractor);
    }

    private static <T> ObjIterator<T> distinctBy(final ObjIterator<T> source, final Function<? super T, ?> keyExtractor) {
        final class DistinctByIterator extends ObjIterator<T> {
            private ObjIterator<T> iter;
            private Function<? super T, ?> extractor;
            private Set<Object> seen = new HashSet<>();
            private Object next = N.NULL_SENTINEL;
            private boolean exhausted = false;

            DistinctByIterator(final ObjIterator<T> iter, final Function<? super T, ?> extractor) {
                this.iter = iter;
                this.extractor = extractor;
            }

            @Override
            public boolean hasNext() {
                if (exhausted) {
                    return false;
                }

                if (next == N.NULL_SENTINEL) {
                    while (iter.hasNext()) {
                        final T e = iter.next();

                        if (seen.add(extractor.apply(e))) {
                            next = e;
                            return true;
                        }
                    }

                    exhausted = true;
                    iter = null;
                    extractor = null;
                    seen = null;
                    return false;
                }

                return true;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             */
            @Override
            @SuppressWarnings("unchecked")
            public T next() throws NoSuchElementException {
                if (next == N.NULL_SENTINEL && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T result = (T) next;
                next = N.NULL_SENTINEL;
                return result;
            }
        }

        return new DistinctByIterator(source, keyExtractor);
    }

    /**
     * Returns the first {@code non-null} element of this iterator wrapped in an
     * {@link u.Optional}. If no {@code non-null} element is found, an empty
     * {@code Optional} is returned. This is a terminal operation that consumes
     * elements until a {@code non-null} element is found (or the iterator is
     * exhausted), so the {@code null} elements skipped before it are discarded.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of(null, null, "found", "next");
     * u.Optional<String> first = iter.firstNonNull();   // returns Optional.of("found")
     * }</pre>
     *
     * @return an {@code Optional} containing the first {@code non-null} element,
     *         or an empty {@code Optional} if none is found
     * @deprecated This method may leave the iterator in a partially consumed state;
     *         elements consumed before the first {@code non-null} element are discarded,
     *         which can cause inconsistent results. Build the {@code non-null} view with
     *         {@link #skipNulls()} instead and pull from it, e.g.
     *         {@code ObjIterator<T> nonNulls = iter.skipNulls();} followed by
     *         {@code nonNulls.hasNext() ? u.Optional.of(nonNulls.next()) : u.Optional.empty();} -
     *         {@code skipNulls()} is lazy, so nothing is consumed until you pull.
     */
    @Deprecated
    public u.Optional<T> firstNonNull() {
        T next = null;

        while (hasNext()) {
            next = next();

            if (next != null) {
                return u.Optional.of(next);
            }
        }

        return u.Optional.empty();
    }

    /**
     * Returns a new {@code ObjIterator} that skips {@code null} elements.
     * Only {@code non-null} elements are returned by the resulting iterator.
     * This is a lazy operation.
     *
     * <p>Like {@link #filter(Predicate)}, on which it is built, exhaustion is latched: once
     * {@code hasNext()} of the returned iterator has returned {@code false}, it stays exhausted and this
     * iterator is not polled again, even if this iterator would later yield more elements. The
     * stand-alone {@link Iterators#skipNulls(Iterator)} does <b>not</b> latch - it asks its source again on
     * every {@code hasNext()} call - so the two are not interchangeable for a re-pollable source.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", null, "b", null, "c");
     * ObjIterator<String> nonNulls = iter.skipNulls();
     * // Iterates over: "a", "b", "c"
     * }</pre>
     *
     * @return a new {@code ObjIterator} that filters out {@code null} elements
     * @see #filter(Predicate)
     * @see Iterators#skipNulls(Iterator)
     */
    public ObjIterator<T> skipNulls() {
        return filter(Fn.notNull());
    }

    /**
     * Converts the remaining elements of this iterator to an {@code Object[]}.
     * This is a terminal operation that consumes all remaining elements.
     * An empty array is returned if no elements remain.
     *
     * <p><b>Note:</b> the return type is {@code Object[]} rather than {@code T[]}
     * because this iterator carries no {@code Class<T>} token at runtime to allocate
     * a typed array. Use {@link #toArray(Object[])} when a {@code T[]} of a specific
     * runtime component type is required.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("x", "y", "z");
     * Object[] array = iter.toArray();   // returns Object[]{"x", "y", "z"}
     *
     * ObjIterator<Integer> numbers = ObjIterator.of(10, 20, 30);
     * Object[] numArray = numbers.toArray();   // returns Object[]{10, 20, 30}
     * }</pre>
     *
     * @return an {@code Object[]} containing all remaining elements
     * @see #toArray(Object[])
     * @see #toList()
     */
    public Object[] toArray() {
        return toArray(N.EMPTY_OBJECT_ARRAY);
    }

    /**
     * Converts the remaining elements of this iterator to an array of the
     * specified type. If the provided array is large enough, it is used
     * directly (following the {@link java.util.Collection#toArray(Object[])}
     * contract); otherwise a new array of the same runtime type is allocated.
     * This is a terminal operation that consumes all remaining elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * String[] array = iter.toArray(new String[0]);   // returns {"a", "b", "c"}
     * }</pre>
     *
     * @param <A> the component type of the array
     * @param a the array into which the elements are stored, if it is big enough;
     *          otherwise a new array of the same runtime type is allocated
     * @return an array containing all remaining elements
     * @throws NullPointerException if {@code a} is {@code null}; rejected before consuming any elements
     * @throws ArrayStoreException if a remaining element is not assignable to the runtime component type of {@code a}
     */
    public <A> A[] toArray(final A[] a) throws NullPointerException, ArrayStoreException {
        N.requireNonNull(a, cs.a);
        return toList().toArray(a);
    }

    /**
     * Converts the remaining elements of this iterator to a {@code List}.
     * This is a terminal operation that consumes all remaining elements.
     * The returned list is a new mutable {@link ArrayList}; an empty list is
     * returned if no elements remain.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<Integer> iter = ObjIterator.of(1, 2, 3);
     * List<Integer> list = iter.toList();   // returns [1, 2, 3]
     * }</pre>
     *
     * @return a mutable {@code List} containing all remaining elements
     * @see #toArray()
     */
    public List<T> toList() {
        final List<T> list = new ArrayList<>();

        while (hasNext()) {
            list.add(next());
        }

        return list;
    }

    /**
     * Returns a {@link Stream} backed by the remaining elements of this
     * iterator. The stream consumes elements lazily from this iterator as it is
     * traversed; this iterator should not be used directly after this method is
     * called.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * long count = iter.stream()
     *     .filter(s -> s.length() > 0)
     *     .count();   // returns 3
     * }</pre>
     *
     * @return a {@code Stream} of the remaining elements
     */
    public Stream<T> stream() {
        return Stream.of(this);
    }

    /**
     * Returns a new {@code ObjIterator} where each element is paired with its
     * index, starting from {@code 0} and incrementing by one for each element.
     * This is a lazy operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * ObjIterator<Indexed<String>> indexed = iter.indexed();
     * // Iterates over: Indexed(0, "a"), Indexed(1, "b"), Indexed(2, "c")
     * }</pre>
     *
     * @return a new {@code ObjIterator} of {@link Indexed} elements
     * @see #indexed(long)
     */
    @Beta
    public ObjIterator<Indexed<T>> indexed() {
        return indexed(0);
    }

    /**
     * Returns a new {@code ObjIterator} where each element is paired with its
     * index, with the index of the first element being {@code startIndex} and
     * incrementing by one for each subsequent element. This is a lazy operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * ObjIterator<Indexed<String>> indexed = iter.indexed(10);
     * // Iterates over: Indexed(10, "a"), Indexed(11, "b"), Indexed(12, "c")
     * }</pre>
     *
     * <p>The returned iterator throws {@link ArithmeticException} from {@code next()} if another element would require an index greater than {@link Long#MAX_VALUE}.</p>
     *
     * @param startIndex the index to assign to the first element
     * @return a new {@code ObjIterator} of {@link Indexed} elements
     * @throws IllegalArgumentException if {@code startIndex} is negative.
     * @see #indexed()
     */
    @Beta
    public ObjIterator<Indexed<T>> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return empty();
        }

        final ObjIterator<T> iter = this;

        return new ObjIterator<>() {
            private long idx = startIndex;
            private boolean indexOverflow;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if this iterator has no remaining element
             * @throws ArithmeticException if an element remains after the index has reached {@link Long#MAX_VALUE}
             */
            @Override
            public Indexed<T> next() throws NoSuchElementException, ArithmeticException {
                if (indexOverflow) {
                    if (!iter.hasNext()) {
                        throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    throw new ArithmeticException("long overflow");
                }

                final T value = iter.next();
                final long currentIndex = idx;

                if (idx == Long.MAX_VALUE) {
                    indexOverflow = true;
                } else {
                    idx++;
                }

                return Indexed.of(value, currentIndex);
            }
        };
    }

    /**
     * Performs the given action for each remaining element in this iterator.
     * This is a terminal operation that consumes all remaining elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * iter.foreachRemaining(System.out::println);
     * // Prints:
     * // a
     * // b
     * // c
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw
     * @param action the action to perform for each remaining element
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     * @see #foreachIndexed(Throwables.IntObjConsumer)
     */
    public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
        N.checkArgNotNull(action, cs.action);

        while (hasNext()) {
            action.accept(next());
        }
    }

    /**
     * Performs the given action for each remaining element, providing both the element
     * and its index to the action. The index starts from 0.
     * This is a terminal operation that consumes all remaining elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * iter.foreachIndexed((index, value) ->
     *     System.out.println(index + ": " + value));
     * // Prints:
     * // 0: a
     * // 1: b
     * // 2: c
     * }</pre>
     *
     * @param <E> the type of exception that the action may throw
     * @param action the action to perform for each element and its index
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws IllegalStateException if a remaining element would require an index greater than
     *         {@link Integer#MAX_VALUE}
     * @throws E if the action throws an exception
     * @see #foreachRemaining(Throwables.Consumer)
     */
    public <E extends Exception> void foreachIndexed(final Throwables.IntObjConsumer<? super T, E> action)
            throws IllegalArgumentException, IllegalStateException, E {
        N.checkArgNotNull(action, cs.action);

        int idx = 0;

        while (hasNext()) {
            if (idx < 0) {
                throw new IllegalStateException("Index overflow: iterator has more than Integer.MAX_VALUE elements");
            }

            action.accept(idx, next());

            idx++;
        }
    }
}
