/*
 * Copyright (c) 2024, Haiyang Li.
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
import java.util.Collections;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;

import com.landawn.abacus.util.stream.Stream;

/**
 * A bidirectional {@link ListIterator} with lazy {@link #skip(long)} and {@link #limit(long)} views.
 * Use {@link #nextIndex()} and {@link #previousIndex()} to inspect the cursor position.
 *
 * <p>These views share the source cursor. Moving backward can revisit skipped elements
 * and restore the forward allowance of a limited view. Operations such as {@link #toList()},
 * {@link #count()}, and {@link #stream()} traverse in the forward direction.</p>
 *
 * <p>The cursor is mutable. Traversal is not thread-safe unless an implementation says otherwise.
 * Use {@link #of(ListIterator)} for a read-only view. The factory methods disable {@link #remove()},
 * {@link #set(Object)}, and {@link #add(Object)}. Subclasses can override these methods.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a list iterator
 * List<String> list = Arrays.asList("a", "b", "c", "d");
 * ObjListIterator<String> iter = ObjListIterator.of(list);
 *
 * // Bidirectional iteration
 * iter.next();      // returns "a"
 * iter.next();      // returns "b"
 * iter.previous();  // returns "b"
 * iter.previous();  // returns "a"
 *
 * // Skip and limit
 * ObjListIterator<String> sliced = ObjListIterator.of(list).skip(1).limit(2);
 * // Iterates over: "b", "c"
 * }</pre>
 *
 * @param <T> the type of elements returned by this iterator
 * @see ListIterator
 * @see ObjIterator
 * @see ImmutableListIterator
 * @see Iterators
 * @see Enumerations
 */
@SuppressWarnings("java:S6548")
public abstract class ObjListIterator<T> extends ImmutableIterator<T> implements ListIterator<T> {

    /**
     * Constructs an {@code ObjListIterator} for use by subclasses.
     */
    protected ObjListIterator() {
    }

    /**
     * Always throws {@link UnsupportedOperationException}.
     *
     * @param e the element that would replace the last element returned
     * @throws UnsupportedOperationException always
     * @deprecated This iterator does not support element replacement.
     */
    @Deprecated
    @Override
    public void set(final T e) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    /**
     * Always throws {@link UnsupportedOperationException}.
     *
     * @param e the element that would be inserted
     * @throws UnsupportedOperationException always
     * @deprecated This iterator does not support element insertion.
     */
    @Deprecated
    @Override
    public void add(final T e) throws UnsupportedOperationException {
        throw new UnsupportedOperationException();
    }

