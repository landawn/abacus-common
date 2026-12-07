/*
 * Copyright (C) 2016, 2017, 2018, 2019 HaiYang Li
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

package com.landawn.abacus.util.stream;

import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.RandomAccess;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.stream.Collector;

import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.function.ToByteFunction;
import com.landawn.abacus.util.function.ToCharFunction;
import com.landawn.abacus.util.function.ToFloatFunction;
import com.landawn.abacus.util.function.ToShortFunction;
import com.landawn.abacus.util.function.TriFunction;

/**
 * An array-backed implementation of Stream that provides efficient sequential access to an object array
 * or a portion of it. This implementation is optimized for working with object arrays and offers
 * high performance for operations on contiguous object sequences.
 *
 * <p>Key features:
 * <ul>
 * <li>Zero-copy operations when possible, working directly on the underlying array</li>
 * <li>Support for partial array ranges via fromIndex and toIndex</li>
 * <li>Optimized implementations of filter, map, flatMap, and terminal operations</li>
 * <li>Efficient sorted stream handling with custom comparators</li>
 * <li>Type-safe operations on generic arrays</li>
 * </ul>
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public Stream factory methods rather than instantiating this class directly.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * String[] data = {"apple", "banana", "cherry"};
 * Stream<String> stream = Stream.of(data);
 * String longest = stream.max(Comparator.comparing(String::length)).orElse("");
 * }</pre>
 *
 * @param <T> the type of stream elements
 * @see Stream
 */
class ArrayStream<T> extends AbstractStream<T> {

    // Keep iterator state simple for ordinary, short-lived object pipelines. Do not add
    // per-element reference clearing, eager child detachment, or field-to-local rewrites
    // solely for earlier GC; resource ownership and close/cancellation cleanup still apply.

    /** The backing array. It is used directly, not copied, so callers must not mutate it afterwards. */
    final T[] elements;

    /** Index of the first element of this stream within {@link #elements}, inclusive. */
    final int fromIndex;

    /** Index one past the last element of this stream within {@link #elements}, exclusive. */
    final int toIndex;

