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

import java.math.BigInteger;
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
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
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

    private static final Object NONE = new Object();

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
        return filterByPredicate(predicate, false);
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
        return filterByPredicate(predicate, true);
    }

    private Stream<T> filterByPredicate(final Predicate<? super T> predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private byte state;
            private T next;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                if (state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                state = SELECTING;
                try {
                    if (cursor < toIndex) {
                        final T candidate = elements[cursor++];
                        if (predicate.test(candidate)) {
                            next = candidate;
                            state = BUFFERED;
                            return true;
                        }

                        if (!stopOnMismatch && scan()) {
                            state = BUFFERED;
                            return true;
                        }
                    }

                    state = EXHAUSTED;
                    return false;
                } catch (final Throwable failure) {
                    state = UNBUFFERED;
                    throw failure;
                }
            }

            // A failed first test ends takeWhile. Only filter scans for a later match.
            private boolean scan() {
                while (cursor < toIndex) {
                    final T candidate = elements[cursor++];
                    if (predicate.test(candidate)) {
                        next = candidate;
                        return true;
                    }
                }

                return false;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                final T result = next;
                next = null;
                return result;
            }

            // Keep the stop/continue decision outside tight counting loops. Each failed test
            // consumes just that candidate, as it does during ordinary iteration.
            @Override
            public long count() {
                if (state == EXHAUSTED) {
                    return 0;
                }
                checkSelection(state == SELECTING);
                long result = state == BUFFERED ? 1 : 0;
                next = null;
                state = SELECTING;
                try {
                    if (stopOnMismatch) {
                        while (cursor < toIndex && predicate.test(elements[cursor++])) {
                            result++;
                        }
                    } else {
                        while (cursor < toIndex) {
                            if (predicate.test(elements[cursor++])) {
                                result++;
                            }
                        }
                    }

                    state = EXHAUSTED;
                    return result;
                } catch (final Throwable failure) {
                    state = UNBUFFERED;
                    throw failure;
                }
            }

            @Override
            public List<T> toList() {
                checkSelection(state == SELECTING);
                final List<T> result = new ArrayList<>();
                if (state == EXHAUSTED) {
                    return result;
                }

                if (state == BUFFERED) {
                    result.add(next);
                    next = null;
                }

                state = SELECTING;
                try {
                    if (stopOnMismatch) {
                        while (cursor < toIndex) {
                            final T candidate = elements[cursor++];
                            if (!predicate.test(candidate)) {
                                break;
                            }
                            result.add(candidate);
                        }
                    } else {
                        while (cursor < toIndex) {
                            final T candidate = elements[cursor++];
                            if (predicate.test(candidate)) {
                                result.add(candidate);
                            }
                        }
                    }

                    state = EXHAUSTED;
                    return result;
                } catch (final Throwable failure) {
                    state = UNBUFFERED;
                    throw failure;
                }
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

        final class DropWhileIterator extends ObjIteratorEx<T> {
            private boolean hasNext = false;
            private int cursor = fromIndex;
            private Predicate<? super T> prefix;
            private boolean selecting;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final Predicate<? super T> prefix) {
                this.prefix = prefix;
            }

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    if (prefix != null) {
                        checkSelection(selecting);
                        selecting = true;
                        try {
                            while (cursor < toIndex) {
                                final int idx = cursor++;

                                if (!prefix.test(elements[idx])) {
                                    cursor = idx;
                                    hasNext = true;
                                    break;
                                }
                            }
                            prefix = null;
                        } finally {
                            selecting = false;
                        }
                    } else {
                        hasNext = cursor < toIndex;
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

            @Override
            long remainingForCount() {
                // A size query must not trigger predicate evaluation.
                return prefix == null ? toIndex - cursor : -1;
            }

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
                    return nullTerminate(a, 0);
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
        }

        return newStream(new DropWhileIterator(predicate), isSorted(), comparator());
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
            return this;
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

            private int remainingSize() {
                final int remaining = toIndex - cursor;
                return remaining == 0 ? 0 : 1 + (remaining - 1) / stepToUse;
            }

            @Override
            long remainingForCount() {
                return remainingSize();
            }

            @Override
            public long count() {
                final int ret = remainingSize();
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
            boolean canReadWithoutCallback() {
                return true;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // Advancing only moves the array cursor, so downstream skip can safely use this constant-time path.
                return true;
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                final int len = remainingSize();
                final A[] result = arrayTarget(a, len);
                final Object[] out = result;

                for (int i = 0; i < len; i++) {
                    out[i] = elements[cursor];
                    cursor = cursor > toIndex - stepToUse ? toIndex : cursor + stepToUse;
                }

                return nullTerminate(result, len);
            }

            // deep review 2026-11-27 G13: presized like toArray(A[]) above instead of the inherited unsized list.
            @Override
            public List<T> toList() {
                final List<T> result = new ArrayList<>(remainingSize());

                while (cursor < toIndex) {
                    result.add(elements[cursor]);
                    cursor = cursor > toIndex - stepToUse ? toIndex : cursor + stepToUse;
                }

                return result;
            }
        }, isSorted(), comparator());
    }

    /**
     * Completes an iterator copy when a callback can read more elements through another reference
     * to the same cursor. The shorter result may now fit in the original array. If it still does
     * not fit, return exactly the elements written, preserving the runtime array type.
     *
     * @param <A> the destination component type
     * @param a the original array supplied by the caller
     * @param buf the array used for writes, possibly {@code a} itself
     * @param actualLen the number of elements written
     * @return the caller's array if it fits, or an array of length {@code actualLen}
     */
    static <A> A[] finishToArray(final A[] a, final A[] buf, final int actualLen) {
        if (a.length < actualLen) {
            return actualLen == buf.length ? buf : Arrays.copyOf(buf, actualLen);
        }

        if (a != buf && actualLen > 0) {
            System.arraycopy(buf, 0, a, 0, actualLen);
        }

        return nullTerminate(a, actualLen);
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

        return newStream(new MapEach<>(this, mapper), false, null);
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
        }
        return newStream(new MapAt<>(this, fromIndex, mapperForFirst), false, null);
    }

    @Override
    public <R> Stream<R> mapFirstOrElse(final Function<? super T, ? extends R> mapperForFirst, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForFirst, cs.mapperForFirst);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        return mapAtOrElse(fromIndex, mapperForFirst, mapperForElse);
    }

    @Override
    public Stream<T> mapLast(final Function<? super T, ? extends T> mapperForLast) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForLast, cs.mapperForLast);

        if (fromIndex == toIndex) {
            return newStream(elements, fromIndex, toIndex, isSorted(), comparator());
        }
        return newStream(new MapAt<>(this, toIndex - 1, mapperForLast), false, null);
    }

    @Override
    public <R> Stream<R> mapLastOrElse(final Function<? super T, ? extends R> mapperForLast, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForLast, cs.mapperForLast);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        return mapAtOrElse(toIndex - 1, mapperForLast, mapperForElse);
    }

    // Store the stream once. A non-static cursor and a subclass that both access the
    // enclosing stream can each generate a separate reference to the same object.
    private abstract static class MappedCursor<T, R> extends ObjIteratorEx<R> implements ArrayCursor {
        final ArrayStream<T> source;
        int cursor;

        MappedCursor(final ArrayStream<T> source) {
            this.source = source;
            cursor = source.fromIndex;
        }

        // A probe checks only the array bounds. The callback still runs on each read.
        @Override
        public final boolean hasNext() {
            return cursor < source.toIndex;
        }

        final int remaining() {
            return source.toIndex - cursor;
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);

            final A[] result = arrayTarget(a, remaining());
            final Object[] buf = result;
            int count = 0;
            while (hasNext()) {
                buf[count++] = next();
            }
            // A callback can advance this cursor. Only the values written here belong to the result.
            return finishToArray(a, result, count);
        }

        @Override
        public List<R> toList() {
            final List<R> result = new ArrayList<>(remaining());
            while (hasNext()) {
                result.add(next());
            }
            return result;
        }
    }

    private static final class MapEach<T, R> extends MappedCursor<T, R> {
        private final Function<? super T, ? extends R> mapper;

        MapEach(final ArrayStream<T> source, final Function<? super T, ? extends R> mapper) {
            super(source);
            this.mapper = mapper;
        }

        @Override
        public R next() {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return mapper.apply(source.elements[cursor++]);
        }
    }

    private static final class OnEach<T> extends MappedCursor<T, T> {
        private final Consumer<? super T> action;

        OnEach(final ArrayStream<T> source, final Consumer<? super T> action) {
            super(source);
            this.action = action;
        }

        @Override
        public T next() {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            // Consume first so that a failing or reentrant action cannot repeat this element.
            final T value = source.elements[cursor++];
            action.accept(value);
            return value;
        }
    }

    // Both boundary operations pass ordinary values through unchanged. A null mapper
    // means its one call was committed, including when it threw or read more values.
    private static final class MapAt<T> extends MappedCursor<T, T> {
        private final int index;
        private Function<? super T, ? extends T> mapper;

        MapAt(final ArrayStream<T> source, final int index, final Function<? super T, ? extends T> mapper) {
            super(source);
            this.index = index;
            this.mapper = mapper;
        }

        @Override
        public T next() {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }
            if (cursor != index) {
                return source.elements[cursor++];
            }

            final Function<? super T, ? extends T> action = mapper;
            mapper = null;
            return action.apply(source.elements[cursor++]);
        }

        @Override
        long remainingForCount() {
            return mapper == null ? remaining() : -1;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            // Once the boundary mapper has run, the suffix is an ordinary array slice.
            return mapper == null;
        }

        @Override
        public long count() {
            int consumed = 0;
            if (mapper != null) {
                consumed = index - cursor + 1;
                cursor = index;
                next();
            }

            // A reentrant mapper may have consumed part of the suffix.
            final int suffix = remaining();
            cursor = source.toIndex;
            return consumed + suffix;
        }

        @Override
        public void advance(long n) {
            if (n <= 0) {
                return;
            }

            if (mapper != null && n > index - cursor) {
                n -= index - cursor + 1;
                cursor = index;
                next();
            }

            cursor += (int) Math.min(n, remaining());
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);

            final A[] result = arrayTarget(a, remaining());
            final Object[] buf = result;
            int count = 0;
            if (cursor == index) {
                buf[count++] = next();
            }

            // Only the unchanged run can be copied in bulk. Re-read the cursor after a first mapper.
            final int end = mapper == null ? source.toIndex : index;
            if (cursor < end && buf.getClass().isAssignableFrom(source.elements.getClass())) {
                System.arraycopy(source.elements, cursor, buf, count, end - cursor);
                count += end - cursor;
                cursor = end;
            } else {
                // A narrower array can reject a value. Commit exactly that read and keep its suffix.
                while (cursor < end) {
                    buf[count++] = source.elements[cursor++];
                }
            }

            if (mapper != null) {
                buf[count++] = next();
            }
            return finishToArray(a, result, count);
        }

        @Override
        public List<T> toList() {
            final List<T> result = new ArrayList<>(remaining());
            if (cursor == index) {
                result.add(next());
            }

            final int end = mapper == null ? source.toIndex : index;
            while (cursor < end) {
                result.add(source.elements[cursor++]);
            }
            if (mapper != null) {
                result.add(next());
            }
            return result;
        }
    }

    private <R> Stream<R> mapAtOrElse(final int index, final Function<? super T, ? extends R> boundary, final Function<? super T, ? extends R> mapperForElse) {
        if (fromIndex == toIndex) {
            return newStream((R[]) N.EMPTY_OBJECT_ARRAY, 0, 0, false, null);
        }

        return newStream(new MapAtOrElse<>(this, index, boundary, mapperForElse), false, null);
    }

    private static final class MapAtOrElse<T, R> extends MappedCursor<T, R> {
        private final int index;
        private Function<? super T, ? extends R> mapper;
        private Function<? super T, ? extends R> other;

        MapAtOrElse(final ArrayStream<T> source, final int index, final Function<? super T, ? extends R> mapper, final Function<? super T, ? extends R> other) {
            super(source);
            this.index = index;
            this.mapper = mapper;
            this.other = remaining() == 1 ? null : other;
        }

        @Override
        public R next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            // Commit and release before invoking user code, even when it throws or reads ahead.
            final Function<? super T, ? extends R> action;
            if (cursor == index) {
                action = mapper;
                mapper = null;
            } else {
                action = other;
            }
            if (cursor == source.toIndex - 1) {
                other = null;
            }
            return action.apply(source.elements[cursor++]);
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);

            final A[] result = arrayTarget(a, remaining());
            final Object[] buf = result;
            int idx = 0;

            // Only the first or last position can use the boundary mapper. Let next()
            // release the callbacks there and keep the middle loop free of boundary checks.
            if (cursor == index) {
                buf[idx++] = next();
            }
            final int end = source.toIndex - 1;
            while (cursor < end) {
                buf[idx++] = other.apply(source.elements[cursor++]);
            }
            if (hasNext()) {
                buf[idx++] = next();
            }

            return finishToArray(a, result, idx);
        }

        @Override
        public List<R> toList() {
            final ArrayList<R> result = new ArrayList<>(remaining());
            if (cursor == index) {
                result.add(next());
            }
            final int end = source.toIndex - 1;
            while (cursor < end) {
                result.add(other.apply(source.elements[cursor++]));
            }
            if (hasNext()) {
                result.add(next());
            }
            return result;
        }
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

        final ObjIteratorEx<R> iter = new FlatMappedObjIterator<>() {
            private int cursor = fromIndex;

            @Override
            Stream<? extends R> nextChild() {
                do {
                    if (cursor >= toIndex) {
                        return null;
                    }

                    final Stream<? extends R> s = mapper.apply(elements[cursor++]);
                    if (s == ArrayStream.this || (s instanceof final IteratorStream<?> mapped && mapped.elements == this)) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
            }
        };

        // Child first (review 2026-11-26): close the current mapped stream before the upstream onClose handlers, as java.util.stream does.
        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public <R> Stream<R> flatmap(final Function<? super T, ? extends Collection<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<R> iter = new CollectionMappedObjIterator<>() {
            private int cursor = fromIndex;

            @Override
            boolean mapNextGroup() {
                int scanned = 0;
                while (cursor < toIndex && !stopScan(++scanned)) {
                    if (open(mapper.apply(elements[cursor++]))) {
                        return true;
                    }
                }

                return false;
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
            private boolean refilling;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }
                if (idx < len) {
                    return true;
                }

                checkSelection(refilling);
                refilling = true;
                try {
                    while (cursor < toIndex) {
                        final R[] mapped = mapper.apply(elements[cursor++]);
                        if (N.notEmpty(mapped)) {
                            cur = mapped;
                            len = mapped.length;
                            idx = 0;

                            // The mapper may have closed this pipeline before returning its array.
                            if (closed) {
                                cur = null;
                                len = 0;
                                return false;
                            }
                            return true;
                        }

                        if (closed) {
                            return false;
                        }
                    }
                    return false;
                } finally {
                    refilling = false;
                }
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
                if (idx == a.length) {
                    cur = null;
                }
                return a[i];
            }

            @Override
            public long count() {
                long result = 0;
                while (hasNext()) {
                    final int end = len;
                    if (cur == null || end <= idx) { // closed after the probe
                        break;
                    }

                    result += end - idx;
                    idx = end;
                    cur = null;
                }
                return result;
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

        final CharIteratorEx iter = new FlatMappedCharIterator() {
            private int cursor = fromIndex;

            @Override
            CharStream nextChild() {
                do {
                    if (cursor >= toIndex) {
                        return null;
                    }

                    final CharStream s = mapper.apply(elements[cursor++]);
                    if (s instanceof final IteratorCharStream mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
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
            private boolean refilling;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }
                if (idx < len) {
                    return true;
                }

                checkSelection(refilling);
                refilling = true;
                try {
                    while (cursor < toIndex) {
                        final char[] mapped = mapper.apply(elements[cursor++]);
                        if (N.notEmpty(mapped)) {
                            cur = mapped;
                            len = mapped.length;
                            idx = 0;

                            // The mapper may have closed this pipeline before returning its array.
                            if (closed) {
                                cur = null;
                                len = 0;
                                return false;
                            }
                            return true;
                        }

                        if (closed) {
                            return false;
                        }
                    }
                    return false;
                } finally {
                    refilling = false;
                }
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
                if (idx == a.length) {
                    cur = null;
                }
                return a[i];
            }

            @Override
            public long count() {
                long result = 0;
                while (hasNext()) {
                    final int end = len;
                    if (cur == null || end <= idx) { // closed after the probe
                        break;
                    }

                    result += end - idx;
                    idx = end;
                    cur = null;
                }
                return result;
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

        final ByteIteratorEx iter = new FlatMappedByteIterator() {
            private int cursor = fromIndex;

            @Override
            ByteStream nextChild() {
                do {
                    if (cursor >= toIndex) {
                        return null;
                    }

                    final ByteStream s = mapper.apply(elements[cursor++]);
                    if (s instanceof final IteratorByteStream mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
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
            private boolean refilling;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }
                if (idx < len) {
                    return true;
                }

                checkSelection(refilling);
                refilling = true;
                try {
                    while (cursor < toIndex) {
                        final byte[] mapped = mapper.apply(elements[cursor++]);
                        if (N.notEmpty(mapped)) {
                            cur = mapped;
                            len = mapped.length;
                            idx = 0;

                            // The mapper may have closed this pipeline before returning its array.
                            if (closed) {
                                cur = null;
                                len = 0;
                                return false;
                            }
                            return true;
                        }

                        if (closed) {
                            return false;
                        }
                    }
                    return false;
                } finally {
                    refilling = false;
                }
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
                if (idx == a.length) {
                    cur = null;
                }
                return a[i];
            }

            @Override
            public long count() {
                long result = 0;
                while (hasNext()) {
                    final int end = len;
                    if (cur == null || end <= idx) { // closed after the probe
                        break;
                    }

                    result += end - idx;
                    idx = end;
                    cur = null;
                }
                return result;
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

        final ShortIteratorEx iter = new FlatMappedShortIterator() {
            private int cursor = fromIndex;

            @Override
            ShortStream nextChild() {
                do {
                    if (cursor >= toIndex) {
                        return null;
                    }

                    final ShortStream s = mapper.apply(elements[cursor++]);
                    if (s instanceof final IteratorShortStream mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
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
            private boolean refilling;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }
                if (idx < len) {
                    return true;
                }

                checkSelection(refilling);
                refilling = true;
                try {
                    while (cursor < toIndex) {
                        final short[] mapped = mapper.apply(elements[cursor++]);
                        if (N.notEmpty(mapped)) {
                            cur = mapped;
                            len = mapped.length;
                            idx = 0;

                            // The mapper may have closed this pipeline before returning its array.
                            if (closed) {
                                cur = null;
                                len = 0;
                                return false;
                            }
                            return true;
                        }

                        if (closed) {
                            return false;
                        }
                    }
                    return false;
                } finally {
                    refilling = false;
                }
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
                if (idx == a.length) {
                    cur = null;
                }
                return a[i];
            }

            @Override
            public long count() {
                long result = 0;
                while (hasNext()) {
                    final int end = len;
                    if (cur == null || end <= idx) { // closed after the probe
                        break;
                    }

                    result += end - idx;
                    idx = end;
                    cur = null;
                }
                return result;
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

        final IntIteratorEx iter = new FlatMappedIntIterator() {
            private int cursor = fromIndex;

            @Override
            IntStream nextChild() {
                do {
                    if (cursor >= toIndex) {
                        return null;
                    }

                    final IntStream s = mapper.apply(elements[cursor++]);
                    if (s instanceof final IteratorIntStream mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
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
            private boolean refilling;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }
                if (idx < len) {
                    return true;
                }

                checkSelection(refilling);
                refilling = true;
                try {
                    while (cursor < toIndex) {
                        final int[] mapped = mapper.apply(elements[cursor++]);
                        if (N.notEmpty(mapped)) {
                            cur = mapped;
                            len = mapped.length;
                            idx = 0;

                            // The mapper may have closed this pipeline before returning its array.
                            if (closed) {
                                cur = null;
                                len = 0;
                                return false;
                            }
                            return true;
                        }

                        if (closed) {
                            return false;
                        }
                    }
                    return false;
                } finally {
                    refilling = false;
                }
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
                if (idx == a.length) {
                    cur = null;
                }
                return a[i];
            }

            @Override
            public long count() {
                long result = 0;
                while (hasNext()) {
                    final int end = len;
                    if (cur == null || end <= idx) { // closed after the probe
                        break;
                    }

                    result += end - idx;
                    idx = end;
                    cur = null;
                }
                return result;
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

        final LongIteratorEx iter = new FlatMappedLongIterator() {
            private int cursor = fromIndex;

            @Override
            LongStream nextChild() {
                do {
                    if (cursor >= toIndex) {
                        return null;
                    }

                    final LongStream s = mapper.apply(elements[cursor++]);
                    if (s instanceof final IteratorLongStream mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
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
            private boolean refilling;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }
                if (idx < len) {
                    return true;
                }

                checkSelection(refilling);
                refilling = true;
                try {
                    while (cursor < toIndex) {
                        final long[] mapped = mapper.apply(elements[cursor++]);
                        if (N.notEmpty(mapped)) {
                            cur = mapped;
                            len = mapped.length;
                            idx = 0;

                            // The mapper may have closed this pipeline before returning its array.
                            if (closed) {
                                cur = null;
                                len = 0;
                                return false;
                            }
                            return true;
                        }

                        if (closed) {
                            return false;
                        }
                    }
                    return false;
                } finally {
                    refilling = false;
                }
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
                if (idx == a.length) {
                    cur = null;
                }
                return a[i];
            }

            @Override
            public long count() {
                long result = 0;
                while (hasNext()) {
                    final int end = len;
                    if (cur == null || end <= idx) { // closed after the probe
                        break;
                    }

                    result += end - idx;
                    idx = end;
                    cur = null;
                }
                return result;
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

        final FloatIteratorEx iter = new FlatMappedFloatIterator() {
            private int cursor = fromIndex;

            @Override
            FloatStream nextChild() {
                do {
                    if (cursor >= toIndex) {
                        return null;
                    }

                    final FloatStream s = mapper.apply(elements[cursor++]);
                    if (s instanceof final IteratorFloatStream mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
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
            private boolean refilling;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }
                if (idx < len) {
                    return true;
                }

                checkSelection(refilling);
                refilling = true;
                try {
                    while (cursor < toIndex) {
                        final float[] mapped = mapper.apply(elements[cursor++]);
                        if (N.notEmpty(mapped)) {
                            cur = mapped;
                            len = mapped.length;
                            idx = 0;

                            // The mapper may have closed this pipeline before returning its array.
                            if (closed) {
                                cur = null;
                                len = 0;
                                return false;
                            }
                            return true;
                        }

                        if (closed) {
                            return false;
                        }
                    }
                    return false;
                } finally {
                    refilling = false;
                }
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
                if (idx == a.length) {
                    cur = null;
                }
                return a[i];
            }

            @Override
            public long count() {
                long result = 0;
                while (hasNext()) {
                    final int end = len;
                    if (cur == null || end <= idx) { // closed after the probe
                        break;
                    }

                    result += end - idx;
                    idx = end;
                    cur = null;
                }
                return result;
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

        final DoubleIteratorEx iter = new FlatMappedDoubleIterator() {
            private int cursor = fromIndex;

            @Override
            DoubleStream nextChild() {
                do {
                    if (cursor >= toIndex) {
                        return null;
                    }

                    final DoubleStream s = mapper.apply(elements[cursor++]);
                    if (s instanceof final IteratorDoubleStream mapped && mapped.elements == this) {
                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                    }

                    if (s != null) {
                        return s;
                    }
                } while (!isClosed());

                return null;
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
            private boolean refilling;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }
                if (idx < len) {
                    return true;
                }

                checkSelection(refilling);
                refilling = true;
                try {
                    while (cursor < toIndex) {
                        final double[] mapped = mapper.apply(elements[cursor++]);
                        if (N.notEmpty(mapped)) {
                            cur = mapped;
                            len = mapped.length;
                            idx = 0;

                            // The mapper may have closed this pipeline before returning its array.
                            if (closed) {
                                cur = null;
                                len = 0;
                                return false;
                            }
                            return true;
                        }

                        if (closed) {
                            return false;
                        }
                    }
                    return false;
                } finally {
                    refilling = false;
                }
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
                if (idx == a.length) {
                    cur = null;
                }
                return a[i];
            }

            @Override
            public long count() {
                long result = 0;
                while (hasNext()) {
                    final int end = len;
                    if (cur == null || end <= idx) { // closed after the probe
                        break;
                    }

                    result += end - idx;
                    idx = end;
                    cur = null;
                }
                return result;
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
        return listWindows(chunkSize, chunkSize);
    }

    @Override
    public <C extends Collection<T>> Stream<C> split(final int chunkSize, final IntFunction<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(chunkSize, cs.chunkSize);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);
        return collectionWindows(chunkSize, chunkSize, collectionSupplier);
    }

    @Override
    public <R> Stream<R> split(final int chunkSize, final Collector<? super T, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(chunkSize, cs.chunkSize);
        checkArgNotNull(collector, cs.collector);
        return collectedWindows(chunkSize, chunkSize, collector);
    }

    @Override
    public Stream<List<T>> split(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new PredicateGroups<Void, List<T>>(predicate) {
            private ArrayReadSource<T> copyChunk;

            @Override
            List<T> finish(final Void unused, final int from, final int to) {
                if (copyChunk == null && to - from >= MIN_BULK_COPY_LENGTH) {
                    copyChunk = newCopyChunk();
                }

                // A group owns a mutable copy, independent of changes to the caller's array.
                return rangeToList(elements, from, to, copyChunk);
            }
        }, false, null);
    }

    @Override
    public <C extends Collection<T>> Stream<C> split(final Predicate<? super T> predicate, final Supplier<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        return newStream(new PredicateGroups<C, C>(predicate) {
            @Override
            C newGroup() {
                return InternalUtil.checkCollectionDestination(N.requireNonNull(collectionSupplier.get(), "collectionSupplier returned null"));
            }

            @Override
            void add(final C group, final T value) {
                group.add(value);
            }

            @Override
            C finish(final C group, final int from, final int to) {
                return group;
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

        return newStream(new PredicateGroups<Object, R>(predicate) {
            @Override
            Object newGroup() {
                return supplier.get();
            }

            @Override
            void add(final Object group, final T value) {
                accumulator.accept(group, value);
            }

            @Override
            R finish(final Object group, final int from, final int to) {
                return identityFinish ? (R) group : finisher.apply(group);
            }
        }, false, null);
    }

    private abstract class PredicateGroups<A, R> extends ObjIteratorEx<R> {
        private final Predicate<? super T> predicate;
        private int start = fromIndex;
        private int cursor = fromIndex;
        private boolean reading;
        private boolean tested;
        private boolean condition;
        private boolean started;
        private A group;

        PredicateGroups(final Predicate<? super T> predicate) {
            this.predicate = predicate;
        }

        A newGroup() {
            return null;
        }

        void add(@SuppressWarnings("unused") final A container, @SuppressWarnings("unused") final T value) {
            // The default list path copies the whole group once its end is known.
        }

        abstract R finish(A container, int from, int to);

        @Override
        public final boolean hasNext() {
            checkSelection(reading);
            return cursor < toIndex;
        }

        @Override
        public final R next() {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final int from = start;
            final A result;
            reading = true;
            try {
                // Keep the partial group through a failed predicate or addition. A collector
                // can supply null, so the container itself cannot indicate whether it exists.
                if (!started) {
                    group = newGroup();
                    started = true;
                }
                result = group;

                while (cursor < toIndex) {
                    if (!tested) {
                        final boolean matches = predicate.test(elements[cursor]);
                        final boolean boundary = cursor != start && matches != condition;
                        condition = matches;
                        tested = true;
                        if (boundary) {
                            break;
                        }
                    }

                    // A boundary or failed addition leaves the predicate result for the next call.
                    add(result, elements[cursor]);
                    tested = false;
                    cursor++;
                }

                start = cursor;
                started = false;
                group = null;
            } finally {
                reading = false;
            }

            // A finisher may advance the next group or throw. In either case this one is complete.
            return finish(result, from, cursor);
        }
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

        return newStreamWithTransferredCloseHandlers(new SplitParts<>() { //NOSONAR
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
            long remainingForCount() {
                return 2 - cursor;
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
    public Stream<List<T>> sliding(final int windowSize) throws IllegalStateException, IllegalArgumentException {
        return sliding(windowSize, 1);
    }

    @Override
    public Stream<List<T>> sliding(final int windowSize, final int increment) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkSlidingWindowSize(windowSize, increment);
        return listWindows(windowSize, increment);
    }

    @Override
    public <C extends Collection<T>> Stream<C> sliding(final int windowSize, final int increment, final IntFunction<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkSlidingWindowSize(windowSize, increment);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);
        return collectionWindows(windowSize, increment, collectionSupplier);
    }

    @Override
    public <R> Stream<R> sliding(final int windowSize, final int increment, final Collector<? super T, ?, R> collector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkSlidingWindowSize(windowSize, increment);
        checkArgNotNull(collector, cs.collector);
        return collectedWindows(windowSize, increment, collector);
    }

    private Stream<List<T>> listWindows(final int windowSize, final int increment) {
        return newStream(new ArrayWindowIterator<List<T>, List<T>>(fromIndex, toIndex, windowSize, increment, Function.identity()) {
            private ArrayReadSource<T> copyChunk;

            @Override
            List<T> collectWindow(final int from, final int to) {
                if (copyChunk == null && to - from >= MIN_BULK_COPY_LENGTH && to - from != elements.length) {
                    copyChunk = newCopyChunk();
                }

                // Copy even overlapping windows into independent, mutable lists.
                return rangeToList(elements, from, to, copyChunk);
            }

            @Override
            long remainingForCount() {
                // Only this default list path has no user callbacks to preserve.
                return remainingWindows();
            }
        }, false, null);
    }

    private <C extends Collection<T>> Stream<C> collectionWindows(final int windowSize, final int increment,
            final IntFunction<? extends C> collectionSupplier) {
        return newStream(new ArrayWindowIterator<C, C>(fromIndex, toIndex, windowSize, increment, Function.identity()) {
            @Override
            C collectWindow(final int from, final int to) {
                final C result = InternalUtil
                        .checkCollectionDestination(N.requireNonNull(collectionSupplier.apply(to - from), "collectionSupplier returned null"));

                for (int i = from; i < to; i++) {
                    result.add(elements[i]); //NOSONAR
                }

                return result;
            }
        }, false, null);
    }

    private <R> Stream<R> collectedWindows(final int windowSize, final int increment, final Collector<? super T, ?, R> collector) {
        final Supplier<Object> supplier;
        final BiConsumer<Object, ? super T> accumulator;
        final Function<Object, R> finisher;

        // Collector accessors are user code too. A setup failure must release the source.
        try {
            supplier = (Supplier<Object>) collector.supplier();
            accumulator = (BiConsumer<Object, ? super T>) collector.accumulator();
            finisher = isIdentityFinish(collector) ? value -> (R) value : (Function<Object, R>) collector.finisher();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return newStream(new ArrayWindowIterator<>(fromIndex, toIndex, windowSize, increment, finisher) {
            @Override
            Object collectWindow(final int from, final int to) {
                final Object container = supplier.get();

                for (int i = from; i < to; i++) {
                    accumulator.accept(container, elements[i]);
                }

                return container;
            }
        }, false, null);
    }

    // Fixed-size chunks are windows whose increment equals their width. A final window
    // ends traversal as soon as it includes the last element, even with overlap.
    private abstract static class ArrayWindowIterator<A, R> extends ObjIteratorEx<R> {
        private final int end;
        private final int width;
        private final int increment;
        private final Function<A, R> finisher;
        private int cursor;
        private boolean reading;

        ArrayWindowIterator(final int from, final int to, final int width, final int increment, final Function<A, R> finisher) {
            cursor = from;
            end = to;
            this.width = width;
            this.increment = increment;
            this.finisher = finisher;
        }

        abstract A collectWindow(int from, int to);

        @Override
        public final boolean hasNext() {
            checkSelection(reading);
            return cursor < end;
        }

        @Override
        public final R next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final int from = cursor;
            final int to = from + Math.min(width, end - from);
            final A result;

            // Neither callbacks nor their bulk operations may advance an unfinished window.
            reading = true;
            try {
                result = collectWindow(from, to);
            } finally {
                reading = false;
            }

            // A failed supplier or accumulator leaves this window available for retry.
            // A failed finisher has already consumed the completed window.
            cursor = to < end && increment < end - from ? from + increment : end;
            return finisher.apply(result);
        }

        final long remainingWindows() {
            checkSelection(reading);
            return countSlidingWindows(end - cursor, width, increment);
        }

        @Override
        public final long count() {
            final long remaining = remainingWindows();
            cursor = end;
            return remaining;
        }

        @Override
        final boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public final void advance(final long n) {
            if (n > 0) {
                cursor = n >= remainingWindows() ? end : cursor + (int) (n * increment);
            }
        }
    }

    /**
     * @throws IllegalArgumentException if {@code windowSize} or {@code increment} is not positive.
     */
    private void checkSlidingWindowSize(final int windowSize, final int increment) throws IllegalArgumentException {
        checkArgument(windowSize > 0 && increment > 0, "windowSize=%s and increment=%s must be bigger than 0", windowSize, increment);
    }

    /**
     * Returns the distinct elements in encounter order, using {@link Object#equals(Object)}
     * and {@link Object#hashCode()}. Equal elements need not be adjacent even when sorted.
     * If the elements themselves are arrays, only repeated references to the same array are duplicates.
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

        return distinctInOrder(null);
    }

    @Override
    Stream<T> distinctInOrder(final Function<? super T, ?> keyMapper) {
        // Equal elements need not be adjacent, even in a naturally sorted stream.
        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;
            private Set<Object> seen;
            private Object pending = NONE;
            private boolean selecting;
            private boolean exhausted;
            private volatile boolean closeRequested;

            @Override
            public boolean hasNext() {
                if (pending != NONE) {
                    return true;
                }

                if (exhausted) {
                    return false;
                }

                checkSelection(selecting);
                selecting = true;
                try {
                    final Set<Object> keys = keys();
                    final Function<? super T, ?> mapper = keyMapper;
                    int skipped = 0;

                    while (keys != null && cursor < toIndex) {
                        final T candidate = elements[cursor++];
                        final Object key = mapper == null ? candidate : mapper.apply(candidate);
                        final boolean added = !exhausted && keys.add(key);
                        if (exhausted) {
                            break;
                        }

                        if (added) {
                            if (cursor == toIndex) {
                                seen = null;
                            }
                            pending = candidate;
                            return true;
                        }

                        if ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested) {
                            break;
                        }
                    }

                    exhausted = true;
                    seen = null;
                    return false;
                } finally {
                    selecting = false;
                }
            }

            private Set<Object> keys() {
                Set<Object> keys = seen;
                if (keys == null && cursor < toIndex) {
                    seen = keys = N.newHashSet();
                    if (closeRequested) {
                        seen = null;
                        return null;
                    }
                }
                return keys;
            }

            @Override
            @SuppressWarnings("unchecked")
            public T next() throws NoSuchElementException {
                Object result = pending;
                if (result == NONE && (!hasNext() || (result = pending) == NONE)) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                pending = NONE;
                return (T) result;
            }

            // Keep separate count and list loops. With a shared mapper call site for several
            // terminals the VM often cannot inline even simple key extractors. Both paths own
            // the same lookahead and must reject recursive reads, as ordinary iteration does.
            @Override
            public long count() {
                if (exhausted) {
                    return 0;
                }

                checkSelection(selecting);
                long total = pending == NONE ? 0 : 1;
                pending = NONE;
                selecting = true;
                try {
                    final Set<Object> keys = keys();
                    final Function<? super T, ?> mapper = keyMapper;
                    int skipped = 0;

                    while (keys != null && cursor < toIndex) {
                        final T candidate = elements[cursor++];
                        final Object key = mapper == null ? candidate : mapper.apply(candidate);
                        final boolean added = !exhausted && keys.add(key);
                        if (exhausted) {
                            break;
                        }

                        if (added) {
                            total++;
                        } else if ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested) {
                            break;
                        }
                    }

                    exhausted = true;
                    seen = null;
                    return total;
                } finally {
                    selecting = false;
                }
            }

            @Override
            @SuppressWarnings("unchecked")
            public List<T> toList() {
                final List<T> result = new ArrayList<>();
                if (exhausted) {
                    return result;
                }

                checkSelection(selecting);
                final Object first = pending;
                if (first != NONE) {
                    pending = NONE;
                    result.add((T) first);
                }

                selecting = true;
                try {
                    final Set<Object> keys = keys();
                    final Function<? super T, ?> mapper = keyMapper;
                    int skipped = 0;

                    while (keys != null && cursor < toIndex) {
                        final T candidate = elements[cursor++];
                        final Object key = mapper == null ? candidate : mapper.apply(candidate);
                        final boolean added = !exhausted && keys.add(key);
                        if (exhausted) {
                            break;
                        }

                        if (added) {
                            result.add(candidate);
                        } else if ((++skipped & SCAN_CLOSED_CHECK_MASK) == 0 && closeRequested) {
                            break;
                        }
                    }

                    exhausted = true;
                    seen = null;
                    return result;
                } finally {
                    selecting = false;
                }
            }

            @Override
            public void closeResource() {
                exhausted = true;
                pending = NONE;
                seen = null;
                // Synchronous closes are seen after each callback. Publish to a reader thread
                // skipping a long run of duplicates without a volatile read on every match.
                closeRequested = true;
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
            private boolean initializing;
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

                cursor = n < to - cursor ? cursor + (int) n : to;

                if (cursor >= to) {
                    sortedTopElements = null;
                    cursor = 0;
                    to = 0;
                }
            }

            @Override
            long remainingForCount() {
                // The comparator must run during traversal, before the selected suffix is sized.
                return closed ? 0 : initialized ? to - cursor : -1;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // Selection finishes before the cursor moves, so a comparator failure leaves the skip position unchanged.
                return true;
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                if (closed) {
                    return nullTerminate(a, 0);
                }

                if (!initialized) {
                    init();
                }

                final List<T> topList = sortedTopElements;
                if (closed || topList == null || cursor >= to) {
                    sortedTopElements = null;
                    cursor = 0;
                    to = 0;

                    return nullTerminate(a, 0);
                }

                final int len = to - cursor;
                final A[] result = arrayTarget(a, len);
                final Object[] out = result;

                for (int i = 0; i < len; i++) {
                    out[i] = topList.get(cursor + i);
                }

                sortedTopElements = null;
                cursor = 0;
                to = 0;
                return nullTerminate(result, len);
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
                // A source or comparison callback can probe this cursor before its candidate buffer is ready.
                checkSelection(initializing);
                initializing = true;
                try {
                    final List<T> selected = N.top(elements, fromIndex, toIndex, n, comparator);

                    if (closed) {
                        sortedTopElements = null;
                        to = 0;
                    } else {
                        sortedTopElements = selected;
                        to = selected.size();
                    }

                    initialized = true;
                } finally {
                    initializing = false;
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

        return newStream(new OnEach<>(this, action), isSorted(), comparator());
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
    <A> A[] toArray(final A[] a) throws IllegalStateException, NullPointerException, ArrayStoreException {
        assertNotClosed();

        try {
            N.requireNonNull(a, cs.a);

            final int len = toIndex - fromIndex;
            final A[] result = arrayTarget(a, len);
            N.copy(elements, fromIndex, result, 0, len);

            return result;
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
            final C result = InternalUtil.checkCollectionDestination(supplier.get());

            if (fromIndex == toIndex) {
                return result;
            } else if (toIndex - fromIndex == elements.length && !(result instanceof Multiset)) {
                // Multiset is excluded so it falls through to the indexed result.add(elements[i]) loop below,
                // avoiding Arrays.asList(elements) wrapper/iterator overhead in Multiset.addAll(...) and preserving
                // the removed toMultiset(Supplier) fast path.
                // deep review 2026-11-30 G14: a java.util.ArrayList (the exact class) only reads the array that its argument's
                // toArray() returns, so it is given the backing array itself; Arrays.asList(elements).toArray() first makes
                // a throw-away copy of the whole array (1M elements: twice the allocation and 3 times the time of toList()).
                result.addAll(result.getClass() == ArrayList.class ? new ArrayReadSource<T>(elements) : Arrays.asList(elements));
            } else if (toIndex - fromIndex >= MIN_BULK_COPY_LENGTH && result.getClass() == ArrayList.class) {
                // deep review 2026-11-30 G14: a range goes into such a list through a small chunk (see addRange), not through
                // a throw-away copy of the whole range.
                final ArrayList<T> list = (ArrayList<T>) result;
                list.ensureCapacity(toIndex - fromIndex);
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
            final M result = InternalUtil.checkMultimapDestination(mapFactory.get());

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
                throw Collectors.onlyOneTooManyElements(elements[fromIndex], elements[fromIndex + 1]);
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

        try {
            final Supplier<Object> supplier = (Supplier<Object>) collector.supplier();
            final BiConsumer<Object, ? super T> accumulator = (BiConsumer<Object, ? super T>) collector.accumulator();
            final boolean identityFinish = isIdentityFinish(collector);
            final Function<Object, R> finisher = identityFinish ? null : (Function<Object, R>) collector.finisher();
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
     * <p>When the stream is sorted according to the given comparator, the first element is returned directly
     * in constant time. Otherwise a parallel stream reduces the worker results and may select any tied minimum.
     *
     * @param comparator the comparator used to compare elements
     * @return an Optional containing the minimum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> min(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        return extreme(comparator, false);
    }

    /**
     * Returns an Optional containing the maximum element of this stream according to the given
     * comparator, or an empty Optional if the stream is empty.
     *
     * <p>For a sorted stream with a matching comparator, this finds the first maximal element in the
     * trailing run. It needs one comparison for a unique maximum in a non-singleton array and logarithmically
     * many comparisons for a long run of ties. Otherwise a sequential scan keeps the first maximal element
     * and a parallel reduction may select any tied maximum.
     *
     * @param comparator the comparator used to compare elements
     * @return an Optional containing the maximum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> max(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        return extreme(comparator, true);
    }

    private Optional<T> extreme(final Comparator<? super T> comparator, final boolean maximum) {
        assertNotClosed();
        checkArgNotNull(comparator, cs.comparator);

        boolean reducing = false;
        try {
            if (fromIndex == toIndex) {
                return Optional.empty();
            }
            if (isSorted() && isSameComparator(comparator(), comparator)) {
                return Optional.of(elements[maximum ? toIndex - sortedRunLength(comparator, true) : fromIndex]);
            }
            if (!isParallel()) {
                return Optional.of(maximum ? N.max(elements, fromIndex, toIndex, comparator) : N.min(elements, fromIndex, toIndex, comparator));
            }
            reducing = true;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            if (!reducing) {
                close();
            }
        }

        return reduceExtremum(comparator, maximum);
    }

    private int sortedRunLength(final Comparator<? super T> comparator, final boolean maximum) {
        final T edge = elements[maximum ? toIndex - 1 : fromIndex];
        int low = 1;
        int high = toIndex - fromIndex;

        // Find a bound by doubling the known run, keeping the unique-extremum case to one probe.
        // Clip each jump before adding it so even a near-maximum array cannot overflow the index.
        while (low < high) {
            final int probe = low + Math.min(low, high - low);
            if (comparator.compare(elements[maximum ? toIndex - probe : fromIndex + probe - 1], edge) != 0) {
                high = probe - 1;
                break;
            }
            low = probe;
        }

        while (low < high) {
            final int mid = low + (high - low + 1) / 2;
            if (comparator.compare(elements[maximum ? toIndex - mid : fromIndex + mid - 1], edge) == 0) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return low;
    }

    @Override
    public List<T> minAll(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        return collectExtrema(comparator, false);
    }

    @Override
    public List<T> maxAll(final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        return collectExtrema(comparator, true);
    }

    private List<T> collectExtrema(final Comparator<? super T> comparator, final boolean maximum) {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        if (isParallel()) {
            return maximum ? collect(Collectors.maxAll(comparator)) : collect(Collectors.minAll(comparator));
        }

        try {
            if (fromIndex == toIndex) {
                return new ArrayList<>();
            }

            // Sorted ties form a single range. Copy it once at its exact size.
            if (isSorted() && isSameComparator(comparator(), comparator)) {
                final int size = sortedRunLength(comparator, maximum);
                return maximum ? rangeToList(elements, toIndex - size, toIndex, null) : rangeToList(elements, fromIndex, fromIndex + size, null);
            }

            List<T> result = new ArrayList<>();
            T candidate = elements[fromIndex];
            result.add(candidate);

            for (int i = fromIndex + 1; i < toIndex; i++) {
                final int order = comparator.compare(elements[i], candidate);
                if (order == 0) {
                    result.add(elements[i]);
                } else if (maximum ? order > 0 : order < 0) {
                    if (result.size() > 16) {
                        // Discard the storage for a long run of earlier ties.
                        result = new ArrayList<>();
                    } else {
                        result.clear();
                    }
                    candidate = elements[i];
                    result.add(candidate);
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
        close();
        return toIndex - fromIndex;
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
        checkArgNotNull(predicate, cs.predicate);

        long cnt = 0;

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i]) && (++cnt > atMost)) {
                    return false;
                }
            }
            return cnt >= atLeast;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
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

        final class InfiniteCycle extends ObjIteratorEx<T> implements UnboundedCycle {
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
            long remainingForCount() {
                return UNBOUNDED_SIZE;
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

            @Override
            public void advanceWide(final BigInteger count) {
                advance(count.mod(BigInteger.valueOf(toIndex - fromIndex)).longValue());
            }
        }

        return newStream(new InfiniteCycle(), false, null);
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

        return newStream(new ArrayCycleIterator<>(elements, fromIndex, toIndex, rounds), false, null);
    }

    private static final class ArrayCycleIterator<T> extends FiniteCycleIterator<T> {
        private final ArrayCycle<T[]> cycle;

        ArrayCycleIterator(final T[] elements, final int fromIndex, final int toIndex, final long rounds) {
            cycle = new ArrayCycle<>(elements, fromIndex, toIndex, rounds);
        }

        @Override
        public boolean hasNext() {
            return cycle.values != null;
        }

        @Override
        public T next() throws NoSuchElementException {
            final T[] values = cycle.values;
            final int index = cycle.nextIndex();
            return values[index];
        }

        @Override
        long remainingForCount() {
            return cycle.remaining();
        }

        @Override
        BigInteger wideRemainingForCount() {
            return cycle.wideRemaining();
        }

        @Override
        public void advanceWide(final BigInteger count) {
            cycle.advanceWide(count);
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            cycle.advance(n);
        }

        @Override
        protected long countForTerminal(final long skipped, final long cap) {
            return cycle.count(skipped, cap, false);
        }

        @Override
        public long count() {
            return cycle.count(0, Long.MAX_VALUE, false);
        }

        @Override
        public Object[] toArray() {
            return toArray(N.EMPTY_OBJECT_ARRAY);
        }

        @Override
        public <A> A[] fillArray(final IntFunction<A[]> generator) {
            final int total = cycle.arraySize();
            if (total == 0) {
                return InternalUtil.generateArray(generator, 0, null);
            }

            // The generator can mutate or return the backing array. Snapshot at most one
            // period before invoking it, even when the result contains many more rounds.
            final Object[] period = new Object[Math.min(cycle.length, total)];
            cycle.copyTo(period, period.length);

            final A[] result = InternalUtil.generateArray(generator, total, null);
            copyCycle(period, 0, 0, period.length, result, total);
            return result;
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);
            final int total = cycle.arraySize();
            final A[] out = arrayTarget(a, total);

            if (total > 0) {
                // Preserve the iterator position if the destination component type rejects a value.
                cycle.copyTo(out, total);
            }

            return nullTerminate(out, total);
        }

        // Whole rounds are appended in small batches, avoiding a second copy of the entire result.
        @Override
        public List<T> toList() {
            if (!hasNext()) {
                return new ArrayList<>(0);
            }

            final T[] elements = cycle.values;
            final int len = cycle.length;
            final int fromIndex = cycle.from;
            final int toIndex = cycle.to;
            final int cursor = cycle.cursor;
            final int remInCurRound = toIndex - cursor;
            long fullRounds = cycle.rounds - 1;
            final ArrayList<T> result = new ArrayList<>(cycle.arraySize());
            ArrayReadSource<T> copyChunk = null;

            if (remInCurRound == len) {
                fullRounds++;
            } else if (remInCurRound < BULK_COPY_CHUNK) {
                // A short tail cannot fill even one chunk. A later full round may still need one.
                appendRange(result, elements, cursor, toIndex);
            } else {
                copyChunk = newCopyChunk();
                addRange(result, elements, cursor, toIndex, copyChunk);
            }

            if (fullRounds > 0 && len >= 1024 && len != elements.length) {
                if (copyChunk == null) {
                    copyChunk = newCopyChunk();
                }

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

            cycle.clear();
            return result;
        }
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
     * Copies the requested range into a mutable list. Long ranges use {@link #addRange}
     * to limit temporary storage to one reusable chunk.
     *
     * @param <T> the element type
     * @param a the backing array
     * @param fromIndex the inclusive start of the range
     * @param toIndex the exclusive end of the range
     * @param copyChunk a reusable chunk from {@link #newCopyChunk()}, or {@code null} to allocate one if needed
     * @return a new list containing the elements in encounter order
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

    // Only pass a plain ArrayList owned by the operation. ArrayReadSource lets addAll read the original array.
    static <T> void appendRange(final ArrayList<? super T> list, final T[] a, final int fromIndex, final int toIndex) {
        final int length = toIndex - fromIndex;
        list.ensureCapacity(checkedListSize((long) list.size() + length));
        if (length == a.length && length >= BULK_COPY_CHUNK) {
            list.addAll(new ArrayReadSource<>(a));
        } else if (length >= MIN_BULK_COPY_LENGTH) {
            addRange(list, a, fromIndex, toIndex, newCopyChunk());
        } else {
            for (int i = fromIndex; i < toIndex; i++) {
                list.add(a[i]);
            }
        }
    }

    /**
     * Appends {@code a[fromIndex, toIndex)} to {@code list}, which must be a {@code java.util.ArrayList} itself, not a
     * subclass: see {@link ArrayReadSource}. {@code ArrayList.addAll} takes its elements from an array of exactly the
     * number of elements to add, so the range is moved through {@code copyChunk}, one chunk length at a time: two
     * {@code System.arraycopy} calls per chunk instead of one {@code add} call per element, and no temporary copy of the
     * whole range. The rest, shorter than a chunk, is added element by element. The caller ensures the capacity of
     * {@code list}.
     */
    private static <T> void addRange(final ArrayList<? super T> list, final T[] a, final int fromIndex, final int toIndex, final ArrayReadSource<T> copyChunk) {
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

        return fromIndex == toIndex ? withFallback(null, supplier) : this;
    }

    @Override
    public Stream<T> ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return fromIndex == toIndex ? withEmptyAction(null, action) : this;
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
     * the array is the copy chunk), {@link #appendRange}, {@code cycled(rounds)} and {@link #toCollection(Supplier)}.
     * {@code toArray()} returns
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