    private static final ObjListIterator<?> EMPTY = new ObjListIterator<>() {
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
        public boolean hasPrevious() {
            return false;
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if there is no element before the current cursor
         */
        @Override
        public Object previous() throws NoSuchElementException {
            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
        }

        @Override
        public int nextIndex() {
            return 0;
        }

        @Override
        public int previousIndex() {
            return -1;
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
     * {@link #hasNext()} and {@link #hasPrevious()} always return {@code false}.
     * Both {@link #next()} and {@link #previous()} throw {@link NoSuchElementException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjListIterator<String> iter = ObjListIterator.empty();
     * iter.hasNext();   // false
     * iter.hasPrevious();   // false
     * }</pre>
     *
     * @param <T> the element type
     * @return the empty {@code ObjListIterator}
     */
    @SuppressWarnings("unchecked")
    public static <T> ObjListIterator<T> empty() {
        return (ObjListIterator<T>) EMPTY;
    }

    /**
     * Returns an iterator over a single element, which may be {@code null}.
     * The cursor starts before the element. Moving backward can revisit it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjListIterator<String> single = ObjListIterator.just("Hello");
     * single.hasNext();      // returns true
     * single.hasPrevious();  // returns false
     * single.next();         // returns "Hello"
     * single.hasPrevious();  // returns true
     * single.hasNext();      // returns false
     * }</pre>
     *
     * @param <T> the element type
     * @param value the single element
     * @return an iterator over {@code value}
     */
    public static <T> ObjListIterator<T> just(final T value) {
        return indexed(null, value, 0, 1);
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
     * ObjListIterator<String> iter = ObjListIterator.of(values);
     * iter.count();   // 3
     * }</pre>
     *
     * @param <T> the element type
     * @param a the source array, which may be {@code null}
     * @return an iterator over the array, or an empty iterator if {@code a} is {@code null} or empty
     */
    @SafeVarargs
    public static <T> ObjListIterator<T> of(final T... a) {
        return N.isEmpty(a) ? empty() : of(a, 0, a.length);
    }

    /**
     * Returns an iterator over the array from {@code fromIndex} inclusive to {@code toIndex} exclusive.
     * The iterator reads directly from the array, so changes to unread elements are visible.
     * A {@code null} array has length zero for range checks.
     *
     * <p>The cursor starts at the beginning of the range. Indices are relative to
     * {@code fromIndex}, and backward traversal stays within the range.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] values = {"a", "b", "c"};
     * ObjListIterator<String> iter = ObjListIterator.of(values, 1, 3);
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
    public static <T> ObjListIterator<T> of(final T[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        return fromIndex == toIndex ? empty() : indexed(a, null, fromIndex, toIndex);
    }

    // A null array represents a run of one reference, which may itself be null.
    // Keep the value after forward exhaustion because previous() can revisit it.
    private static <T> ObjListIterator<T> indexed(final T[] a, final T repeated, final int fromIndex, final int toIndex) {
        return new ObjListIterator<>() {
            private int cursor = fromIndex;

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

                final int index = cursor++;
                return a == null ? repeated : a[index];
            }

            @Override
            public boolean hasPrevious() {
                return cursor > fromIndex;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if there is no element before the current cursor
             */
            @Override
            public T previous() throws NoSuchElementException {
                if (cursor <= fromIndex) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor--;
                return a == null ? repeated : a[cursor];
            }

            @Override
            public int nextIndex() {
                return cursor - fromIndex;
            }

            @Override
            public int previousIndex() {
                return cursor - fromIndex - 1;
            }

            @Override
            boolean hasRepeatedValue() {
                return a == null;
            }

            @Override
            long skipBufferedNonNulls(final long limit) {
                return repeated == null ? 0 : skipBuffered(limit);
            }

            @Override
            long fixedBatchSize() {
                return toIndex - cursor;
            }

            @Override
            long advanceBatch(final long limit) {
                final int skipped = (int) Math.min(limit, toIndex - cursor);
                cursor += skipped;
                return skipped;
            }

            @Override
            public Object[] toArray() {
                if (cursor >= toIndex) {
                    return N.EMPTY_OBJECT_ARRAY;
                }

                final Object[] result = a == null ? Collections.nCopies(N.checkedResultSize(toIndex - cursor), repeated).toArray()
                        : Arrays.copyOfRange(a, cursor, toIndex, Object[].class);
                cursor = toIndex;
                return result;
            }

            // Advance only after a successful copy. A type mismatch must leave the cursor in place.
            @Override
            public <A> A[] toArray(final A[] output) throws NullPointerException, ArrayStoreException {
                N.requireNonNull(output, cs.a);

                final int remaining = toIndex - cursor;

                if (remaining == 0) {
                    if (output.length > 0) {
                        output[0] = null;
                    }

                    return output;
                }

                if (a == null) {
                    final A[] ret = Collections.nCopies(N.checkedResultSize(remaining), repeated).toArray(output);
                    cursor = toIndex;
                    return ret;
                } else if (output.length < remaining) {
                    @SuppressWarnings("unchecked")
                    final A[] ret = (A[]) Arrays.copyOfRange(a, cursor, toIndex, output.getClass());
                    cursor = toIndex;
                    return ret;
                }

                N.copy(a, cursor, output, 0, remaining);

                if (output.length > remaining) {
                    output[remaining] = null;
                }

                cursor = toIndex;
                return output;
            }

            @Override
            public List<T> toList() {
                if (cursor >= toIndex) {
                    return new ArrayList<>(0);
                }

                final List<T> ret = a == null ? N.fillRepeatList(repeated, N.checkedResultSize(toIndex - cursor)) : N.toList(a, cursor, toIndex);
                cursor = toIndex;
                return ret;
            }

            @Override
            public ImmutableList<T> toImmutableList() {
                if (a == null) {
                    return super.toImmutableList();
                }

                return hasNext() ? ImmutableList.create(toList(), false, true) : ImmutableList.empty();
            }

            @Override
            public long count() {
                return advanceBatch(Long.MAX_VALUE);
            }
        };
    }

    /**
     * Returns a bidirectional iterator over the supplied {@link List}.
     * The cursor starts before the first element.
     * For a list created by {@link java.util.Collections#nCopies(int, Object)}, skipping
     * and counting can use the repetition count without reading each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "c");
     * ObjListIterator<String> iter = ObjListIterator.of(list);
     * iter.next();      // returns "a"
     * iter.next();      // returns "b"
     * iter.previous();  // returns "b"
     * }</pre>
     *
     * @param <T> the element type
     * @param list the source list, which may be {@code null}
     * @return a bidirectional iterator over the elements, or an empty iterator if {@code list} is {@code null}
     */
    public static <T> ObjListIterator<T> of(final List<? extends T> list) {
        if (N.isCopiesList(list)) {
            return list.isEmpty() ? empty() : indexed(null, list.getFirst(), 0, list.size());
        }

        return list == null ? empty() : of(list.listIterator());
    }

    /**
     * Returns a read-only view of the supplied {@link ListIterator} at its current position.
     * The view shares the source cursor. Moving either iterator forward or backward moves both.
     * The view disables {@link #set(Object)}, {@link #add(Object)}, and {@link #remove()}
     * even if the source is a mutable subclass. Repeated wrapping shares the same cursor.
     *
     * <p>The view delegates {@link #next()} and {@link #previous()} to the source and propagates its
     * exceptions unchanged. Structural changes to the backing collection may cause
     * {@link java.util.ConcurrentModificationException}. Check {@link #hasNext()} or {@link #hasPrevious()}
     * before reading.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListIterator<String> source = List.of("a", "b", "c").listIterator(1);
     * ObjListIterator<String> view = ObjListIterator.of(source);
     * view.next();         // "b"
     * source.previous();   // "b"
     * }</pre>
     *
     * @param <T> the element type
     * @param iterator the iterator to wrap, which may be {@code null}
     * @return a read-only view, or an empty iterator if {@code iterator} is {@code null}
     * @see #empty()
     */
    public static <T> ObjListIterator<T> of(final ListIterator<? extends T> iterator) {
        if (iterator == null) {
            return empty();
        }

        // Keep built-in skip and limit cursors visible to the iterative traversal of parent
        // bounds, even when the caller alternates both read-only list iterator factories.
        if (iterator instanceof ImmutableListIterator.IteratorView<? extends T> view && view.input() instanceof Skip) {
            return new IteratorView<>(view.input());
        }

        return new IteratorView<>(iterator instanceof IteratorView<? extends T> view ? view.source : iterator);
    }

    // A private wrapper shares its delegate's cursor. Retain the delegate after
    // forward exhaustion because previous() may revisit the last element.
    static final class IteratorView<T> extends ObjListIterator<T> implements ReadOnlyView {
        private final ListIterator<? extends T> source;

        IteratorView(final ListIterator<? extends T> source) {
            this.source = source;
        }

        @Override
        public ListIterator<? extends T> input() {
            return source;
        }

        @Override
        public boolean hasNext() {
            return source.hasNext();
        }

        @Override
        public T next() {
            return source.next();
        }

        @Override
        public boolean hasPrevious() {
            return source.hasPrevious();
        }

        @Override
        public T previous() {
            return source.previous();
        }

        @Override
        public int nextIndex() {
            return source.nextIndex();
        }

        @Override
        public int previousIndex() {
            return source.previousIndex();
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
        long advanceBatch(final long limit) {
            return Iterators.advanceBatch(source, limit);
        }

        @Override
        public long count() {
            return source instanceof ObjListIterator<?> cursor ? cursor.count() : super.count();
        }
    }

    /**
     * Returns a lazy view that skips up to {@code n} remaining elements.
     * The first traversal or index query on the view triggers the skip.
     * If fewer than {@code n} elements remain, the skip consumes them all.
     * After the skip, {@link #previous()} can revisit skipped elements. The view
     * reports the indices of the underlying iterator.
     *
     * <p>If a source read fails, the next traversal resumes the unfinished skip. Completed
     * skips and any side effects of the failed read are preserved. Traversing the view
     * recursively during the skip throws {@link IllegalStateException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjListIterator<String> iter = ObjListIterator.of("a", "b", "c").skip(2);
     * iter.previous();   // "b"
     * iter.next();       // "b"
     * }</pre>
     *
     * @param n the number of elements to skip
     * @return this iterator if {@code n == 0} or this iterator is {@link #empty()}, otherwise a view
     *         that skips the requested elements
     * @throws IllegalArgumentException if {@code n} is negative
     * @see #limit(long)
     */
    public ObjListIterator<T> skip(final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || this == EMPTY) {
            return this;
        }

        // Keep any read-only IteratorView intact so Skip.afterOffset preserves the
        // view boundary and never leaks custom ObjListIterator bulk overrides.
        return new SkippedIterator<>(this, n);
    }

    private static final class SkippedIterator<T> extends ObjListIterator<T> implements Skip {
        private ObjListIterator<T> iter;
        private long offset;

        SkippedIterator(final ObjListIterator<T> iter, final long offset) {
            this.iter = iter;
            this.offset = offset;
        }

        @Override
        public ObjListIterator<T> input() {
            return iter;
        }

        @Override
        public long offset() {
            return offset;
        }

        @Override
        public void updateOffset(final long offset) {
            this.offset = offset;
            iter = Skip.afterOffset(iter, offset);
        }

        @Override
        long advanceBatch(final long limit) {
            return skipRemaining() ? Iterators.advanceBatch(iter, limit) : 0;
        }

        @Override
        public boolean hasNext() {
            return skipRemaining() && iter.hasNext();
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
        public boolean hasPrevious() {
            skipRemaining();
            return iter.hasPrevious();
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if there is no element before the current cursor
         */
        @Override
        public T previous() throws NoSuchElementException {
            if (!hasPrevious()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return iter.previous();
        }

        @Override
        public int nextIndex() {
            skipRemaining();
            return iter.nextIndex();
        }

        @Override
        public int previousIndex() {
            skipRemaining();
            return iter.previousIndex();
        }

        @Override
        public Object[] toArray() {
            return skipRemaining() ? iter.toArray() : N.EMPTY_OBJECT_ARRAY;
        }

        @Override
        public <A> A[] toArray(final A[] output) throws NullPointerException, ArrayStoreException {
            N.requireNonNull(output, cs.a);

            return skipRemaining() ? iter.toArray(output) : ObjIterator.empty().toArray(output);
        }

        @Override
        public List<T> toList() {
            return skipRemaining() ? iter.toList() : new ArrayList<>();
        }

        @Override
        public long count() {
            return skipRemaining() ? iter.count() : 0;
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                iter.foreachRemaining(action);
            }
        }

        @Override
        public <E extends Exception> void foreachIndexed(final Throwables.IntObjConsumer<? super T, E> action)
                throws IllegalArgumentException, IllegalStateException, E {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                iter.foreachIndexed(action);
            }
        }
    }

    /**
     * Returns a view that permits a net advance of at most {@code count} positions.
     * Each call to {@link #previous()} that succeeds restores one forward position.
     * The view imposes no lower bound, so it can revisit elements before its starting point.
     * Moving the source directly changes the next element without changing the allowance.
     * A limit of zero returns an empty iterator without reading the source.
     *
     * <p>Each read reserves a position before calling the source. A bulk read may reserve
     * a whole batch. Unused positions become available again even if the read fails.
     * A delivered element counts toward the limit even if a downstream action or mapper
     * throws. Derived views share the remaining allowance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjListIterator<String> iter = ObjListIterator.of("a", "b", "c").limit(2);
     * iter.toList();     // [a, b]
     * iter.hasNext();    // false
     * iter.previous();   // "b"
     * iter.hasNext();    // true
     * }</pre>
     *
     * @param count the maximum net forward movement through the view
     * @return a view with the specified upper bound, or an empty iterator if {@code count == 0}
     * @throws IllegalArgumentException if {@code count} is negative
     * @see #skip(long)
     */
    public ObjListIterator<T> limit(final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        return count == 0 || this == EMPTY ? empty() : new LimitedIterator<>(this, count);
    }

    private static final class LimitedIterator<T> extends ObjListIterator<T> implements Limit<ObjListIterator<T>> {
        private ObjListIterator<T> iter;
        private long offset;
        private final long upperBound;
        private long position;

        LimitedIterator(final ObjListIterator<T> iter, final long upperBound) {
            this.iter = iter;
            offset = Skip.initialOffset(iter);
            this.upperBound = upperBound;
        }

        @SuppressWarnings("unchecked")
        private static <E> LimitedIterator<E> unwrapLimit(final ObjListIterator<E> input) {
            final ListIterator<?> source = input instanceof IteratorView<E> view ? view.source : input;
            return source instanceof LimitedIterator<?> parent ? (LimitedIterator<E>) parent : null;
        }

        @Override
        public ObjListIterator<T> input() {
            return iter;
        }

        @Override
        public long offset() {
            return offset;
        }

        @Override
        public void updateOffset(final long offset) {
            this.offset = offset;
            iter = Skip.afterOffset(iter, offset);
        }

        @Override
        public LimitedIterator<T> parentLimit() {
            return unwrapLimit(iter);
        }

        @Override
        public long remaining() {
            // Backward movement may put the cursor before the original start, even with a Long.MAX_VALUE limit.
            final long available = upperBound - position;
            return available < 0 && position < 0 ? Long.MAX_VALUE : Math.max(0, available);
        }

        @Override
        public void adjust(final long count, final int reservations) {
            offset -= reservations;
            position += count;
        }

        @Override
        long advanceBatch(final long limit) {
            return advanceLimited(limit);
        }

        @Override
        public long count() {
            return countLimited();
        }

        @Override
        public boolean hasNext() {
            return hasNextLimited();
        }

        @Override
        public T next() {
            final ObjListIterator<T> source = requireRead(true);
            boolean delivered = false;
            try {
                final T result = source.next();
                delivered = true;
                return result;
            } finally {
                finishRead(delivered ? 1 : 0);
            }
        }

        // Limit only constrains forward travel. Backward traversal and index queries still need the
        // shared cursor, even after a limit was reached or an offset went past the last element.
        private ObjListIterator<T> cursor() {
            skipRemaining();
            ObjListIterator<T> source = iter;

            for (LimitedIterator<T> parent = unwrapLimit(source); parent != null; parent = unwrapLimit(source)) {
                source = parent.iter;
            }

            return source;
        }

        @Override
        public boolean hasPrevious() {
            return cursor().hasPrevious();
        }

        @Override
        public T previous() {
            final ObjListIterator<T> source = cursor();

            if (!source.hasPrevious()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final T result = source.previous();
            adjustChain(-1, 0);
            return result;
        }

        @Override
        public int nextIndex() {
            return cursor().nextIndex();
        }

        @Override
        public int previousIndex() {
            return cursor().previousIndex();
        }
    }

    /**
     * Consumes elements through the first non-null element and returns it in an
     * {@link u.Optional}. Backward traversal can revisit the consumed elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjListIterator<String> iter = ObjListIterator.of(null, null, "found", "next");
     * u.Optional<String> first = iter.firstNonNull();   // contains "found"
     * iter.next();   // "next"
     * }</pre>
     *
     * @return the first non-null element, or an empty optional if none remain
     * @deprecated This method can leave the iterator partially consumed. Use explicit
     *         forward traversal when the cursor position matters.
     */
    @Deprecated
    public u.Optional<T> firstNonNull() {
        while (hasNext()) {
            final T next = next();

            if (next != null) {
                return u.Optional.of(next);
            }
        }

        return u.Optional.empty();
    }

    /**
     * Consumes the remaining elements and returns them in forward iteration order
     * as an {@code Object[]}. Use {@link #toArray(Object[])} to specify the runtime array type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjListIterator<String> iter = ObjListIterator.of(Arrays.asList("a", "b", "c"));
     * Object[] array = iter.toArray();   // returns {"a", "b", "c"}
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
     * Consumes the remaining elements and stores them in forward iteration order.
     * If {@code a} is large enough, the method reuses it and sets the first unused
     * position to {@code null} if one exists. Otherwise, it allocates an array of the
     * same runtime type as {@code a}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjListIterator<String> iter = ObjListIterator.of(Arrays.asList("a", "b", "c"));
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
     * in forward iteration order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjListIterator<Integer> iter = ObjListIterator.of(Arrays.asList(1, 2, 3));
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
     * Returns a {@link Stream} over the remaining elements in the forward direction.
     *
     * <p>The stream shares this iterator's cursor and reads elements as needed.
     * A short-circuiting operation may leave elements unconsumed. Avoid using this
     * iterator independently while traversing the stream.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjListIterator<String> iter = ObjListIterator.of(Arrays.asList("a", "b", "c"));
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
     * Applies {@code action} to each remaining element in the forward direction.
     * Traversal stops when the iterator is exhausted or the action throws. If the action
     * throws, the element passed to it has already been consumed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjListIterator<String> iter = ObjListIterator.of(Arrays.asList("a", "b", "c"));
     * iter.foreachRemaining(System.out::println);
     * // Prints: a, b, c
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
     * Applies {@code action} to the index and value of each remaining element in the forward direction.
     * Each index is the value of {@link #nextIndex()} before the corresponding call to {@link #next()}.
     * Traversal stops when the iterator is exhausted or the action throws.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "c");
     * ObjListIterator<String> iter = ObjListIterator.of(list);
     * iter.next();
     * iter.foreachIndexed((index, value) ->
     *     System.out.println(index + ": " + value));
     * // Prints:
     * // 1: b
     * // 2: c
     * }</pre>
     *
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each index and value
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws IllegalStateException if {@link #nextIndex()} returns a negative index
     * @throws E if the action throws an exception
     * @see #foreachRemaining(Throwables.Consumer)
     */
    public <E extends Exception> void foreachIndexed(final Throwables.IntObjConsumer<? super T, E> action)
            throws IllegalArgumentException, IllegalStateException, E {
        N.checkArgNotNull(action, cs.action);

        while (hasNext()) {
            final int idx = nextIndex();

            if (idx < 0) {
                throw new IllegalStateException("Index overflow: iterator has more than Integer.MAX_VALUE elements");
            }

            action.accept(idx, next());
        }
    }
}
