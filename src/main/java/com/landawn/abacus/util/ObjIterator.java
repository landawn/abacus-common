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
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.util.stream.Stream;

/**
 * An iterator over objects with lazy transformations and operations for collecting
 * the remaining elements. Use {@link #map(Function)} to transform elements and
 * {@link #indexed()} to pair them with their indices.
 *
 * <p>The cursor is mutable. Traversal is not thread-safe unless an implementation says otherwise.
 * Lazy views such as {@link #skip(long)}, {@link #limit(long)}, and {@link #filter(Predicate)}
 * share this iterator's cursor. Traversing a view also advances its source.</p>
 *
 * <p>The factory methods in this class return iterators whose {@link #remove()} method throws
 * {@link UnsupportedOperationException}. Subclasses can override {@code remove()}.
 * Use {@link #of(Iterator)} for a read-only view of an arbitrary iterator.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * ObjIterator<String> iter = ObjIterator.of("a", "bee", "cat");
 * List<Integer> lengths = iter.filter(s -> s.length() > 1).map(String::length).toList();   // [3, 3]
 * iter.hasNext();   // false
 * }</pre>
 *
 * @param <T> the type of elements returned by this iterator
 * @see ObjListIterator
 * @see Iterators
 * @see Enumerations
 * @see Throwables.Iterator
 */
@SuppressWarnings("java:S6548")
public abstract class ObjIterator<T> extends ImmutableIterator<T> {

    /**
     * Constructs an {@code ObjIterator} for use by subclasses.
     */
    protected ObjIterator() {
    }

    // A batch from one of these sources can both invoke a user callback and deliver several
    // values. A limit must reserve the full request while this call is in flight. This also
    // applies to wrappers that delegate to a source with this behavior.
    abstract static class Batched<T> extends ObjIterator<T> {
        @Override
        abstract long advanceBatch(long limit);

        // A nonpositive subtotal lets the stream count exclude a prefix before a compact
        // source computes a total too large for a long. A negative result carries to the next input.
        // A negative cap requests an exact count. A finite cap still consumes the whole input.
        long countFrom(final long subtotal, final long cap) {
            final long total = subtotal + count();
            return cap < 0 ? total : Math.min(cap, total);
        }
    }

    // A count can follow transparent adapters in a loop. A supplier may hand back a view
    // leading to itself, so check for a cycle without probing a second cursor or opening it twice.
    abstract static class CountView<T> extends Batched<T> {
        abstract Iterator<?> countInput();

        final Iterator<?> resolveCountInput() {
            Iterator<?> input = this;
            Iterator<?> checkpoint = this;
            int steps = 0;
            while (input instanceof CountView<?> view) {
                input = view.countInput();
                checkSelection(input == checkpoint);
                // Checkpoint at powers of two to detect indirect cycles in constant space.
                steps++;
                if ((steps & (steps - 1)) == 0) {
                    checkpoint = input;
                }
            }
            return input;
        }

        @Override
        public final long count() {
            return Iterators.count(resolveCountInput());
        }
    }

