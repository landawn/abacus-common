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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.FloatSummaryStatistics;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.KahanSummation;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.function.FloatBinaryOperator;
import com.landawn.abacus.util.function.FloatConsumer;
import com.landawn.abacus.util.function.FloatFunction;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatToDoubleFunction;
import com.landawn.abacus.util.function.FloatToIntFunction;
import com.landawn.abacus.util.function.FloatToLongFunction;
import com.landawn.abacus.util.function.FloatUnaryOperator;
import com.landawn.abacus.util.function.ObjFloatConsumer;

/**
 * An array-backed implementation of FloatStream that provides efficient sequential access to a float array
 * or a portion of it. This implementation is optimized for working with primitive float arrays and offers
 * high performance for operations on contiguous float sequences.
 *
 * <p>Key features:
 * <ul>
 * <li>Zero-copy operations when possible, working directly on the underlying array</li>
 * <li>Support for partial array ranges via fromIndex and toIndex</li>
 * <li>Optimized implementations of filter, map, flatMap, and terminal operations</li>
 * <li>Efficient sorted stream handling with specialized algorithms</li>
 * <li>Type conversion support to other primitive stream types</li>
 * <li>Kahan-summation-based {@code sum()} and {@code average()} for numerical stability, computed directly over the backing
 * array with the same algorithm and order as {@link AbstractFloatStream}</li>
 * </ul>
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public FloatStream factory methods rather than instantiating this class directly.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * float[] data = {1.0f, 2.0f, 3.0f, 4.0f, 5.0f};
 * FloatStream stream = FloatStream.of(data);
 * float max = stream.max().orElse(0.0f);
 *
 * // Filtering and mapping
 * FloatStream scaled = FloatStream.of(data)
 *     .filter(n -> n > 2.0f)
 *     .map(n -> n * 1.5f);
 *
 * // Statistical operations
 * FloatStream stats = FloatStream.of(data);
 * FloatSummaryStatistics summary = stats.summaryStatistics();
 * System.out.println("Average: " + summary.getAverage());
 * }</pre>
 *
 * @see FloatStream
 */
class ArrayFloatStream extends AbstractFloatStream {

    /** The backing array. It is used directly, not copied, so callers must not mutate it afterwards. */
    final float[] elements;

    /** Index of the first element of this stream within {@link #elements}, inclusive. */
    final int fromIndex;

    /** Index one past the last element of this stream within {@link #elements}, exclusive. */
    final int toIndex;

