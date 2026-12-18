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
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.LongBinaryOperator;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import java.util.function.LongToDoubleFunction;
import java.util.function.LongToIntFunction;
import java.util.function.LongUnaryOperator;
import java.util.function.ObjLongConsumer;
import java.util.function.Supplier;
import java.util.stream.Collector;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.function.LongToFloatFunction;

/**
 * An array-backed implementation of LongStream that provides efficient sequential access to a long array
 * or a portion of it. This implementation is optimized for working with primitive long arrays and offers
 * high performance for operations on contiguous long sequences.
 *
 * <p>Key features:
 * <ul>
 * <li>Zero-copy operations when possible, working directly on the underlying array</li>
 * <li>Support for partial array ranges via fromIndex and toIndex</li>
 * <li>Optimized implementations of filter, map, flatMap, and terminal operations</li>
 * <li>Efficient sorted stream handling with specialized algorithms</li>
 * <li>Type conversion support to other primitive stream types</li>
 * </ul>
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public LongStream factory methods rather than instantiating this class directly.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * long[] data = {1L, 2L, 3L, 4L, 5L};
 * LongStream stream = LongStream.of(data);
 * long max = stream.max().orElse(0L);
 *
 * // Filtering and mapping
 * LongStream evenDoubled = LongStream.of(data)
 *     .filter(n -> n % 2 == 0)
 *     .map(n -> n * 2);
 *
 * // Statistical operations
 * LongStream stats = LongStream.of(data);
 * LongSummaryStatistics summary = stats.summaryStatistics();
 * System.out.println("Average: " + summary.getAverage());
 * }</pre>
 *
 * @see LongStream
 */
class ArrayLongStream extends AbstractLongStream {

    /** The backing array. It is used directly, not copied, so callers must not mutate it afterwards. */
    final long[] elements;

    /** Index of the first element of this stream within {@link #elements}, inclusive. */
    final int fromIndex;

    /** Index one past the last element of this stream within {@link #elements}, exclusive. */
    final int toIndex;