    private static final ObjIterator<?> EMPTY = new ObjIterator<>() {
        @Override
        long fixedBatchSize() {
            return 0;
        }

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
     * Returns the shared empty iterator.
     * {@link #hasNext()} always returns {@code false}, and {@link #next()} always
     * throws {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.empty();
     * iter.hasNext();   // false
     * }</pre>
     *
     * @param <T> the element type
     * @return the empty {@code ObjIterator}
     */
    @SuppressWarnings("unchecked")
    public static <T> ObjIterator<T> empty() {
        return (ObjIterator<T>) EMPTY;
    }

    /**
     * Returns an iterator over a single element, which may be {@code null}.
     * The cursor starts before the element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> single = ObjIterator.just("Hello");
     * single.next();     // returns "Hello"
     * single.hasNext();  // returns false
     * }</pre>
     *
     * @param <T> the element type
     * @param value the single element
     * @return an iterator over {@code value}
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
            long fixedBatchSize() {
                return done ? 0 : 1;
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
     * Returns an iterator over the array in index order.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     *
     * <p>Passing {@code (String) null} supplies one {@code null} element.
     * Passing {@code (String[]) null} gives an empty iterator.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] values = {"a", "b", "c"};
     * ObjIterator<String> iter = ObjIterator.of(values);
     * iter.count();   // 3
     * }</pre>
     *
     * @param <T> the element type
     * @param a the source array, which may be {@code null}
     * @return an iterator over the array, or an empty iterator if {@code a} is {@code null} or empty
     */
    @SafeVarargs
    public static <T> ObjIterator<T> of(final T... a) {
        return N.isEmpty(a) ? empty() : of(a, 0, a.length);
    }

    /**
     * Returns an iterator over the array from {@code fromIndex} inclusive to {@code toIndex} exclusive.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     * A {@code null} array has length zero for range checks.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] values = {"a", "b", "c"};
     * ObjIterator<String> iter = ObjIterator.of(values, 1, 3);
     * iter.next();   // "b"
     * }</pre>
     *
     * @param <T> the element type
     * @param a the source array, which may be {@code null}
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return an iterator over the range, or an empty iterator if the range is empty
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code fromIndex > toIndex},
     *         or {@code toIndex} exceeds the array length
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
            long fixedBatchSize() {
                return toIndex - cursor;
            }

            @Override
            long advanceBatch(final long limit) {
                final int skipped = (int) Math.min(limit, toIndex - cursor);
                cursor += skipped;

                if (cursor == toIndex) {
                    arr = null;
                }

                return skipped;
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
            public ImmutableList<T> toImmutableList() {
                // This final iterator's toList() copies the array and retains no reference to the result.
                return hasNext() ? ImmutableList.create(toList(), false, true) : ImmutableList.empty();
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
     * Returns a read-only view of the supplied {@link Iterator} at its current position.
     * The view shares the source cursor. Advancing either iterator advances both.
     * The view disables {@link #remove()} even if the source is a mutable {@code ObjIterator}.
     *
     * <p>The view delegates {@link #next()} to the source and propagates its
     * exceptions unchanged. Structural changes to the backing collection may cause
     * {@link java.util.ConcurrentModificationException}. Check {@link #hasNext()}
     * before reading.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> source = List.of("a", "b", "c").iterator();
     * ObjIterator<String> view = ObjIterator.of(source);
     * view.next();     // "a"
     * source.next();   // "b"
     * }</pre>
     *
     * @param <T> the element type
     * @param iterator the iterator to wrap, which may be {@code null}
     * @return a read-only view, or an empty iterator if {@code iterator} is {@code null}
     * @see #empty()
     */
    public static <T> ObjIterator<T> of(final Iterator<? extends T> iterator) {
        if (iterator == null) {
            return empty();
        }

        // Wrapping must always hide a source's remove(), but a chain of these private
        // read-only views shares a single cursor and must not add a stack frame per view.
        return new IteratorView<>(iterator instanceof IteratorView<? extends T> view ? view.source : iterator);
    }

    // A factory or a read-only view may hide a nested concatenation. Expose only that
    // library cursor so the outer concat can traverse it without another call frame.
    static <T> Iterator<? extends T> inputForConcat(final Iterator<? extends T> iterator, final ObjIterator<T> owner) {
        Iterator<? extends T> input = iterator instanceof IteratorView<? extends T> view ? view.source : iterator;
        if (input instanceof DeferredIterator<? extends T> deferred) {
            final Iterator<? extends T> source = deferred.source();
            input = source instanceof IteratorView<? extends T> view ? view.source : source;
        }
        if (input instanceof Skip && DeferredSource.closesCycle(input, owner)) {
            return owner; // Use the same rejection and cleanup as a direct self-reference.
        }
        return input instanceof Iterators.Concatenated<?> ? input : iterator;
    }

    static final class IteratorView<T> extends CountView<T> implements ReadOnlyView {
        private final Iterator<? extends T> source;

        IteratorView(final Iterator<? extends T> source) {
            this.source = source;
        }

        @Override
        public boolean hasNext() {
            return source.hasNext();
        }

        @Override
        public T next() {
            // Delegate exhaustion to the wrapped source, including its exception message.
            return source.next();
        }

        @Override
        public Iterator<? extends T> input() {
            return source;
        }

        @Override
        long fixedBatchSize() {
            return source instanceof ImmutableIterator<?> cursor ? cursor.fixedBatchSize() : -1;
        }

        @Override
        long repeatedPrefixSize() {
            return Iterators.repeatedPrefixSize(source);
        }

        @Override
        long bufferedSize() {
            return source instanceof ImmutableIterator<?> cursor ? cursor.bufferedSize() : -1;
        }

        @Override
        long skipBuffered(final long limit) {
            return InternalUtil.skipBuffered(source, limit);
        }

        @Override
        long advanceBatch(final long limit) {
            return Iterators.advanceBatch(source, limit);
        }

        @Override
        Iterator<?> countInput() {
            return source;
        }
    }

    /**
     * Returns an iterator over the supplied {@link Collection}.
     * For a list created by {@link java.util.Collections#nCopies(int, Object)}, skipping
     * and counting can use the repetition count without reading each element.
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
     * @param <T> the element type
     * @param iterable the source collection, which may be {@code null}
     * @return an iterator over the elements, or an empty iterator if {@code iterable} is {@code null}
     * @see #of(Iterable)
     */
    public static <T> ObjIterator<T> of(final Collection<? extends T> iterable) {
        return of((Iterable<? extends T>) iterable);
    }

    /**
     * Returns an iterator over the supplied {@link Iterable}.
     * For a list created by {@link java.util.Collections#nCopies(int, Object)}, skipping
     * and counting can use the repetition count without reading each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterable<String> iterable = Arrays.asList("a", "b", "c");
     * ObjIterator<String> iter = ObjIterator.of(iterable);
     * iter.toList();   // returns ["a", "b", "c"]
     * }</pre>
     *
     * @param <T> the element type
     * @param iterable the source iterable, which may be {@code null}
     * @return an iterator over the elements, or an empty iterator if {@code iterable} is {@code null}
     * @see #of(Collection)
     */
    public static <T> ObjIterator<T> of(final Iterable<? extends T> iterable) {
        if (iterable == null) {
            return empty();
        }

        if (iterable instanceof List<? extends T> values && N.isCopiesList(values)) {
            return values.isEmpty() ? empty() : Iterators.repeat(values.getFirst(), values.size());
        }

        return of(iterable.iterator());
    }

    /**
     * Defers creation of the source iterator until the first traversal, such as
     * {@link #hasNext()}, {@link #next()}, or {@link #count()}. The supplier is called at most once.
     * A {@code null} result gives an empty iterator. Primitive iterators such as
     * {@link IntIterator#defer(Supplier)} reject a {@code null} result.
     *
     * <p>Recursive access during initialization fails with {@link IllegalStateException},
     * even if the supplier catches the exception. Later traversals rethrow the original
     * initialization failure, including a checked exception or error. Only initialization
     * is thread-safe.</p>
     *
     * <p>Chains of deferred iterators are resolved iteratively. A cycle through these
     * iterators or their {@link #of(Iterator)} views throws {@link IllegalStateException}. Cycles through arbitrary
     * user iterators are unsupported.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> lazy = ObjIterator.defer(() -> {
     *     System.out.println("Creating iterator");
     *     return Arrays.asList("a", "b", "c").iterator();
     * });
     * String first = lazy.next();   // Prints "Creating iterator" and returns "a".
     * }</pre>
     *
     * @param <T> the element type
     * @param iteratorSupplier the supplier of the source iterator
     * @return a lazily initialized {@code ObjIterator}
     * @throws IllegalArgumentException if {@code iteratorSupplier} is {@code null}
     */
    public static <T> ObjIterator<T> defer(final Supplier<? extends Iterator<? extends T>> iteratorSupplier) throws IllegalArgumentException {
        N.checkArgNotNull(iteratorSupplier, cs.iteratorSupplier);

        return new DeferredIterator<>(iteratorSupplier);
    }

    private static final class DeferredIterator<T> extends CountView<T> implements Forwarding {
        private final DeferredSource<Iterator<? extends T>> deferred;

        DeferredIterator(final Supplier<? extends Iterator<? extends T>> supplier) {
            deferred = new DeferredSource<>(supplier, ObjIterator.empty());
        }

        @Override
        DeferredSource<?> deferredSource() {
            return deferred;
        }

        @Override
        public Iterator<?> input() {
            return deferred.peek();
        }

        @Override
        public Iterator<?> prepareInput() {
            return source();
        }

        private Iterator<? extends T> source() {
            return deferred.resolve(this);
        }

        @Override
        public boolean hasNext() {
            return source().hasNext();
        }

        @Override
        public T next() {
            return source().next();
        }

        @Override
        public Object[] toArray() {
            return source() instanceof ObjIterator<?> iterator ? iterator.toArray() : super.toArray();
        }

        @Override
        public <A> A[] toArray(final A[] a) throws NullPointerException, ArrayStoreException {
            N.requireNonNull(a, cs.a);
            return source() instanceof ObjIterator<?> iterator ? iterator.toArray(a) : super.toArray(a);
        }

        @Override
        @SuppressWarnings("unchecked")
        public List<T> toList() {
            return source() instanceof ObjIterator<?> iterator ? (List<T>) iterator.toList() : super.toList();
        }

        @Override
        Iterator<?> countInput() {
            return source();
        }

        @Override
        long advanceBatch(final long limit) {
            return Iterators.advanceBatch(source(), limit);
        }
    }

    /**
     * Returns an infinite iterator that calls {@code supplier} for each element.
     * {@link #hasNext()} always returns {@code true}. Use {@link #limit(long)} before
     * an operation such as {@link #toList()} that consumes all remaining elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.generate(() -> "x");
     * iter.limit(3).toList();   // [x, x, x]
     * }</pre>
     *
     * @param <T> the element type
     * @param supplier the supplier of each element
     * @return an infinite {@code ObjIterator}
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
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
     * Returns an iterator that generates elements while {@code hasNext} returns {@code true}.
     * The iterator caches a positive result until {@link #next()} produces an element.
     * A negative result permanently exhausts the iterator.
     *
     * <p>If {@code supplier} throws, the next read retries it without repeating the
     * availability test. Retry only if the supplier can safely run again. If it advanced
     * its own source before failing, a loop that ignores the failure may never terminate.
     * The corresponding {@link BiIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer) BiIterator}
     * and {@link TriIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer) TriIterator}
     * generators repeat the test after a failed output callback.</p>
     *
     * <p>Reading the iterator from its availability test throws {@link IllegalStateException}.
     * The element supplier may call {@link #hasNext()} but a recursive read of the element
     * throws {@code IllegalStateException}.</p>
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
     * @param <T> the element type
     * @param hasNext the condition for generating another element
     * @param supplier the supplier of each element
     * @return an iterator that generates elements on demand
     * @throws IllegalArgumentException if {@code hasNext} or {@code supplier} is {@code null}
     */
    public static <T> ObjIterator<T> generate(final BooleanSupplier hasNext, final Supplier<? extends T> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        // Named local class with explicit constructor parameters avoids synthetic val$ capture fields, allowing cleared fields to be GC'd.
        final class ConditionalGeneratorIterator extends ConditionalIterator<T> {
            private BooleanSupplier hasNextSupplier;
            private Supplier<? extends T> valueSupplier;

            ConditionalGeneratorIterator(final BooleanSupplier hasNextSupplier, final Supplier<? extends T> valueSupplier) {
                this.hasNextSupplier = hasNextSupplier;
                this.valueSupplier = valueSupplier;
            }

            @Override
            boolean poll() {
                if (hasNextSupplier.getAsBoolean()) {
                    return true;
                }

                hasNextSupplier = null;
                valueSupplier = null;
                return false;
            }

            @Override
            T produce() {
                return valueSupplier.get();
            }
        }

        return new ConditionalGeneratorIterator(hasNext, supplier);
    }

    /**
     * Returns an iterator that passes {@code init} to both the availability test and the
     * element supplier. The supplier can update that state for the next test.
     * The iterator caches a positive result until {@link #next()} produces an element.
     * A negative result permanently exhausts the iterator.
     *
     * <p>If {@code supplier} throws, the next read retries it without repeating the
     * availability test. Retry only if the supplier can safely run again. If it advanced
     * its own source before failing, a loop that ignores the failure may never terminate.
     * The corresponding {@link BiIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer) BiIterator}
     * and {@link TriIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer) TriIterator}
     * generators repeat the test after a failed output callback.</p>
     *
     * <p>Reading the iterator from its availability test throws {@link IllegalStateException}.
     * The element supplier may call {@link #hasNext()} but a recursive read of the element
     * throws {@code IllegalStateException}.</p>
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
     * @param <T> the element type
     * @param <U> the state type
     * @param init the state passed to both callbacks, which may be {@code null}
     * @param hasNext the condition for generating another element
     * @param supplier the supplier of each element
     * @return an iterator that generates elements on demand
     * @throws IllegalArgumentException if {@code hasNext} or {@code supplier} is {@code null}
     */
    public static <T, U> ObjIterator<T> generate(final U init, final Predicate<? super U> hasNext, final Function<? super U, ? extends T> supplier)
            throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        final class StatefulGeneratorIterator extends ConditionalIterator<T> {
            private U state;
            private Predicate<? super U> hasNextPredicate;
            private Function<? super U, ? extends T> valueSupplier;

            StatefulGeneratorIterator(final U state, final Predicate<? super U> hasNextPredicate, final Function<? super U, ? extends T> valueSupplier) {
                this.state = state;
                this.hasNextPredicate = hasNextPredicate;
                this.valueSupplier = valueSupplier;
            }

            @Override
            boolean poll() {
                if (hasNextPredicate.test(state)) {
                    return true;
                }

                state = null;
                hasNextPredicate = null;
                valueSupplier = null;
                return false;
            }

            @Override
            T produce() {
                return valueSupplier.apply(state);
            }
        }

        return new StatefulGeneratorIterator(init, hasNext, supplier);
    }

    /**
     * Returns an iterator that passes {@code init} and the previous element to both the
     * availability test and the element supplier. The previous element is {@code null}
     * before the first element and after a generated {@code null} element.
     * The iterator caches a positive result until {@link #next()} produces an element.
     * A negative result permanently exhausts the iterator.
     *
     * <p>If {@code supplier} throws, the next read retries it without repeating the
     * availability test. Retry only if the supplier can safely run again. If it advanced
     * its own source before failing, a loop that ignores the failure may never terminate.
     * The corresponding {@link BiIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer) BiIterator}
     * and {@link TriIterator#generate(java.util.function.BooleanSupplier, java.util.function.Consumer) TriIterator}
     * generators repeat the test after a failed output callback.</p>
     *
     * <p>Reading the iterator from its availability test throws {@link IllegalStateException}.
     * The element supplier may call {@link #hasNext()} but a recursive read of the element
     * throws {@code IllegalStateException}.</p>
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
     * @param <T> the element type
     * @param <U> the state type
     * @param init the state passed to both callbacks, which may be {@code null}
     * @param hasNext the condition for generating another element
     * @param supplier the supplier of each element
     * @return an iterator that generates elements on demand
     * @throws IllegalArgumentException if {@code hasNext} or {@code supplier} is {@code null}
     */
    public static <T, U> ObjIterator<T> generate(final U init, final BiPredicate<? super U, ? super T> hasNext,
            final BiFunction<? super U, ? super T, ? extends T> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(supplier, cs.supplier);

        final class BiStatefulGeneratorIterator extends ConditionalIterator<T> {
            private U state;
            private BiPredicate<? super U, ? super T> hasNextPredicate;
            private BiFunction<? super U, ? super T, ? extends T> valueSupplier;
            private T prev;

            BiStatefulGeneratorIterator(final U state, final BiPredicate<? super U, ? super T> hasNextPredicate,
                    final BiFunction<? super U, ? super T, ? extends T> valueSupplier) {
                this.state = state;
                this.hasNextPredicate = hasNextPredicate;
                this.valueSupplier = valueSupplier;
            }

            @Override
            boolean poll() {
                if (hasNextPredicate.test(state, prev)) {
                    return true;
                }

                state = null;
                hasNextPredicate = null;
                valueSupplier = null;
                prev = null;
                return false;
            }

            @Override
            T produce() {
                prev = valueSupplier.apply(state, prev);
                return prev;
            }
        }

        return new BiStatefulGeneratorIterator(init, hasNext, supplier);
    }

    private abstract static class ConditionalIterator<T> extends ObjIterator<T> {
        private boolean ready;
        private boolean active;
        private boolean exhausted;

        abstract boolean poll();

        abstract T produce();

        @Override
        public final boolean hasNext() {
            if (ready || exhausted) {
                return ready;
            }

            checkSelection(active);
            active = true;
            try {
                ready = poll();
                exhausted = !ready;
                return ready;
            } finally {
                active = false;
            }
        }

        @Override
        public final T next() throws NoSuchElementException {
            if (!ready && !hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            // Preserve the approval if the value supplier fails and the caller retries.
            checkSelection(active);
            active = true;
            try {
                final T value = produce();
                ready = false;
                return value;
            } finally {
                active = false;
            }
        }
    }

    /**
     * Returns a lazy view that skips up to {@code n} remaining elements.
     * The skip starts on the first traversal of the view, including a call to {@link #hasNext()}.
     * If fewer than {@code n} elements remain, the skip consumes them all.
     *
     * <p>If a source read fails, the next traversal resumes the unfinished skip. Completed
     * skips and any side effects of the failed read are preserved. Traversing the view
     * recursively during the skip throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<Integer> iter = ObjIterator.of(1, 2, 3, 4, 5);
     * ObjIterator<Integer> skipped = iter.skip(2);
     * // Iterates over: 3, 4, 5
     * }</pre>
     *
     * @param n the number of elements to skip
     * @return this iterator if {@code n == 0} or this iterator is {@link #empty()}, otherwise a view
     *         that skips the requested elements
     * @throws IllegalArgumentException if {@code n} is negative
     * @see #limit(long)
     */
    public ObjIterator<T> skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        return Iterators.skip(this, n);
    }

    /**
     * Returns a lazy view of at most the next {@code count} elements.
     * If fewer elements remain, the view yields all of them.
     * A limit of zero returns an empty iterator without reading the source.
     *
     * <p>Each read reserves a position before calling the source. A bulk read may reserve
     * a whole batch. Unused positions become available again even if the read fails.
     * A delivered element counts toward the limit even if a downstream action or mapper
     * throws. Derived views share the remaining allowance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c", "d", "e");
     * ObjIterator<String> limited = iter.limit(3);
     * // Iterates over: "a", "b", "c"
     * }</pre>
     *
     * @param count the maximum number of elements to return
     * @return a view of at most {@code count} elements, or an empty iterator if {@code count == 0}
     * @throws IllegalArgumentException if {@code count} is negative
     * @see #skip(long)
     */
    public ObjIterator<T> limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        if (count == 0 || this == EMPTY) {
            return ObjIterator.empty();
        }

        return new Iterators.LimitedIterator<>(this, 0, count);
    }