    /**
     * Constructs an ArrayFloatStream from the entire float array.
     * This constructor creates a stream that processes all elements in the provided array
     * from index 0 to the end of the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] data = {1.0f, 2.0f, 3.0f, 4.0f, 5.0f};
     * FloatStream stream = new ArrayFloatStream(data);
     * }</pre>
     *
     * @param values the float array to stream over
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayFloatStream(final float[] values) throws NullPointerException {
        this(values, 0, values.length);
    }

    /**
     * Constructs an ArrayFloatStream from the entire float array with close handlers.
     * The close handlers will be executed when the stream is closed, allowing for
     * resource cleanup or other post-processing operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] data = {1.0f, 2.0f, 3.0f, 4.0f, 5.0f};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * FloatStream stream = new ArrayFloatStream(data, handlers);
     * }</pre>
     *
     * @param values the float array to stream over
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayFloatStream(final float[] values, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an ArrayFloatStream from the entire float array with sorting state and close handlers.
     * The sorted flag indicates whether the array is already in sorted order, which can be used
     * to optimize certain stream operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] sortedData = {1.0f, 2.0f, 3.0f, 4.0f, 5.0f};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * FloatStream stream = new ArrayFloatStream(sortedData, true, handlers);
     * }</pre>
     *
     * @param values the float array to stream over
     * @param sorted whether the array elements are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayFloatStream(final float[] values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        super(sorted, closeHandlers);

        if (values == null) {
            final NullPointerException e = new NullPointerException();
            closeAfterFailure(e);
            throw e;
        }

        elements = values.length == 0 ? N.EMPTY_FLOAT_ARRAY : values;
        fromIndex = 0;
        toIndex = values.length;
    }

    /**
     * Constructs an ArrayFloatStream from a range within the float array.
     * This allows streaming over a subset of the array elements, from the specified
     * start index (inclusive) to the end index (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] data = {1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f};
     * // Stream over elements from index 2 to 5 (exclusive): {3.0f, 4.0f, 5.0f}
     * FloatStream stream = new ArrayFloatStream(data, 2, 5);
     * }</pre>
     *
     * @param values the float array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayFloatStream(final float[] values, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, null);
    }

    /**
     * Constructs an ArrayFloatStream from a range within the float array with close handlers.
     * Combines range specification with close handler support for resource management.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] data = {1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over elements from index 2 to 5 with close handlers
     * FloatStream stream = new ArrayFloatStream(data, 2, 5, handlers);
     * }</pre>
     *
     * @param values the float array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayFloatStream(final float[] values, final int fromIndex, final int toIndex, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, false, closeHandlers);
    }

    /**
     * Constructs an ArrayFloatStream from a range within the float array with all configuration options.
     * It provides full control over the stream configuration including range, sorting state, and close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] sortedData = {1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f, 7.0f, 8.0f};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over sorted elements from index 2 to 6 with close handlers
     * FloatStream stream = new ArrayFloatStream(sortedData, 2, 6, true, handlers);
     * }</pre>
     *
     * @param values the float array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param sorted whether the array elements in the range are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayFloatStream(final float[] values, final int fromIndex, final int toIndex, final boolean sorted, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        super(sorted, closeHandlers);

        checkFromToIndex(fromIndex, toIndex, N.len(values));

        if (values == null || fromIndex == toIndex) {
            elements = N.EMPTY_FLOAT_ARRAY;
            this.fromIndex = 0;
            this.toIndex = 0;
        } else {
            elements = values;
            this.fromIndex = fromIndex;
            this.toIndex = toIndex;
        }
    }

    /**
     * Returns a stream consisting of elements that match the given predicate.
     * Iterates over the backing array from {@code fromIndex} to {@code toIndex},
     * including only elements for which {@code predicate.test(element)} returns {@code true}.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code FloatStream} containing only matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public FloatStream filter(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, false);
    }

    /**
     * Returns a stream consisting of elements from the start of this stream while the given predicate holds.
     * Once an element fails the predicate, no further elements are included.
     * Iterates the backing array from {@code fromIndex}.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code FloatStream} of elements from the start while {@code predicate} is satisfied
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public FloatStream takeWhile(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, true);
    }

    private FloatStream filterByPredicate(final FloatPredicate predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new FloatIteratorEx() { //NOSONAR
            private byte state;
            private float next;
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
                        final float candidate = elements[cursor++];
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
                    final float candidate = elements[cursor++];
                    if (predicate.test(candidate)) {
                        next = candidate;
                        return true;
                    }
                }

                return false;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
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
            public float[] toArray() {
                if (state == EXHAUSTED) {
                    return N.EMPTY_FLOAT_ARRAY;
                }
                checkSelection(state == SELECTING);
                final int maxLen = toIndex - cursor + (state == BUFFERED ? 1 : 0);
                float[] a = maxLen == 0 ? N.EMPTY_FLOAT_ARRAY : new float[Math.min(maxLen, 16)];
                int len = 0;
                if (state == BUFFERED) {
                    a[len++] = next;
                }

                state = SELECTING;
                try {
                    if (stopOnMismatch) {
                        while (cursor < toIndex) {
                            final float candidate = elements[cursor++];
                            if (!predicate.test(candidate)) {
                                break;
                            }
                            if (len == a.length) {
                                a = N.copyOf(a, (int) Math.min(maxLen, (long) len << 1));
                            }
                            a[len++] = candidate;
                        }
                    } else {
                        while (cursor < toIndex) {
                            final float candidate = elements[cursor++];
                            if (predicate.test(candidate)) {
                                if (len == a.length) {
                                    a = N.copyOf(a, (int) Math.min(maxLen, (long) len << 1));
                                }
                                a[len++] = candidate;
                            }
                        }
                    }
                } catch (final Throwable failure) {
                    state = UNBUFFERED;
                    throw failure;
                }

                state = EXHAUSTED;
                return len == a.length ? a : N.copyOfRange(a, 0, len);
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns a stream that skips elements from the start of this stream while the given predicate holds,
     * then includes all remaining elements. Iterates the backing array from {@code fromIndex}.
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code FloatStream} with leading elements dropped while {@code predicate} holds
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public FloatStream dropWhile(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class DropWhileIterator extends FloatIteratorEx {
            private boolean hasNext = false;
            private int cursor = fromIndex;
            private FloatPredicate prefix;
            private boolean selecting;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final FloatPredicate prefix) {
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
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return elements[cursor++];
            }

            @Override
            public long count() {
                if (!hasNext()) {
                    return 0L;
                }

                final long ret = toIndex - cursor;
                cursor = toIndex;
                hasNext = false;
                return ret;
            }

            // deep review 2026-11-30 G36 (as ArrayLongStream.dropWhile): bulk advance, completing the bulk paths (count/
            // toArray/toList). Only hasNext() runs the predicate, and it consumes nothing of this stage's output, so a
            // failing predicate leaves the position where the element-by-element default would; once the prefix is dropped
            // the rest is a plain index move, which lets a downstream skip(n)/step(n) jump instead of reading every
            // skipped element.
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
            public float[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final float[] ret = N.copyOfRange(elements, cursor, toIndex);
                cursor = toIndex;
                hasNext = false;
                return ret;
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }
        }

        return newStream(new DropWhileIterator(predicate), isSorted());
    }

    /**
     * Returns a stream consisting of every {@code step}-th element from this stream,
     * starting from the first element.
     *
     * <pre>{@code
     * FloatStream.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f).step(2).toArray();   // returns [1.0f, 3.0f, 5.0f]
     * }</pre>
     *
     * @param step the stride between successive elements; must be positive
     * @return a {@code FloatStream} containing every {@code step}-th element; this stream itself if {@code step} is 1 or the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code step} is not positive.
     */
    @Override
    public FloatStream step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1 || fromIndex == toIndex) {
            return skip(0);
        }

        return newStream(new FloatIteratorEx() { //NOSONAR
            private final int stepToUse = (int) N.min(step, Integer.MAX_VALUE);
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

                final float res = elements[cursor];
                cursor = cursor > toIndex - stepToUse ? toIndex : cursor + stepToUse;
                return res;
            }

            @Override
            long remainingForCount() {
                return cursor == toIndex ? 0 : 1 + (toIndex - cursor - 1) / stepToUse;
            }

            @Override
            public long count() {
                final long ret = remainingForCount();
                cursor = toIndex;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // advance(n) is O(1) index arithmetic and runs no callbacks, so a downstream skip()/limit() may call it in bulk.
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                cursor = n <= (toIndex - cursor) / stepToUse ? cursor + (int) (n * stepToUse) : toIndex;
            }

            // deep review 2026-12-04 G36 (as G23's ArrayIntStream.step): the copy loop runs on locals and moves the cursor once
            // at the end (it wrote the cursor field per element); no callback runs here. from + i * stepToUse <= toIndex - 1
            // for every i < len.
            @Override
            public float[] toArray() {
                final float[] src = elements;
                final int from = cursor;
                final int len = (int) remainingForCount();
                final float[] a = new float[len];

                for (int i = 0; i < len; i++) {
                    a[i] = src[from + i * stepToUse];
                }

                cursor = toIndex;
                return a;
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns a stream consisting of the results of applying the given function to the elements of this stream.
     * Iterates the backing array from {@code fromIndex} to {@code toIndex}.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code FloatStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream map(final FloatUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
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
                final float[] a = new float[len];
                int i = 0;

                while (cursor < toIndex) {
                    a[i++] = mapper.applyAsFloat(elements[cursor++]);
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }
        }, false);
    }

    /**
     * Returns an {@code IntStream} consisting of the results of applying the given function to the elements of this stream.
     * Iterates the backing array from {@code fromIndex} to {@code toIndex}.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code IntStream} of mapped int values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream mapToInt(final FloatToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
                final int[] a = new int[len];
                int i = 0;

                while (cursor < toIndex) {
                    a[i++] = mapper.applyAsInt(elements[cursor++]);
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }
        }, false);
    }

    /**
     * Returns a {@code LongStream} consisting of the results of applying the given function to the elements of this stream.
     * Iterates the backing array from {@code fromIndex} to {@code toIndex}.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code LongStream} of mapped long values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream mapToLong(final FloatToLongFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
                final long[] a = new long[len];
                int i = 0;

                while (cursor < toIndex) {
                    a[i++] = mapper.applyAsLong(elements[cursor++]);
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public LongList toList() {
                return LongList.of(toArray());
            }
        }, false);
    }

    /**
     * Returns a {@code DoubleStream} consisting of the results of applying the given function to the elements of this stream.
     * Iterates the backing array from {@code fromIndex} to {@code toIndex}.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code DoubleStream} of mapped double values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream mapToDouble(final FloatToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
                final double[] a = new double[len];
                int i = 0;

                while (cursor < toIndex) {
                    a[i++] = mapper.applyAsDouble(elements[cursor++]);
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }
        }, false);
    }

    /**
     * Returns a {@code Stream} consisting of the results of applying the given function to the elements of this stream.
     * Iterates the backing array from {@code fromIndex} to {@code toIndex}.
     *
     * @param <T> the type of elements in the resulting stream
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new {@code Stream<T>} of mapped object values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> mapToObj(final FloatFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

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

                return mapper.apply(elements[cursor++]);
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                final A[] result = arrayTarget(a, toIndex - cursor);
                final Object[] out = result;
                int i = 0;

                while (cursor < toIndex) {
                    out[i++] = mapper.apply(elements[cursor++]);
                }

                return ArrayStream.finishToArray(a, result, i);
            }

            @Override
            public List<T> toList() {
                final int len = toIndex - cursor;
                final List<T> result = new ArrayList<>(len);

                // Re-check the cursor on every step, like the Byte/Char/Short siblings: len is only a capacity hint.
                while (cursor < toIndex) {
                    result.add(mapper.apply(elements[cursor++]));
                }

                return result;
            }
        }, false, null);
    }

    /**
     * Returns a stream formed by replacing each element with the contents of a mapped {@code FloatStream}.
     * Iterates the backing array; each mapped stream is closed after its contents are consumed.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code FloatStream}
     * @return a new {@code FloatStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream flatMap(final FloatFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
                    if (s == ArrayFloatStream.this || (s instanceof final IteratorFloatStream mapped && mapped.elements == this)) {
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

    /**
     * Returns a stream formed by replacing each element with the contents of a mapped {@code Collection<Float>}.
     * Iterates the backing array from {@code fromIndex} to {@code toIndex}. Mapped {@code null} or empty collections
     * are skipped, and {@code null} elements inside a mapped collection are converted to {@code 0.0f}.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a collection of floats
     * @return a new {@code FloatStream} formed by concatenating the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream flatmap(final FloatFunction<? extends Collection<Float>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = new CollectionMappedFloatIterator() {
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

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns a stream formed by replacing each element with the contents of a mapped {@code float[]} array.
     * Iterates the backing array from {@code fromIndex} to {@code toIndex}.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code float[]}
     * @return a new {@code FloatStream} formed by concatenating the mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream flatMapArray(final FloatFunction<float[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Review 2026-11-26 (I4d): closed flag + closeResource() as in ArrayIntStream.distinct(), so an iterator obtained
        // before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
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

                // Release the mapped array even if the consumer stops without probing hasNext() again.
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

    /**
     * Returns an {@code IntStream} formed by replacing each element with the contents of a mapped {@code IntStream}.
     * Iterates the backing array; each mapped stream is closed after its contents are consumed.
     *
     * @param mapper a non-interfering, stateless function mapping each element to an {@code IntStream}
     * @return a new {@code IntStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapToInt(final FloatFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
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

    /**
     * Returns a {@code LongStream} formed by replacing each element with the contents of a mapped {@code LongStream}.
     * Iterates the backing array; each mapped stream is closed after its contents are consumed.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code LongStream}
     * @return a new {@code LongStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream flatMapToLong(final FloatFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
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

    /**
     * Returns a {@code DoubleStream} formed by replacing each element with the contents of a mapped {@code DoubleStream}.
     * Iterates the backing array; each mapped stream is closed after its contents are consumed.
     *
     * @param mapper a non-interfering, stateless function mapping each element to a {@code DoubleStream}
     * @return a new {@code DoubleStream} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream flatMapToDouble(final FloatFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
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

    /**
     * Returns a {@code Stream} formed by replacing each element with the contents of a mapped {@code Stream<? extends T>}.
     * Iterates the backing array; each mapped stream is closed after its contents are consumed.
     *
     * @param <T> the type of elements in the resulting stream
     * @param mapper a non-interfering, stateless function mapping each {@code float} element to a {@code Stream<? extends T>}
     * @return a new {@code Stream<T>} formed by concatenating the mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final FloatFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new FlatMappedObjIterator<>() {
            private int cursor = fromIndex;

            @Override
            Stream<? extends T> nextChild() {
                do {
                    if (cursor >= toIndex) {
                        return null;
                    }

                    final Stream<? extends T> s = mapper.apply(elements[cursor++]);
                    if (s instanceof final IteratorStream<?> mapped && mapped.elements == this) {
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

    /**
     * Returns a {@code Stream} formed by replacing each element with the contents of a mapped {@code Collection<? extends T>}.
     * Iterates the backing array from {@code fromIndex} to {@code toIndex}.
     *
     * @param <T> the type of elements in the resulting stream
     * @param mapper a non-interfering, stateless function mapping each {@code float} element to a {@code Collection<? extends T>}
     * @return a new {@code Stream<T>} formed by concatenating the mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatmapToObj(final FloatFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new CollectionMappedObjIterator<>() {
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

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    /**
     * Returns a stream consisting of the distinct elements of this stream.
     * For sorted streams, uses an adjacent-element comparison for O(n) deduplication.
     * For unsorted streams, uses an open-addressing primitive bit-pattern set to track seen values without boxing
     * (falling back to a boxed set only on extreme hash collisions or capacity limits).
     *
     * @return a new {@code FloatStream} containing only distinct elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public FloatStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (toIndex - fromIndex <= 1) {
            return newStream(elements, fromIndex, toIndex, true);
        }

        if (isSorted()) {
            // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in the unsorted branch below and the sorted
            // branch of IteratorFloatStream.distinct(), so an iterator obtained before close() reports no further elements.
            final FloatIteratorEx iter = new FloatIteratorEx() { //NOSONAR
                private int prev = -1;
                private int cur = fromIndex;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        return false;
                    }

                    int c = cur;
                    final int p = prev;

                    if (c > fromIndex && c < toIndex && N.equals(elements[c], elements[p])) {
                        //noinspection StatementWithEmptyBody
                        while (++c < toIndex && N.equals(elements[c], elements[p])) {
                            // do nothing
                        }

                        cur = c;
                    }

                    return !closed && c < toIndex;
                }

                @Override
                public float nextFloat() throws NoSuchElementException {
                    final int c;

                    if (!hasNext() || (c = cur) >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    prev = c;
                    cur = c + 1;
                    return elements[c];
                }

                @Override
                public void closeResource() {
                    closed = true;
                    cur = toIndex;
                }
            };

            return newStream(iter, true, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
        } else {
            final FloatIteratorEx iter = new FloatIteratorEx() { //NOSONAR
                private IntDistinctSet seen;
                private int cursor = fromIndex;
                private boolean hasNext = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        return false;
                    }

                    int c = cursor;

                    if (!hasNext && c < toIndex) {
                        IntDistinctSet s = seen;

                        while (c < toIndex) {
                            if (closed) {
                                seen = null;
                                return false;
                            }

                            if (s == null) {
                                s = new IntDistinctSet(toIndex - fromIndex);
                                seen = s;
                            }

                            // floatToIntBits matches Float.equals: distinguishes -0.0f/+0.0f and canonicalizes all NaNs.
                            if (s.add(Float.floatToIntBits(elements[c]))) {
                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                cursor = c;
                                hasNext = true;
                                break;
                            }

                            c++;
                        }

                        if (!hasNext) {
                            cursor = c;
                            seen = null;
                        }
                    }

                    return hasNext;
                }

                @Override
                public float nextFloat() throws NoSuchElementException {
                    final int c;

                    if (closed || (!hasNext && !hasNext()) || (c = cursor) >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    final float ret = elements[c];
                    cursor = c + 1;

                    if (c + 1 == toIndex) {
                        seen = null;
                    }

                    return ret;
                }

                @Override
                public void closeResource() {
                    closed = true;
                    cursor = toIndex;
                    seen = null;
                }
            };

            return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
        }
    }

    /**
     * Returns a stream consisting of no more than {@code maxSize} elements from the beginning of this stream.
     * Operates in O(1) by adjusting the {@code toIndex} of the backing array range.
     *
     * @param maxSize the maximum number of elements the returned stream may contain; must be non-negative
     * @return a {@code FloatStream} truncated to at most {@code maxSize} elements (returns this stream unchanged if {@code maxSize} is at least the remaining length)
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    @Override
    public FloatStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (toIndex - fromIndex <= maxSize) {
            return this;
        }

        if (maxSize == 0) {
            return newStream(N.EMPTY_FLOAT_ARRAY, 0, 0, true);
        }

        return newStream(elements, fromIndex, (int) (fromIndex + maxSize), isSorted());
    }

    /**
     * Returns a stream consisting of the remaining elements of this stream after discarding the first {@code n} elements.
     * Operates in O(1) by advancing the {@code fromIndex} of the backing array range.
     *
     * @param n the number of leading elements to skip; must be non-negative
     * @return a {@code FloatStream} with the first {@code n} elements removed (returns this stream unchanged if {@code n == 0} or this stream is empty)
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public FloatStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);

        if (n == 0 || fromIndex == toIndex) {
            return this;
        }

        if (n >= toIndex - fromIndex) {
            return newStream(N.EMPTY_FLOAT_ARRAY, 0, 0, true);
        } else {
            return newStream(elements, (int) (fromIndex + n), toIndex, isSorted());
        }
    }

    /**
     * Returns a stream consisting of the top {@code n} elements of this stream according to the given comparator.
     * Returns the full range when {@code n} covers the stream. On a sorted stream, a matching
     * comparator allows a constant-time slice of the tail. Otherwise the elements are selected
     * on first traversal without modifying the backing array.
     *
     * @param n the number of top elements to return; must be non-negative
     * @param comparator the comparator used to determine element ordering
     * @return a new {@code FloatStream} containing the top {@code n} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative, or if {@code comparator} is {@code null}.
     */
    @Override
    public FloatStream top(final int n, final Comparator<? super Float> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0 || fromIndex == toIndex) {
            return newStream(N.EMPTY_FLOAT_ARRAY, 0, 0, true);
        }

        final boolean isNatural = comparator == FLOAT_COMPARATOR || comparator == NATURAL_COMPARATOR || (Comparator<?>) comparator == Comparator.naturalOrder();
        // Comparators.naturalOrder() (NATURAL_COMPARATOR) stays on N.top, which has its own path and element order
        // for it (see topNatural). The sorted-tail shortcut below keeps r144's condition, which does not accept the
        // JDK Comparator.naturalOrder(): that comparator returns heap order even on a sorted stream.
        final boolean useTopNatural = isNatural && comparator != NATURAL_COMPARATOR;

        if (n >= toIndex - fromIndex) {
            return newStream(elements, fromIndex, toIndex, isSorted());
        } else if (isSorted() && isSameComparator(comparator, comparator())) { // exactly r144's condition
            return newStream(elements, toIndex - n, toIndex, true);
        }

        final FloatIteratorEx iter = new FloatIteratorEx() { //NOSONAR
            private boolean initialized = false;
            private boolean initializing;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;
            private float[] aar = N.EMPTY_FLOAT_ARRAY;
            private int cursor = 0;
            private int to = 0;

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
            public float nextFloat() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                final float[] a = aar;
                final int c = cursor;

                if (closed || c >= to || c >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float ret = a[c];
                cursor = c + 1;

                if (c + 1 == to) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_FLOAT_ARRAY;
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

                final long ret = closed ? 0 : to - cursor;
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_FLOAT_ARRAY;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // Selection commits its cached array before moving the cursor; a failed comparator leaves the output position unchanged.
                return true;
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

                if (cursor == to) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_FLOAT_ARRAY;
                }
            }

            @Override
            public float[] toArray() {
                if (closed) {
                    return N.EMPTY_FLOAT_ARRAY;
                }

                if (!initialized) {
                    init();
                }

                final float[] current = aar;
                final int c = cursor;
                final int end = to;

                if (closed || c >= end || end > current.length) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_FLOAT_ARRAY;
                    return N.EMPTY_FLOAT_ARRAY;
                }

                if (c == 0 && end == current.length) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_FLOAT_ARRAY;
                    return current;
                }

                final float[] a = new float[end - c];
                N.copy(current, c, a, 0, end - c);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_FLOAT_ARRAY;
                return a;
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }

            @Override
            public void closeResource() {
                closed = true;
                to = 0;
                aar = N.EMPTY_FLOAT_ARRAY;
            }

            private void init() {
                // A source or comparison callback can probe this cursor before its candidate buffer is ready.
                checkSelection(initializing);
                initializing = true;
                try {
                    if (closed) {
                        initialized = true;
                        return;
                    }

                    final float[] selected = useTopNatural ? topNatural(elements, fromIndex, toIndex, n) : N.top(elements, fromIndex, toIndex, n, comparator);
                    initialized = true;

                    if (!closed) {
                        aar = selected;
                        to = selected.length;
                    }
                } finally {
                    initializing = false;
                }
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    // Boxing-free equivalent of the PriorityQueue path that N.top takes for the primitive comparator and for
    // Comparator.naturalOrder(): the same siftUp / poll+offer heap transitions, so the element order is identical.
    // Comparators.naturalOrder() delegates to N.top, whose selection algorithms can emit a different order.
    private static float[] topNatural(final float[] a, final int fromIndex, final int toIndex, final int n) {
        if (n == 1) {
            float max = a[fromIndex];

            for (int i = fromIndex + 1; i < toIndex; i++) {
                if (Float.compare(a[i], max) > 0) {
                    max = a[i];
                }
            }

            return new float[] { max };
        }

        final float[] heap = new float[n];

        for (int i = 0; i < n; i++) {
            siftUp(heap, i, a[fromIndex + i]);
        }

        final int last = n - 1;
        float root = heap[0];

        for (int i = fromIndex + n; i < toIndex; i++) {
            final float v = a[i];

            if (Float.compare(v, root) > 0) {
                siftDown(heap, 0, last, heap[last]);
                siftUp(heap, last, v);
                root = heap[0];
            }
        }

        return heap;
    }

    private static void siftUp(final float[] heap, int k, final float key) {
        while (k > 0) {
            final int parent = (k - 1) >>> 1;
            final float e = heap[parent];

            if (Float.compare(key, e) >= 0) {
                break;
            }

            heap[k] = e;
            k = parent;
        }

        heap[k] = key;
    }

    private static void siftDown(final float[] heap, int k, final int n, final float key) {
        final int half = n >>> 1;

        while (k < half) {
            int child = (k << 1) + 1;
            float c = heap[child];
            final int right = child + 1;

            if (right < n && Float.compare(c, heap[right]) > 0) {
                c = heap[child = right];
            }

            if (Float.compare(key, c) <= 0) {
                break;
            }

            heap[k] = c;
            k = child;
        }

        heap[k] = key;
    }

    /**
     * Returns a stream that applies the given action to each element as elements are consumed
     * from the returned stream. This is an intermediate operation; the action is executed lazily.
     *
     * @param action a non-interfering action to perform on each element
     * @return a new {@code FloatStream} that invokes {@code action} on each element before passing it downstream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public FloatStream onEach(final FloatConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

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

                final float next = elements[cursor++];
                action.accept(next);
                return next;
            }

            @Override
            public float[] toArray() {
                final int len = toIndex - cursor;
                final float[] a = new float[len];
                int i = 0;

                while (cursor < toIndex) {
                    final float next = elements[cursor++];
                    action.accept(next);
                    a[i++] = next;
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Performs the given action on each element of this stream. This is a terminal operation.
     * Iterates the backing array from {@code fromIndex} (inclusive) to {@code toIndex} (exclusive)
     * and closes the stream when done.
     *
     * @param <E> the type of exception that the action may throw
     * @param action a non-interfering action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception of type {@code E}
     */
    @Override
    public <E extends Exception> void forEach(final Throwables.FloatConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                action.accept(elements[i]);
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an array containing all elements of this stream.
     * Copies the backing array range {@code [fromIndex, toIndex)} into a new array.
     *
     * @param closeStream if {@code true}, the stream is closed after the array is produced
     * @return a {@code float[]} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected float[] toArray(final boolean closeStream) throws IllegalStateException {
        assertNotClosed();

        try {
            return N.copyOfRange(elements, fromIndex, toIndex);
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
     * Collects all elements of this stream into a {@link FloatList}. This is a terminal operation.
     * Copies the backing array range {@code [fromIndex, toIndex)} into a new {@code FloatList} and closes the stream.
     *
     * @return a {@code FloatList} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public FloatList toFloatList() throws IllegalStateException {
        assertNotClosed();

        try {
            return FloatList.of(N.copyOfRange(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects all elements of this stream into a {@link List}. This is a terminal operation.
     * Boxes each {@code float} value into a {@link Float} and adds it to an {@code ArrayList}.
     * Closes the stream when done.
     *
     * @return a {@code List<Float>} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public List<Float> toList() throws IllegalStateException {
        assertNotClosed();

        try {
            final List<Float> result = new ArrayList<>(toIndex - fromIndex);

            for (int i = fromIndex; i < toIndex; i++) {
                result.add(elements[i]);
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
     * Collects all elements of this stream into a {@link Set}. This is a terminal operation.
     * Boxes each {@code float} value into a {@link Float} and adds it to a hash set; if the stream is sorted,
     * only the first element of each run of equal values is boxed and added.
     * Closes the stream when done.
     *
     * @return a {@code Set<Float>} containing the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Set<Float> toSet() throws IllegalStateException {
        assertNotClosed();

        try {
            final Set<Float> result = N.newHashSet(Math.min(toIndex - fromIndex, 1024));

            if (isSorted()) {
                // deep review 2026-11-30 G36: equal values of a sorted range are adjacent, so only the first of each run is
                // boxed and hashed, as IteratorFloatStream.toSet() and the integral Array*Stream.toSet() do. Float.compare
                // == 0 is Float.equals (-0.0f and 0.0f differ, every NaN is equal), and the skipped add() calls were
                // no-ops, so the set, its iteration order and the instances it keeps are unchanged.
                if (fromIndex < toIndex) {
                    float prev = elements[fromIndex];
                    result.add(prev);

                    for (int i = fromIndex + 1; i < toIndex; i++) {
                        final float val = elements[i];

                        if (Float.compare(val, prev) != 0) {
                            result.add(prev = val);
                        }
                    }
                }
            } else {
                for (int i = fromIndex; i < toIndex; i++) {
                    result.add(elements[i]);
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

    /**
     * Collects all elements of this stream into a collection created by the given supplier.
     * This is a terminal operation. Boxes each {@code float} value and adds it to the supplied collection.
     * Closes the stream when done.
     *
     * @param <C> the type of the resulting collection
     * @param supplier a function that produces a new empty collection
     * @return the collection supplied by {@code supplier} populated with all stream elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null} or returns a non-empty collection
     * @throws NullPointerException if {@code supplier} returns {@code null}
     */
    @Override
    public <C extends Collection<Float>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = InternalUtil.checkCollectionDestination(supplier.get());

            for (int i = fromIndex; i < toIndex; i++) {
                result.add(elements[i]);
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
     * Collects all elements of this stream into a {@link Multiset} using the default implementation.
     * This is a terminal operation. Boxes each {@code float} value and adds it to the multiset; if the stream is
     * sorted, each run of equal values is boxed once and added with its length.
     * Closes the stream when done.
     *
     * @return a {@code Multiset<Float>} containing all elements of this stream with their occurrence counts
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Multiset<Float> toMultiset() throws IllegalStateException {
        assertNotClosed();

        try {
            final Multiset<Float> result = N.newMultiset(N.min(64, (toIndex - fromIndex) / 2));

            if (isSorted()) {
                // deep review 2026-11-30 G36: one add(value, runLength) per run of equal values instead of one boxing and
                // one map lookup per element, as ArrayIntStream/ArrayLongStream/ArrayShortStream.toMultiset() do. Runs
                // are delimited like Float.equals (see toSet()), so the counts and the element order are unchanged.
                int i = fromIndex;

                while (i < toIndex) {
                    final float v = elements[i++];
                    int cnt = 1;

                    while (i < toIndex && Float.compare(elements[i], v) == 0) {
                        cnt++;
                        i++;
                    }

                    result.add(v, cnt);
                }
            } else {
                for (int i = fromIndex; i < toIndex; i++) {
                    result.add(elements[i]);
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

    /**
     * Collects the elements of this stream into a {@link Map} using the provided key and value mappers.
     * This is a terminal operation. When two elements map to the same key, the values are merged
     * using the provided {@code mergeFunction}. Closes the stream when done.
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @param <M> the type of the resulting map
     * @param <E> the type of exception the key mapper may throw
     * @param <E2> the type of exception the value mapper may throw
     * @param keyMapper a function to produce map keys from stream elements
     * @param valueMapper a function to produce map values from stream elements
     * @param mergeFunction a merge function to resolve key collisions
     * @param mapFactory a supplier providing a new empty map of the desired type
     * @return a map whose keys and values are derived from the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, or
     *         {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if the key mapper throws
     * @throws E2 if the value mapper throws
     */
    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.FloatFunction<? extends K, E> keyMapper,
            final Throwables.FloatFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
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

    /**
     * Groups the elements of this stream by a classifier key, collecting each group's values with
     * the specified downstream {@link Collector}. This is a terminal operation. Closes the stream when done.
     *
     * @param <K> the type of the grouping keys
     * @param <D> the type of the downstream reduction result
     * @param <M> the type of the resulting map
     * @param <E> the type of exception the key mapper may throw
     * @param keyMapper a function mapping each element to a grouping key; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream a {@code Collector} that reduces the elements of each group
     * @param mapFactory a supplier of a fresh map, either empty or containing only keys mapped to {@code null}.
     *        Each unseen key retains its {@code null} placeholder, which is passed to any non-identity finisher.
     * @return a map from keys to downstream-collected group results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream} or {@code mapFactory} is {@code null},
     *         or if {@code mapFactory} returns a map with a non-null value.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if the key mapper throws
     */
    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.FloatFunction<? extends K, E> keyMapper,
            final Collector<? super Float, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Float> downstreamAccumulator = (BiConsumer<Object, ? super Float>) downstream.accumulator();

            // Resolved before any element is accumulated (as r144 did), so a failing finisher() accessor fails early.
            final boolean identityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = identityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;
            K key = null;
            Object v = null;

            for (int i = fromIndex; i < toIndex; i++) {
                // deep review 2026-11-30 (round 12, D1): a null key is an ordinary key, as in Seq.groupTo.
                key = keyMapper.apply(elements[i]);

                if ((v = intermediate.get(key)) == null) {
                    v = downstreamSupplier.get();
                    intermediate.put(key, v);
                }

                downstreamAccumulator.accept(v, elements[i]);
            }

            // A non-identity collector whose finisher() returned null must fail when applied (NPE), not silently
            // return the raw containers: test the characteristic, not the finisher reference.
            if (!identityFinish) {
                final BiFunction<? super K, Object, Object> function = (k, v1) -> downstreamFinisher.apply(v1);

                Collectors.replaceAll(intermediate, function);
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
     * Returns an {@link OptionalFloat} describing the first element of this stream,
     * or an empty optional if the stream is empty. This is a terminal operation. Closes the stream.
     *
     * @return an {@code OptionalFloat} with the first element, or empty if the stream has no elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalFloat first() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalFloat.of(elements[fromIndex]) : OptionalFloat.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an {@link OptionalFloat} describing the last element of this stream,
     * or an empty optional if the stream is empty. This is a terminal operation. Closes the stream.
     *
     * @return an {@code OptionalFloat} with the last element, or empty if the stream has no elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalFloat last() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalFloat.of(elements[toIndex - 1]) : OptionalFloat.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an {@link OptionalFloat} describing the element at the given zero-based {@code position}
     * in this stream, or an empty optional if the position is beyond the end. This is a terminal operation.
     * Provides O(1) direct access using the backing array. Closes the stream.
     *
     * @param position the zero-based index of the desired element; must be non-negative
     * @return an {@code OptionalFloat} with the element at {@code position}, or empty if out of range
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code position} is negative.
     */
    @Override
    public OptionalFloat elementAt(final long position) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        try {
            if (position < toIndex - fromIndex) {
                return OptionalFloat.of(elements[fromIndex + (int) position]);
            } else {
                return OptionalFloat.empty();
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an {@link OptionalFloat} describing the only element of this stream,
     * or an empty optional if the stream is empty. Throws {@link TooManyElementsException}
     * if the stream contains more than one element. This is a terminal operation. Closes the stream.
     *
     * @return an {@code OptionalFloat} with the single element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws TooManyElementsException if the stream contains more than one element
     */
    @SuppressWarnings("DuplicateThrows")
    @Override
    public OptionalFloat onlyOne() throws IllegalStateException, TooManyElementsException {
        assertNotClosed();

        try {
            final int size = toIndex - fromIndex;

            if (size == 0) {
                return OptionalFloat.empty();
            } else if (size == 1) {
                return OptionalFloat.of(elements[fromIndex]);
            } else {
                throw new TooManyElementsException("There are at least two elements: " + Strings.concat(elements[fromIndex], ", ", elements[fromIndex + 1]));
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a reduction on the elements of this stream using the provided identity value
     * and an associative accumulation function, and returns the reduced value. Closes the stream.
     *
     * @param identity the identity value for the accumulating function
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public float reduce(final float identity, final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            float result = identity;

            for (int i = fromIndex; i < toIndex; i++) {
                result = accumulator.applyAsFloat(result, elements[i]);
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
     * Performs a reduction on the elements of this stream using an associative accumulation function,
     * and returns an {@link OptionalFloat} describing the reduced value, if any. Closes the stream.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return an {@code OptionalFloat} with the reduced value, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public OptionalFloat reduce(final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (fromIndex == toIndex) {
                return OptionalFloat.empty();
            }

            float result = elements[fromIndex];

            for (int i = fromIndex + 1; i < toIndex; i++) {
                result = accumulator.applyAsFloat(result, elements[i]);
            }

            return OptionalFloat.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a mutable reduction on the elements of this stream using a supplier, accumulator, and combiner.
     * This is a terminal operation. Closes the stream.
     *
     * <pre>{@code
     * FloatList list = FloatStream.of(1f, 2f, 3f).collect(FloatList::new, FloatList::add, FloatList::addAll);
     * }</pre>
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new mutable result container
     * @param accumulator a function that folds an element into a result container
     * @param combiner a function that combines two result containers (used in parallel reductions)
     * @return the mutable result container populated with all stream elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked once per container, also for an
     *         empty stream; the stream is closed).
     */
    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjFloatConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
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
     * Returns the minimum element of this stream, or an empty {@code OptionalFloat} if the stream is empty.
     * If the stream is sorted, the minimum is read in constant time (the first element, or NaN if the
     * sorted range ends in NaN, matching the NaN-propagating scan); otherwise the entire backing array
     * range is scanned. Closes the stream.
     *
     * @return an {@code OptionalFloat} containing the minimum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalFloat min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalFloat.empty();
            } else if (isSorted()) {
                // NaN sorts last, so the sorted shortcut must check the tail to keep propagating
                // NaN like the Math.min scan below (and like max(), whose last element IS the NaN).
                return OptionalFloat.of(Float.isNaN(elements[toIndex - 1]) ? elements[toIndex - 1] : elements[fromIndex]);
            }

            return OptionalFloat.of(N.min(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the maximum element of this stream, or an empty {@code OptionalFloat} if the stream is empty.
     * If the stream is sorted, the maximum is read directly from the last position in constant time;
     * otherwise the entire backing array range is scanned. Closes the stream.
     *
     * @return an {@code OptionalFloat} containing the maximum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalFloat max() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalFloat.empty();
            } else if (isSorted()) {
                return OptionalFloat.of(elements[toIndex - 1]);
            }

            return OptionalFloat.of(N.max(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the k-th largest element of this stream (1-based), or an empty {@code OptionalFloat}
     * if the stream contains fewer than {@code k} elements. Sorted streams use direct indexing in
     * constant time. Other streams delegate to {@link N#kthLargest(float[], int, int, int)}, which
     * selects the rank without modifying the backing array. Closes the stream.
     *
     * @param k the 1-based rank of the desired largest element (e.g. 1 = largest, 2 = second largest)
     * @return an {@code OptionalFloat} containing the k-th largest element, or empty if there are fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @Override
    public OptionalFloat kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        try {
            if (k > toIndex - fromIndex) {
                return OptionalFloat.empty();
            } else if (isSorted()) {
                return OptionalFloat.of(elements[toIndex - k]);
            }

            return OptionalFloat.of(N.kthLargest(elements, fromIndex, toIndex, k));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the sum of the elements of this stream as a {@code double}, accumulated with compensated (Kahan) summation.
     * This is a terminal operation. The elements are added in encounter order straight from the backing array range,
     * with the same algorithm and order as the iterator-based implementation in {@link AbstractFloatStream}.
     * Closes the stream.
     *
     * @return the sum of the elements of this stream, or {@code 0.0} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public double sum() throws IllegalStateException {
        assertNotClosed();

        try {
            // Owner decision 2026-11-28 (do not change): KahanSummation, the same algorithm as IteratorFloatStream and
            // ArrayDoubleStream, so array- and iterator-backed streams share one summation. Delegating to N.sumToDouble was
            // tried and rolled back together with ArrayDoubleStream (where N.sum's exact re-scan gives different results).
            return summation().sum();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the arithmetic mean of the elements of this stream, accumulated with compensated (Kahan) summation, or an
     * empty {@code OptionalDouble} if the stream is empty. This is a terminal operation. The elements are added in
     * encounter order straight from the backing array range, with the same algorithm and order as the iterator-based
     * implementation in {@link AbstractFloatStream}. Closes the stream.
     *
     * @return an {@code OptionalDouble} containing the average of the elements, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalDouble average() throws IllegalStateException {
        assertNotClosed();

        try {
            // Owner decision 2026-11-28 (do not change): KahanSummation, for the same array/iterator parity as sum().
            return summation().average();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Adds the elements of the backing array range, in encounter order, to a new {@link KahanSummation}.
     * Reading the array directly (instead of through {@code iteratorEx()}) avoids a virtual {@code hasNext()} and
     * {@code nextFloat()} call per element, which the JIT cannot inline once the shared iterator loop has seen
     * several iterator classes.
     *
     * @return the summation holding all elements of this stream
     */
    private KahanSummation summation() {
        final KahanSummation summation = new KahanSummation();

        for (int i = fromIndex; i < toIndex; i++) {
            summation.add(elements[i]);
        }

        return summation;
    }

    /**
     * Returns the number of elements in this stream. This is a terminal operation.
     * Computes the count in O(1) as {@code toIndex - fromIndex} without iterating the backing array.
     * Closes the stream.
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
     * Returns a {@code FloatSummaryStatistics} describing various aggregate values (count, sum, min, max, average)
     * of the elements in this stream. Closes the stream.
     *
     * @return a {@code FloatSummaryStatistics} for this stream's elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public FloatSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final FloatSummaryStatistics result = new FloatSummaryStatistics();

            for (int i = fromIndex; i < toIndex; i++) {
                result.accept(elements[i]);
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
     * Returns {@code true} if any element of this stream matches the provided predicate.
     * Short-circuits as soon as a match is found. Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return {@code true} if any element matches, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
     * Returns {@code true} if all elements of this stream match the provided predicate,
     * or if the stream is empty. Short-circuits as soon as a non-matching element is found.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return {@code true} if all elements match (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
     * Returns {@code true} if no elements of this stream match the provided predicate,
     * or if the stream is empty. Short-circuits as soon as a matching element is found.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return {@code true} if no elements match (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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

    /**
     * Returns the first element that matches the given predicate as an {@code OptionalFloat},
     * or empty if no element matches. Iterates the backing array from {@code fromIndex} forward.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return an {@code OptionalFloat} containing the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalFloat findFirst(final Throwables.FloatPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i])) {
                    return OptionalFloat.of(elements[i]);
                }
            }

            return OptionalFloat.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the last element that matches the given predicate as an {@code OptionalFloat},
     * or empty if no element matches. Iterates the backing array from {@code toIndex - 1} backward
     * and stops at the first match. Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return an {@code OptionalFloat} containing the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalFloat findLast(final Throwables.FloatPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = toIndex - 1; i >= fromIndex; i--) {
                if (predicate.test(elements[i])) {
                    return OptionalFloat.of(elements[i]);
                }
            }

            return OptionalFloat.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns a {@code DoubleStream} consisting of the elements of this stream, each widened to {@code double}.
     * Iterates the backing array from {@code fromIndex} to {@code toIndex}. The widening conversion preserves the
     * order of the elements, so the returned stream is sorted if this stream is.
     *
     * @return a new {@code DoubleStream} of the widened elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public DoubleStream asDoubleStream() throws IllegalStateException {
        assertNotClosed();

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

                return elements[cursor++];
            }

            @Override
            long remainingForCount() {
                return toIndex - cursor;
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor;
                cursor = toIndex;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // advance(n) is O(1) index arithmetic and runs no callbacks, so a downstream skip()/limit() may call it in bulk.
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= toIndex) {
                    return;
                }

                cursor = n < toIndex - cursor ? cursor + (int) n : toIndex;
            }

            // deep review 2026-12-04 G36 (as G23's ArrayIntStream widening conversions): the copy loop runs on locals and moves
            // the cursor once at the end (it wrote the cursor field per element), so the JIT can vectorize the widening copy.
            // This stage runs no callback, so nothing can observe the cursor during the loop.
            @Override
            public double[] toArray() {
                final float[] src = elements;
                final int from = cursor;
                final int len = toIndex - from;
                final double[] a = new double[len];

                for (int i = 0; i < len; i++) {
                    a[i] = src[from + i];
                }

                cursor = toIndex;
                return a;
            }

            @Override
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns a {@code Stream<Float>} consisting of the elements of this stream, each boxed to a {@code Float}.
     * Iterates the backing array from {@code fromIndex} to {@code toIndex}; the returned stream is sorted (by
     * {@code Float.compare}) if this stream is.
     *
     * @return a new {@code Stream<Float>} of the boxed elements
     * @throws IllegalStateException if the stream is already closed
     */
    // deep review 2026-11-30 G36 (as ArrayIntStream.boxed): array-specific boxed(). The inherited AbstractFloatStream.boxed()
    // hands iteratorEx() to the object stream as a plain Iterator<Float>, so boxed().toList() / toArray() went through the
    // generic adapter (ObjIteratorEx.of(Iterator)) and filled an unsized list element by element. The remaining size is
    // known here, so the bulk operations are presized. Same elements, order, sorted state, O(1) count()/advance() and
    // release of the array on exhaustion as before.
    @Override
    public Stream<Float> boxed() throws IllegalStateException {
        assertNotClosed();

        return newStream(new BoxedIterator(elements, fromIndex, toIndex), isSorted(), isSorted() ? FLOAT_COMPARATOR : null);
    }

    // Static, with its own array reference (not an anonymous class reading the stream's fields): like the array iterator
    // of iteratorEx(), an exhausted iterator then retains neither the backing array nor this stream.
    private static final class BoxedIterator extends ObjIteratorEx<Float> {
        private float[] arr;
        private int cursor;
        private final int endIndex;

        BoxedIterator(final float[] array, final int startIndex, final int endIndex) {
            arr = array;
            cursor = startIndex;
            this.endIndex = endIndex;
        }

        @Override
        public boolean hasNext() {
            if (cursor < endIndex) {
                return true;
            }

            arr = null;
            return false;
        }

        @Override
        public Float next() throws NoSuchElementException {
            if (cursor >= endIndex) {
                arr = null;
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return arr[cursor++];
        }

        @Override
        long remainingForCount() {
            return hasNext() ? endIndex - cursor : 0;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            // advance(n) is O(1) index arithmetic and runs no callbacks, so a downstream skip()/limit() may call it in bulk.
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n <= 0) {
                return;
            }

            cursor = n < endIndex - cursor ? cursor + (int) n : endIndex;

            if (cursor == endIndex) {
                arr = null;
            }
        }

        @Override
        public long count() {
            final long ret = endIndex - cursor;
            cursor = endIndex;
            arr = null;
            return ret;
        }

        @Override
        public <A> A[] toArray(final A[] a) {
            N.requireNonNull(a, cs.a);

            final int len = endIndex - cursor;
            final A[] result = arrayTarget(a, len);
            final Object[] out = result;
            final float[] src = arr;

            // Commit only after every store succeeds so the caller can retry with a wider array.
            for (int i = 0, j = cursor; i < len; i++, j++) {
                out[i] = src[j];
            }

            cursor = endIndex;
            arr = null;
            return nullTerminate(result, len);
        }

        @Override
        public List<Float> toList() {
            final int len = endIndex - cursor;

            if (len <= 0) {
                arr = null;
                return new ArrayList<>(0);
            }

            final List<Float> result = new ArrayList<>(len);
            final float[] src = arr;

            for (int i = cursor; i < endIndex; i++) {
                result.add(src[i]);
            }

            cursor = endIndex;
            arr = null;
            return result;
        }
    }

    /**
     * Returns a {@code FloatIteratorEx} over the elements in this stream's backing array range.
     * This is an internal method used by stream infrastructure.
     *
     * @return a {@code FloatIteratorEx} covering [{@code fromIndex}, {@code toIndex}) of the backing array
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    FloatIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return FloatIteratorEx.of(elements, fromIndex, toIndex);
    }

    /**
     * Returns this stream if it is non-empty, or a new stream that lazily invokes the given supplier
     * on first consumption if this stream is empty. The supplier is invoked at most once; a {@code null}
     * supplier result is treated as an empty stream. Any supplied stream is closed when the returned stream is closed.
     *
     * @param supplier a supplier of a substitute {@code FloatStream} to use when this stream is empty
     * @return this stream if non-empty, or a lazy fallback stream otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    @Override
    public FloatStream appendIfEmpty(final Supplier<? extends FloatStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        return fromIndex == toIndex ? withFallback(null, supplier) : this;
    }

    /**
     * Returns this stream if non-empty; otherwise returns a lazy empty stream that runs {@code action}
     * at most once when first consumed (via {@code hasNext()}, {@code nextFloat()}, or positive {@code advance(long)}).
     *
     * @param action a {@code Runnable} to execute if the stream is empty
     * @return this stream if non-empty, or an empty stream that invokes {@code action} once when iterated
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public FloatStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return fromIndex == toIndex ? withEmptyAction(null, action) : this;
    }

    /**
     * Returns a {@code Tuple3} of the backing array, {@code fromIndex}, and {@code toIndex}
     * for use by intermediate operations that can work directly on the underlying array.
     * The array is the backing array itself, not a copy, so callers must not modify it.
     * This is an internal optimization method.
     *
     * @return a {@code Tuple3} containing the backing {@code float[]}, the inclusive start index, and the exclusive end index
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected Tuple3<float[], Integer, Integer> arrayForIntermediateOp() throws IllegalStateException {
        assertNotClosed();

        return Tuple.of(elements, fromIndex, toIndex);
    }

    /**
     * Returns a new {@link ParallelArrayFloatStream} that processes this stream's backing array
     * range in parallel using the specified configuration.
     *
     * @param maxThreadNum the maximum number of threads to use
     * @param splitStrategy the strategy for splitting the work among threads
     * @param asyncExecutor the executor for asynchronous parallel tasks
     * @param cancelUncompletedThreads whether a short-circuiting terminal operation should try to cancel the workers that are
     *        still running
     * @return a parallel {@code FloatStream} backed by the same array range
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected FloatStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelArrayFloatStream(elements, fromIndex, toIndex, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    /**
     * Returns an infinite stream that cycles through the elements of this stream repeatedly.
     * If this stream is empty, this stream itself is returned.
     *
     * <pre>{@code
     * FloatStream.of(1.0f, 2.0f, 3.0f).cycled().limit(7).toArray();   // returns [1.0f, 2.0f, 3.0f, 1.0f, 2.0f, 3.0f, 1.0f]
     * }</pre>
     *
     * @return an infinite {@code FloatStream} cycling through the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public FloatStream cycled() throws IllegalStateException {
        assertNotClosed();

        if (fromIndex == toIndex) {
            return limit(0);
        }

        final class InfiniteCycle extends FloatIteratorEx implements UnboundedCycle {
            private final int len = toIndex - fromIndex;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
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

                cursor = fromIndex + (int) (((cursor - fromIndex) + (n % len)) % len);
            }

            @Override
            public void advanceWide(final BigInteger count) {
                advance(count.mod(BigInteger.valueOf(toIndex - fromIndex)).longValue());
            }
        }

        return newStream(new InfiniteCycle(), toIndex - fromIndex <= 1);
    }

    /**
     * Returns a stream that cycles through the elements of this stream exactly {@code rounds} times.
     * If {@code rounds} is 0, returns an empty stream; if {@code rounds} is 1 or this stream is empty,
     * this stream itself is returned.
     *
     * <pre>{@code
     * FloatStream.of(1.0f, 2.0f).cycled(3).toArray();   // returns [1.0f, 2.0f, 1.0f, 2.0f, 1.0f, 2.0f]
     * }</pre>
     *
     * @param rounds the number of times to cycle through the elements; must be &gt;= 0
     * @return a {@code FloatStream} that repeats the elements of this stream {@code rounds} times
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code rounds} is negative.
     */
    @Override
    public FloatStream cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(rounds, cs.rounds);

        if (rounds == 0 || fromIndex == toIndex) {
            return limit(0);
        } else if (rounds == 1) {
            return skip(0);
        }

        return newStream(new ArrayCycleIterator(elements, fromIndex, toIndex, rounds), toIndex - fromIndex <= 1);
    }

    // concat(Collections.nCopies(...)) traverses the same live array with identical cursor semantics.
    static final class ArrayCycleIterator extends FloatIteratorEx implements PartialCycle {
        private final ArrayCycle<float[]> cycle;

        ArrayCycleIterator(final float[] elements, final int fromIndex, final int toIndex, final long rounds) {
            cycle = new ArrayCycle<>(elements, fromIndex, toIndex, rounds);
        }

        @Override
        public boolean hasNext() {
            return cycle.values != null;
        }

        @Override
        public float nextFloat() throws NoSuchElementException {
            final float[] values = cycle.values;
            final int index = cycle.nextIndex();
            return values[index];
        }

        @Override
        long remainingForCount() {
            return cycle.remaining();
        }

        @Override
        public BigInteger wideRemainingForCount() {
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
        long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            return cycle.count(skipped, cap, prefix);
        }

        @Override
        public long count() {
            return cycle.count(0, Long.MAX_VALUE, false);
        }

        @Override
        public float[] toArray() {
            if (!hasNext()) {
                return N.EMPTY_FLOAT_ARRAY;
            }

            final float[] result = new float[cycle.arraySize()];
            cycle.copyTo(result, result.length);
            return result;
        }

        @Override
        public FloatList toList() {
            return hasNext() ? FloatList.of(toArray()) : new FloatList();
        }
    }

    /**
     * Returns {@code true} if this stream contains no elements (i.e. {@code fromIndex >= toIndex}).
     *
     * @return {@code true} if the stream is empty, {@code false} otherwise
     */
    @Override
    protected boolean isEmpty() {
        return fromIndex >= toIndex;
    }
}