    /**
     * Constructs an ArrayStream from the entire object array.
     *
     * @param values the object array to stream
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayStream(final T[] values) throws NullPointerException {
        this(values, false, null, null);
    }

    /**
     * Constructs an ArrayStream from the entire object array with close handlers.
     *
     * @param values the object array to stream
     * @param closeHandlers handlers to execute when the stream is closed
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayStream(final T[] values, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        this(values, false, null, closeHandlers);
    }

    /**
     * Constructs an ArrayStream from the entire object array with sorting state, comparator, and close handlers.
     *
     * @param values the object array to stream
     * @param sorted whether the array elements are in sorted order
     * @param comparator the comparator for ordering elements, or {@code null} if using natural order
     * @param closeHandlers handlers to execute when the stream is closed
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayStream(final T[] values, final boolean sorted, final Comparator<? super T> comparator, final Collection<LocalRunnable> closeHandlers)
            throws NullPointerException {
        super(sorted, comparator, closeHandlers);

        if (values == null) {
            final NullPointerException e = new NullPointerException();
            closeAfterFailure(e);
            throw e;
        }

        elements = values;
        fromIndex = 0;
        toIndex = values.length;
    }

    /**
     * Constructs an ArrayStream from a range within the object array.
     *
     * @param values the object array to stream; a {@code null} array is treated as having length zero
     * @param fromIndex the start index (inclusive) of the range
     * @param toIndex the end index (exclusive) of the range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length}, or {@code fromIndex > toIndex}
     */
    ArrayStream(final T[] values, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, null);
    }

    /**
     * Constructs an ArrayStream from a range within the object array with close handlers.
     *
     * @param values the object array to stream; a {@code null} array is treated as having length zero
     * @param fromIndex the start index (inclusive) of the range
     * @param toIndex the end index (exclusive) of the range
     * @param closeHandlers handlers to execute when the stream is closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length}, or {@code fromIndex > toIndex}
     */
    ArrayStream(final T[] values, final int fromIndex, final int toIndex, final Collection<LocalRunnable> closeHandlers) throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, false, null, closeHandlers);
    }

    /**
     * Constructs an ArrayStream from a range within the object array with all configuration options.
     *
     * @param values the object array to stream; a {@code null} array is treated as having length zero
     * @param fromIndex the start index (inclusive) of the range
     * @param toIndex the end index (exclusive) of the range
     * @param sorted whether the array elements in the range are in sorted order
     * @param comparator the comparator for ordering elements, or {@code null} if using natural order
     * @param closeHandlers handlers to execute when the stream is closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}
     */
    @SuppressWarnings("unchecked")
    ArrayStream(final T[] values, final int fromIndex, final int toIndex, final boolean sorted, final Comparator<? super T> comparator,
            final Collection<LocalRunnable> closeHandlers) throws IndexOutOfBoundsException {
        super(sorted, comparator, closeHandlers);

        // checkFromToIndex closes this stream (running closeHandlers) before rethrowing, as in the primitive Array*Stream.
        checkFromToIndex(fromIndex, toIndex, N.len(values));

        if (values == null || fromIndex == toIndex) {
            elements = (T[]) N.EMPTY_OBJECT_ARRAY;
            this.fromIndex = 0;
            this.toIndex = 0;
        } else {
            elements = values;
            this.fromIndex = fromIndex;
            this.toIndex = toIndex;
        }
    }

    /**
     * Returns a stream consisting of the elements of this stream that match the given predicate.
     *
     * <p>This is a stateless intermediate operation that iterates directly over the backing array.
     * The sorted state and comparator of this stream are preserved in the returned stream.
     *
     * @param predicate the predicate to apply to each element
     * @return a new stream containing only the elements that match the predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> filter(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private Object next = NONE;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                if (next == NONE) {
                    while (cursor < toIndex) {
                        final T candidate = elements[cursor++];

                        if (predicate.test(candidate)) {
                            next = candidate;
                            break;
                        }
                    }
                }

                return next != NONE;
            }

            @SuppressWarnings("unchecked")
            @Override
            public T next() throws NoSuchElementException {
                if (next == NONE && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T result = (T) next;
                next = NONE;
                return result;
            }

            // deep review 2026-11-30 G14 (sibling hint S11): count() and toList() (which toArray() is built on) with their
            // own loop over the backing array instead of the inherited hasNext()/next() loops, whose call sites are shared
            // by every iterator class. Same predicate calls in the same order; when the predicate throws, the cursor is
            // past the failing element and no element is pending, exactly as after a failing hasNext().
            @Override
            public long count() {
                long ret = 0;

                if (next != NONE) {
                    next = NONE;
                    ret++;
                }

                while (cursor < toIndex) {
                    if (predicate.test(elements[cursor++])) {
                        ret++;
                    }
                }

                return ret;
            }

            @SuppressWarnings("unchecked")
            @Override
            public List<T> toList() {
                final List<T> result = new ArrayList<>();

                if (next != NONE) {
                    result.add((T) next);
                    next = NONE;
                }

                while (cursor < toIndex) {
                    final T candidate = elements[cursor++];

                    if (predicate.test(candidate)) {
                        result.add(candidate);
                    }
                }

                return result;
            }
        }, isSorted(), comparator());
    }

    /**
     * Returns a stream consisting of the elements from this stream, taking elements
     * as long as the given predicate returns {@code true}. Once the predicate returns
     * {@code false} for an element, no further elements are included.
     *
     * <p>This is a short-circuit stateful intermediate operation. The sorted state and
     * comparator of this stream are preserved in the returned stream.
     *
     * @param predicate the predicate to apply to each element to decide whether to include it
     * @return a new stream containing the longest prefix of elements matching the predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> takeWhile(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasMore = true;
            private Object next = NONE;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                if (next == NONE && hasMore && cursor < toIndex) {
                    final T candidate = elements[cursor++];

                    if (predicate.test(candidate)) {
                        next = candidate;
                    } else {
                        hasMore = false;
                    }
                }

                return next != NONE;
            }

            @SuppressWarnings("unchecked")
            @Override
            public T next() throws NoSuchElementException {
                if (next == NONE && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T result = (T) next;
                next = NONE;
                return result;
            }

            // deep review 2026-11-30 G14 (sibling hint S11): bulk count() and toList() as in filter() above; the first
            // element the predicate rejects ends the stream and is consumed, as by hasNext().
            @Override
            public long count() {
                long ret = 0;

                if (next != NONE) {
                    next = NONE;
                    ret++;
                }

                while (hasMore && cursor < toIndex) {
                    if (predicate.test(elements[cursor++])) {
                        ret++;
                    } else {
                        hasMore = false;
                    }
                }

                return ret;
            }

            @SuppressWarnings("unchecked")
            @Override
            public List<T> toList() {
                final List<T> result = new ArrayList<>();

                if (next != NONE) {
                    result.add((T) next);
                    next = NONE;
                }

                while (hasMore && cursor < toIndex) {
                    final T candidate = elements[cursor++];

                    if (predicate.test(candidate)) {
                        result.add(candidate);
                    } else {
                        hasMore = false;
                    }
                }

                return result;
            }
        }, isSorted(), comparator());
    }

    /**
     * Returns a stream that skips elements from the start of this stream as long as the given
     * predicate returns {@code true}, and then includes all remaining elements.
     *
     * <p>This is a stateful intermediate operation. The sorted state and comparator of this
     * stream are preserved in the returned stream.
     *
     * @param predicate the predicate applied to leading elements to decide how many to skip
     * @return a new stream that drops the longest prefix of elements matching the predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> dropWhile(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private int cursor = fromIndex;
            private boolean dropped = false;

            @Override
            public boolean hasNext() {
                if (!hasNext && cursor < toIndex) {
                    if (!dropped) {
                        while (cursor < toIndex) {
                            final int idx = cursor++;

                            if (!predicate.test(elements[idx])) {
                                cursor = idx;
                                hasNext = true;
                                break;
                            }
                        }
                        dropped = true;
                    } else {
                        hasNext = true;
                    }
                }

                return hasNext;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return elements[cursor++];
            }

            // deep review 2026-11-27 G13: bulk terminal paths as in the seven primitive Array*Stream.dropWhile(): once the
            // prefix is dropped (by hasNext(), which tests it exactly as next() would), the rest is a plain array range.
            @Override
            public long count() {
                if (!hasNext()) {
                    return 0;
                }

                final long ret = toIndex - cursor;
                cursor = toIndex;
                hasNext = false;
                return ret;
            }

            // deep review 2026-11-30 G14: a downstream skip(n)/skipRange/step moves the cursor instead of calling next()
            // n times. It is failure-atomic: only hasNext() runs the predicate (dropping the prefix exactly as next()
            // would), and a predicate failure there consumes none of the elements this iterator emits; the cursor move
            // that follows cannot fail.
            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || !hasNext()) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;
                hasNext = false;
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                if (!hasNext()) {
                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                final int len = toIndex - cursor;
                final A[] ret;

                if (a.length < len) {
                    ret = Arrays.copyOfRange(elements, cursor, toIndex, (Class<? extends A[]>) a.getClass());
                } else {
                    N.copy(elements, cursor, a, 0, len);

                    if (a.length > len) {
                        a[len] = null;
                    }

                    ret = a;
                }

                cursor = toIndex;
                hasNext = false;
                return ret;
            }

            @Override
            public List<T> toList() {
                if (!hasNext()) {
                    return new ArrayList<>(0);
                }

                final List<T> ret = rangeToList(elements, cursor, toIndex, null);
                cursor = toIndex;
                hasNext = false;
                return ret;
            }
        }, isSorted(), comparator());
    }

    /**
     * Returns a stream consisting of every {@code step}-th element of this stream.
     * The first element is always included; subsequent elements are included at intervals
     * of {@code step}.
     *
     * <p>This is a lazy intermediate operation that jumps over the skipped elements without reading them. If
     * {@code step == 1} or this stream is empty, this stream itself is returned. The sorted state and comparator are
     * preserved.
     *
     * <pre>{@code
     * // From [0, 1, 2, 3, 4, 5] with step=2: [0, 2, 4]
     * Stream.of(0, 1, 2, 3, 4, 5).step(2);
     * }</pre>
     *
     * @param step the step size between returned elements; must be positive
     * @return a new stream containing every {@code step}-th element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code step} is not positive.
     */
    @Override
    public Stream<T> step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1 || fromIndex == toIndex) {
            return skip(0);
        }

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private final int stepToUse = (int) N.min(step, Integer.MAX_VALUE);
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T res = elements[cursor];
                cursor = cursor > toIndex - stepToUse ? toIndex : cursor + stepToUse;
                return res;
            }

            @Override
            public long count() {
                final long ret = (toIndex - cursor) % stepToUse == 0 ? (toIndex - cursor) / stepToUse : ((toIndex - cursor) / stepToUse) + 1;
                cursor = toIndex;
                return ret;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n <= (toIndex - cursor) / stepToUse ? cursor + (int) (n * stepToUse) : toIndex;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // Advancing only moves the array cursor, so downstream skip can safely use this constant-time path.
                return true;
            }

            @Override
            public <A> A[] toArray(A[] a) {
                N.requireNonNull(a, cs.a);

                // Don't use count() here - it now drains the iterator (sets cursor=toIndex)
                // to honour the IteratorEx.count() contract. Compute the size directly.
                final long rem = toIndex - cursor;
                final int len = (int) ((rem % stepToUse == 0) ? rem / stepToUse : rem / stepToUse + 1);
                a = a.length >= len ? a : (A[]) N.newArray(a.getClass().getComponentType(), len);

                for (int i = 0; i < len; i++) {
                    a[i] = (A) elements[cursor];
                    cursor = cursor > toIndex - stepToUse ? toIndex : cursor + stepToUse;
                }

                if (a.length > len) {
                    a[len] = null;
                }

                return a;
            }

            // deep review 2026-11-27 G13: presized like toArray(A[]) above instead of the inherited unsized list.
            @Override
            public List<T> toList() {
                final long rem = toIndex - cursor;
                final List<T> result = new ArrayList<>((int) ((rem % stepToUse == 0) ? rem / stepToUse : rem / stepToUse + 1));

                while (cursor < toIndex) {
                    result.add(elements[cursor]);
                    cursor = cursor > toIndex - stepToUse ? toIndex : cursor + stepToUse;
                }

                return result;
            }
        }, isSorted(), comparator());
    }

    /**
     * Completes an {@code ObjIteratorEx.toArray(A[])} loop whose callback may have re-entrantly consumed elements from
     * the same iterator, yielding {@code actualLen <= buf.length} elements instead of the initial {@code toIndex - cursor}.
     */
    private static <A> A[] finishToArray(final A[] a, final A[] buf, final int actualLen) {
        if (buf == a) {
            if (a.length > actualLen) {
                a[actualLen] = null;
            }

            return a;
        }

        if (a.length >= actualLen) {
            if (actualLen > 0) {
                System.arraycopy(buf, 0, a, 0, actualLen);
            }

            if (a.length > actualLen) {
                a[actualLen] = null;
            }

            return a;
        }

        return actualLen == buf.length ? buf : Arrays.copyOf(buf, actualLen);
    }

    /**
     * Returns a stream consisting of the results of applying the given mapper function
     * to the elements of this stream.
     *
     * <p>This is a stateless intermediate operation. The resulting stream is not marked as sorted.
     *
     * @param <R> the type of elements produced by the mapper
     * @param mapper the function to apply to each element
     * @return a new stream consisting of mapped elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> map(final Function<? super T, ? extends R> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return mapper.apply(elements[cursor++]);
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                final int maxLen = toIndex - cursor;
                if (maxLen <= 0) {
                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                final A[] buf = a.length >= maxLen ? a : (A[]) N.newArray(a.getClass().getComponentType(), maxLen);
                int idx = 0;

                while (cursor < toIndex) {
                    buf[idx++] = (A) mapper.apply(elements[cursor++]);
                }

                return finishToArray(a, buf, idx);
            }

            // deep review 2026-11-27 G13: presized, as ArrayIntStream.mapToObj() does; the inherited toList() grew an
            // unsized ArrayList. The cursor is re-checked on every step, so the size is only a capacity hint.
            @Override
            public List<R> toList() {
                final List<R> result = new ArrayList<>(toIndex - cursor);

                while (cursor < toIndex) {
                    result.add(mapper.apply(elements[cursor++]));
                }

                return result;
            }
        }, false, null);
    }

    @Override
    public <R> Stream<R> slidingMap(final int increment, final boolean ignoreNotPaired, final BiFunction<? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        final int windowSize = 2;

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return ignoreNotPaired ? toIndex - cursor >= windowSize : cursor < toIndex;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int cur = cursor;
                cursor = increment < toIndex - cur && windowSize < toIndex - cur ? cur + increment : toIndex;

                return mapper.apply(elements[cur], cur < toIndex - 1 ? elements[cur + 1] : null);
            }

        }, false, null);
    }

    @Override
    public <R> Stream<R> slidingMap(final int increment, final boolean ignoreNotPaired, final TriFunction<? super T, ? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        final int windowSize = 3;

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return ignoreNotPaired ? toIndex - cursor >= windowSize : cursor < toIndex;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int cur = cursor;
                cursor = increment < toIndex - cur && windowSize < toIndex - cur ? cur + increment : toIndex;

                return mapper.apply(elements[cur], cur < toIndex - 1 ? elements[cur + 1] : null, cur < toIndex - 2 ? elements[cur + 2] : null);
            }

        }, false, null);
    }

    @Override
    public Stream<T> mapFirst(final Function<? super T, ? extends T> mapperForFirst) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForFirst, cs.mapperForFirst);

        if (fromIndex == toIndex) {
            return newStream(elements, fromIndex, toIndex, isSorted(), comparator());
        } else if (toIndex - fromIndex == 1) {
            return map(mapperForFirst);
        } else {
            return newStream(new ObjIteratorEx<>() { //NOSONAR
                private int cursor = fromIndex;

                @Override
                public boolean hasNext() {
                    return cursor < toIndex;
                }

                @Override
                public T next() throws NoSuchElementException {
                    if (cursor >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    if (cursor == fromIndex) {
                        return mapperForFirst.apply(elements[cursor++]);
                    } else {
                        return elements[cursor++];
                    }
                }

                @Override
                public long count() {
                    if (!hasNext()) {
                        return 0;
                    }
                    // IteratorEx.count() must consume the iterator. We must apply the
                    // mapperForFirst exactly once (next()) and then advance cursor to toIndex
                    // so a subsequent hasNext() correctly returns false.
                    next();
                    final long rest = (long) toIndex - cursor;
                    cursor = toIndex;
                    return rest + 1;
                }

                @Override
                public void advance(long n) {
                    if (n <= 0 || cursor >= toIndex) {
                        return;
                    }

                    if (cursor == fromIndex) {
                        // Still apply mapperForFirst exactly once, as next() would; the rest is a plain cursor move.
                        next();
                        n--;
                    }

                    cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;
                }

                @Override
                public <A> A[] toArray(final A[] a) {
                    N.requireNonNull(a, cs.a);

                    final int maxLen = toIndex - cursor;
                    if (maxLen <= 0) {
                        if (a.length > 0) {
                            a[0] = null;
                        }

                        return a;
                    }

                    final A[] buf = a.length >= maxLen ? a : (A[]) N.newArray(a.getClass().getComponentType(), maxLen);
                    int idx = 0;

                    while (cursor < toIndex) {
                        if (cursor == fromIndex) {
                            buf[idx++] = (A) mapperForFirst.apply(elements[cursor++]);
                        } else {
                            buf[idx++] = (A) elements[cursor++];
                        }
                    }

                    return finishToArray(a, buf, idx);
                }

                // deep review 2026-11-30 G14: presized like map(); the inherited toList() grew an unsized ArrayList (3.6x
                // the allocation for 1M elements). The cursor is re-checked on every step, so the size is a capacity hint.
                @Override
                public List<T> toList() {
                    final List<T> result = new ArrayList<>(toIndex - cursor);

                    while (cursor < toIndex) {
                        if (cursor == fromIndex) {
                            result.add(mapperForFirst.apply(elements[cursor++]));
                        } else {
                            result.add(elements[cursor++]);
                        }
                    }

                    return result;
                }
            }, false, null);
        }
    }

    @Override
    public <R> Stream<R> mapFirstOrElse(final Function<? super T, ? extends R> mapperForFirst, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForFirst, cs.mapperForFirst);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        if (fromIndex == toIndex) {
            return newStream((R[]) N.EMPTY_OBJECT_ARRAY, 0, 0, false, null);
        } else if (toIndex - fromIndex == 1) {
            return map(mapperForFirst);
        } else {
            return newStream(new ObjIteratorEx<>() { //NOSONAR
                private int cursor = fromIndex;

                @Override
                public boolean hasNext() {
                    return cursor < toIndex;
                }

                @Override
                public R next() throws NoSuchElementException {
                    if (cursor >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    if (cursor == fromIndex) {
                        return mapperForFirst.apply(elements[cursor++]);
                    } else {
                        return mapperForElse.apply(elements[cursor++]);
                    }
                }

                @Override
                public <A> A[] toArray(final A[] a) {
                    N.requireNonNull(a, cs.a);

                    final int maxLen = toIndex - cursor;
                    if (maxLen <= 0) {
                        if (a.length > 0) {
                            a[0] = null;
                        }

                        return a;
                    }

                    final A[] buf = a.length >= maxLen ? a : (A[]) N.newArray(a.getClass().getComponentType(), maxLen);
                    int idx = 0;

                    while (cursor < toIndex) {
                        if (cursor == fromIndex) {
                            buf[idx++] = (A) mapperForFirst.apply(elements[cursor++]);
                        } else {
                            buf[idx++] = (A) mapperForElse.apply(elements[cursor++]);
                        }
                    }

                    return finishToArray(a, buf, idx);
                }

                // deep review 2026-11-30 G14: presized like map(), see mapFirst() above.
                @Override
                public List<R> toList() {
                    final List<R> result = new ArrayList<>(toIndex - cursor);

                    while (cursor < toIndex) {
                        if (cursor == fromIndex) {
                            result.add(mapperForFirst.apply(elements[cursor++]));
                        } else {
                            result.add(mapperForElse.apply(elements[cursor++]));
                        }
                    }

                    return result;
                }
            }, false, null);
        }
    }

    @Override
    public Stream<T> mapLast(final Function<? super T, ? extends T> mapperForLast) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForLast, cs.mapperForLast);

        if (fromIndex == toIndex) {
            return newStream(elements, fromIndex, toIndex, isSorted(), comparator());
        } else if (toIndex - fromIndex == 1) {
            return map(mapperForLast);
        } else {
            return newStream(new ObjIteratorEx<>() { //NOSONAR
                private final int last = toIndex - 1;
                private int cursor = fromIndex;

                @Override
                public boolean hasNext() {
                    return cursor < toIndex;
                }

                @Override
                public T next() throws NoSuchElementException {
                    if (cursor >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    if (cursor == last) {
                        return mapperForLast.apply(elements[cursor++]);
                    } else {
                        return elements[cursor++];
                    }
                }

                // deep review 2026-11-30 G14: bulk paths as in mapFirst(). Only the last element is mapped, so the others
                // are passed over by a cursor move, and mapperForLast runs exactly when the inherited next() loops ran it:
                // once (through next(), which consumes the element before mapping it) if the last element is consumed.
                @Override
                public long count() {
                    if (cursor >= toIndex) {
                        return 0;
                    }

                    final long ret = toIndex - cursor;
                    cursor = last;
                    next();
                    return ret;
                }

                @Override
                public void advance(final long n) {
                    if (n <= 0 || cursor >= toIndex) {
                        return;
                    }

                    if (n < toIndex - cursor) {
                        cursor += (int) n;
                    } else {
                        cursor = last;
                        next();
                    }
                }

                @Override
                public <A> A[] toArray(final A[] a) {
                    N.requireNonNull(a, cs.a);

                    final int maxLen = toIndex - cursor;
                    if (maxLen <= 0) {
                        if (a.length > 0) {
                            a[0] = null;
                        }

                        return a;
                    }

                    final A[] buf = a.length >= maxLen ? a : (A[]) N.newArray(a.getClass().getComponentType(), maxLen);
                    int idx = 0;

                    while (cursor < toIndex) {
                        if (cursor == last) {
                            buf[idx++] = (A) mapperForLast.apply(elements[cursor++]);
                        } else {
                            buf[idx++] = (A) elements[cursor++];
                        }
                    }

                    return finishToArray(a, buf, idx);
                }

                // deep review 2026-11-30 G14: presized like map(), see mapFirst() above.
                @Override
                public List<T> toList() {
                    final List<T> result = new ArrayList<>(toIndex - cursor);

                    while (cursor < toIndex) {
                        if (cursor == last) {
                            result.add(mapperForLast.apply(elements[cursor++]));
                        } else {
                            result.add(elements[cursor++]);
                        }
                    }

                    return result;
                }
            }, false, null);
        }
    }

    @Override
    public <R> Stream<R> mapLastOrElse(final Function<? super T, ? extends R> mapperForLast, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForLast, cs.mapperForLast);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private final int last = toIndex - 1;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (cursor == last) {
                    return mapperForLast.apply(elements[cursor++]);
                } else {
                    return mapperForElse.apply(elements[cursor++]);
                }
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                final int maxLen = toIndex - cursor;
                if (maxLen <= 0) {
                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                final A[] buf = a.length >= maxLen ? a : (A[]) N.newArray(a.getClass().getComponentType(), maxLen);
                int idx = 0;

                while (cursor < toIndex) {
                    if (cursor == last) {
                        buf[idx++] = (A) mapperForLast.apply(elements[cursor++]);
                    } else {
                        buf[idx++] = (A) mapperForElse.apply(elements[cursor++]);
                    }
                }

                return finishToArray(a, buf, idx);
            }

            // deep review 2026-11-30 G14: presized like map(), see mapFirst() above.
            @Override
            public List<R> toList() {
                final List<R> result = new ArrayList<>(toIndex - cursor);

                while (cursor < toIndex) {
                    if (cursor == last) {
                        result.add(mapperForLast.apply(elements[cursor++]));
                    } else {
                        result.add(mapperForElse.apply(elements[cursor++]));
                    }
                }

                return result;
            }
        }, false, null);
    }

    @Override
    public CharStream mapToChar(final ToCharFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new CharIteratorEx() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return mapper.applyAsChar(elements[cursor++]);
            }

            @Override
            public char[] toArray() {
                final int len = toIndex - cursor;
                if (len <= 0) {
                    return N.EMPTY_CHAR_ARRAY;
                }

                final char[] a = new char[len];
                int idx = 0;

                while (cursor < toIndex) {
                    a[idx++] = mapper.applyAsChar(elements[cursor++]);
                }

                return idx == len ? a : Arrays.copyOf(a, idx);
            }
        }, false);
    }

    @Override
    public ByteStream mapToByte(final ToByteFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ByteIteratorEx() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return mapper.applyAsByte(elements[cursor++]);
            }

            @Override
            public byte[] toArray() {
                final int len = toIndex - cursor;
                if (len <= 0) {
                    return N.EMPTY_BYTE_ARRAY;
                }

                final byte[] a = new byte[len];
                int idx = 0;

                while (cursor < toIndex) {
                    a[idx++] = mapper.applyAsByte(elements[cursor++]);
                }

                return idx == len ? a : Arrays.copyOf(a, idx);
            }
        }, false);
    }

    @Override
    public ShortStream mapToShort(final ToShortFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ShortIteratorEx() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return mapper.applyAsShort(elements[cursor++]);
            }

            @Override
            public short[] toArray() {
                final int len = toIndex - cursor;
                if (len <= 0) {
                    return N.EMPTY_SHORT_ARRAY;
                }

                final short[] a = new short[len];
                int idx = 0;

                while (cursor < toIndex) {
                    a[idx++] = mapper.applyAsShort(elements[cursor++]);
                }

                return idx == len ? a : Arrays.copyOf(a, idx);
            }
        }, false);
    }

    @Override
    public IntStream mapToInt(final ToIntFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return mapper.applyAsInt(elements[cursor++]);
            }

            @Override
            public int[] toArray() {
                final int len = toIndex - cursor;
                if (len <= 0) {
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] a = new int[len];
                int idx = 0;

                while (cursor < toIndex) {
                    a[idx++] = mapper.applyAsInt(elements[cursor++]);
                }

                return idx == len ? a : Arrays.copyOf(a, idx);
            }
        }, false);
    }

    @Override
    public LongStream mapToLong(final ToLongFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new LongIteratorEx() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return mapper.applyAsLong(elements[cursor++]);
            }

            @Override
            public long[] toArray() {
                final int len = toIndex - cursor;
                if (len <= 0) {
                    return N.EMPTY_LONG_ARRAY;
                }

                final long[] a = new long[len];
                int idx = 0;

                while (cursor < toIndex) {
                    a[idx++] = mapper.applyAsLong(elements[cursor++]);
                }

                return idx == len ? a : Arrays.copyOf(a, idx);
            }
        }, false);
    }

    @Override
    public FloatStream mapToFloat(final ToFloatFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new FloatIteratorEx() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return mapper.applyAsFloat(elements[cursor++]);
            }

            @Override
            public float[] toArray() {
                final int len = toIndex - cursor;
                if (len <= 0) {
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final float[] a = new float[len];
                int idx = 0;

                while (cursor < toIndex) {
                    a[idx++] = mapper.applyAsFloat(elements[cursor++]);
                }

                return idx == len ? a : Arrays.copyOf(a, idx);
            }
        }, false);
    }

    @Override
    public DoubleStream mapToDouble(final ToDoubleFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new DoubleIteratorEx() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return mapper.applyAsDouble(elements[cursor++]);
            }

            @Override
            public double[] toArray() {
                final int len = toIndex - cursor;
                if (len <= 0) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final double[] a = new double[len];
                int idx = 0;

                while (cursor < toIndex) {
                    a[idx++] = mapper.applyAsDouble(elements[cursor++]);
                }

                return idx == len ? a : Arrays.copyOf(a, idx);
            }
        }, false);
    }

    @Override
    public <R> Stream<R> flatMap(final Function<? super T, ? extends Stream<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<R> iter = new SequentialFlatMapObjIterator<>() {
            private int cursor = fromIndex;
            private Iterator<? extends R> cur = null;
            private boolean hasMappedStream;

            @Override
            public boolean hasNext() {
                // deep review 2026-11-27 G13: stop after close() instead of emitting the rest of the current (already closed)
                // mapped stream, as flatmap/flatMapArray do. closeResource() is final in SequentialFlatMapObjIterator, so its
                // own closed flag is read here; cur stays producer-owned (only this method clears it). next() deliberately does
                // not check it: an element hasNext() already reported before close() is still returned (test-pinned).
                if (isClosed()) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (isClosed()) {
                        break;
                    }

                    if (cursor < toIndex) {
                        final Stream<? extends R> s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 5, S-1): as Seq.flatMap and IteratorStream.flatMap. This stream itself
                        // would be closed by its own flatMap stage after the first mapped round (opening it again for the next
                        // element then failed as "already terminated"), and the returned stream itself - the stream whose
                        // iterator is this one - would make cur this iterator, so cur.hasNext() recursed until
                        // StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must not close
                        // the stream it is part of.
                        if (s == ArrayStream.this || (s instanceof final IteratorStream<?> mapped && mapped.elements == this)) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
                                hasMappedStream = false;
                                releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public R next() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.next();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public <R> Stream<R> flatmap(final Function<? super T, ? extends Collection<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<R> iter = new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;
            private Iterator<? extends R> cur = null;
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                // Review 2026-11-28: cur is read once per check, and the loop exits with curIt non-null only after
                // curIt.hasNext() returned true, so the mapped iterator is not asked a second time: a hasNext() that closes
                // this stream (or a second call) would otherwise lose the element just reported.
                Iterator<? extends R> curIt = cur;

                while (!closed && (curIt == null || !curIt.hasNext())) {
                    cur = null;
                    curIt = null;

                    // deep review 2026-11-30 G14: closed is tested again here, as IteratorStream.flatmap and Seq.flatmap do: the
                    // curIt.hasNext() call in the loop condition may itself have closed this stream, and the mapper must not be
                    // called (nor another element taken) after that.
                    if (cursor >= toIndex || closed) {
                        break;
                    }

                    final Collection<? extends R> c = mapper.apply(elements[cursor++]);

                    if (closed) {
                        break;
                    }

                    cur = N.isEmpty(c) ? null : c.iterator();
                    curIt = cur;
                }

                // The mapped iterator's hasNext() may itself close this stream. An exhausted or closed iterator must not
                // retain the mapped collection.
                if (closed || curIt == null) {
                    cur = null;
                    return false;
                }

                return true;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (closed) {
                    cur = null;
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                Iterator<? extends R> it = cur;
                // The mapped iterator's hasNext() may itself close this stream: then hasNext() below reports the end.
                if (it == null || !it.hasNext() || closed) {
                    if (!hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    it = cur;
                    if (it == null) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return it.next();
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @SuppressFBWarnings
    @Override
    public <R> Stream<R> flatMapArray(final Function<? super T, R[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Stop iteration and release the current chunk once closed so an iterator obtained before close() emits no more elements.
        final ObjIteratorEx<R> iter = new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;
            private R[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                while (idx >= len && !closed) {
                    cur = null;

                    if (cursor < toIndex) {
                        cur = mapper.apply(elements[cursor++]);
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        break;
                    }
                }

                if (closed) {
                    // Closed before this call or by the mapper: drop the mapped array and stop.
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                return idx < len;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final R[] a = cur;
                final int i = idx;
                if (a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                return a[i];
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                len = 0;
                // idx is left as is: a close() racing with next() must not reset it and make next() re-emit element 0.
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public CharStream flatMapToChar(final Function<? super T, ? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = new CharIteratorEx() {
            private int cursor = fromIndex;
            private CharIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G13: set by closeResource() so an iterator obtained before close() stops instead of
            // emitting the rest of the current (already closed) mapped stream, as flatMapArrayToChar/flatmap do. A plain field
            // (no per-element volatile read): a close() from another thread is seen on a best-effort basis, and cur stays
            // producer-owned (only hasNext() clears it), as SequentialMappedStreamHolder requires. next*() deliberately does
            // not check it: an element hasNext() already reported before close() is still returned (test-pinned).
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (mappedStream.isClosed()) {
                        break;
                    }

                    if (cursor < toIndex) {
                        final CharStream s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no CharStream, so it cannot be returned.)
                        if (s instanceof final IteratorCharStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
                                hasMappedStream = false;
                                mappedStream.releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextChar();
            }

            @Override
            public void closeResource() {
                closed = true;
                mappedStream.close();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    mappedStream.release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public CharStream flatMapArrayToChar(final Function<? super T, char[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToChar(mapper);
        }

        // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in ArrayIntStream.flatMapArray(), so an iterator
        // obtained before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private char[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                while (idx >= len && !closed) {
                    cur = null;

                    if (cursor < toIndex) {
                        cur = mapper.apply(elements[cursor++]);
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        break;
                    }
                }

                if (closed) {
                    // Closed before this call or by the mapper: drop the mapped array and stop.
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                return idx < len;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char[] a = cur;
                final int i = idx;
                if (a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                return a[i];
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                len = 0;
                // idx is left as is: a close() racing with next() must not reset it and make next() re-emit element 0.
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public ByteStream flatMapToByte(final Function<? super T, ? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ByteIteratorEx iter = new ByteIteratorEx() {
            private int cursor = fromIndex;
            private ByteIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G13: stops this iterator after close(), as in flatMapToChar() above.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (mappedStream.isClosed()) {
                        break;
                    }

                    if (cursor < toIndex) {
                        final ByteStream s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no ByteStream, so it cannot be returned.)
                        if (s instanceof final IteratorByteStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
                                hasMappedStream = false;
                                mappedStream.releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextByte();
            }

            @Override
            public void closeResource() {
                closed = true;
                mappedStream.close();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    mappedStream.release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public ByteStream flatMapArrayToByte(final Function<? super T, byte[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToByte(mapper);
        }

        // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in ArrayIntStream.flatMapArray(), so an iterator
        // obtained before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final ByteIteratorEx iter = new ByteIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private byte[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                while (idx >= len && !closed) {
                    cur = null;

                    if (cursor < toIndex) {
                        cur = mapper.apply(elements[cursor++]);
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        break;
                    }
                }

                if (closed) {
                    // Closed before this call or by the mapper: drop the mapped array and stop.
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                return idx < len;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final byte[] a = cur;
                final int i = idx;
                if (a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                return a[i];
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                len = 0;
                // idx is left as is: a close() racing with next() must not reset it and make next() re-emit element 0.
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public ShortStream flatMapToShort(final Function<? super T, ? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ShortIteratorEx iter = new ShortIteratorEx() {
            private int cursor = fromIndex;
            private ShortIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G13: stops this iterator after close(), as in flatMapToChar() above.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (mappedStream.isClosed()) {
                        break;
                    }

                    if (cursor < toIndex) {
                        final ShortStream s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no ShortStream, so it cannot be returned.)
                        if (s instanceof final IteratorShortStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
                                hasMappedStream = false;
                                mappedStream.releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextShort();
            }

            @Override
            public void closeResource() {
                closed = true;
                mappedStream.close();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    mappedStream.release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public ShortStream flatMapArrayToShort(final Function<? super T, short[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToShort(mapper);
        }

        // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in ArrayIntStream.flatMapArray(), so an iterator
        // obtained before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final ShortIteratorEx iter = new ShortIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private short[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                while (idx >= len && !closed) {
                    cur = null;

                    if (cursor < toIndex) {
                        cur = mapper.apply(elements[cursor++]);
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        break;
                    }
                }

                if (closed) {
                    // Closed before this call or by the mapper: drop the mapped array and stop.
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                return idx < len;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final short[] a = cur;
                final int i = idx;
                if (a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                return a[i];
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                len = 0;
                // idx is left as is: a close() racing with next() must not reset it and make next() re-emit element 0.
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public IntStream flatMapToInt(final Function<? super T, ? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new IntIteratorEx() {
            private int cursor = fromIndex;
            private IntIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G13: stops this iterator after close(), as in flatMapToChar() above.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (mappedStream.isClosed()) {
                        break;
                    }

                    if (cursor < toIndex) {
                        final IntStream s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no IntStream, so it cannot be returned.)
                        if (s instanceof final IteratorIntStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
                                hasMappedStream = false;
                                mappedStream.releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextInt();
            }

            @Override
            public void closeResource() {
                closed = true;
                mappedStream.close();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    mappedStream.release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public IntStream flatMapArrayToInt(final Function<? super T, int[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToInt(mapper);
        }

        // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in ArrayIntStream.flatMapArray(), so an iterator
        // obtained before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final IntIteratorEx iter = new IntIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private int[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                while (idx >= len && !closed) {
                    cur = null;

                    if (cursor < toIndex) {
                        cur = mapper.apply(elements[cursor++]);
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        break;
                    }
                }

                if (closed) {
                    // Closed before this call or by the mapper: drop the mapped array and stop.
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                return idx < len;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int[] a = cur;
                final int i = idx;
                if (a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                return a[i];
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                len = 0;
                // idx is left as is: a close() racing with next() must not reset it and make next() re-emit element 0.
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public LongStream flatMapToLong(final Function<? super T, ? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new LongIteratorEx() {
            private int cursor = fromIndex;
            private LongIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G13: stops this iterator after close(), as in flatMapToChar() above.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (mappedStream.isClosed()) {
                        break;
                    }

                    if (cursor < toIndex) {
                        final LongStream s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no LongStream, so it cannot be returned.)
                        if (s instanceof final IteratorLongStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
                                hasMappedStream = false;
                                mappedStream.releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextLong();
            }

            @Override
            public void closeResource() {
                closed = true;
                mappedStream.close();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    mappedStream.release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public LongStream flatMapArrayToLong(final Function<? super T, long[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToLong(mapper);
        }

        // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in ArrayIntStream.flatMapArray(), so an iterator
        // obtained before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private long[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                while (idx >= len && !closed) {
                    cur = null;

                    if (cursor < toIndex) {
                        cur = mapper.apply(elements[cursor++]);
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        break;
                    }
                }

                if (closed) {
                    // Closed before this call or by the mapper: drop the mapped array and stop.
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                return idx < len;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final long[] a = cur;
                final int i = idx;
                if (a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                return a[i];
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                len = 0;
                // idx is left as is: a close() racing with next() must not reset it and make next() re-emit element 0.
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public FloatStream flatMapToFloat(final Function<? super T, ? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = new FloatIteratorEx() {
            private int cursor = fromIndex;
            private FloatIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G13: stops this iterator after close(), as in flatMapToChar() above.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (mappedStream.isClosed()) {
                        break;
                    }

                    if (cursor < toIndex) {
                        final FloatStream s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no FloatStream, so it cannot be returned.)
                        if (s instanceof final IteratorFloatStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
                                hasMappedStream = false;
                                mappedStream.releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextFloat();
            }

            @Override
            public void closeResource() {
                closed = true;
                mappedStream.close();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    mappedStream.release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public FloatStream flatMapArrayToFloat(final Function<? super T, float[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToFloat(mapper);
        }

        // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in ArrayIntStream.flatMapArray(), so an iterator
        // obtained before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final FloatIteratorEx iter = new FloatIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private float[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                while (idx >= len && !closed) {
                    cur = null;

                    if (cursor < toIndex) {
                        cur = mapper.apply(elements[cursor++]);
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        break;
                    }
                }

                if (closed) {
                    // Closed before this call or by the mapper: drop the mapped array and stop.
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                return idx < len;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float[] a = cur;
                final int i = idx;
                if (a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                return a[i];
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                len = 0;
                // idx is left as is: a close() racing with next() must not reset it and make next() re-emit element 0.
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public DoubleStream flatMapToDouble(final Function<? super T, ? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final DoubleIteratorEx iter = new DoubleIteratorEx() {
            private int cursor = fromIndex;
            private DoubleIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G13: stops this iterator after close(), as in flatMapToChar() above.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                if (cur == null || !cur.hasNext()) {
                    return advanceMapped();
                }

                return cur != null;
            }

            private boolean advanceMapped() {
                do {
                    closeMappedStream();

                    if (mappedStream.isClosed()) {
                        break;
                    }

                    if (cursor < toIndex) {
                        final DoubleStream s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no DoubleStream, so it cannot be returned.)
                        if (s instanceof final IteratorDoubleStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
                                hasMappedStream = false;
                                mappedStream.releaseOnFailure(e);
                                throw e;
                            }
                        }
                    } else {
                        cur = null;
                        break;
                    }
                } while (cur == null || !cur.hasNext());

                return cur != null;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextDouble();
            }

            @Override
            public void closeResource() {
                closed = true;
                mappedStream.close();
            }

            private void closeMappedStream() {
                cur = null;

                if (hasMappedStream) {
                    hasMappedStream = false;
                    mappedStream.release();
                }
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public DoubleStream flatMapArrayToDouble(final Function<? super T, double[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToDouble(mapper);
        }

        // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in ArrayIntStream.flatMapArray(), so an iterator
        // obtained before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final DoubleIteratorEx iter = new DoubleIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private double[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                while (idx >= len && !closed) {
                    cur = null;

                    if (cursor < toIndex) {
                        cur = mapper.apply(elements[cursor++]);
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        break;
                    }
                }

                if (closed) {
                    // Closed before this call or by the mapper: drop the mapped array and stop.
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                return idx < len;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double[] a = cur;
                final int i = idx;
                if (a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                return a[i];
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                len = 0;
                // idx is left as is: a close() racing with next() must not reset it and make next() re-emit element 0.
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public Stream<List<T>> split(final int chunkSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(chunkSize, cs.chunkSize);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;
            // deep review 2026-11-30 G14: the copy chunk of rangeToList(), kept for the next chunk list so that a long chunk
            // costs no second allocation. It only ever holds elements of the backing array, which this iterator pins anyway.
            private ArrayReadSource<T> copyChunk;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public List<T> next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int from = cursor;
                cursor = chunkSize < toIndex - from ? from + chunkSize : toIndex;

                if (copyChunk == null && cursor - from >= MIN_BULK_COPY_LENGTH) {
                    copyChunk = newCopyChunk();
                }

                // rangeToList copies into a mutable ArrayList, matching every other split route. Array.asList would
                // hand back a fixed-size Arrays$ArrayList, and StreamBase.slice an ImmutableList view over the
                // caller's own array - see the same reasoning at split(Predicate) below.
                return rangeToList(elements, from, cursor, copyChunk);
            }

            @Override
            public long count() {
                // IteratorEx.count() must consume the iterator, so drain the cursor
                // before returning (a subsequent hasNext() must return false).
                final long len = toIndex - cursor; //NOSONAR
                cursor = toIndex;
                return len % chunkSize == 0 ? len / chunkSize : len / chunkSize + 1;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                final long len = toIndex - cursor; //NOSONAR
                final long advance = n <= len / chunkSize ? n * chunkSize : len;
                cursor = (int) (cursor + Math.min(advance, Integer.MAX_VALUE - cursor));
            }
        }, false, null);
    }

    @Override
    public <C extends Collection<T>> Stream<C> split(final int chunkSize, final IntFunction<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(chunkSize, cs.chunkSize);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public C next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int from = cursor;
                final int to = chunkSize < toIndex - from ? from + chunkSize : toIndex;
                final C result = N.requireNonNull(collectionSupplier.apply(to - from), "collectionSupplier returned null");

                for (int i = from; i < to; i++) {
                    result.add(elements[i]); //NOSONAR
                }

                // deep review 2026-12-04 G14: the cursor passes the chunk only once the chunk is complete, as in sliding(..),
                // so that a next() retried after a failing add() builds the same chunk again. It used to stop at the failing
                // element: the elements of the chunk added before it were lost with the failed collection, and the retry
                // started a shifted chunk there (every later chunk was shifted too).
                cursor = to;

                return result;
            }

            @Override
            public long count() {
                // IteratorEx.count() must consume the iterator, so drain the cursor
                // before returning (a subsequent hasNext() must return false).
                final long len = toIndex - cursor; //NOSONAR
                cursor = toIndex;
                return len % chunkSize == 0 ? len / chunkSize : len / chunkSize + 1;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                final long len = toIndex - cursor; //NOSONAR
                final long advance = n <= len / chunkSize ? n * chunkSize : len;
                cursor = (int) (cursor + Math.min(advance, Integer.MAX_VALUE - cursor));
            }
        }, false, null);
    }

    @Override
    public <R> Stream<R> split(final int chunkSize, final Collector<? super T, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(chunkSize, cs.chunkSize);
        checkArgNotNull(collector, cs.collector);

        final Supplier<Object> supplier;
        final BiConsumer<Object, ? super T> accumulator;
        final Function<Object, R> finisher;
        final boolean identityFinish;

        // Collector accessors are user code too; a setup failure must release the source.
        try {
            supplier = (Supplier<Object>) collector.supplier();
            accumulator = (BiConsumer<Object, ? super T>) collector.accumulator();
            identityFinish = isIdentityFinish(collector);
            finisher = identityFinish ? null : (Function<Object, R>) collector.finisher();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int from = cursor;
                final int to = chunkSize < toIndex - from ? from + chunkSize : toIndex;
                final Object container = supplier.get();

                for (int i = from; i < to; i++) {
                    accumulator.accept(container, elements[i]);
                }

                // deep review 2026-12-04 G14: as in split(int, IntFunction) above - a next() retried after a failing
                // accumulator builds the same chunk again (the finisher below runs after the cursor move, as before).
                cursor = to;

                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return identityFinish ? (R) container : finisher.apply(container);
            }

            @Override
            public long count() {
                // IteratorEx.count() must consume the iterator, so drain the cursor
                // before returning (a subsequent hasNext() must return false).
                final long len = toIndex - cursor; //NOSONAR
                cursor = toIndex;
                return len % chunkSize == 0 ? len / chunkSize : len / chunkSize + 1;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                final long len = toIndex - cursor; //NOSONAR
                final long advance = n <= len / chunkSize ? n * chunkSize : len;
                cursor = (int) (cursor + Math.min(advance, Integer.MAX_VALUE - cursor));
            }
        }, false, null);
    }

    @Override
    public Stream<List<T>> split(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;
            private boolean preCondition = false;
            // The element that ended the previous group has already been tested (its result is the flipped
            // preCondition), so the predicate is evaluated exactly once per element, as in Seq.split(Predicate).
            private boolean nextTested = false;
            // deep review 2026-11-30 G14: reused copy chunk, as in split(int) above.
            private ArrayReadSource<T> copyChunk;
            // deep review 2026-11-30 G14: the start of the group being read is a field, not a local of next(), so that a
            // predicate failure in the middle of a group does not lose the elements already passed: the retried next()
            // tests the failing element again and continues the same group, as IteratorStream and Seq do. (A retry used
            // to return a truncated group that started at the failing element.) Equal to cursor between two groups.
            private int groupFrom = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public List<T> next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int from = groupFrom;

                while (cursor < toIndex) {
                    if (from == cursor) {
                        if (nextTested) {
                            nextTested = false;
                        } else {
                            preCondition = predicate.test(elements[cursor]);
                        }
                    } else if (predicate.test(elements[cursor]) != preCondition) {
                        preCondition = !preCondition;
                        nextTested = true;
                        break;
                    }

                    cursor++;
                }

                groupFrom = cursor;

                if (copyChunk == null && cursor - from >= MIN_BULK_COPY_LENGTH) {
                    copyChunk = newCopyChunk();
                }

                // rangeToList copies. StreamBase.slice would return an ImmutableList VIEW over `elements`,
                // which is the caller's own array: the chunk would be unmodifiable (unlike every other
                // split route) and would keep changing if the caller mutated that array afterwards.
                return rangeToList(elements, from, cursor, copyChunk);
            }
        }, false, null);
    }

    @Override
    public <C extends Collection<T>> Stream<C> split(final Predicate<? super T> predicate, final Supplier<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;
            private boolean preCondition = false;
            // The element that ended the previous group has already been tested (its result is the flipped
            // preCondition), so the predicate is evaluated exactly once per element, as in Seq.split(Predicate).
            private boolean nextTested = false;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            // deep review 2026-11-30 G14: the group being read is kept in fields until it is returned, not in locals of
            // next(), so that a predicate or add failure in the middle of a group does not lose the elements already
            // added: the retried next() handles the failing element again and continues the same group, as
            // IteratorStream and Seq do. (A retry used to return a truncated group that started at the failing element.)
            private C group = null;
            // True once the group in progress holds an element (preCondition is then the condition of that group).
            private boolean groupOpen = false;

            @Override
            public C next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (group == null) {
                    group = N.requireNonNull(collectionSupplier.get(), "collectionSupplier returned null");
                }

                final C result = group;

                while (cursor < toIndex) {
                    if (!groupOpen) {
                        if (nextTested) {
                            nextTested = false;
                        } else {
                            preCondition = predicate.test(elements[cursor]);
                        }

                        result.add(elements[cursor]);
                        cursor++;
                        groupOpen = true;
                    } else if (predicate.test(elements[cursor]) == preCondition) {
                        result.add(elements[cursor]);
                        cursor++;
                    } else {
                        preCondition = !preCondition;
                        nextTested = true;
                        break;
                    }
                }

                group = null;
                groupOpen = false;
                return result;
            }
        }, false, null);
    }

    @Override
    public <R> Stream<R> split(final Predicate<? super T> predicate, final Collector<? super T, ?, R> collector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(collector, cs.collector);

        final Supplier<Object> supplier;
        final BiConsumer<Object, ? super T> accumulator;
        final Function<Object, R> finisher;
        final boolean identityFinish;

        // Collector accessors are user code too; a setup failure must release the source.
        try {
            supplier = (Supplier<Object>) collector.supplier();
            accumulator = (BiConsumer<Object, ? super T>) collector.accumulator();
            identityFinish = isIdentityFinish(collector);
            finisher = identityFinish ? null : (Function<Object, R>) collector.finisher();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;
            private boolean preCondition = false;
            // The element that ended the previous group has already been tested (its result is the flipped
            // preCondition), so the predicate is evaluated exactly once per element, as in Seq.split(Predicate).
            private boolean nextTested = false;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            // deep review 2026-11-30 G14: the container of the group being read is kept in fields until the group is
            // complete, as in split(Predicate, Supplier) above, so that a retried next() continues the same group after a
            // predicate or accumulator failure. A collector may supply a null container, hence the separate flag.
            private Object group = null;
            private boolean hasGroup = false;
            // True once the group in progress holds an element (preCondition is then the condition of that group).
            private boolean groupOpen = false;

            @Override
            public R next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!hasGroup) {
                    group = supplier.get();
                    hasGroup = true;
                }

                final Object container = group;

                while (cursor < toIndex) {
                    if (!groupOpen) {
                        if (nextTested) {
                            nextTested = false;
                        } else {
                            preCondition = predicate.test(elements[cursor]);
                        }

                        accumulator.accept(container, elements[cursor]);
                        cursor++;
                        groupOpen = true;
                    } else if (predicate.test(elements[cursor]) == preCondition) {
                        accumulator.accept(container, elements[cursor]);
                        cursor++;
                    } else {
                        preCondition = !preCondition;
                        nextTested = true;
                        break;
                    }
                }

                // Released before the finisher runs: if it throws, a retried next() starts the following group instead of
                // adding to the container of the failed one.
                group = null;
                hasGroup = false;
                groupOpen = false;

                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return identityFinish ? (R) container : finisher.apply(container);
            }
        }, false, null);
    }

    /**
     * Splits this stream at the given {@code position} into a stream of exactly two streams:
     * the first containing elements {@code [0, position)} and the second containing
     * elements {@code [position, size)}.
     *
     * <p>This is a stateful intermediate operation. A position beyond the stream's size
     * causes the second sub-stream to be empty.
     *
     * @param position the split point (exclusive end for the first sub-stream); must be
     *                 non-negative
     * @return a stream of two sub-streams split at {@code position}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code position} is negative.
     */
    @SuppressWarnings("unchecked")
    @Override
    public Stream<Stream<T>> splitAt(final int position) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        // Transfer source close handlers only when the second half is pulled and has elements (r144 behaviour): when it
        // is empty the source handlers stay with the outer stream and run when it closes.
        final MutableBoolean sourceCloseHandlersTransferred = MutableBoolean.of(false);
        final LocalRunnable closeSource = newCloseHandler(this);
        final Deque<LocalRunnable> sourceCloseHandlers = new LocalArrayDeque<>(1);
        sourceCloseHandlers.add(closeSource);
        final Deque<LocalRunnable> outerCloseHandlers = new LocalArrayDeque<>(1);
        outerCloseHandlers.add(LocalRunnable.wrap((Runnable) () -> {
            if (!sourceCloseHandlersTransferred.value()) {
                closeSource.run();
            }
        }));

        final int middleIndex = position < toIndex - fromIndex ? fromIndex + position : toIndex;
        final boolean secondHasRemainder = middleIndex != toIndex;

        return newStreamWithTransferredCloseHandlers(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < 2;
            }

            @Override
            public Stream<T> next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Stream<T> result;
                if (cursor == 0) {
                    result = fromIndex == middleIndex ? newStreamWithTransferredCloseHandlers((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator(), null)
                            : newStreamWithTransferredCloseHandlers(elements, fromIndex, middleIndex, isSorted(), comparator(), null);
                } else {
                    result = !secondHasRemainder ? newStreamWithTransferredCloseHandlers((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator(), null)
                            : newStreamWithTransferredCloseHandlers(elements, middleIndex, toIndex, isSorted(), comparator(), sourceCloseHandlers);

                    if (secondHasRemainder) {
                        sourceCloseHandlersTransferred.setTrue();
                    }
                }

                cursor++;
                return result;
            }

            @Override
            public long count() {
                if (cursor >= 2) {
                    return 0;
                }

                final long ret = 2 - cursor;
                cursor = 2;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= 2) {
                    return;
                }

                cursor = n >= 2 - cursor ? 2 : cursor + (int) n;
            }
        }, false, null, outerCloseHandlers);
    }

    @Override
    public <C extends Collection<T>> Stream<C> sliding(final int windowSize, final int increment, final IntFunction<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkSlidingWindowSize(windowSize, increment);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public C next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final C result = N.requireNonNull(collectionSupplier.apply(Math.min(windowSize, toIndex - cursor)), "collectionSupplier returned null");

                for (int i = cursor, to = windowSize < toIndex - cursor ? cursor + windowSize : toIndex; i < to; i++) {
                    result.add(elements[i]); //NOSONAR
                }

                cursor = increment < toIndex - cursor && windowSize < toIndex - cursor ? cursor + increment : toIndex;

                return result;
            }

            @Override
            public long count() {
                final long ret = countSlidingWindows(toIndex - cursor, windowSize, increment);
                cursor = toIndex;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                // count() drains (sets cursor=toIndex), so compute the remaining-window
                // count locally without touching iterator state.
                final long remaining = countSlidingWindows(toIndex - cursor, windowSize, increment);
                if (n >= remaining) {
                    cursor = toIndex;
                } else {
                    cursor += (int) (n * increment);
                }
            }

        }, false, null);
    }

    @Override
    public <R> Stream<R> sliding(final int windowSize, final int increment, final Collector<? super T, ?, R> collector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkSlidingWindowSize(windowSize, increment);
        checkArgNotNull(collector, cs.collector);

        final Supplier<Object> supplier;
        final BiConsumer<Object, ? super T> accumulator;
        final Function<Object, R> finisher;
        final boolean identityFinish;

        // Collector accessors are user code too; a setup failure must release the source.
        try {
            supplier = (Supplier<Object>) collector.supplier();
            accumulator = (BiConsumer<Object, ? super T>) collector.accumulator();
            identityFinish = isIdentityFinish(collector);
            finisher = identityFinish ? null : (Function<Object, R>) collector.finisher();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Object container = supplier.get();

                for (int i = cursor, to = windowSize < toIndex - cursor ? cursor + windowSize : toIndex; i < to; i++) {
                    accumulator.accept(container, elements[i]);
                }

                cursor = increment < toIndex - cursor && windowSize < toIndex - cursor ? cursor + increment : toIndex;

                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return identityFinish ? (R) container : finisher.apply(container);
            }

            @Override
            public long count() {
                final long ret = countSlidingWindows(toIndex - cursor, windowSize, increment);
                cursor = toIndex;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                // count() drains (sets cursor=toIndex), so compute the remaining-window
                // count locally without touching iterator state.
                final long remaining = countSlidingWindows(toIndex - cursor, windowSize, increment);
                if (n >= remaining) {
                    cursor = toIndex;
                } else {
                    cursor += (int) (n * increment);
                }
            }

        }, false, null);
    }

    /**
     * @throws IllegalArgumentException if {@code windowSize} or {@code increment} is not positive.
     */
    private void checkSlidingWindowSize(final int windowSize, final int increment) throws IllegalArgumentException {
        checkArgument(windowSize > 0 && increment > 0, "windowSize=%s and increment=%s must be bigger than 0", windowSize, increment);
    }

    /**
     * Returns a stream consisting of the distinct elements of this stream, preserving encounter order.
     * Equality and hashing, rather than ordering equivalence, determine whether elements are duplicates.
     * This remains true for naturally sorted streams because a type's natural ordering is not required
     * to be consistent with {@link Object#equals(Object)}. Array elements are an exception to plain
     * {@code equals}: two arrays are duplicates when their contents are equal (as by
     * {@link N#deepEquals(Object, Object)}), not only when they are the same instance.
     *
     * <p>This is a stateful intermediate operation that maintains a set of previously seen elements.
     *
     * @return a new stream containing only the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Stream<T> distinct() throws IllegalStateException {
        assertNotClosed();

        if (toIndex - fromIndex <= 1) {
            return newStream(elements, fromIndex, toIndex, isSorted(), comparator());
        }

        // A sorted stream cannot safely use adjacent equality alone: Comparable explicitly permits
        // orderings that are inconsistent with equals, so equal elements need not be adjacent.
        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() {
            private Set<Object> seen = null;
            private boolean seenInitialized = false;
            private int cursor = fromIndex;
            private Object next = NONE;
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (next == NONE) {
                    Set<Object> s = seen;
                    if (!seenInitialized && cursor < toIndex) {
                        seenInitialized = true;
                        seen = s = N.newHashSet();
                    }

                    while (!closed && s != null && cursor < toIndex) {
                        final T candidate = elements[cursor++];
                        final boolean added = s.add(hashKey(candidate));

                        if (closed) {
                            seen = null;
                            next = NONE;
                            return false;
                        }

                        if (added) {
                            next = candidate;
                            break;
                        }
                    }

                    if (next == NONE) {
                        seen = null;
                    }
                }

                return !closed && next != NONE;
            }

            @SuppressWarnings("unchecked")
            @Override
            public T next() throws NoSuchElementException {
                if (closed || (next == NONE && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Object ret = next;
                if (ret == NONE) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                next = NONE;
                if (cursor >= toIndex) {
                    seen = null;
                }
                return (T) ret;
            }

            @Override
            public void closeResource() {
                closed = true;
                seen = null;
                next = NONE;
                cursor = toIndex;
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    /**
     * Returns a stream consisting of at most {@code maxSize} elements from the start of this stream.
     *
     * <p>This is a short-circuit stateful intermediate operation. If this stream already contains
     * at most {@code maxSize} elements, {@code this} is returned unchanged (no copy). Otherwise a new
     * view over the first {@code maxSize} elements of the same backing array is created (an empty stream
     * when {@code maxSize} is zero). The sorted state and comparator are preserved.
     *
     * @param maxSize the maximum number of elements the returned stream may contain; must be
     *                non-negative
     * @return a stream containing at most {@code maxSize} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    @SuppressWarnings("unchecked")
    @Override
    public Stream<T> limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (toIndex - fromIndex <= maxSize) {
            return this;
        } else if (maxSize == 0) {
            return newStream((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator());
        }

        return newStream(elements, fromIndex, (int) (fromIndex + maxSize), isSorted(), comparator());
    }

    /**
     * Returns a stream that skips the first {@code n} elements of this stream.
     *
     * <p>This is a stateful intermediate operation. If {@code n} is zero or the stream is
     * already empty, {@code this} is returned unchanged. Otherwise a new view over the
     * same backing array starting at {@code fromIndex + n} is created (an empty stream when
     * {@code n} is not less than the number of elements). No skipped element is read, and the
     * sorted state and comparator are preserved.
     *
     * @param n the number of leading elements to skip; must be non-negative
     * @return a stream consisting of the remaining elements after skipping {@code n}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @SuppressWarnings("unchecked")
    @Override
    public Stream<T> skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0 || fromIndex == toIndex) {
            return this;
        }

        if (n >= toIndex - fromIndex) {
            return newStream((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator());
        } else {
            return newStream(elements, (int) (fromIndex + n), toIndex, isSorted(), comparator());
        }
    }

    @SuppressWarnings("unchecked")
    @Override
    public Stream<T> top(final int n, final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0 || fromIndex == toIndex) {
            return newStream((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator());
        }

        if (n >= toIndex - fromIndex) {
            return newStream(elements, fromIndex, toIndex, isSorted(), comparator());
        } else if (isSorted() && isSameComparator(comparator, comparator())) {
            return newStream(elements, toIndex - n, toIndex, isSorted(), comparator());
        }

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private boolean initialized = false;
            private List<T> sortedTopElements;
            private int cursor = 0;
            private int to;
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (!initialized) {
                    init();
                }

                return !closed && cursor < to;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                final List<T> topList = sortedTopElements;
                final int idx = cursor;
                if (closed || topList == null || idx >= to) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cursor = idx + 1;
                final T ret = topList.get(idx);

                if (cursor >= to) {
                    sortedTopElements = null;
                    cursor = 0;
                    to = 0;
                }

                return ret;
            }

            @Override
            public long count() {
                if (closed) {
                    return 0;
                }

                if (!initialized) {
                    init();
                }

                if (closed) {
                    return 0;
                }

                final long ret = to - cursor;
                sortedTopElements = null;
                cursor = 0;
                to = 0;
                return ret;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || closed) {
                    return;
                }

                if (!initialized) {
                    init();
                }

                if (closed) {
                    return;
                }

                final long remaining = to - cursor;
                cursor = n >= remaining ? to : (int) (cursor + Math.min(n, Integer.MAX_VALUE - cursor));

                if (cursor >= to) {
                    sortedTopElements = null;
                    cursor = 0;
                    to = 0;
                }
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // Selection finishes before the cursor moves, so a comparator failure leaves the skip position unchanged.
                return true;
            }

            @Override
            public <A> A[] toArray(A[] a) {
                N.requireNonNull(a, cs.a);

                if (closed) {
                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                if (!initialized) {
                    init();
                }

                final List<T> topList = sortedTopElements;
                if (closed || topList == null || cursor >= to) {
                    sortedTopElements = null;
                    cursor = 0;
                    to = 0;

                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                final int len = to - cursor;
                a = a.length >= len ? a : (A[]) N.newArray(a.getClass().getComponentType(), len);

                for (int i = 0; i < len; i++) {
                    a[i] = (A) topList.get(cursor + i);
                }

                if (a.length > len) {
                    a[len] = null;
                }

                sortedTopElements = null;
                cursor = 0;
                to = 0;
                return a;
            }

            // deep review 2026-11-27 G13: N.top already built a fresh, exactly sized ArrayList that only this iterator
            // references, so hand it over when nothing was consumed yet (as ArrayIntStream.top() hands over its array)
            // instead of copying it element by element into the unsized list of the inherited toList().
            @Override
            public List<T> toList() {
                if (closed) {
                    return new ArrayList<>(0);
                }

                if (!initialized) {
                    init();
                }

                final List<T> topList = sortedTopElements;
                final int c = cursor;
                final int end = to;

                sortedTopElements = null;
                cursor = 0;
                to = 0;

                if (closed || topList == null || c >= end) {
                    return new ArrayList<>(0);
                }

                return c == 0 && end == topList.size() && topList instanceof ArrayList ? topList : new ArrayList<>(topList.subList(c, end));
            }

            @Override
            public void closeResource() {
                closed = true;
                sortedTopElements = null;
                to = 0;
            }

            private void init() {
                if (!initialized) {
                    final List<T> selected = N.top(elements, fromIndex, toIndex, n, comparator);

                    if (closed) {
                        sortedTopElements = null;
                        to = 0;
                    } else {
                        sortedTopElements = selected;
                        to = selected.size();
                    }

                    initialized = true;
                }
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    /**
     * Returns a stream that performs the given action on each element as elements are consumed.
     *
     * <p>This is a stateless intermediate operation intended primarily for debugging.
     * The sorted state and comparator are preserved in the returned stream.
     *
     * @param action the action to perform on each element
     * @return a new stream that passes each element through {@code action} before yielding it
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public Stream<T> onEach(final Consumer<? super T> action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Consume first, then run the action (as the primitive Array streams do): the action receives exactly the
                // element returned, and an action that throws does not leave the cursor on that element for a retry.
                final T next = elements[cursor++];
                action.accept(next);
                return next;
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                final int maxLen = toIndex - cursor;
                if (maxLen <= 0) {
                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                final A[] buf = a.length >= maxLen ? a : (A[]) N.newArray(a.getClass().getComponentType(), maxLen);
                int idx = 0;

                while (cursor < toIndex) {
                    final T next = elements[cursor++];
                    action.accept(next);
                    buf[idx++] = (A) next;
                }

                return finishToArray(a, buf, idx);
            }

            // deep review 2026-11-27 G13: presized like map(); the action still runs once per element, in order.
            @Override
            public List<T> toList() {
                final List<T> result = new ArrayList<>(toIndex - cursor);

                while (cursor < toIndex) {
                    final T next = elements[cursor++];
                    action.accept(next);
                    result.add(next);
                }

                return result;
            }
        }, isSorted(), comparator());
    }

    @Override
    public <E extends Exception, E2 extends Exception> void forEach(final Throwables.Consumer<? super T, E> action, final Throwables.Runnable<E2> onComplete)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(action, cs.action);
        checkArgNotNull(onComplete, cs.onComplete);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                action.accept(elements[i]);
            }

            onComplete.run();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <U, E extends Exception, E2 extends Exception> void forEach(final Throwables.Function<? super T, ? extends Iterable<? extends U>, E> flatMapper,
            final Throwables.BiConsumer<? super T, ? super U, E2> action) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(flatMapper, cs.flatMapper);
        checkArgNotNull(action, cs.action);

        Iterable<? extends U> c = null;

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                c = flatMapper.apply(elements[i]);

                if (c != null) {
                    for (final U u : c) {
                        action.accept(elements[i], u);
                    }
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <T2, T3, E extends Exception, E2 extends Exception, E3 extends Exception> void forEach(
            final Throwables.Function<? super T, ? extends Iterable<T2>, E> flatMapper,
            final Throwables.Function<? super T2, ? extends Iterable<T3>, E2> flatMapper2,
            final Throwables.TriConsumer<? super T, ? super T2, ? super T3, E3> action) throws IllegalStateException, IllegalArgumentException, E, E2, E3 {
        assertNotClosed();

        checkArgNotNull(flatMapper, cs.flatMapper);
        checkArgNotNull(flatMapper2, cs.flatMapper2);
        checkArgNotNull(action, cs.action);

        Iterable<T2> c2 = null;
        Iterable<T3> c3 = null;

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                c2 = flatMapper.apply(elements[i]);

                if (c2 != null) {
                    for (final T2 t2 : c2) {
                        c3 = flatMapper2.apply(t2);

                        if (c3 != null) {
                            for (final T3 t3 : c3) {
                                action.accept(elements[i], t2, t3);
                            }
                        }
                    }
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <E extends Exception> void forEachPair(final int increment, final Throwables.BiConsumer<? super T, ? super T, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(action, cs.action);

        final int windowSize = 2;

        try {
            int cursor = fromIndex;

            while (cursor < toIndex) {
                action.accept(elements[cursor], cursor < toIndex - 1 ? elements[cursor + 1] : null);

                cursor = increment < toIndex - cursor && windowSize < toIndex - cursor ? cursor + increment : toIndex;
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <E extends Exception> void forEachTriple(final int increment, final Throwables.TriConsumer<? super T, ? super T, ? super T, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(action, cs.action);

        final int windowSize = 3;

        try {
            int cursor = fromIndex;

            while (cursor < toIndex) {
                action.accept(elements[cursor], cursor < toIndex - 1 ? elements[cursor + 1] : null, cursor < toIndex - 2 ? elements[cursor + 2] : null);

                cursor = increment < toIndex - cursor && windowSize < toIndex - cursor ? cursor + increment : toIndex;
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    protected Object[] toArray(final boolean closeStream) throws IllegalStateException {
        assertNotClosed();

        try {
            // Always an exact Object[] as BaseStream.toArray() documents (and IteratorStream returns), never the backing
            // array's runtime type: a String[] copy would throw ArrayStoreException when callers store other objects.
            return fromIndex == toIndex ? N.EMPTY_OBJECT_ARRAY : Arrays.copyOfRange(elements, fromIndex, toIndex, Object[].class);
        } catch (final Throwable e) {
            if (closeStream) {
                closeAfterFailure(e);
            }

            throw e;
        } finally {
            if (closeStream) {
                close();
            }
        }
    }

    /**
     * Copies all elements of this stream into the given array, in encounter order, and returns it.
     * If {@code a} is too short to hold every element, a new array of the same runtime component type
     * and of exactly the required length is allocated and returned instead.
     *
     * <p>Unlike {@link java.util.Collection#toArray(Object[])}, no trailing {@code null} terminator is
     * written when {@code a} is longer than this stream; slots beyond the copied elements keep their
     * previous values.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param <A> the component type of the target array
     * @param a the array into which the elements are copied, if it is large enough; must not be {@code null}
     * @return {@code a} if it was large enough, otherwise a newly allocated array holding all elements
     * @throws IllegalStateException if the stream is already closed
     * @throws NullPointerException if {@code a} is {@code null}.
     * @throws ArrayStoreException if an element of this stream cannot be stored in an array of type {@code A}
     * @see #toArray(IntFunction)
     */
    <A> A[] toArray(A[] a) throws IllegalStateException, NullPointerException, ArrayStoreException {
        assertNotClosed();

        try {
            N.requireNonNull(a, cs.a);

            if (a.length < (toIndex - fromIndex)) {
                a = N.newArray(a.getClass().getComponentType(), toIndex - fromIndex);
            }

            N.copy(elements, fromIndex, a, 0, toIndex - fromIndex);

            return a;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an array containing all elements of this stream, using the provided generator
     * to allocate the returned array.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * <p>Unlike the JDK, a generator that ignores its length argument is tolerated (test-pinned): a shorter
     * array is replaced by one of the exact length with the same component type, and a longer one is filled
     * from index 0 and returned with its tail untouched.
     *
     * @param <A> the component type of the array
     * @param generator a function that produces a new array of the desired type and the
     *                  provided length
     * @return an array containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code generator} is {@code null}.
     * @throws NullPointerException if {@code generator} returns {@code null} (also for an empty stream; the stream is
     *         closed).
     * @throws ArrayStoreException if an element of this stream cannot be stored in the array returned by {@code generator}
     */
    @Override
    public <A> A[] toArray(final IntFunction<A[]> generator) throws IllegalStateException, IllegalArgumentException, NullPointerException, ArrayStoreException {
        assertNotClosed();

        checkArgNotNull(generator, cs.generator);

        try {
            return toArray(N.requireNonNull(generator.apply(toIndex - fromIndex), "generator returned null"));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects all elements of this stream into a {@link List}, in encounter order.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @return a mutable {@link List} containing all stream elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public List<T> toList() throws IllegalStateException {
        assertNotClosed();

        try {
            return rangeToList(elements, fromIndex, toIndex, null);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects all elements of this stream into a {@link Set}.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     * Duplicate elements are silently discarded; iteration order of the returned
     * set is unspecified.
     *
     * @return a mutable {@link Set} containing the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Set<T> toSet() throws IllegalStateException {
        assertNotClosed();

        try {
            return N.toSet(elements, fromIndex, toIndex);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <C extends Collection<T>> C toCollection(final Supplier<? extends C> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = N.requireNonNull(supplier.get(), "supplier returned null");

            if (fromIndex == toIndex) {
                return result;
            } else if (toIndex - fromIndex == elements.length) {
                // deep review 2026-11-30 G14: a java.util.ArrayList (the exact class) only reads the array that its argument's
                // toArray() returns, so it is given the backing array itself; Arrays.asList(elements).toArray() first makes
                // a throw-away copy of the whole array (1M elements: twice the allocation and 3 times the time of toList()).
                result.addAll(result.getClass() == ArrayList.class ? new ArrayReadSource<T>(elements) : Arrays.asList(elements));
            } else if (toIndex - fromIndex >= MIN_BULK_COPY_LENGTH && result.getClass() == ArrayList.class) {
                // deep review 2026-11-30 G14: a range goes into such a list through a small chunk (see addRange), not through
                // a throw-away copy of the whole range.
                final ArrayList<T> list = (ArrayList<T>) result;
                list.ensureCapacity(list.size() + (toIndex - fromIndex));
                addRange(list, elements, fromIndex, toIndex, ArrayStream.<T> newCopyChunk());
            } else if (toIndex - fromIndex > 9 && result instanceof List) {
                // A read-only range view whose toArray() makes the only intermediate copy (List.addAll implementations
                // take c.toArray()), instead of copying the range and then letting Arrays.asList(..).toArray() copy it again.
                result.addAll(new ArrayRangeList<>(elements, fromIndex, toIndex));
            } else {
                //noinspection ManualArrayToCollectionCopy
                for (int i = fromIndex; i < toIndex; i++) {
                    result.add(elements[i]); //NOSONAR
                }
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Multiset<T> toMultiset() throws IllegalStateException {
        assertNotClosed();

        try {
            final int len = toIndex - fromIndex;
            // Small bounded initial capacity; the Multiset grows on demand.
            final Multiset<T> result = N.newMultiset(N.min(64, len / 2));

            //noinspection ManualArrayToCollectionCopy
            for (int i = fromIndex; i < toIndex; i++) {
                result.add(elements[i]); //NOSONAR
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Multiset<T> toMultiset(final Supplier<? extends Multiset<T>> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final Multiset<T> result = N.requireNonNull(supplier.get(), "supplier returned null");

            //noinspection ManualArrayToCollectionCopy
            for (int i = fromIndex; i < toIndex; i++) {
                result.add(elements[i]); //NOSONAR
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

            for (int i = fromIndex; i < toIndex; i++) {
                Collectors.merge(result, keyMapper.apply(elements[i]), valueMapper.apply(elements[i]), mergeFunction);
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <K, V, C extends Collection<V>, M extends Multimap<K, V, C>, E extends Exception, E2 extends Exception> M toMultimap(
            final Throwables.Function<? super T, ? extends K, E> keyMapper, final Throwables.Function<? super T, ? extends V, E2> valueMapper,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

            for (int i = fromIndex; i < toIndex; i++) {
                result.put(keyMapper.apply(elements[i]), valueMapper.apply(elements[i]));
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an Optional containing the first element of this stream, or an empty Optional
     * if the stream is empty.
     *
     * <p>This is a terminal short-circuit operation. The stream is closed after this call.
     *
     * @return an Optional containing the first element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws NullPointerException if the first element is {@code null}
     */
    @Override
    public Optional<T> first() throws IllegalStateException, NullPointerException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? Optional.of(elements[fromIndex]) : Optional.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an Optional containing the last element of this stream, or an empty Optional
     * if the stream is empty.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @return an Optional containing the last element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws NullPointerException if the last element is {@code null}
     */
    @Override
    public Optional<T> last() throws IllegalStateException, NullPointerException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? Optional.of(elements[toIndex - 1]) : Optional.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Optional<T> elementAt(final long position) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        try {
            if (position < toIndex - fromIndex) {
                return Optional.of(elements[fromIndex + (int) position]);
            } else {
                return Optional.empty();
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @SuppressWarnings("DuplicateThrows")
    @Override
    public Optional<T> onlyOne() throws IllegalStateException, TooManyElementsException, NullPointerException {
        assertNotClosed();

        try {
            final int size = toIndex - fromIndex;

            if (size == 0) {
                return Optional.empty();
            } else if (size == 1) {
                return Optional.of(elements[fromIndex]);
            } else {
                // deep review 2026-11-30 (round 11, E3): abbreviate each element as Seq.onlyOne does - an element's
                // toString() is arbitrary user data and may be huge or multi-line.
                throw new TooManyElementsException(
                        "There are at least two elements: " + Strings.abbreviate(N.toString(elements[fromIndex]), MAX_ELEMENT_LENGTH_IN_ERROR_MSG) + ", "
                                + Strings.abbreviate(N.toString(elements[fromIndex + 1]), MAX_ELEMENT_LENGTH_IN_ERROR_MSG));
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a left fold on the elements of this stream using the given binary operator,
     * returning an Optional containing the result, or empty if the stream is empty.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param accumulator a function that combines the running result with the next element
     * @return an Optional containing the result of folding all elements left-to-right,
     *         or an empty Optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     * @throws NullPointerException if the result of the reduction is {@code null}
     */
    @Override
    public Optional<T> foldLeft(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (fromIndex == toIndex) {
                return Optional.empty();
            }

            T result = elements[fromIndex];

            for (int i = fromIndex + 1; i < toIndex; i++) {
                result = accumulator.apply(result, elements[i]);
            }

            return Optional.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a left fold on the elements of this stream using the given accumulator function
     * and an initial identity value.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param <U> the type of the accumulated result
     * @param identity the initial accumulation value
     * @param accumulator a function combining the running result with the next element
     * @return the result of folding all elements left-to-right, starting from {@code identity}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public <U> U foldLeft(final U identity, final BiFunction<? super U, ? super T, U> accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            U result = identity;

            for (int i = fromIndex; i < toIndex; i++) {
                result = accumulator.apply(result, elements[i]);
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a right fold on the elements of this stream using the given binary operator,
     * traversing the backing array from the last element to the first.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param accumulator a function applied right-to-left as {@code accumulator.apply(runningResult, currentElement)},
     *                    seeded with the last element
     * @return an Optional containing the result of folding all elements right-to-left,
     *         or an empty Optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     * @throws NullPointerException if the final reduction result is {@code null}
     */
    @Override
    public Optional<T> foldRight(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (fromIndex == toIndex) {
                return Optional.empty();
            } else if (toIndex - fromIndex == 1) {
                return Optional.of(elements[fromIndex]);
            }

            T result = elements[toIndex - 1];

            for (int i = toIndex - 2; i >= fromIndex; i--) {
                result = accumulator.apply(result, elements[i]);
            }

            return Optional.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a right fold on the elements of this stream using the given accumulator function
     * and an initial identity value, traversing the backing array from the last element to the first.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param <U> the type of the accumulated result
     * @param identity the initial accumulation value
     * @param accumulator a function applied right-to-left as {@code accumulator.apply(runningResult, currentElement)},
     *                    starting from {@code identity}
     * @return the result of folding all elements right-to-left, starting from {@code identity}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public <U> U foldRight(final U identity, final BiFunction<? super U, ? super T, U> accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            U result = identity;

            for (int i = toIndex - 1; i >= fromIndex; i--) {
                result = accumulator.apply(result, elements[i]);
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a reduction on the elements of this stream using the given binary operator,
     * returning an Optional with the result, or empty if the stream is empty.
     * This method delegates to {@link #foldLeft(BinaryOperator)}.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param accumulator the associative function used to reduce elements
     * @return an Optional describing the reduction result, or an empty Optional if the stream
     *         is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     * @throws NullPointerException if the result of the reduction is {@code null}
     */
    @Override
    public Optional<T> reduce(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        return foldLeft(accumulator);
    }

    /**
     * Performs a reduction on the elements of this stream using the given identity value,
     * accumulator function, and combiner. In sequential mode the combiner is not used.
     * This method delegates to {@link #foldLeft(Object, BiFunction)}.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param <U> the type of the accumulated result
     * @param identity the identity value for the accumulation function
     * @param accumulator a function to integrate a stream element into the running result
     * @param combiner a function to combine two partial results (unused in sequential mode)
     * @return the result of accumulating all elements with {@code accumulator}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} or {@code combiner} is {@code null}.
     */
    @Override
    public <U> U reduce(final U identity, final BiFunction<? super U, ? super T, U> accumulator, final BinaryOperator<U> combiner)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        return foldLeft(identity, accumulator);
    }

    /**
     * Performs a mutable reduction on the elements of this stream using the given supplier,
     * accumulator, and combiner functions.
     *
     * <p>This is a terminal operation. The stream is closed after this call. In sequential
     * mode the combiner is not invoked.
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new result container
     * @param accumulator a function that folds an element into the result container
     * @param combiner a function that merges two result containers (unused in sequential mode)
     * @return the populated result container
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is
     *         {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked once per container, also for an
     *         empty stream; the stream is closed).
     */
    @Override
    public <R> R collect(final Supplier<R> supplier, final BiConsumer<? super R, ? super T> accumulator, final BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        try {
            final R result = N.requireNonNull(supplier.get(), "supplier returned null");

            for (int i = fromIndex; i < toIndex; i++) {
                accumulator.accept(result, elements[i]);
            }

            return result;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a mutable reduction on the elements of this stream using a {@link Collector}.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param <R> the type of the result
     * @param collector the {@link Collector} describing the reduction; must not be {@code null}
     * @return the result of the collection
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code collector} is {@code null}
     */
    @Override
    public <R> R collect(final Collector<? super T, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collector, cs.collector);

        final Supplier<Object> supplier;
        final BiConsumer<Object, ? super T> accumulator;
        final Function<Object, R> finisher;
        final boolean identityFinish;

        // Collector accessors are user code too; a setup failure must release the source.
        try {
            supplier = (Supplier<Object>) collector.supplier();
            accumulator = (BiConsumer<Object, ? super T>) collector.accumulator();
            identityFinish = isIdentityFinish(collector);
            finisher = identityFinish ? null : (Function<Object, R>) collector.finisher();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Object container = supplier.get();
            for (int i = fromIndex; i < toIndex; i++) {
                accumulator.accept(container, elements[i]);
            }

            // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
            // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
            return identityFinish ? (R) container : finisher.apply(container);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns a stream consisting of the last {@code n} elements of this stream.
     * If this stream contains fewer than {@code n} elements, all elements are returned.
     *
     * <p>This is an optimized intermediate operation that creates a new
     * view over the same backing array without copying elements.
     *
     * @param n the maximum number of trailing elements to include; must be non-negative
     * @return a new stream containing at most the last {@code n} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #skipLast(int)
     */
    @SuppressWarnings("unchecked")
    @Override
    public Stream<T> takeLast(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0 || fromIndex == toIndex) {
            return newStream((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator());
        } else if (toIndex - fromIndex <= n) {
            return newStream(elements, fromIndex, toIndex, isSorted(), comparator());
        }

        return newStream(elements, toIndex - n, toIndex, isSorted(), comparator());
    }

    /**
     * Returns a stream that excludes the last {@code n} elements of this stream.
     * If {@code n == 0}, an equivalent stream containing all elements is returned.
     *
     * <p>This is an optimized intermediate operation that creates a new view over the
     * same backing array without copying elements.
     *
     * @param n the number of trailing elements to skip; must be non-negative
     * @return a new stream without the last {@code n} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #takeLast(int)
     */
    @SuppressWarnings("unchecked")
    @Override
    public Stream<T> skipLast(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return fromIndex == toIndex ? newStream((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator())
                    : newStream(elements, fromIndex, toIndex, isSorted(), comparator());
        } else if (n >= toIndex - fromIndex) {
            return newStream((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator());
        }

        return newStream(elements, fromIndex, toIndex - n, isSorted(), comparator());
    }

    /**
     * Returns an Optional containing the minimum element of this stream according to the given
     * comparator, or an empty Optional if the stream is empty.
     *
     * <p>This is a terminal operation. The stream is closed after this call. When the stream is sorted according to
     * the given comparator, the first element is returned directly in O(1) time.
     *
     * @param comparator the comparator used to compare elements
     * @return an Optional containing the minimum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> min(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        try {
            if (fromIndex == toIndex) {
                return Optional.empty();
            } else if (isSorted() && isSameComparator(comparator(), comparator)) {
                return Optional.of(elements[fromIndex]);
            }

            return Optional.of(N.min(elements, fromIndex, toIndex, comparator));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an Optional containing the maximum element of this stream according to the given
     * comparator, or an empty Optional if the stream is empty.
     *
     * <p>This is a terminal operation. The stream is closed after this call. Ties resolve to the first maximal
     * element. When the stream is sorted according to the given comparator, the result is found from the end: the
     * trailing run of elements equivalent to the last one is stepped back over (usually a single comparison), and
     * the first element of that run is returned.
     *
     * @param comparator the comparator used to compare elements
     * @return an Optional containing the maximum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> max(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        try {
            if (fromIndex == toIndex) {
                return Optional.empty();
            } else if (isSorted() && isSameComparator(comparator(), comparator)) {
                // Ties resolve to the FIRST maximal element (JDK max, Collections.max, Collectors.max, maxBy), so step
                // back over the trailing run of elements equivalent to the last one - usually a single comparison.
                int idx = toIndex - 1;

                while (idx > fromIndex && comparator.compare(elements[idx - 1], elements[toIndex - 1]) == 0) {
                    idx--;
                }

                return Optional.of(elements[idx]);
            }

            return Optional.of(N.max(elements, fromIndex, toIndex, comparator));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public List<T> maxAll(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        if (isParallel()) {
            return collect(Collectors.maxAll(comparator));
        } else {
            try {
                List<T> result = new ArrayList<>();

                if (fromIndex == toIndex) {
                    return result;
                }

                if (isSorted() && isSameComparator(comparator(), comparator)) {
                    final T candidate = elements[toIndex - 1];
                    int firstMaxIndex = toIndex - 1;

                    while (firstMaxIndex > fromIndex && comparator.compare(elements[firstMaxIndex - 1], candidate) == 0) {
                        firstMaxIndex--;
                    }

                    for (int i = firstMaxIndex; i < toIndex; i++) {
                        result.add(elements[i]);
                    }
                } else {
                    final Comparator<? super T> cmp = comparator;
                    T candidate = elements[fromIndex];
                    result.add(candidate);
                    int cp = 0;

                    for (int i = fromIndex + 1; i < toIndex; i++) {
                        cp = cmp.compare(elements[i], candidate);

                        if (cp == 0) {
                            result.add(elements[i]);
                        } else if (cp > 0) {
                            if (result.size() > 16) {
                                // A long run of earlier ties may have grown the list: start a new one rather than keep that capacity.
                                result = new ArrayList<>();
                            } else {
                                result.clear();
                            }
                            result.add(elements[i]);
                            candidate = elements[i];
                        }
                    }
                }

                return result;
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            } finally {
                close();
            }
        }
    }

    @Override
    public Optional<T> kthLargest(final int k, final Comparator<? super T> comparator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgPositive(k, cs.k);
        checkArgNotNull(comparator, cs.comparator);

        try {
            if (k > toIndex - fromIndex) {
                return Optional.empty();
            } else if (isSorted() && isSameComparator(comparator(), comparator)) {
                return Optional.of(elements[toIndex - k]);
            }

            return Optional.of(N.kthLargest(elements, fromIndex, toIndex, k, comparator));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the count of elements in this stream.
     *
     * <p>This is an optimized terminal operation that returns the answer in O(1) time by
     * computing {@code toIndex - fromIndex} directly without iterating. The stream is closed
     * after this call.
     *
     * @return the number of elements in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public long count() throws IllegalStateException {
        assertNotClosed();

        try {
            return toIndex - fromIndex; //NOSONAR
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns {@code true} if any element of this stream matches the given predicate.
     * Returns {@code false} if the stream is empty.
     *
     * <p>This is a terminal short-circuit operation. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if at least one element matches the predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws a checked exception
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i])) {
                    return true;
                }
            }

            return false;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns {@code true} if every element of this stream matches the given predicate,
     * or if the stream is empty.
     *
     * <p>This is a terminal short-circuit operation. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if all elements match the predicate (or the stream is empty),
     *         {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws a checked exception
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (!predicate.test(elements[i])) {
                    return false;
                }
            }

            return true;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns {@code true} if no element of this stream matches the given predicate,
     * or if the stream is empty.
     *
     * <p>This is a terminal short-circuit operation. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if no element matches the predicate (or the stream is empty),
     *         {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws a checked exception
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i])) {
                    return false;
                }
            }

            return true;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <E extends Exception> boolean hasMatchCountBetween(final long atLeast, final long atMost, final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNegative(atLeast, cs.atLeast);
        checkArgument(atLeast <= atMost, "'atLeast' (%s) must be <= 'atMost' (%s)", atLeast, atMost);
        checkArgNotNegative(atMost, cs.atMost);
        checkArgNotNull(predicate, cs.predicate);

        long cnt = 0;

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i]) && (++cnt > atMost)) {
                    return false;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return cnt >= atLeast && cnt <= atMost;
    }

    /**
     * Returns an Optional containing the first element of this stream that matches the given
     * predicate, or an empty Optional if no element matches.
     *
     * <p>This is a terminal short-circuit operation. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to test elements against
     * @return an Optional containing the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws a checked exception
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public <E extends Exception> Optional<T> findFirst(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E, NullPointerException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i])) {
                    return Optional.of(elements[i]);
                }
            }

            return Optional.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an Optional containing the last element of this stream that matches the given
     * predicate, or an empty Optional if no element matches.
     *
     * <p>This is a terminal operation that traverses the backing array in reverse. The stream
     * is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to test elements against
     * @return an Optional containing the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws a checked exception
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public <E extends Exception> Optional<T> findLast(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E, NullPointerException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = toIndex - 1; i >= fromIndex; i--) {
                if (predicate.test(elements[i])) {
                    return Optional.of(elements[i]);
                }
            }

            return Optional.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns a stream that cycles through the elements of this stream repeatedly.
     * The result is infinite for a non-empty source and empty for an empty source.
     *
     * <p>This is an intermediate operation. Use a short-circuiting operation such as {@code limit}
     * before collecting all elements from a non-empty source.
     *
     * <pre>{@code
     * // Produces [1, 2, 3, 1, 2, 3, 1]
     * Stream.of(1, 2, 3).cycled().limit(7);
     * }</pre>
     *
     * @return a stream cycling through this stream's elements, or empty if this stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #cycled(long)
     */
    @SuppressWarnings("unchecked")
    @Override
    public Stream<T> cycled() throws IllegalStateException {
        assertNotClosed();

        if (fromIndex == toIndex) {
            return newStream((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, false, null);
        }

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    cursor = fromIndex;
                }

                return elements[cursor++];
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                final int len = toIndex - fromIndex;
                cursor = fromIndex + (int) (((cursor - fromIndex) + (n % len)) % len);
            }
        }, false, null);
    }

    /**
     * Returns a stream that cycles through the elements of this stream for exactly {@code rounds}
     * complete repetitions.
     *
     * <p>This is a stateful intermediate operation. A value of {@code 0} returns an empty stream;
     * a value of {@code 1} is equivalent to this stream unchanged.
     *
     * @param rounds the number of full cycles to produce; must be non-negative
     * @return a new stream cycling this stream's elements {@code rounds} times
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code rounds} is negative.
     * @see #cycled()
     */
    @SuppressWarnings("unchecked")
    @Override
    public Stream<T> cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(rounds, cs.rounds);

        if (rounds == 0 || fromIndex == toIndex) {
            return newStream((T[]) N.EMPTY_OBJECT_ARRAY, 0, 0, isSorted(), comparator());
        } else if (rounds == 1) {
            return skip(0);
        }

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private final int len = toIndex - fromIndex;
            private int cursor = fromIndex;
            private long m = 0;

            @Override
            public boolean hasNext() {
                return m < rounds && (cursor < toIndex || rounds - m > 1);
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (cursor >= toIndex) {
                    cursor = fromIndex;
                    m++;
                }

                return elements[cursor++];
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || !hasNext()) {
                    return;
                }

                if (cursor >= toIndex) {
                    cursor = fromIndex;
                    m++;
                }

                final int remInCurRound = toIndex - cursor;
                if (n < remInCurRound) {
                    cursor += (int) n;
                    return;
                }

                final long afterCurRound = n - remInCurRound;
                final long extraRounds = afterCurRound / len;
                final int remOffset = (int) (afterCurRound % len);

                if (extraRounds >= rounds - 1 - m) {
                    m = rounds;
                    cursor = toIndex;
                } else {
                    m += 1 + extraRounds;
                    cursor = fromIndex + remOffset;
                }
            }

            @Override
            long countForTerminal(final long skipped) {
                advance(skipped);
                return count();
            }

            @Override
            public long count() {
                if (!hasNext()) {
                    return 0;
                }

                if (cursor >= toIndex) {
                    cursor = fromIndex;
                    m++;
                }

                final int remInCurRound = toIndex - cursor;
                final long fullRoundsLeft = rounds - 1 - m;
                // Compute before consuming, so an overflow leaves the iterator untouched.
                final long total = Math.addExact(remInCurRound, Math.multiplyExact(fullRoundsLeft, (long) len));
                m = rounds;
                cursor = toIndex;
                return total;
            }

            // The number of elements left, as an array or list size, for toArray() and toList().
            private int remainingSize(final int remInCurRound, final long fullRoundsRemaining) {
                final long totalLong;

                try {
                    totalLong = Math.addExact(remInCurRound, Math.multiplyExact(fullRoundsRemaining, (long) len));
                } catch (final ArithmeticException e) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE", e);
                }

                if (totalLong > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + totalLong);
                }

                return (int) totalLong;
            }

            @Override
            public Object[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_OBJECT_ARRAY;
                }

                if (cursor >= toIndex) {
                    cursor = fromIndex;
                    m++;
                }

                final int remInCurRound = toIndex - cursor;
                final int total = remainingSize(remInCurRound, rounds - 1 - m);
                final Object[] result = new Object[total];
                int pos = 0;

                if (remInCurRound > 0) {
                    System.arraycopy(elements, cursor, result, 0, remInCurRound);
                    pos = remInCurRound;
                }

                if (pos < total) {
                    System.arraycopy(elements, fromIndex, result, pos, len);
                    final int patternStart = pos;
                    int copied = len;
                    pos += len;

                    while (pos < total) {
                        final int chunk = Math.min(copied, total - pos);
                        System.arraycopy(result, patternStart, result, pos, chunk);
                        pos += chunk;
                        copied += chunk;
                    }
                }

                m = rounds;
                cursor = toIndex;
                return result;
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);
                final Object[] srcArr = toArray();
                final int total = srcArr.length;

                // deep review 2026-11-30 G14: toArray() above already returned a fresh, exactly sized Object[]. The terminal
                // Stream.toArray() asks for exactly that through an empty Object[], so hand the array over instead of
                // allocating and filling a second one of the same size (it halves what toArray() allocates).
                if (a.length < total && a.getClass() == Object[].class) {
                    return (A[]) srcArr;
                }

                final A[] out = a.length >= total ? a : (A[]) N.newArray(a.getClass().getComponentType(), total);

                if (total > 0) {
                    System.arraycopy(srcArr, 0, out, 0, total);
                }

                if (out.length > total) {
                    out[total] = null;
                }

                return out;
            }

            // deep review 2026-11-30 G14: fills the list directly instead of building the whole result as an Object[] first and
            // copying it into the list (two arrays of the full size). Whole rounds are appended in bulk by ArrayList.addAll,
            // which reads its source array in place. Measured against the former toArray() + N.toList(): faster for every
            // shape tried (1 x 1M, 10 x 100k, 1000 x 1000, 5000 x 200, 1M x 2 elements x rounds) at half the allocation; an
            // element-wise add loop, the obvious alternative, was 4 to 14 times slower. No temporary is longer than about
            // 1024 elements, and nothing is consumed before the list is complete.
            @Override
            public List<T> toList() {
                if (!hasNext()) {
                    return new ArrayList<>(0);
                }

                if (cursor >= toIndex) {
                    cursor = fromIndex;
                    m++;
                }

                final int remInCurRound = toIndex - cursor;
                long fullRounds = rounds - 1 - m;
                final ArrayList<T> result = new ArrayList<>(remainingSize(remInCurRound, fullRounds));
                final ArrayReadSource<T> copyChunk = newCopyChunk();

                if (remInCurRound == len) {
                    fullRounds++;
                } else {
                    addRange(result, elements, cursor, toIndex, copyChunk);
                }

                if (fullRounds > 0 && len >= 1024 && len != elements.length) {
                    // A long round that is only a part of the backing array: chunk by chunk, round after round.
                    for (long i = fullRounds; i > 0; i--) {
                        addRange(result, elements, fromIndex, toIndex, copyChunk);
                    }
                } else if (fullRounds > 0) {
                    // A block holds whole rounds: about 1024 elements when a round is short, so that the per-call cost of
                    // addAll is spread over many elements. The backing array itself is the block when it is exactly one
                    // (long) round.
                    final int roundsPerBlock = (int) Math.min(fullRounds, Math.max(1, 1024 / len));
                    final Object[] block = roundsPerBlock == 1 && len == elements.length ? elements : repeat(elements, fromIndex, len, roundsPerBlock);
                    final Collection<T> blockSource = new ArrayReadSource<>(block);

                    for (long i = fullRounds / roundsPerBlock; i > 0; i--) {
                        result.addAll(blockSource);
                    }

                    final int restRounds = (int) (fullRounds % roundsPerBlock);

                    if (restRounds > 0) {
                        result.addAll(new ArrayReadSource<>(Arrays.copyOf(block, restRounds * len)));
                    }
                }

                m = rounds;
                cursor = toIndex;
                return result;
            }
        }, false, null);
    }

    /**
     * The length of the chunk through which {@link #addRange} moves a range into an {@code ArrayList}.
     */
    private static final int BULK_COPY_CHUNK = 128;

    /**
     * A range of at least this many elements is copied into an {@code ArrayList} in bulk by {@link #addRange}; a shorter
     * one element by element, which is as fast for it and needs no chunk.
     */
    private static final int MIN_BULK_COPY_LENGTH = 2 * BULK_COPY_CHUNK;

    private static <T> ArrayReadSource<T> newCopyChunk() {
        return new ArrayReadSource<>(new Object[BULK_COPY_CHUNK]);
    }

    /**
     * Returns a new, mutable, exactly sized {@code ArrayList} that holds {@code a[fromIndex, toIndex)}.
     *
     * <p>deep review 2026-11-30 G14: {@code N.toList(a, fromIndex, toIndex)} adds the elements of a range one by one, which
     * was measured 1.7 (256 elements) to 4 and more (4096 elements and up) times slower than the bulk copy of
     * {@link #addRange}. The streams returned by {@code skip}, {@code limit}, {@code takeLast}, {@code skipLast},
     * {@code splitAt} and others are such ranges.
     *
     * @param copyChunk a chunk from {@link #newCopyChunk()} to reuse, or {@code null} to allocate one if it is needed
     */
    private static <T> List<T> rangeToList(final T[] a, final int fromIndex, final int toIndex, final ArrayReadSource<T> copyChunk) {
        final int len = toIndex - fromIndex;

        if (len < MIN_BULK_COPY_LENGTH || len == a.length) {
            // N.toList copies a short range element by element, and the whole array with a single arraycopy.
            return N.toList(a, fromIndex, toIndex);
        }

        final ArrayList<T> result = new ArrayList<>(len);
        addRange(result, a, fromIndex, toIndex, copyChunk == null ? ArrayStream.<T> newCopyChunk() : copyChunk);
        return result;
    }

    /**
     * Appends {@code a[fromIndex, toIndex)} to {@code list}, which must be a {@code java.util.ArrayList} itself, not a
     * subclass: see {@link ArrayReadSource}. {@code ArrayList.addAll} takes its elements from an array of exactly the
     * number of elements to add, so the range is moved through {@code copyChunk}, one chunk length at a time: two
     * {@code System.arraycopy} calls per chunk instead of one {@code add} call per element, and no temporary copy of the
     * whole range. The rest, shorter than a chunk, is added element by element. The caller ensures the capacity of
     * {@code list}.
     */
    private static <T> void addRange(final ArrayList<T> list, final T[] a, final int fromIndex, final int toIndex, final ArrayReadSource<T> copyChunk) {
        final Object[] chunk = copyChunk.a;
        int i = fromIndex;

        for (final int end = toIndex - chunk.length; i <= end; i += chunk.length) {
            System.arraycopy(a, i, chunk, 0, chunk.length);
            list.addAll(copyChunk);
        }

        for (; i < toIndex; i++) {
            list.add(a[i]);
        }
    }

    /**
     * Returns a new {@code Object[]} that holds {@code a[fromIndex, fromIndex + len)} {@code times} times in a row.
     */
    private static Object[] repeat(final Object[] a, final int fromIndex, final int len, final int times) {
        final int total = len * times;
        final Object[] result = new Object[total];
        System.arraycopy(a, fromIndex, result, 0, len);

        for (int copied = len; copied < total;) {
            final int chunk = Math.min(copied, total - copied);
            System.arraycopy(result, 0, result, copied, chunk);
            copied += chunk;
        }

        return result;
    }

    @Override
    public Stream<T> buffered(final int bufferSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(bufferSize, cs.bufferSize);

        // The elements are already in memory: no read-ahead is needed, so a plain view over the same range is returned.
        return newStream(elements, fromIndex, toIndex, isSorted(), comparator());
    }

    @Override
    public Stream<T> appendIfEmpty(final Collection<? extends T> c) throws IllegalStateException {
        assertNotClosed();

        return fromIndex == toIndex ? append(c) : this;
    }

    @Override
    public Stream<T> appendIfEmpty(final Supplier<? extends Stream<T>> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        if (fromIndex == toIndex) {
            final MappedStreamHolder holder = new MappedStreamHolder();

            final ObjIteratorEx<T> appendIter = new ObjIteratorEx<>() { //NOSONAR
                private ObjIteratorEx<? extends T> iter;
                private Throwable initFailure;
                // deep review 2026-11-27 G13: set by closeResource() so an iterator obtained before close() stops instead of
                // emitting the rest of the supplied (already closed) stream, as the 7 primitive Array*Stream.appendIfEmpty do.
                // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a
                // best-effort basis. Only init() asks the holder, which guards adopting the supplied stream.
                private boolean closed = false;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        iter = ObjIteratorEx.empty();
                        return false;
                    }

                    if (iter == null) {
                        init();
                    }

                    return !closed && iter.hasNext();
                }

                @Override
                public T next() throws NoSuchElementException {
                    if (closed) {
                        iter = ObjIteratorEx.empty();
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    if (iter == null) {
                        init();
                    }

                    if (closed) {
                        iter = ObjIteratorEx.empty();
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    return iter.next();
                }

                @Override
                boolean supportsFailureAtomicAdvance() {
                    if (closed) {
                        return true;
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed || iter.supportsFailureAtomicAdvance();
                }

                @Override
                public void advance(final long n) {
                    if (n <= 0 || closed) {
                        return;
                    }

                    if (iter == null) {
                        init();
                    }

                    if (!closed) {
                        iter.advance(n);
                    }
                }

                // Forward EOF seen inside a gap so forEachPair/forEachTriple can stop without probing the fallback again.
                @Override
                protected boolean advanceReportingEnd(final long n) {
                    if (n <= 0 || closed) {
                        return false;
                    }

                    if (iter == null) {
                        init();
                    }

                    if (closed) {
                        return false;
                    }

                    if (iterKind == 0) {
                        iterKind = ObjIteratorEx.skipKind(iter);
                    }

                    return ObjIteratorEx.skipReportingEnd(iter, n, iterKind);
                }

                // deep review 2026-12-04 G28-1 (sibling of ArrayLongStream): as IteratorStream.appendIfEmpty (round 7, step):
                // the supplied stream's own skip - its resumable skip, or its own advance(n) as before if it has one and no
                // resumable one (see ObjIteratorEx.skipKind). Without it this class counted as SKIP_BY_OWN_ADVANCE, so a
                // step(n) whose gap failed inside a supplied stream that is not failure-atomic (a map, say) dropped the rest
                // of the gap, and every later element came from a shifted stride, unlike the iterator-backed appendIfEmpty
                // and the supplied stream on its own. iterKind: 0 until looked up; iter does not change once it is set (but
                // to the empty iterator after a close, which is checked first).
                private int iterKind = 0;

                @Override
                void advanceResumably(final long n, final long[] left) {
                    if (n <= 0 || closed) {
                        return;
                    }

                    if (iter == null) {
                        left[0] = n; // a failing initialization skipped nothing
                        init();
                    }

                    if (closed) {
                        return;
                    }

                    final ObjIteratorEx<? extends T> it = iter;

                    if (iterKind == 0) {
                        iterKind = ObjIteratorEx.skipKind(it);
                    }

                    if (iterKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                        ObjIteratorEx.advanceAsBefore(it, n, left);
                    } else {
                        it.advanceResumably(n, left);
                    }
                }

                @Override
                public long count() {
                    if (closed) {
                        iter = ObjIteratorEx.empty();
                        return 0;
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? 0 : iter.count();
                }

                @Override
                public Object[] toArray() {
                    if (closed) {
                        iter = ObjIteratorEx.empty();
                        return N.EMPTY_OBJECT_ARRAY;
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? N.EMPTY_OBJECT_ARRAY : iter.toArray();
                }

                @Override
                public <A> A[] toArray(final A[] a) {
                    N.requireNonNull(a, cs.a);

                    if (!closed && iter == null) {
                        init();
                    }

                    if (closed) {
                        iter = ObjIteratorEx.empty();

                        if (a.length > 0) {
                            a[0] = null;
                        }

                        return a;
                    }

                    return iter.toArray(a);
                }

                @Override
                public List<T> toList() {
                    if (closed) {
                        iter = ObjIteratorEx.empty();
                        return new ArrayList<>(0);
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? new ArrayList<>(0) : (List<T>) iter.toList();
                }

                private void init() {
                    if (iter == null) {
                        if (initFailure != null) {
                            throw rethrowCachedFailure(initFailure);
                        }

                        if (!holder.adopt(null)) {
                            iter = ObjIteratorEx.empty();
                            return;
                        }

                        // Pre-assign so a supplier that re-enters this iterator sees it empty; the supplier is invoked at most once.
                        iter = ObjIteratorEx.empty();
                        @SuppressWarnings("resource")
                        Stream<T> s = null;
                        final ObjIteratorEx<? extends T> suppliedIter;
                        try {
                            s = supplier.get();

                            if (s == null || holder.isClosed()) {
                                suppliedIter = ObjIteratorEx.empty(); // a null result appends nothing, like defer
                            } else {
                                suppliedIter = s.iteratorEx();

                                // As in the primitive streams: a supplier returning this very stream would make the iterator delegate
                                // to itself (StackOverflowError on the first hasNext()). Not closed here: it is the stream being read.
                                if (suppliedIter == this) {
                                    s = null;
                                    throw new IllegalStateException("Stream supplier returned the appendIfEmpty stream itself");
                                }
                            }
                        } catch (final Throwable e) {
                            // Cache the failure and rethrow it on every later call, as defer does: keeping the pre-assigned empty
                            // iterator would make a failed append indistinguishable from a successfully empty stream.
                            iter = null;
                            initFailure = e;
                            closeOpenedSource(s, e);
                            throw e;
                        }

                        // Assign the supplied iterator only once the holder owns the stream (it stays empty if closed meanwhile).
                        if (holder.adoptOrClose(s)) {
                            iter = suppliedIter;
                        }
                    }
                }

                @Override
                public void closeResource() {
                    closed = true;
                }
            };

            // Child first: the supplied stream is closed before the upstream onClose handlers.
            return newStream(appendIter, false, null, mergeCloseHandlers(() -> {
                appendIter.closeResource();
                holder.close();
            }, closeHandlers(), true));
        } else {
            return this;
        }
    }

    @Override
    public Stream<T> ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (fromIndex == toIndex) {
            final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
                private boolean executed = false;
                // deep review 2026-11-27 G13: set by closeResource() so an iterator obtained before close() does not run the
                // action after close(), as the 7 primitive Array*Stream.ifEmpty do. Deliberately a plain field (no per-element
                // volatile read): a close() from another thread is seen on a best-effort basis.
                private boolean closed = false;

                private void runAction() {
                    // executed is set first, so a failing action is reported once and later calls see the empty stream as
                    // exhausted instead of rethrowing (as before).
                    if (!executed && !closed) {
                        executed = true;
                        action.run();
                    }
                }

                @Override
                public boolean hasNext() {
                    runAction();
                    return false;
                }

                @Override
                public T next() throws NoSuchElementException {
                    runAction();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                @Override
                public void advance(final long n) {
                    if (n > 0) {
                        runAction();
                    }
                }

                @Override
                public void closeResource() {
                    closed = true;
                }
            };

            return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
        } else {
            return this;
        }
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    ObjIteratorEx<T> iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return ObjIteratorEx.of(elements, fromIndex, toIndex);
    }

    @Override
    protected Tuple3<Object[], Integer, Integer> arrayForIntermediateOp() throws IllegalStateException {
        assertNotClosed();

        return Tuple.of(elements, fromIndex, toIndex);
    }

    /**
     * Creates a parallel version of this array-backed stream using the specified parameters.
     *
     * @param maxThreadNum the maximum number of threads for parallel execution
     * @param splitStrategy the strategy used to split the array for parallel processing
     * @param asyncExecutor the executor for submitting parallel tasks
     * @param cancelUncompletedThreads whether a short-circuiting terminal operation should try to cancel the workers that are
     *        still running
     * @return a new {@link ParallelArrayStream} over the same backing array range
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected Stream<T> parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelArrayStream<>(elements, fromIndex, toIndex, isSorted(), comparator(), maxThreadNum, splitStrategy, asyncExecutor,
                cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a standard JDK {@link java.util.stream.Stream} backed by this stream's underlying array.
     * Close handlers registered on this stream are forwarded to the returned JDK stream.
     *
     * <p>This conversion is lazy. The returned JDK stream owns subsequent traversal and should
     * be closed when it is no longer needed, particularly when this stream has close handlers.
     *
     * @return a JDK {@link java.util.stream.Stream} over the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public java.util.stream.Stream<T> toJdkStream() throws IllegalStateException {
        assertNotClosed();

        // Always attach this::close so close handlers registered on a ParallelArrayStream's cached sequential() view run too.
        final java.util.stream.Stream<T> jdkStream = Arrays.stream(elements, fromIndex, toIndex).onClose(this::close);
        return isParallel() ? jdkStream.parallel() : jdkStream;
    }

    /**
     * Returns {@code true} if this stream contains no elements (i.e., {@code fromIndex >= toIndex}).
     *
     * @return {@code true} if this stream is empty
     */
    @Override
    protected boolean isEmpty() {
        return fromIndex >= toIndex;
    }

    /**
     * A collection view of a whole array for {@link ArrayList#addAll(Collection)} only, used by {@link #addRange} (where
     * the array is the copy chunk), {@code cycled(rounds)} and {@link #toCollection(Supplier)}: {@link #toArray()} returns
     * the array itself, not a copy. {@code ArrayList.addAll} only reads that array (it copies the elements into its own
     * storage and keeps no reference), so never hand this view to any other code, a subclass of {@code ArrayList} included.
     *
     * @param <T> the element type
     */
    private static final class ArrayReadSource<T> extends AbstractCollection<T> {
        private final Object[] a;

        ArrayReadSource(final Object[] a) {
            this.a = a;
        }

        @Override
        public Object[] toArray() {
            return a;
        }

        @SuppressWarnings("unchecked")
        @Override
        public Iterator<T> iterator() {
            return (Iterator<T>) Arrays.asList(a).iterator();
        }

        @Override
        public int size() {
            return a.length;
        }
    }

    /**
     * A read-only, fixed-size view of {@code a[fromIndex, toIndex)}, passed to {@code List.addAll} by
     * {@link #toCollection(Supplier)}. {@link #toArray()} returns a fresh {@code Object[]} copy of the range, exactly as
     * {@code Arrays.asList(copyOfRange(..)).toArray()} did, but without the preceding copy.
     *
     * @param <T> the element type
     */
    private static final class ArrayRangeList<T> extends AbstractList<T> implements RandomAccess {
        private final T[] a;
        private final int fromIndex;
        private final int toIndex;

        ArrayRangeList(final T[] a, final int fromIndex, final int toIndex) {
            this.a = a;
            this.fromIndex = fromIndex;
            this.toIndex = toIndex;
        }

        @Override
        public T get(final int index) {
            N.checkElementIndex(index, toIndex - fromIndex);

            return a[fromIndex + index];
        }

        @Override
        public int size() {
            return toIndex - fromIndex;
        }

        @Override
        public Object[] toArray() {
            return Arrays.copyOfRange(a, fromIndex, toIndex, Object[].class);
        }
    }
}