    /**
     * Returns a lazy view that skips up to {@code offset} remaining elements and then
     * yields at most {@code count} elements. This is equivalent to {@code skip(offset).limit(count)}.
     * A count of zero returns an empty iterator without reading the source.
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
     * @return a view of the requested range
     * @throws IllegalArgumentException if {@code offset} or {@code count} is negative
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
     * Returns a lazy view of the remaining elements that satisfy {@code predicate}.
     * Calling {@link #hasNext()} on the view can advance the source and buffer the next match.
     * If the predicate throws, the element being tested has already been consumed.
     *
     * <p>Once the view reports no more elements, it stays exhausted even if the source
     * later has more elements. {@link Iterators#filter(Iterator, Predicate)} checks the source
     * again on subsequent calls.</p>
     *
     * <p>Chained filters test each candidate in order. Each view buffers its own match,
     * and the traversal stack stays bounded even for long chains. Reading the view
     * recursively during selection throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<Integer> numbers = ObjIterator.of(1, 2, 3, 4, 5, 6);
     * ObjIterator<Integer> evens = numbers.filter(n -> n % 2 == 0);
     * // Iterates over: 2, 4, 6
     * }</pre>
     *
     * @param predicate the condition to test for each element
     * @return a view of the matching elements
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see Iterators#filter(Iterator, Predicate)
     */
    public ObjIterator<T> filter(final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (this == EMPTY) {
            return empty();
        }

        return new Iterators.FilteredIterator<>(this, predicate, true);
    }

