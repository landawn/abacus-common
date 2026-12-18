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
import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.IntBinaryOperator;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntToLongFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.ObjIntConsumer;
import java.util.function.Supplier;
import java.util.stream.Collector;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.function.IntToByteFunction;
import com.landawn.abacus.util.function.IntToCharFunction;
import com.landawn.abacus.util.function.IntToFloatFunction;
import com.landawn.abacus.util.function.IntToShortFunction;

/**
 * An array-backed implementation of IntStream that provides efficient sequential access to an int array
 * or a portion of it. This implementation is optimized for working with primitive int arrays and offers
 * high performance for operations on contiguous int sequences.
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
 * the public IntStream factory methods rather than instantiating this class directly.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * int[] data = {1, 2, 3, 4, 5};
 * IntStream stream = IntStream.of(data);
 * int max = stream.max().orElse(0);
 *
 * // Filtering and mapping
 * IntStream evenDoubled = IntStream.of(data)
 *     .filter(n -> n % 2 == 0)
 *     .map(n -> n * 2);
 *
 * // Statistical operations
 * IntStream stats = IntStream.of(data);
 * IntSummaryStatistics summary = stats.summaryStatistics();
 * System.out.println("Average: " + summary.getAverage());
 * }</pre>
 *
 * @see IntStream
 */
class ArrayIntStream extends AbstractIntStream {

    /** The backing array. It is used directly, not copied, so callers must not mutate it afterwards. */
    final int[] elements;

    /** Index of the first element of this stream within {@link #elements}, inclusive. */
    final int fromIndex;

    /** Index one past the last element of this stream within {@link #elements}, exclusive. */
    final int toIndex;

