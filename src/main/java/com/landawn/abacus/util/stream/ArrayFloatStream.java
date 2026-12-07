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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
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
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.FloatSummaryStatistics;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.KahanSummation;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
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
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new FloatIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private float next;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    while (cursor < toIndex) {
                        final float candidate = elements[cursor++];

                        if (predicate.test(candidate)) {
                            next = candidate;
                            hasNext = true;
                            break;
                        }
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

                return next;
            }

            // deep review 2026-11-30 G36 (as ArrayDoubleStream.filter): bulk count()/toArray()/toList() scan the backing
            // array in a loop of their own. The inherited loops call hasNext()/nextFloat() through FloatIterator's shared
            // (megamorphic) call sites, which costs two virtual calls per element. Same elements, same predicate calls in
            // the same order, and the same cursor position if the predicate throws.
            @Override
            public long count() {
                long ret = 0;

                if (hasNext) {
                    hasNext = false;
                    ret = 1;
                }

                while (cursor < toIndex) {
                    if (predicate.test(elements[cursor++])) {
                        ret++;
                    }
                }

                return ret;
            }

            @Override
            public float[] toArray() {
                // (toIndex - cursor) + (hasNext ? 1 : 0) is the largest possible result, so the buffer never grows past it.
                final int maxLen = toIndex - cursor + (hasNext ? 1 : 0);
                float[] a = maxLen == 0 ? N.EMPTY_FLOAT_ARRAY : new float[Math.min(maxLen, 16)];
                int len = 0;

                if (hasNext) {
                    hasNext = false;
                    a[len++] = next;
                }

                while (cursor < toIndex) {
                    final float candidate = elements[cursor++];

                    if (predicate.test(candidate)) {
                        if (len == a.length) {
                            a = N.copyOf(a, (int) Math.min(maxLen, (long) len << 1));
                        }

                        a[len++] = candidate;
                    }
                }

                return len == a.length ? a : N.copyOfRange(a, 0, len);
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }
        }, isSorted());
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
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new FloatIteratorEx() { //NOSONAR
            private boolean hasMore = true;
            private boolean hasNext = false;
            private float next;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                if (!hasNext && hasMore && cursor < toIndex) {
                    final float candidate = elements[cursor++];

                    if (predicate.test(candidate)) {
                        next = candidate;
                        hasNext = true;
                    } else {
                        hasMore = false;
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

                return next;
            }

            // deep review 2026-11-30 G36: bulk count()/toArray()/toList() with a loop of their own, as in filter(..) above.
            @Override
            public long count() {
                long ret = 0;

                if (hasNext) {
                    hasNext = false;
                    ret = 1;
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

            @Override
            public float[] toArray() {
                final int maxLen = (hasMore ? toIndex - cursor : 0) + (hasNext ? 1 : 0);
                float[] a = maxLen == 0 ? N.EMPTY_FLOAT_ARRAY : new float[Math.min(maxLen, 16)];
                int len = 0;

                if (hasNext) {
                    hasNext = false;
                    a[len++] = next;
                }

                while (hasMore && cursor < toIndex) {
                    final float candidate = elements[cursor++];

                    if (predicate.test(candidate)) {
                        if (len == a.length) {
                            a = N.copyOf(a, (int) Math.min(maxLen, (long) len << 1));
                        }

                        a[len++] = candidate;
                    } else {
                        hasMore = false;
                    }
                }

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

        return newStream(new FloatIteratorEx() { //NOSONAR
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
        }, isSorted());
    }

    /**
     * Returns a stream consisting of every {@code step}-th element from this stream,
     * starting from the first element.
     *
     * <pre>{@code
     * // FloatStream.of(1.0f, 2.0f, 3.0f, 4.0f, 5.0f).step(2) => 1.0f, 3.0f, 5.0f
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
            public long count() {
                final long ret = (toIndex - cursor) % stepToUse == 0 ? (toIndex - cursor) / stepToUse : ((toIndex - cursor) / stepToUse) + 1;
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
                final int rem = toIndex - from;
                final int len = rem % stepToUse == 0 ? rem / stepToUse : rem / stepToUse + 1;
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
            public <A> A[] toArray(A[] a) {
                N.requireNonNull(a, cs.a);

                final int len = toIndex - cursor;
                final A[] out = a.length >= len ? a : (A[]) N.newArray(a.getClass().getComponentType(), len);
                int i = 0;

                while (cursor < toIndex) {
                    out[i++] = (A) mapper.apply(elements[cursor++]);
                }

                if (i == len) {
                    if (out.length > len) {
                        out[len] = null;
                    }

                    return out;
                } else if (a.length >= i) {
                    if (out != a) {
                        N.copy(out, 0, a, 0, i);
                    }

                    if (a.length > i) {
                        a[i] = null;
                    }

                    return a;
                } else {
                    return N.copyOfRange(out, 0, i);
                }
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

        final FloatIteratorEx iter = new FloatIteratorEx() {
            private int cursor = fromIndex;
            private FloatIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G30: set by closeResource() so an iterator obtained before close() stops instead of
            // emitting the rest of the current (already closed) mapped stream, as flatMapArray/flatmap do. A plain field
            // (no per-element volatile read): a close() from another thread is seen on a best-effort basis, and cur stays
            // producer-owned (only hasNext() clears it), as SequentialMappedStreamHolder requires. Only hasNext() reads it:
            // an element that hasNext() already reported before close() is still returned by nextFloat()
            // (pinned by StreamFlatMapCleanupReview20261009Test).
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

                        // deep review 2026-11-30 (round 8, F-2): as ArrayStream.flatMap (round 5, S-1) and Seq.flatMap. This stream itself
                        // would be closed by its own flatMap stage after the first mapped round (opening it again for the next element then
                        // failed as "already terminated"), and the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked once per mapped stream,
                        // before it is adopted: this stage must not close the stream it is part of.
                        if (s == ArrayFloatStream.this || (s instanceof final IteratorFloatStream mapped && mapped.elements == this)) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        if (s == null) {
                            hasMappedStream = false;
                            cur = null;
                        } else {
                            hasMappedStream = true;

                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) {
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
            public void closeResource() throws IllegalStateException {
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

        // Review 2026-11-27 (I4d, as IteratorFloatStream.flatmap): closed flag + closeResource(), so an iterator obtained before
        // close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final FloatIteratorEx iter = new FloatIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private Iterator<Float> cur = null;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                Iterator<Float> it = cur;

                while (it == null || !it.hasNext()) {
                    // An exhausted iterator can retain the entire mapped collection.
                    cur = null;

                    if (closed || cursor >= toIndex) {
                        return false;
                    }

                    final Collection<Float> c = mapper.apply(elements[cursor++]);

                    if (closed) { // the mapper closed this stream
                        cur = null;
                        return false;
                    }

                    it = N.isEmpty(c) ? null : c.iterator();
                    cur = it;
                }

                if (closed) {
                    cur = null;
                    return false;
                }

                return true;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (closed) {
                    cur = null;
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                Iterator<Float> it = cur;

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

                final Float v = it.next();
                return v == null ? 0f : v;
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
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
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                while (idx >= len && !closed) {
                    cur = null;

                    if (cursor < toIndex) {
                        final float[] a = mapper.apply(elements[cursor++]);
                        cur = a;
                        len = N.len(a);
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

        final IntIteratorEx iter = new IntIteratorEx() {
            private int cursor = fromIndex;
            private IntIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G30: stops this iterator after close(), as in flatMap(FloatFunction) above.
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

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked as in flatMap above; a mapped
                        // stream of another type cannot be the upstream.
                        if (s instanceof final IteratorIntStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        if (s == null) {
                            hasMappedStream = false;
                            cur = null;
                        } else {
                            hasMappedStream = true;

                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) {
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

        final LongIteratorEx iter = new LongIteratorEx() {
            private int cursor = fromIndex;
            private LongIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G30: stops this iterator after close(), as in flatMap(FloatFunction) above.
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

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked as in flatMap above; a mapped
                        // stream of another type cannot be the upstream.
                        if (s instanceof final IteratorLongStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        if (s == null) {
                            hasMappedStream = false;
                            cur = null;
                        } else {
                            hasMappedStream = true;

                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) {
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

        final DoubleIteratorEx iter = new DoubleIteratorEx() {
            private int cursor = fromIndex;
            private DoubleIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G30: stops this iterator after close(), as in flatMap(FloatFunction) above.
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

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked as in flatMap above; a mapped
                        // stream of another type cannot be the upstream.
                        if (s instanceof final IteratorDoubleStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        if (s == null) {
                            hasMappedStream = false;
                            cur = null;
                        } else {
                            hasMappedStream = true;

                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) {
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

        final ObjIteratorEx<T> iter = new SequentialFlatMapObjIterator<>() {
            private int cursor = fromIndex;
            private Iterator<? extends T> cur = null;
            private boolean hasMappedStream;

            @Override
            public boolean hasNext() {
                // deep review 2026-11-27 G30: stop after close() instead of emitting the rest of the current (already closed)
                // mapped stream, as flatmapToObj/flatMapArrayToObj do. closeResource() is final in SequentialFlatMapObjIterator,
                // so its own closed flag is read here; cur stays producer-owned (only this method clears it).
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
                        final Stream<? extends T> s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked as in flatMap above; a mapped
                        // stream of another type cannot be the upstream.
                        if (s instanceof final IteratorStream<?> mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        if (s == null) {
                            hasMappedStream = false;
                            cur = null;
                        } else {
                            hasMappedStream = true;

                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) {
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
            public T next() throws NoSuchElementException {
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

        // Review 2026-11-27 (I4d, as IteratorFloatStream.flatmapToObj): closed flag + closeResource(), so an iterator obtained before
        // close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private int cursor = fromIndex;
            private Iterator<? extends T> cur = null;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                Iterator<? extends T> it = cur;

                while (it == null || !it.hasNext()) {
                    // An exhausted iterator can retain the entire mapped collection.
                    cur = null;

                    if (closed || cursor >= toIndex) {
                        return false;
                    }

                    final Collection<? extends T> c = mapper.apply(elements[cursor++]);

                    if (closed) { // the mapper closed this stream
                        cur = null;
                        return false;
                    }

                    it = N.isEmpty(c) ? null : c.iterator();
                    cur = it;
                }

                if (closed) {
                    cur = null;
                    return false;
                }

                return true;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (closed) {
                    cur = null;
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                Iterator<? extends T> it = cur;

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
     * If {@code n} is at least the element count, the full range is returned; if the stream is sorted and the comparator
     * matches the stream's default natural comparator (e.g. {@code Comparators.naturalOrder()} or the primitive float comparator),
     * an O(1) tail-range restriction is applied.
     * Otherwise, the top elements are selected from the backing array range (with a bounded heap, or for
     * {@code Comparators.naturalOrder()} and {@code n > 64} by selecting on a copy); the backing array is not modified.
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

                final long remaining = to - cursor;
                cursor = n >= remaining ? to : (int) (cursor + Math.min(n, Integer.MAX_VALUE - cursor));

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
                if (!initialized) {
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
                }
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    // Boxing-free equivalent of the PriorityQueue path that N.top takes for the primitive comparator and for
    // Comparator.naturalOrder(): the same siftUp / poll+offer heap transitions, so the element order is identical.
    // Not used for Comparators.naturalOrder() (NATURAL_COMPARATOR): N.top has a dedicated path for that comparator
    // (selection in place for n > 64) whose element order differs, and top() keeps that order.
    private static float[] topNatural(final float[] a, final int fromIndex, final int toIndex, final int n) {
        final float[] heap = new float[n];

        for (int i = 0; i < n; i++) {
            siftUp(heap, i, a[fromIndex + i]);
        }

        final int last = n - 1;

        for (int i = fromIndex + n; i < toIndex; i++) {
            final float v = a[i];

            if (Float.compare(v, heap[0]) > 0) {
                if (last > 0) {
                    siftDown(heap, 0, last, heap[last]);
                }

                siftUp(heap, last, v);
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
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public <C extends Collection<Float>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = N.requireNonNull(supplier.get(), "supplier returned null");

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
     * Collects all elements of this stream into a {@link Multiset} created by the given supplier.
     * This is a terminal operation. Boxes each {@code float} value and adds it to the supplied multiset.
     * Closes the stream when done.
     *
     * @param supplier a function that produces a new empty {@code Multiset<Float>}
     * @return the multiset supplied by {@code supplier} populated with all stream elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public Multiset<Float> toMultiset(final Supplier<? extends Multiset<Float>> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final Multiset<Float> result = N.requireNonNull(supplier.get(), "supplier returned null");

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
     * @param mapFactory a supplier providing a new empty map of the desired type
     * @return a map from keys to downstream-collected group results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream} or {@code mapFactory} is {@code null}.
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
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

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
     * if the stream contains fewer than {@code k} elements. If the stream is sorted, the result is
     * retrieved via index arithmetic in constant time; otherwise the selection is delegated to
     * {@code N.kthLargest}, which scans for the extreme value when {@code k} is 1 or the range length, keeps a
     * bounded heap when {@code k} (or its mirror) is small, and selects on a copy of the range otherwise.
     * Closes the stream.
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

                final long remaining = toIndex - cursor;
                cursor = n < remaining ? (int) (cursor + Math.min(n, Integer.MAX_VALUE - cursor)) : toIndex;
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
        boolean supportsFailureAtomicAdvance() {
            // advance(n) is O(1) index arithmetic and runs no callbacks, so a downstream skip()/limit() may call it in bulk.
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n <= 0 || cursor >= endIndex) {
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

            if (len <= 0) {
                arr = null;

                if (a.length > 0) {
                    a[0] = null;
                }

                return a;
            }

            final A[] out = a.length >= len ? a : (A[]) N.newArray(a.getClass().getComponentType(), len);
            final float[] src = arr;

            // An array that cannot hold Float fails on the first store (ArrayStoreException), as Collection.toArray(T[]) does.
            for (int i = 0, j = cursor; i < len; i++, j++) {
                out[i] = (A) (Float) src[j];
            }

            if (out.length > len) {
                out[len] = null;
            }

            cursor = endIndex;
            arr = null;
            return out;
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

        if (fromIndex == toIndex) {
            final MappedStreamHolder holder = new MappedStreamHolder();

            final FloatIteratorEx appendIter = new FloatIteratorEx() { //NOSONAR
                private FloatIteratorEx iter;
                private Throwable initFailure;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis. Only init() asks the holder, which guards adopting the supplied stream.
                private boolean closed = false;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        iter = FloatIteratorEx.empty();
                        return false;
                    }

                    if (iter == null) {
                        init();
                    }

                    return !closed && iter.hasNext();
                }

                @Override
                public float nextFloat() throws NoSuchElementException {
                    if (closed) {
                        iter = FloatIteratorEx.empty();
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    if (iter == null) {
                        init();
                    }

                    if (closed) {
                        iter = FloatIteratorEx.empty();
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    return iter.nextFloat();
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

                // deep review 2026-12-04 G36 (sibling of G28's ArrayLongStream fix): as IteratorFloatStream.appendIfEmpty
                // (round 8, T-2): the supplied stream's own skip - its resumable skip, or its own advance(n) as before if it
                // has one and no resumable one (see ObjIteratorEx.skipKind). Without it this class counted as
                // SKIP_BY_OWN_ADVANCE, so a step(n) whose gap failed inside a supplied stream that is not failure-atomic (a
                // map, say) dropped the rest of the gap, and every later element came from a shifted stride, unlike the
                // iterator-backed appendIfEmpty and the supplied stream on its own. iterKind: 0 until looked up; iter does
                // not change once it is set (but to the empty iterator after a close, which is checked first).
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

                    final FloatIteratorEx it = iter;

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
                        iter = FloatIteratorEx.empty();
                        return 0;
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? 0 : iter.count();
                }

                @Override
                public float[] toArray() {
                    if (closed) {
                        iter = FloatIteratorEx.empty();
                        return N.EMPTY_FLOAT_ARRAY;
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? N.EMPTY_FLOAT_ARRAY : iter.toArray();
                }

                @Override
                public FloatList toList() {
                    if (closed) {
                        iter = FloatIteratorEx.empty();
                        return new FloatList();
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? new FloatList() : iter.toList();
                }

                private void init() {
                    if (iter == null) {
                        if (initFailure != null) {
                            throw rethrowCachedFailure(initFailure);
                        }

                        if (holder.isClosed()) {
                            iter = FloatIteratorEx.empty();
                            return;
                        }

                        // Pre-assign so a supplier that re-enters this iterator sees it empty; the supplier is invoked at most once.
                        iter = FloatIteratorEx.empty();
                        @SuppressWarnings("resource")
                        FloatStream s = null;
                        final FloatIteratorEx suppliedIter;
                        try {
                            s = supplier.get();

                            if (s == null || holder.isClosed()) {
                                suppliedIter = FloatIteratorEx.empty(); // a null result appends nothing, like defer
                            } else {
                                suppliedIter = s.iteratorEx();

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

            // Review 2026-11-27 (I4d, as IteratorFloatStream.appendIfEmpty): an iterator obtained before close() stops after
            // close(); child first: the supplied stream is closed before the upstream onClose handlers.
            return newStream(appendIter, false, mergeCloseHandlers(() -> {
                appendIter.closeResource();
                holder.close();
            }, closeHandlers(), true));
        } else {
            return this;
        }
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

        if (fromIndex == toIndex) {
            final FloatIteratorEx iter = new FloatIteratorEx() { //NOSONAR
                private boolean executed = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;

                private void runAction() {
                    // As in r156 and Iterator*Stream.ifEmpty: executed is set first, so a failing action is reported once and
                    // later calls see the empty stream as exhausted instead of rethrowing (review 2026-11-27).
                    if (!executed && !closed) {
                        executed = true;
                        action.run();
                    }
                }

                @Override
                public boolean hasNext() {
                    if (closed) {
                        return false;
                    }

                    runAction();
                    return false;
                }

                @Override
                public float nextFloat() throws NoSuchElementException {
                    if (!closed) {
                        runAction();
                    }

                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                @Override
                public void advance(final long n) {
                    if (n <= 0 || closed) {
                        return;
                    }

                    runAction();
                }

                @Override
                public void closeResource() {
                    closed = true;
                }
            };

            return newStream(iter, true, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
        } else {
            return this;
        }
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
     * // FloatStream.of(1.0f, 2.0f, 3.0f).cycled().limit(7) => 1.0f, 2.0f, 3.0f, 1.0f, 2.0f, 3.0f, 1.0f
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

        return newStream(new FloatIteratorEx() { //NOSONAR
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
        }, toIndex - fromIndex <= 1);
    }

    /**
     * Returns a stream that cycles through the elements of this stream exactly {@code rounds} times.
     * If {@code rounds} is 0, returns an empty stream; if {@code rounds} is 1 or this stream is empty,
     * this stream itself is returned.
     *
     * <pre>{@code
     * // FloatStream.of(1.0f, 2.0f).cycled(3) => 1.0f, 2.0f, 1.0f, 2.0f, 1.0f, 2.0f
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

        return newStream(new FloatIteratorEx() { //NOSONAR
            private final int len = toIndex - fromIndex;
            private int cursor = fromIndex;
            private long roundsCompleted = 0;

            @Override
            public boolean hasNext() {
                return roundsCompleted < rounds && (cursor < toIndex || rounds - roundsCompleted > 1);
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (cursor >= toIndex) {
                    cursor = fromIndex;
                    roundsCompleted++;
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

                final int remInRound = toIndex - cursor;

                if (n < remInRound) {
                    cursor += (int) n;
                    return;
                }

                final long afterCurrentRound = n - remInRound;
                final long remainingFullRounds = rounds - roundsCompleted - 1;
                final long fullRoundsSkipped = afterCurrentRound / len;

                if (fullRoundsSkipped >= remainingFullRounds) {
                    roundsCompleted = rounds;
                    cursor = toIndex;
                } else {
                    roundsCompleted += 1 + fullRoundsSkipped;
                    cursor = fromIndex + (int) (afterCurrentRound % len);
                }
            }

            @Override
            public long count() {
                if (!hasNext()) {
                    return 0L;
                }

                final long remInRound = toIndex - cursor;
                final long remainingFullRounds = rounds - roundsCompleted - 1;
                // Compute before consuming, so an overflow leaves the iterator untouched.
                final long total = Numbers.addExact(remInRound, Numbers.multiplyExact(remainingFullRounds, len));
                roundsCompleted = rounds;
                cursor = toIndex;
                return total;
            }

            @Override
            public float[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final int remInCurRound = toIndex - cursor;
                final long fullRoundsRemaining = rounds - roundsCompleted - 1;
                final long totalLong;

                // deep review 2026-11-27 (owner decision): the size is checked before allocating, so an over-limit result
                // throws the IllegalStateException of repeat(..)/range(..).toArray() (was OutOfMemoryError).
                try {
                    totalLong = Numbers.addExact(remInCurRound, Numbers.multiplyExact(fullRoundsRemaining, len));
                } catch (final ArithmeticException e) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE", e);
                }

                if (totalLong > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + totalLong);
                }

                final int total = (int) totalLong;
                final float[] result = new float[total];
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

                roundsCompleted = rounds;
                cursor = toIndex;
                return result;
            }

            @Override
            public FloatList toList() {
                if (!hasNext()) {
                    return new FloatList();
                }

                return FloatList.of(toArray());
            }
        }, toIndex - fromIndex <= 1);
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