    /**
     * Returns a lazy view that applies {@code mapper} to each remaining element.
     * The view and this iterator share a cursor and any limit on this iterator.
     * If the mapper throws, the element passed to it has already been consumed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> words = ObjIterator.of("hello", "world");
     * ObjIterator<Integer> lengths = words.map(String::length);
     * // Iterates over: 5, 5
     * }</pre>
     *
     * @param <U> the result type
     * @param mapper the function to apply to each element
     * @return an {@link ObjIterator} of the mapped results
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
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
     * Returns a lazy view that keeps the first occurrence of each distinct element.
     * Elements are compared using
     * {@link Object#equals(Object)} and {@link Object#hashCode()}. The view retains
     * the elements it has seen until it detects exhaustion.
     *
     * <p>Reading the view recursively during selection throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "a", "c", "b");
     * ObjIterator<String> distinct = iter.distinct();
     * // Iterates over: "a", "b", "c"
     * }</pre>
     *
     * @return a view of the distinct elements in iteration order
     * @see #distinctBy(Function)
     */
    public ObjIterator<T> distinct() {
        if (this == EMPTY) {
            return empty();
        }

        return new Iterators.DistinctIterator<>(this, null, true);
    }

    /**
     * Returns a lazy view that keeps the first element for each distinct key.
     * The view uses {@code keyExtractor} to compute each key. Keys are compared using
     * {@link Object#equals(Object)} and {@link Object#hashCode()}. The view retains
     * the keys it has seen until it detects exhaustion.
     *
     * <p>Reading the view recursively during selection throws {@link IllegalStateException}.</p>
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
     * @param keyExtractor the function to extract the comparison key
     * @return a view of the first element for each key in iteration order
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}
     * @see #distinct()
     */
    public ObjIterator<T> distinctBy(final Function<? super T, ?> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        if (this == EMPTY) {
            return empty();
        }

        return new Iterators.DistinctIterator<>(this, keyExtractor, true);
    }