    /**
     * Constructs an ArrayIntStream from the entire int array.
     * This constructor creates a stream that processes all elements in the provided array
     * from index 0 to the end of the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] data = {1, 2, 3, 4, 5};
     * IntStream stream = new ArrayIntStream(data);
     * }</pre>
     *
     * @param values the int array to stream over
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayIntStream(final int[] values) throws NullPointerException {
        this(values, 0, values.length);
    }

    /**
     * Constructs an ArrayIntStream from the entire int array with close handlers.
     * The close handlers will be executed when the stream is closed, allowing for
     * resource cleanup or other post-processing operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] data = {1, 2, 3, 4, 5};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * IntStream stream = new ArrayIntStream(data, handlers);
     * }</pre>
     *
     * @param values the int array to stream over
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayIntStream(final int[] values, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an ArrayIntStream from the entire int array with sorting state and close handlers.
     * The sorted flag indicates whether the array is already in sorted order, which can be used
     * to optimize certain stream operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] sortedData = {1, 2, 3, 4, 5};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * IntStream stream = new ArrayIntStream(sortedData, true, handlers);
     * }</pre>
     *
     * @param values the int array to stream over
     * @param sorted whether the array elements are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayIntStream(final int[] values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        super(sorted, closeHandlers);

        if (values == null) {
            final NullPointerException e = new NullPointerException();
            closeAfterFailure(e);
            throw e;
        }

        elements = values.length == 0 ? N.EMPTY_INT_ARRAY : values;
        fromIndex = 0;
        toIndex = values.length;
    }

    /**
     * Constructs an ArrayIntStream from a range within the int array.
     * This allows streaming over a subset of the array elements, from the specified
     * start index (inclusive) to the end index (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] data = {1, 2, 3, 4, 5, 6, 7, 8};
     * // Stream over elements from index 2 to 5 (exclusive): {3, 4, 5}
     * IntStream stream = new ArrayIntStream(data, 2, 5);
     * }</pre>
     *
     * @param values the int array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayIntStream(final int[] values, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, null);
    }

    /**
     * Constructs an ArrayIntStream from a range within the int array with close handlers.
     * Combines range specification with close handler support for resource management.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] data = {1, 2, 3, 4, 5, 6, 7, 8};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over elements from index 2 to 5 with close handlers
     * IntStream stream = new ArrayIntStream(data, 2, 5, handlers);
     * }</pre>
     *
     * @param values the int array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayIntStream(final int[] values, final int fromIndex, final int toIndex, final Collection<LocalRunnable> closeHandlers) throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, false, closeHandlers);
    }

    /**
     * Constructs an ArrayIntStream from a range within the int array with all configuration options.
     * It provides full control over the stream configuration including range, sorting state, and close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] sortedData = {1, 2, 3, 4, 5, 6, 7, 8};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over sorted elements from index 2 to 6 with close handlers
     * IntStream stream = new ArrayIntStream(sortedData, 2, 6, true, handlers);
     * }</pre>
     *
     * @param values the int array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param sorted whether the array elements in the range are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayIntStream(final int[] values, final int fromIndex, final int toIndex, final boolean sorted, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        super(sorted, closeHandlers);

        checkFromToIndex(fromIndex, toIndex, N.len(values));

        if (values == null || fromIndex == toIndex) {
            elements = N.EMPTY_INT_ARRAY;
            this.fromIndex = 0;
            this.toIndex = 0;
        } else {
            elements = values;
            this.fromIndex = fromIndex;
            this.toIndex = toIndex;
        }
    }

    @Override
    public IntStream filter(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, false);
    }

    @Override
    public IntStream takeWhile(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, true);
    }

    private IntStream filterByPredicate(final IntPredicate predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new IntIteratorEx() { //NOSONAR
            private byte state;
            private int next;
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
                        final int candidate = elements[cursor++];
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
                    final int candidate = elements[cursor++];
                    if (predicate.test(candidate)) {
                        next = candidate;
                        return true;
                    }
                }

                return false;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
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
            public int[] toArray() {
                if (state == EXHAUSTED) {
                    return N.EMPTY_INT_ARRAY;
                }
                checkSelection(state == SELECTING);
                final int maxLen = toIndex - cursor + (state == BUFFERED ? 1 : 0);
                int[] a = maxLen == 0 ? N.EMPTY_INT_ARRAY : new int[Math.min(maxLen, 16)];
                int len = 0;
                if (state == BUFFERED) {
                    a[len++] = next;
                }

                state = SELECTING;
                try {
                    if (stopOnMismatch) {
                        while (cursor < toIndex) {
                            final int candidate = elements[cursor++];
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
                            final int candidate = elements[cursor++];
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
            public IntList toList() {
                return IntList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public IntStream dropWhile(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class DropWhileIterator extends IntIteratorEx {
            private boolean hasNext = false;
            private int cursor = fromIndex;
            private IntPredicate prefix;
            private boolean selecting;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final IntPredicate prefix) {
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
            public int nextInt() throws NoSuchElementException {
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

            // deep review 2026-11-30 G23 (sibling hint S17, as ArrayLongStream.dropWhile): bulk advance, completing the bulk
            // paths (count/toArray/toList). Only hasNext() runs the predicate, and it consumes nothing of this stage's
            // output, so a failing predicate leaves the position where the element-by-element default would; once the
            // prefix is dropped the rest is a plain index move, which lets a downstream skip(n)/step(n) jump instead of
            // reading every skipped element.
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
            public int[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] ret = N.copyOfRange(elements, cursor, toIndex);
                cursor = toIndex;
                hasNext = false;
                return ret;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }
        }

        return newStream(new DropWhileIterator(predicate), isSorted());
    }

    @Override
    public IntStream step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1 || fromIndex == toIndex) {
            return skip(0);
        }

        return newStream(new IntIteratorEx() { //NOSONAR
            private final int stepToUse = (int) N.min(step, Integer.MAX_VALUE);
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

                final int res = elements[cursor];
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

            // deep review 2026-12-04 G23: the copy loop runs on locals and moves the cursor once at the end (it wrote the
            // cursor field per element); no callback runs here. from + i * stepToUse <= toIndex - 1 for every i < len.
            @Override
            public int[] toArray() {
                final int[] src = elements;
                final int from = cursor;
                final int len = (int) remainingForCount();
                final int[] a = new int[len];

                for (int i = 0; i < len; i++) {
                    a[i] = src[from + i * stepToUse];
                }

                cursor = toIndex;
                return a;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public IntStream map(final IntUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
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
    public CharStream mapToChar(final IntToCharFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
                final char[] a = new char[len];
                int i = 0;

                while (cursor < toIndex) {
                    a[i++] = mapper.applyAsChar(elements[cursor++]);
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }
        }, false);
    }

    @Override
    public ByteStream mapToByte(final IntToByteFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
                final byte[] a = new byte[len];
                int i = 0;

                while (cursor < toIndex) {
                    a[i++] = mapper.applyAsByte(elements[cursor++]);
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public ByteList toList() {
                return ByteList.of(toArray());
            }
        }, false);
    }

    @Override
    public ShortStream mapToShort(final IntToShortFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
                final short[] a = new short[len];
                int i = 0;

                while (cursor < toIndex) {
                    a[i++] = mapper.applyAsShort(elements[cursor++]);
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public ShortList toList() {
                return ShortList.of(toArray());
            }
        }, false);
    }

    @Override
    public LongStream mapToLong(final IntToLongFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
    public FloatStream mapToFloat(final IntToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
    public DoubleStream mapToDouble(final IntToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
    public <T> Stream<T> mapToObj(final IntFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public IntStream flatMap(final IntFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
                    if (s == ArrayIntStream.this || (s instanceof final IteratorIntStream mapped && mapped.elements == this)) {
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
    public IntStream flatmap(final IntFunction<? extends Collection<Integer>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new CollectionMappedIntIterator() {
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
    public IntStream flatMapArray(final IntFunction<int[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Review 2026-11-26 (I4d): closed flag + closeResource() as in ArrayIntStream.distinct(), so an iterator obtained
        // before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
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
    public CharStream flatMapToChar(final IntFunction<? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public ByteStream flatMapToByte(final IntFunction<? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public ShortStream flatMapToShort(final IntFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public LongStream flatMapToLong(final IntFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public FloatStream flatMapToFloat(final IntFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public DoubleStream flatMapToDouble(final IntFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public <T> Stream<T> flatMapToObj(final IntFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public <T> Stream<T> flatmapToObj(final IntFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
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
    public IntStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (toIndex - fromIndex <= 1) {
            return newStream(elements, fromIndex, toIndex, true);
        }

        if (isSorted()) {
            // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in the unsorted branch below and the sorted
            // branch of IteratorIntStream.distinct(), so an iterator obtained before close() reports no further elements.
            final IntIteratorEx iter = new IntIteratorEx() { //NOSONAR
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
                public int nextInt() throws NoSuchElementException {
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
            final IntIteratorEx iter = new IntIteratorEx() { //NOSONAR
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
                public int nextInt() throws NoSuchElementException {
                    final int c;

                    if (closed || (!hasNext && !hasNext()) || (c = cursor) >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    final int ret = elements[c];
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
    public IntStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (toIndex - fromIndex <= maxSize) {
            return this;
        }

        if (maxSize == 0) {
            return newStream(N.EMPTY_INT_ARRAY, 0, 0, true);
        }

        return newStream(elements, fromIndex, (int) (fromIndex + maxSize), isSorted());
    }

    @Override
    public IntStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0 || fromIndex == toIndex) {
            return this;
        }

        if (n >= toIndex - fromIndex) {
            return newStream(N.EMPTY_INT_ARRAY, 0, 0, true);
        } else {
            return newStream(elements, (int) (fromIndex + n), toIndex, isSorted());
        }
    }

    @Override
    public IntStream top(final int n, final Comparator<? super Integer> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0 || fromIndex == toIndex) {
            return newStream(N.EMPTY_INT_ARRAY, 0, 0, true);
        }

        final boolean isNatural = comparator == INT_COMPARATOR || comparator == NATURAL_COMPARATOR || (Comparator<?>) comparator == Comparator.naturalOrder();
        // Comparators.naturalOrder() (NATURAL_COMPARATOR) stays on N.top, which has its own path and element order
        // for it (see topNatural). The sorted-tail shortcut below keeps r144's condition, which does not accept the
        // JDK Comparator.naturalOrder(): that comparator returns heap order even on a sorted stream.
        final boolean useTopNatural = isNatural && comparator != NATURAL_COMPARATOR;

        if (n >= toIndex - fromIndex) {
            return newStream(elements, fromIndex, toIndex, isSorted());
        } else if (isSorted() && isSameComparator(comparator, comparator())) { // exactly r144's condition
            return newStream(elements, toIndex - n, toIndex, true);
        }

        final IntIteratorEx iter = new IntIteratorEx() { //NOSONAR
            private boolean initialized = false;
            private boolean initializing;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;
            private int[] aar = N.EMPTY_INT_ARRAY;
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
            public int nextInt() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                final int[] a = aar;
                final int c = cursor;

                if (closed || c >= to || c >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int ret = a[c];
                cursor = c + 1;

                if (c + 1 == to) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_INT_ARRAY;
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
                aar = N.EMPTY_INT_ARRAY;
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
                    aar = N.EMPTY_INT_ARRAY;
                }
            }

            @Override
            public int[] toArray() {
                if (closed) {
                    return N.EMPTY_INT_ARRAY;
                }

                if (!initialized) {
                    init();
                }

                final int[] current = aar;
                final int c = cursor;
                final int end = to;

                if (closed || c >= end || end > current.length) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_INT_ARRAY;
                    return N.EMPTY_INT_ARRAY;
                }

                if (c == 0 && end == current.length) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_INT_ARRAY;
                    return current;
                }

                final int[] a = new int[end - c];
                N.copy(current, c, a, 0, end - c);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_INT_ARRAY;
                return a;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }

            @Override
            public void closeResource() {
                closed = true;
                to = 0;
                aar = N.EMPTY_INT_ARRAY;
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

                    final int[] selected = useTopNatural ? topNatural(elements, fromIndex, toIndex, n) : N.top(elements, fromIndex, toIndex, n, comparator);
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
    private static int[] topNatural(final int[] a, final int fromIndex, final int toIndex, final int n) {
        if (n == 1) {
            int max = a[fromIndex];

            for (int i = fromIndex + 1; i < toIndex; i++) {
                if (a[i] > max) {
                    max = a[i];
                }
            }

            return new int[] { max };
        }

        final int[] heap = new int[n];

        for (int i = 0; i < n; i++) {
            siftUp(heap, i, a[fromIndex + i]);
        }

        final int last = n - 1;
        int root = heap[0];

        for (int i = fromIndex + n; i < toIndex; i++) {
            final int v = a[i];

            if (v > root) {
                siftDown(heap, 0, last, heap[last]);
                siftUp(heap, last, v);
                root = heap[0];
            }
        }

        return heap;
    }

    private static void siftUp(final int[] heap, int k, final int key) {
        while (k > 0) {
            final int parent = (k - 1) >>> 1;
            final int e = heap[parent];

            if (key >= e) {
                break;
            }

            heap[k] = e;
            k = parent;
        }

        heap[k] = key;
    }

    private static void siftDown(final int[] heap, int k, final int n, final int key) {
        final int half = n >>> 1;

        while (k < half) {
            int child = (k << 1) + 1;
            int c = heap[child];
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
    public IntStream onEach(final IntConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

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

                final int next = elements[cursor++];
                action.accept(next);
                return next;
            }

            @Override
            public int[] toArray() {
                final int len = toIndex - cursor;
                final int[] a = new int[len];
                int i = 0;

                while (cursor < toIndex) {
                    final int next = elements[cursor++];
                    action.accept(next);
                    a[i++] = next;
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public <E extends Exception> void forEach(final Throwables.IntConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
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
    protected int[] toArray(final boolean closeStream) throws IllegalStateException {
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
    public IntList toIntList() throws IllegalStateException {
        assertNotClosed();

        try {
            return IntList.of(N.copyOfRange(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public List<Integer> toList() throws IllegalStateException {
        assertNotClosed();

        try {
            final List<Integer> result = new ArrayList<>(toIndex - fromIndex);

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
    public Set<Integer> toSet() throws IllegalStateException {
        assertNotClosed();

        try {
            final Set<Integer> result = N.newHashSet(Math.min(toIndex - fromIndex, 1024));

            if (isSorted()) {
                if (fromIndex < toIndex) {
                    int prev = elements[fromIndex];
                    result.add(prev);

                    for (int i = fromIndex + 1; i < toIndex; i++) {
                        final int val = elements[i];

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
    public <C extends Collection<Integer>> C toCollection(final Supplier<? extends C> supplier)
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
    public Multiset<Integer> toMultiset() throws IllegalStateException {
        assertNotClosed();

        try {
            final Multiset<Integer> result = N.newMultiset(N.min(64, (toIndex - fromIndex) / 2));

            if (isSorted()) {
                int i = fromIndex;
                while (i < toIndex) {
                    final int v = elements[i++];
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
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.IntFunction<? extends K, E> keyMapper,
            final Throwables.IntFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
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
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.IntFunction<? extends K, E> keyMapper,
            final Collector<? super Integer, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Integer> downstreamAccumulator = (BiConsumer<Object, ? super Integer>) downstream.accumulator();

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
    public OptionalInt first() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalInt.of(elements[fromIndex]) : OptionalInt.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalInt last() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalInt.of(elements[toIndex - 1]) : OptionalInt.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalInt elementAt(final long position) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        try {
            if (position < toIndex - fromIndex) {
                return OptionalInt.of(elements[fromIndex + (int) position]);
            } else {
                return OptionalInt.empty();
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
    public OptionalInt onlyOne() throws IllegalStateException, TooManyElementsException {
        assertNotClosed();

        try {
            final int size = toIndex - fromIndex;

            if (size == 0) {
                return OptionalInt.empty();
            } else if (size == 1) {
                return OptionalInt.of(elements[fromIndex]);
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
    public int reduce(final int identity, final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            int result = identity;

            for (int i = fromIndex; i < toIndex; i++) {
                result = accumulator.applyAsInt(result, elements[i]);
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
    public OptionalInt reduce(final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (fromIndex == toIndex) {
                return OptionalInt.empty();
            }

            int result = elements[fromIndex];

            for (int i = fromIndex + 1; i < toIndex; i++) {
                result = accumulator.applyAsInt(result, elements[i]);
            }

            return OptionalInt.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjIntConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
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
    public OptionalInt min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalInt.empty();
            } else if (isSorted()) {
                return OptionalInt.of(elements[fromIndex]);
            }

            return OptionalInt.of(N.min(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalInt max() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalInt.empty();
            } else if (isSorted()) {
                return OptionalInt.of(elements[toIndex - 1]);
            }

            return OptionalInt.of(N.max(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalInt kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        try {
            if (k > toIndex - fromIndex) {
                return OptionalInt.empty();
            } else if (isSorted()) {
                return OptionalInt.of(elements[toIndex - k]);
            }

            return OptionalInt.of(N.kthLargest(elements, fromIndex, toIndex, k));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public int sum() throws IllegalStateException, ArithmeticException {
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
    public IntSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final int count = toIndex - fromIndex;

            if (count == 0) {
                return new IntSummaryStatistics();
            }

            long sum = 0;
            int min;
            int max;

            if (isSorted()) {
                min = elements[fromIndex];
                max = elements[toIndex - 1];

                for (int i = fromIndex; i < toIndex; i++) {
                    sum += elements[i];
                }
            } else {
                min = Integer.MAX_VALUE;
                max = Integer.MIN_VALUE;

                for (int i = fromIndex; i < toIndex; i++) {
                    final int v = elements[i];
                    sum += v;

                    if (v < min) {
                        min = v;
                    }

                    if (v > max) {
                        max = v;
                    }
                }
            }

            return new IntSummaryStatistics(count, min, max, sum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
    public <E extends Exception> boolean allMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
    public <E extends Exception> boolean noneMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
    public <E extends Exception> OptionalInt findFirst(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i])) {
                    return OptionalInt.of(elements[i]);
                }
            }

            return OptionalInt.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <E extends Exception> OptionalInt findLast(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = toIndex - 1; i >= fromIndex; i--) {
                if (predicate.test(elements[i])) {
                    return OptionalInt.of(elements[i]);
                }
            }

            return OptionalInt.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public LongStream asLongStream() throws IllegalStateException {
        assertNotClosed();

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

            // deep review 2026-12-04 G23: the copy loop runs on locals and moves the cursor once at the end (it wrote the
            // cursor field per element), so the JIT can vectorize the widening copy. This stage runs no callback, so
            // nothing can observe the cursor during the loop.
            @Override
            public long[] toArray() {
                final int[] src = elements;
                final int from = cursor;
                final int len = toIndex - from;
                final long[] a = new long[len];

                for (int i = 0; i < len; i++) {
                    a[i] = src[from + i];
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

            // deep review 2026-12-04 G23: copy loop on locals, as in asLongStream() above.
            @Override
            public float[] toArray() {
                final int[] src = elements;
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

            // deep review 2026-12-04 G23: copy loop on locals, as in asLongStream() above.
            @Override
            public double[] toArray() {
                final int[] src = elements;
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

    // deep review 2026-11-30 G23: array-specific boxed(). The inherited AbstractIntStream.boxed() hands iteratorEx() to the
    // object stream as a plain Iterator<Integer>, so boxed().toList() / toArray() went through the generic adapter
    // (ObjIteratorEx.of(Iterator)) and filled an unsized ArrayList element by element. The remaining size is known here,
    // so the bulk operations are presized (measured with 1K and 1M elements: boxed().toList() 1.2x-2x faster with 35% less
    // allocation, boxed().toArray() 1.3x-3x faster with 42% less allocation). Same elements, order, sorted state,
    // O(1) count()/advance() and release of the array on exhaustion as before.
    @Override
    public Stream<Integer> boxed() throws IllegalStateException {
        assertNotClosed();

        return newStream(new BoxedIterator(elements, fromIndex, toIndex), isSorted(), isSorted() ? INT_COMPARATOR : null);
    }

    // Static, with its own array reference (not an anonymous class reading the stream's fields): like the array iterator
    // of iteratorEx(), an exhausted iterator then retains neither the backing array nor this stream.
    private static final class BoxedIterator extends ObjIteratorEx<Integer> {
        private int[] arr;
        private int cursor;
        private final int endIndex;

        BoxedIterator(final int[] array, final int startIndex, final int endIndex) {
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
        public Integer next() throws NoSuchElementException {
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
            final int[] src = arr;

            // Commit only after every store succeeds so the caller can retry with a wider array.
            for (int i = 0, j = cursor; i < len; i++, j++) {
                out[i] = src[j];
            }

            cursor = endIndex;
            arr = null;
            return nullTerminate(result, len);
        }

        @Override
        public List<Integer> toList() {
            final int len = endIndex - cursor;

            if (len <= 0) {
                arr = null;
                return new ArrayList<>(0);
            }

            final List<Integer> result = new ArrayList<>(len);
            final int[] src = arr;

            for (int i = cursor; i < endIndex; i++) {
                result.add(src[i]);
            }

            cursor = endIndex;
            arr = null;
            return result;
        }
    }

    @Override
    public java.util.stream.IntStream toJdkStream() throws IllegalStateException {
        assertNotClosed();

        final java.util.stream.IntStream jdkStream = Arrays.stream(elements, fromIndex, toIndex).onClose(this::close);

        return isParallel() ? jdkStream.parallel() : jdkStream;
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    IntIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return IntIteratorEx.of(elements, fromIndex, toIndex);
    }

    @Override
    public IntStream appendIfEmpty(final Supplier<? extends IntStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        return fromIndex == toIndex ? withFallback(null, supplier) : this;
    }

    @Override
    public IntStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return fromIndex == toIndex ? withEmptyAction(null, action) : this;
    }

    @Override
    protected Tuple3<int[], Integer, Integer> arrayForIntermediateOp() throws IllegalStateException {
        assertNotClosed();

        return Tuple.of(elements, fromIndex, toIndex);
    }

    @Override
    protected IntStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelArrayIntStream(elements, fromIndex, toIndex, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    @Override
    public IntStream cycled() throws IllegalStateException {
        assertNotClosed();

        if (fromIndex == toIndex) {
            return limit(0);
        }

        final class InfiniteCycle extends IntIteratorEx implements UnboundedCycle {
            private final int len = toIndex - fromIndex;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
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
    public IntStream cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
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
    static final class ArrayCycleIterator extends IntIteratorEx implements PartialCycle {
        private final ArrayCycle<int[]> cycle;

        ArrayCycleIterator(final int[] elements, final int fromIndex, final int toIndex, final long rounds) {
            cycle = new ArrayCycle<>(elements, fromIndex, toIndex, rounds);
        }

        @Override
        public boolean hasNext() {
            return cycle.values != null;
        }

        @Override
        public int nextInt() throws NoSuchElementException {
            final int[] values = cycle.values;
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
        public int[] toArray() {
            if (!hasNext()) {
                return N.EMPTY_INT_ARRAY;
            }

            final int[] result = new int[cycle.arraySize()];
            cycle.copyTo(result, result.length);
            return result;
        }

        @Override
        public IntList toList() {
            return hasNext() ? IntList.of(toArray()) : new IntList();
        }
    }

    @Override
    protected boolean isEmpty() {
        return fromIndex >= toIndex;
    }
}