    /**
     * Constructs an ArrayLongStream from the entire long array.
     * This constructor creates a stream that processes all elements in the provided array
     * from index 0 to the end of the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] data = {1L, 2L, 3L, 4L, 5L};
     * LongStream stream = new ArrayLongStream(data);
     * }</pre>
     *
     * @param values the long array to stream over
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayLongStream(final long[] values) throws NullPointerException {
        this(values, 0, values.length);
    }

    /**
     * Constructs an ArrayLongStream from the entire long array with close handlers.
     * The close handlers will be executed when the stream is closed, allowing for
     * resource cleanup or other post-processing operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] data = {1L, 2L, 3L, 4L, 5L};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * LongStream stream = new ArrayLongStream(data, handlers);
     * }</pre>
     *
     * @param values the long array to stream over
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayLongStream(final long[] values, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an ArrayLongStream from the entire long array with sorting state and close handlers.
     * The sorted flag indicates whether the array is already in sorted order, which can be used
     * to optimize certain stream operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] sortedData = {1L, 2L, 3L, 4L, 5L};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * LongStream stream = new ArrayLongStream(sortedData, true, handlers);
     * }</pre>
     *
     * @param values the long array to stream over
     * @param sorted whether the array elements are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayLongStream(final long[] values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        super(sorted, closeHandlers);

        if (values == null) {
            final NullPointerException e = new NullPointerException();
            closeAfterFailure(e);
            throw e;
        }

        elements = values.length == 0 ? N.EMPTY_LONG_ARRAY : values;
        fromIndex = 0;
        toIndex = values.length;
    }

    /**
     * Constructs an ArrayLongStream from a range within the long array.
     * This allows streaming over a subset of the array elements, from the specified
     * start index (inclusive) to the end index (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] data = {1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L};
     * // Stream over elements from index 2 to 5 (exclusive): {3L, 4L, 5L}
     * LongStream stream = new ArrayLongStream(data, 2, 5);
     * }</pre>
     *
     * @param values the long array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayLongStream(final long[] values, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, null);
    }

    /**
     * Constructs an ArrayLongStream from a range within the long array with close handlers.
     * Combines range specification with close handler support for resource management.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] data = {1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over elements from index 2 to 5 with close handlers
     * LongStream stream = new ArrayLongStream(data, 2, 5, handlers);
     * }</pre>
     *
     * @param values the long array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayLongStream(final long[] values, final int fromIndex, final int toIndex, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, false, closeHandlers);
    }

    /**
     * Constructs an ArrayLongStream from a range within the long array with all configuration options.
     * It provides full control over the stream configuration including range, sorting state, and close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] sortedData = {1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over sorted elements from index 2 to 6 with close handlers
     * LongStream stream = new ArrayLongStream(sortedData, 2, 6, true, handlers);
     * }</pre>
     *
     * @param values the long array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param sorted whether the array elements in the range are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayLongStream(final long[] values, final int fromIndex, final int toIndex, final boolean sorted, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        super(sorted, closeHandlers);

        checkFromToIndex(fromIndex, toIndex, N.len(values));

        if (values == null || fromIndex == toIndex) {
            elements = N.EMPTY_LONG_ARRAY;
            this.fromIndex = 0;
            this.toIndex = 0;
        } else {
            elements = values;
            this.fromIndex = fromIndex;
            this.toIndex = toIndex;
        }
    }

    @Override
    public LongStream filter(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, false);
    }

    @Override
    public LongStream takeWhile(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, true);
    }

    private LongStream filterByPredicate(final LongPredicate predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new LongIteratorEx() { //NOSONAR
            private byte state;
            private long next;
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
                        final long candidate = elements[cursor++];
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
                    final long candidate = elements[cursor++];
                    if (predicate.test(candidate)) {
                        next = candidate;
                        return true;
                    }
                }

                return false;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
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
            public long[] toArray() {
                if (state == EXHAUSTED) {
                    return N.EMPTY_LONG_ARRAY;
                }
                checkSelection(state == SELECTING);
                final int maxLen = toIndex - cursor + (state == BUFFERED ? 1 : 0);
                long[] a = maxLen == 0 ? N.EMPTY_LONG_ARRAY : new long[Math.min(maxLen, 16)];
                int len = 0;
                if (state == BUFFERED) {
                    a[len++] = next;
                }

                state = SELECTING;
                try {
                    if (stopOnMismatch) {
                        while (cursor < toIndex) {
                            final long candidate = elements[cursor++];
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
                            final long candidate = elements[cursor++];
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
            public LongList toList() {
                return LongList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public LongStream dropWhile(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class DropWhileIterator extends LongIteratorEx {
            private boolean hasNext = false;
            private int cursor = fromIndex;
            private LongPredicate prefix;
            private boolean selecting;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final LongPredicate prefix) {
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
            public long nextLong() throws NoSuchElementException {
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

            // deep review 2026-11-30 G28: bulk advance, completing the bulk paths above (count/toArray/toList). Only hasNext()
            // runs the predicate, and it consumes nothing of this stage's output, so a failing predicate leaves the position
            // where the element-by-element default would; once the prefix is dropped the rest is a plain index move, which
            // lets a downstream skip(n)/step(n) jump instead of reading every skipped element.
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
            public long[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_LONG_ARRAY;
                }

                final long[] ret = N.copyOfRange(elements, cursor, toIndex);
                cursor = toIndex;
                hasNext = false;
                return ret;
            }

            @Override
            public LongList toList() {
                return LongList.of(toArray());
            }
        }

        return newStream(new DropWhileIterator(predicate), isSorted());
    }

    @Override
    public LongStream step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1 || fromIndex == toIndex) {
            return skip(0);
        }

        return newStream(new LongIteratorEx() { //NOSONAR
            private final int stepToUse = (int) N.min(step, Integer.MAX_VALUE);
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

                final long res = elements[cursor];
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

            // deep review 2026-12-04 G28 (as G23 in ArrayIntStream): the copy loop runs on locals and moves the cursor once at
            // the end (it wrote the cursor field per element); no callback runs here. from + i * stepToUse <= toIndex - 1 for
            // every i < len.
            @Override
            public long[] toArray() {
                final long[] src = elements;
                final int from = cursor;
                final int len = (int) remainingForCount();
                final long[] a = new long[len];

                for (int i = 0; i < len; i++) {
                    a[i] = src[from + i * stepToUse];
                }

                cursor = toIndex;
                return a;
            }

            @Override
            public LongList toList() {
                return LongList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public LongStream map(final LongUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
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

    @Override
    public IntStream mapToInt(final LongToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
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

    @Override
    public FloatStream mapToFloat(final LongToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException {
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

    @Override
    public DoubleStream mapToDouble(final LongToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException {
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

    @Override
    public <T> Stream<T> mapToObj(final LongFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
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

    @Override
    public LongStream flatMap(final LongFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
                    if (s == ArrayLongStream.this || (s instanceof final IteratorLongStream mapped && mapped.elements == this)) {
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
    public LongStream flatmap(final LongFunction<? extends Collection<Long>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new CollectionMappedLongIterator() {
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

    @Override
    public LongStream flatMapArray(final LongFunction<long[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Review 2026-11-26 (I4d): closed flag + closeResource() as in ArrayIntStream.distinct(), so an iterator obtained
        // before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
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

    @Override
    public IntStream flatMapToInt(final LongFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public FloatStream flatMapToFloat(final LongFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public DoubleStream flatMapToDouble(final LongFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public <T> Stream<T> flatMapToObj(final LongFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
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

    @Override
    public <T> Stream<T> flatmapToObj(final LongFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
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

    @Override
    public LongStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (toIndex - fromIndex <= 1) {
            return newStream(elements, fromIndex, toIndex, true);
        }

        if (isSorted()) {
            // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in the unsorted branch below and the sorted
            // branch of IteratorLongStream.distinct(), so an iterator obtained before close() reports no further elements.
            final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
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

                    if (c > fromIndex && c < toIndex && elements[c] == elements[p]) {
                        //noinspection StatementWithEmptyBody
                        while (++c < toIndex && elements[c] == elements[p]) {
                            // do nothing
                        }

                        cur = c;
                    }

                    return !closed && c < toIndex;
                }

                @Override
                public long nextLong() throws NoSuchElementException {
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
            final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
                private LongDistinctSet seen;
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
                        LongDistinctSet s = seen;

                        while (c < toIndex) {
                            if (closed) {
                                seen = null;
                                return false;
                            }

                            if (s == null) {
                                s = new LongDistinctSet(toIndex - fromIndex);
                                seen = s;
                            }

                            if (s.add(elements[c])) {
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
                public long nextLong() throws NoSuchElementException {
                    final int c;

                    if (closed || (!hasNext && !hasNext()) || (c = cursor) >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    final long ret = elements[c];
                    cursor = c + 1;

                    // Review 2026-11-26 nit I4d: release the seen set as soon as the last element is taken (as
                    // ArrayByteStream.distinct() does); the final hasNext() returns early at cursor == toIndex and never
                    // cleared it, so a held iterator kept the whole set until close().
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

    @Override
    public LongStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (toIndex - fromIndex <= maxSize) {
            return this;
        }

        if (maxSize == 0) {
            return newStream(N.EMPTY_LONG_ARRAY, 0, 0, true);
        }

        return newStream(elements, fromIndex, (int) (fromIndex + maxSize), isSorted());
    }

    @Override
    public LongStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0 || fromIndex == toIndex) {
            return this;
        }

        if (n >= toIndex - fromIndex) {
            return newStream(N.EMPTY_LONG_ARRAY, 0, 0, true);
        } else {
            return newStream(elements, (int) (fromIndex + n), toIndex, isSorted());
        }
    }

    @Override
    public LongStream top(final int n, final Comparator<? super Long> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0 || fromIndex == toIndex) {
            return newStream(N.EMPTY_LONG_ARRAY, 0, 0, true);
        }

        final boolean isNatural = comparator == LONG_COMPARATOR || comparator == NATURAL_COMPARATOR || (Comparator<?>) comparator == Comparator.naturalOrder();
        // Comparators.naturalOrder() (NATURAL_COMPARATOR) stays on N.top, which has its own path and element order
        // for it (see topNatural). The sorted-tail shortcut below keeps r144's condition, which does not accept the
        // JDK Comparator.naturalOrder(): that comparator returns heap order even on a sorted stream.
        final boolean useTopNatural = isNatural && comparator != NATURAL_COMPARATOR;

        if (n >= toIndex - fromIndex) {
            return newStream(elements, fromIndex, toIndex, isSorted());
        } else if (isSorted() && isSameComparator(comparator, comparator())) { // exactly r144's condition
            return newStream(elements, toIndex - n, toIndex, true);
        }

        final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
            private boolean initialized = false;
            private boolean initializing;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;
            private long[] aar = N.EMPTY_LONG_ARRAY;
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
            public long nextLong() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                final long[] a = aar;
                final int c = cursor;

                if (closed || c >= to || c >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final long ret = a[c];
                cursor = c + 1;

                if (c + 1 == to) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_LONG_ARRAY;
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
                aar = N.EMPTY_LONG_ARRAY;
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
                    aar = N.EMPTY_LONG_ARRAY;
                }
            }

            @Override
            public long[] toArray() {
                if (closed) {
                    return N.EMPTY_LONG_ARRAY;
                }

                if (!initialized) {
                    init();
                }

                final long[] current = aar;
                final int c = cursor;
                final int end = to;

                if (closed || c >= end || end > current.length) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_LONG_ARRAY;
                    return N.EMPTY_LONG_ARRAY;
                }

                if (c == 0 && end == current.length) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_LONG_ARRAY;
                    return current;
                }

                final long[] a = new long[end - c];
                N.copy(current, c, a, 0, end - c);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_LONG_ARRAY;
                return a;
            }

            @Override
            public LongList toList() {
                return LongList.of(toArray());
            }

            @Override
            public void closeResource() {
                closed = true;
                to = 0;
                aar = N.EMPTY_LONG_ARRAY;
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

                    final long[] selected = useTopNatural ? topNatural(elements, fromIndex, toIndex, n) : N.top(elements, fromIndex, toIndex, n, comparator);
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
    private static long[] topNatural(final long[] a, final int fromIndex, final int toIndex, final int n) {
        if (n == 1) {
            long max = a[fromIndex];

            for (int i = fromIndex + 1; i < toIndex; i++) {
                if (a[i] > max) {
                    max = a[i];
                }
            }

            return new long[] { max };
        }

        final long[] heap = new long[n];

        for (int i = 0; i < n; i++) {
            siftUp(heap, i, a[fromIndex + i]);
        }

        final int last = n - 1;
        long root = heap[0];

        for (int i = fromIndex + n; i < toIndex; i++) {
            final long v = a[i];

            if (v > root) {
                siftDown(heap, 0, last, heap[last]);
                siftUp(heap, last, v);
                root = heap[0];
            }
        }

        return heap;
    }

    private static void siftUp(final long[] heap, int k, final long key) {
        while (k > 0) {
            final int parent = (k - 1) >>> 1;
            final long e = heap[parent];

            if (key >= e) {
                break;
            }

            heap[k] = e;
            k = parent;
        }

        heap[k] = key;
    }

    private static void siftDown(final long[] heap, int k, final int n, final long key) {
        final int half = n >>> 1;

        while (k < half) {
            int child = (k << 1) + 1;
            long c = heap[child];
            final int right = child + 1;

            if (right < n && c > heap[right]) {
                c = heap[child = right];
            }

            if (key <= c) {
                break;
            }

            heap[k] = c;
            k = child;
        }

        heap[k] = key;
    }

    @Override
    public LongStream onEach(final LongConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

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

                final long next = elements[cursor++];
                action.accept(next);
                return next;
            }

            @Override
            public long[] toArray() {
                final int len = toIndex - cursor;
                final long[] a = new long[len];
                int i = 0;

                while (cursor < toIndex) {
                    final long next = elements[cursor++];
                    action.accept(next);
                    a[i++] = next;
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public LongList toList() {
                return LongList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public <E extends Exception> void forEach(final Throwables.LongConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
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

    @Override
    protected long[] toArray(final boolean closeStream) throws IllegalStateException {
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

    @Override
    public LongList toLongList() throws IllegalStateException {
        assertNotClosed();

        try {
            return LongList.of(N.copyOfRange(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public List<Long> toList() throws IllegalStateException {
        assertNotClosed();

        try {
            final List<Long> result = new ArrayList<>(toIndex - fromIndex);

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

    @Override
    public Set<Long> toSet() throws IllegalStateException {
        assertNotClosed();

        try {
            final Set<Long> result = N.newHashSet(Math.min(toIndex - fromIndex, 1024));

            if (isSorted()) {
                if (fromIndex < toIndex) {
                    long prev = elements[fromIndex];
                    result.add(prev);

                    for (int i = fromIndex + 1; i < toIndex; i++) {
                        final long val = elements[i];

                        if (val != prev) {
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

    @Override
    public <C extends Collection<Long>> C toCollection(final Supplier<? extends C> supplier)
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

    @Override
    public Multiset<Long> toMultiset() throws IllegalStateException {
        assertNotClosed();

        try {
            final Multiset<Long> result = N.newMultiset(N.min(64, (toIndex - fromIndex) / 2));

            if (isSorted()) {
                int i = fromIndex;
                while (i < toIndex) {
                    final long v = elements[i++];
                    int cnt = 1;
                    while (i < toIndex && elements[i] == v) {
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

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.LongFunction<? extends K, E> keyMapper,
            final Throwables.LongFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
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

    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.LongFunction<? extends K, E> keyMapper,
            final Collector<? super Long, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Long> downstreamAccumulator = (BiConsumer<Object, ? super Long>) downstream.accumulator();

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

    @Override
    public OptionalLong first() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalLong.of(elements[fromIndex]) : OptionalLong.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalLong last() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalLong.of(elements[toIndex - 1]) : OptionalLong.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalLong elementAt(final long position) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        try {
            if (position < toIndex - fromIndex) {
                return OptionalLong.of(elements[fromIndex + (int) position]);
            } else {
                return OptionalLong.empty();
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
    public OptionalLong onlyOne() throws IllegalStateException, TooManyElementsException {
        assertNotClosed();

        try {
            final int size = toIndex - fromIndex;

            if (size == 0) {
                return OptionalLong.empty();
            } else if (size == 1) {
                return OptionalLong.of(elements[fromIndex]);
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

    @Override
    public long reduce(final long identity, final LongBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            long result = identity;

            for (int i = fromIndex; i < toIndex; i++) {
                result = accumulator.applyAsLong(result, elements[i]);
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
    public OptionalLong reduce(final LongBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (fromIndex == toIndex) {
                return OptionalLong.empty();
            }

            long result = elements[fromIndex];

            for (int i = fromIndex + 1; i < toIndex; i++) {
                result = accumulator.applyAsLong(result, elements[i]);
            }

            return OptionalLong.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjLongConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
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

    @Override
    public OptionalLong min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalLong.empty();
            } else if (isSorted()) {
                return OptionalLong.of(elements[fromIndex]);
            }

            return OptionalLong.of(N.min(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalLong max() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalLong.empty();
            } else if (isSorted()) {
                return OptionalLong.of(elements[toIndex - 1]);
            }

            return OptionalLong.of(N.max(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalLong kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        try {
            if (k > toIndex - fromIndex) {
                return OptionalLong.empty();
            } else if (isSorted()) {
                return OptionalLong.of(elements[toIndex - k]);
            }

            return OptionalLong.of(N.kthLargest(elements, fromIndex, toIndex, k));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public long sum() throws IllegalStateException {
        assertNotClosed();

        try {
            return N.sum(elements, fromIndex, toIndex);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * {@inheritDoc}
     *
     * @implNote {@link N#average(long[], int, int)} accumulates the exact total, widening to 128 bits after an overflow.
     *           Whether or not a partial sum overflowed, it divides the exact total by the count and rounds the quotient once
     *           (ties to even); it does not convert the total to {@code double} first. {@link IteratorLongStream#average()}
     *           uses the same algorithm.
     */
    @Override
    public OptionalDouble average() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalDouble.empty();
            }

            return OptionalDouble.of(N.average(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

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

    @Override
    public LongSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final int count = toIndex - fromIndex;

            if (count == 0) {
                return new LongSummaryStatistics();
            }

            long sum = 0;
            long min;
            long max;

            if (isSorted()) {
                min = elements[fromIndex];
                max = elements[toIndex - 1];

                for (int i = fromIndex; i < toIndex; i++) {
                    sum += elements[i];
                }
            } else {
                min = Long.MAX_VALUE;
                max = Long.MIN_VALUE;

                for (int i = fromIndex; i < toIndex; i++) {
                    final long v = elements[i];
                    sum += v;

                    if (v < min) {
                        min = v;
                    }

                    if (v > max) {
                        max = v;
                    }
                }
            }

            return new LongSummaryStatistics(count, min, max, sum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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

    @Override
    public <E extends Exception> boolean allMatch(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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

    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
    public <E extends Exception> OptionalLong findFirst(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i])) {
                    return OptionalLong.of(elements[i]);
                }
            }

            return OptionalLong.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <E extends Exception> OptionalLong findLast(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = toIndex - 1; i >= fromIndex; i--) {
                if (predicate.test(elements[i])) {
                    return OptionalLong.of(elements[i]);
                }
            }

            return OptionalLong.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public FloatStream asFloatStream() throws IllegalStateException {
        assertNotClosed();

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

            // deep review 2026-12-04 G28 (as G23 in ArrayIntStream): the copy loop runs on locals and moves the cursor once at
            // the end (it wrote the cursor field per element), so the JIT can vectorize the widening copy. This stage runs no
            // callback, so nothing can observe the cursor during the loop.
            @Override
            public float[] toArray() {
                final long[] src = elements;
                final int from = cursor;
                final int len = toIndex - from;
                final float[] a = new float[len];

                for (int i = 0; i < len; i++) {
                    a[i] = src[from + i];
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

            // deep review 2026-12-04 G28: copy loop on locals, as in asFloatStream() above.
            @Override
            public double[] toArray() {
                final long[] src = elements;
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

    // deep review 2026-11-30 G28 (as G23 in ArrayIntStream): array-specific boxed(). The inherited AbstractLongStream.boxed()
    // hands iteratorEx() to the object stream as a plain Iterator<Long>, so boxed().toList() / toArray() went through the
    // generic adapter (ObjIteratorEx.of(Iterator)) and filled an unsized list element by element. The remaining size is
    // known here, so the bulk operations are presized. Same elements, order, sorted state, O(1) count()/advance() and
    // release of the array on exhaustion as before.
    @Override
    public Stream<Long> boxed() throws IllegalStateException {
        assertNotClosed();

        return newStream(new BoxedIterator(elements, fromIndex, toIndex), isSorted(), isSorted() ? LONG_COMPARATOR : null);
    }

    // Static, with its own array reference (not an anonymous class reading the stream's fields): like the array iterator
    // of iteratorEx(), an exhausted iterator then retains neither the backing array nor this stream.
    private static final class BoxedIterator extends ObjIteratorEx<Long> {
        private long[] arr;
        private int cursor;
        private final int endIndex;

        BoxedIterator(final long[] array, final int startIndex, final int endIndex) {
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
        public Long next() throws NoSuchElementException {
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
            final long[] src = arr;

            // Commit only after every store succeeds so the caller can retry with a wider array.
            for (int i = 0, j = cursor; i < len; i++, j++) {
                out[i] = src[j];
            }

            cursor = endIndex;
            arr = null;
            return nullTerminate(result, len);
        }

        @Override
        public List<Long> toList() {
            final int len = endIndex - cursor;

            if (len <= 0) {
                arr = null;
                return new ArrayList<>(0);
            }

            final List<Long> result = new ArrayList<>(len);
            final long[] src = arr;

            for (int i = cursor; i < endIndex; i++) {
                result.add(src[i]);
            }

            cursor = endIndex;
            arr = null;
            return result;
        }
    }

    @Override
    public java.util.stream.LongStream toJdkStream() throws IllegalStateException {
        assertNotClosed();

        final java.util.stream.LongStream jdkStream = Arrays.stream(elements, fromIndex, toIndex).onClose(this::close);

        return isParallel() ? jdkStream.parallel() : jdkStream;
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    LongIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return LongIteratorEx.of(elements, fromIndex, toIndex);
    }

    @Override
    public LongStream appendIfEmpty(final Supplier<? extends LongStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        return fromIndex == toIndex ? withFallback(null, supplier) : this;
    }

    @Override
    public LongStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return fromIndex == toIndex ? withEmptyAction(null, action) : this;
    }

    @Override
    protected Tuple3<long[], Integer, Integer> arrayForIntermediateOp() throws IllegalStateException {
        assertNotClosed();

        return Tuple.of(elements, fromIndex, toIndex);
    }

    @Override
    protected LongStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelArrayLongStream(elements, fromIndex, toIndex, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    @Override
    public LongStream cycled() throws IllegalStateException {
        assertNotClosed();

        if (fromIndex == toIndex) {
            return limit(0);
        }

        final class InfiniteCycle extends LongIteratorEx implements UnboundedCycle {
            private final int len = toIndex - fromIndex;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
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

    @Override
    public LongStream cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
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
    static final class ArrayCycleIterator extends LongIteratorEx implements PartialCycle {
        private final ArrayCycle<long[]> cycle;

        ArrayCycleIterator(final long[] elements, final int fromIndex, final int toIndex, final long rounds) {
            cycle = new ArrayCycle<>(elements, fromIndex, toIndex, rounds);
        }

        @Override
        public boolean hasNext() {
            return cycle.values != null;
        }

        @Override
        public long nextLong() throws NoSuchElementException {
            final long[] values = cycle.values;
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
        public long[] toArray() {
            if (!hasNext()) {
                return N.EMPTY_LONG_ARRAY;
            }

            final long[] result = new long[cycle.arraySize()];
            cycle.copyTo(result, result.length);
            return result;
        }

        @Override
        public LongList toList() {
            return hasNext() ? LongList.of(toArray()) : new LongList();
        }
    }

    @Override
    protected boolean isEmpty() {
        return fromIndex >= toIndex;
    }
}