    /**
     * Consumes elements through the first non-null element and returns it in an
     * {@link u.Optional}. Any later elements remain available.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of(null, null, "found", "next");
     * u.Optional<String> first = iter.firstNonNull();   // contains "found"
     * iter.next();   // "next"
     * }</pre>
     *
     * @return the first non-null element, or an empty optional if none remain
     * @deprecated This method can leave the iterator partially consumed.
     *         Use {@link #skipNulls()} to create a lazy view of the non-null elements.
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
     * Returns a lazy view of the remaining non-null elements. Counting or advancing the
     * view can skip a run of repeated values in one step. Counting more than
     * {@link Long#MAX_VALUE} non-null elements throws {@link ArithmeticException}.
     *
     * <p>Like {@link #filter(Predicate)}, this view stays exhausted once {@code hasNext()}
     * returns {@code false}. {@link Iterators#skipNulls(Iterator)} checks the source again
     * on subsequent calls.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", null, "b", null, "c");
     * ObjIterator<String> nonNulls = iter.skipNulls();
     * // Iterates over: "a", "b", "c"
     * }</pre>
     *
     * @return a view of the non-null elements
     * @see #filter(Predicate)
     * @see Iterators#skipNulls(Iterator)
     */
    public ObjIterator<T> skipNulls() {
        return new Iterators.NonNullIterator<>(this, true);
    }

    /**
     * Consumes the remaining elements and returns them in iteration order
     * as an {@code Object[]}. Use {@link #toArray(Object[])} to specify the runtime array type.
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
     * @return an array of the remaining elements, or an empty array if none remain
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported array length
     * @see #toList()
     */
    public Object[] toArray() {
        return toArray(N.EMPTY_OBJECT_ARRAY);
    }

    /**
     * Consumes the remaining elements and stores them in iteration order.
     * If {@code a} is large enough, the method reuses it and sets the first unused
     * position to {@code null} if one exists. Otherwise, it allocates an array of the
     * same runtime type as {@code a}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * String[] array = iter.toArray(new String[0]);   // returns {"a", "b", "c"}
     * }</pre>
     *
     * @param <A> the array component type
     * @param a the destination array
     * @return {@code a} if it fits all remaining elements, otherwise a new array
     * @throws NullPointerException if {@code a} is {@code null}, before consuming any elements
     * @throws ArrayStoreException if a remaining element cannot be stored in the runtime component type of {@code a}
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported array length
     * @see #toArray()
     */
    public <A> A[] toArray(final A[] a) throws NullPointerException, ArrayStoreException {
        N.requireNonNull(a, cs.a);
        return toList().toArray(a);
    }

    /**
     * Consumes the remaining elements and collects them into a mutable {@link List}
     * in iteration order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<Integer> iter = ObjIterator.of(1, 2, 3);
     * List<Integer> list = iter.toList();   // returns [1, 2, 3]
     * }</pre>
     *
     * @return a mutable list of the remaining elements, or an empty list if none remain
     * @throws ArithmeticException if a known result or repeated run exceeds the maximum supported array length
     * @see #toArray()
     */
    public List<T> toList() {
        return N.toList(this);
    }

    /**
     * Returns a {@link Stream} over the remaining elements.
     *
     * <p>The stream shares this iterator's cursor and reads elements as needed.
     * A short-circuiting operation may leave elements unconsumed. Avoid using this
     * iterator independently while traversing the stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * long count = iter.stream()
     *     .filter(s -> s.length() > 0)
     *     .count();   // returns 3
     * }</pre>
     *
     * @return a stream backed by this iterator
     */
    public Stream<T> stream() {
        return Stream.of(this);
    }

    /**
     * Returns a lazy view that pairs each remaining element with a zero-based index.
     * Equivalent to {@link #indexed(long) indexed(0)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * ObjIterator<Indexed<String>> indexed = iter.indexed();
     * // Iterates over: Indexed(0, "a"), Indexed(1, "b"), Indexed(2, "c")
     * }</pre>
     *
     * @return an {@link ObjIterator} of {@link Indexed} values starting at index zero
     * @see #indexed(long)
     */
    @Beta
    public ObjIterator<Indexed<T>> indexed() {
        return indexed(0);
    }

    /**
     * Returns a lazy view that pairs each remaining element with its index.
     * The first index is {@code startIndex}. Each subsequent index increases by one.
     *
     * <p>Skipping and counting advance the index without creating discarded pairs.
     * Traversal throws {@link ArithmeticException} if another element would require
     * an index greater than {@link Long#MAX_VALUE}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = ObjIterator.of("a", "b", "c");
     * ObjIterator<Indexed<String>> indexed = iter.indexed(10);
     * // Iterates over: Indexed(10, "a"), Indexed(11, "b"), Indexed(12, "c")
     * }</pre>
     *
     * @param startIndex the index of the first remaining element
     * @return an {@link ObjIterator} of {@link Indexed} values starting at {@code startIndex}
     * @throws IllegalArgumentException if {@code startIndex} is negative
     * @see #indexed()
     */
    @Beta
    public ObjIterator<Indexed<T>> indexed(final long startIndex) throws IllegalArgumentException {
        N.checkArgNotNegative(startIndex, cs.startIndex);

        if (this == EMPTY) {
            return empty();
        }

        return new Iterators.IndexedIterator<>(this, startIndex) {
            @Override
            Indexed<T> readIndexed() {
                return Indexed.of(source.next(), claimIndex());
            }
        };
    }

    /**
     * Applies {@code action} to each remaining element.
     * Traversal stops when the iterator is exhausted or the action throws. If the action
     * throws, the element passed to it has already been consumed.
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
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each remaining element
     * @throws IllegalArgumentException if {@code action} is {@code null}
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
     * Applies {@code action} to the index and value of each remaining element.
     * The first remaining element has index zero, even if earlier elements have been consumed.
     * Traversal stops when the iterator is exhausted or the action throws.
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
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each index and value
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws IllegalStateException if a remaining element would require an index greater than {@link Integer#MAX_VALUE}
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
