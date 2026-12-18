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
import com.landawn.abacus.util.ByteList;
import com.landawn.abacus.util.ByteSummaryStatistics;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.ByteBinaryOperator;
import com.landawn.abacus.util.function.ByteConsumer;
import com.landawn.abacus.util.function.ByteFunction;
import com.landawn.abacus.util.function.BytePredicate;
import com.landawn.abacus.util.function.ByteToIntFunction;
import com.landawn.abacus.util.function.ByteUnaryOperator;
import com.landawn.abacus.util.function.ObjByteConsumer;

/**
 * An array-backed implementation of ByteStream that provides efficient sequential access to a byte array
 * or a portion of it. This implementation is optimized for working with primitive byte arrays and offers
 * high performance for operations on contiguous byte sequences.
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
 * the public ByteStream factory methods rather than instantiating this class directly.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * byte[] data = {1, 2, 3, 4, 5};
 * ByteStream stream = ByteStream.of(data);
 * byte max = stream.max().orElse((byte) 0);
 *
 * // Filtering and mapping
 * ByteStream evenDoubled = ByteStream.of(data)
 *     .filter(n -> n % 2 == 0)
 *     .map(n -> (byte) (n * 2));
 *
 * // Statistical operations
 * ByteStream stats = ByteStream.of(data);
 * ByteSummaryStatistics summary = stats.summaryStatistics();
 * System.out.println("Average: " + summary.getAverage());
 * }</pre>
 *
 * @see ByteStream
 */
class ArrayByteStream extends AbstractByteStream {

    /** The backing array. It is used directly, not copied, so callers must not mutate it afterwards. */
    final byte[] elements;

    /** Index of the first element of this stream within {@link #elements}, inclusive. */
    final int fromIndex;

    /** Index one past the last element of this stream within {@link #elements}, exclusive. */
    final int toIndex;

    /**
     * Constructs an ArrayByteStream from the entire byte array.
     * This constructor creates a stream that processes all elements in the provided array
     * from index 0 to the end of the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = {1, 2, 3, 4, 5};
     * ByteStream stream = new ArrayByteStream(data);
     * }</pre>
     *
     * @param values the byte array to stream over
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayByteStream(final byte[] values) throws NullPointerException {
        this(values, 0, values.length);
    }

    /**
     * Constructs an ArrayByteStream from the entire byte array with close handlers.
     * The close handlers will be executed when the stream is closed, allowing for
     * resource cleanup or other post-processing operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = {1, 2, 3, 4, 5};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * ByteStream stream = new ArrayByteStream(data, handlers);
     * }</pre>
     *
     * @param values the byte array to stream over
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayByteStream(final byte[] values, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an ArrayByteStream from the entire byte array with sorting state and close handlers.
     * The sorted flag indicates whether the array is already in sorted order, which can be used
     * to optimize certain stream operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] sortedData = {1, 2, 3, 4, 5};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * ByteStream stream = new ArrayByteStream(sortedData, true, handlers);
     * }</pre>
     *
     * @param values the byte array to stream over
     * @param sorted whether the array elements are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayByteStream(final byte[] values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        super(sorted, closeHandlers);

        if (values == null) {
            final NullPointerException e = new NullPointerException();
            closeAfterFailure(e);
            throw e;
        }

        elements = values.length == 0 ? N.EMPTY_BYTE_ARRAY : values;
        fromIndex = 0;
        toIndex = values.length;
    }

    /**
     * Constructs an ArrayByteStream from a range within the byte array.
     * This allows streaming over a subset of the array elements, from the specified
     * start index (inclusive) to the end index (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = {1, 2, 3, 4, 5, 6, 7, 8};
     * // Stream over elements from index 2 to 5 (exclusive): {3, 4, 5}
     * ByteStream stream = new ArrayByteStream(data, 2, 5);
     * }</pre>
     *
     * @param values the byte array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayByteStream(final byte[] values, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, null);
    }

    /**
     * Constructs an ArrayByteStream from a range within the byte array with close handlers.
     * Combines range specification with close handler support for resource management.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] data = {1, 2, 3, 4, 5, 6, 7, 8};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over elements from index 2 to 5 with close handlers
     * ByteStream stream = new ArrayByteStream(data, 2, 5, handlers);
     * }</pre>
     *
     * @param values the byte array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayByteStream(final byte[] values, final int fromIndex, final int toIndex, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, false, closeHandlers);
    }

    /**
     * Constructs an ArrayByteStream from a range within the byte array with all configuration options.
     * It provides full control over the stream configuration including range, sorting state, and close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] sortedData = {1, 2, 3, 4, 5, 6, 7, 8};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over sorted elements from index 2 to 6 with close handlers
     * ByteStream stream = new ArrayByteStream(sortedData, 2, 6, true, handlers);
     * }</pre>
     *
     * @param values the byte array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param sorted whether the array elements in the range are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayByteStream(final byte[] values, final int fromIndex, final int toIndex, final boolean sorted, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        super(sorted, closeHandlers);

        checkFromToIndex(fromIndex, toIndex, N.len(values));

        if (values == null || fromIndex == toIndex) {
            elements = N.EMPTY_BYTE_ARRAY;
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
     * @return a new {@code ByteStream} containing only matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public ByteStream filter(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, false);
    }

    /**
     * Returns a stream of elements taken from this stream as long as the given predicate
     * holds {@code true}. Once an element fails the predicate, the stream terminates immediately,
     * even if subsequent elements would match.
     *
     * @param predicate the non-interfering, stateless predicate applied to each element
     * @return a new {@code ByteStream} of the initial matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public ByteStream takeWhile(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException {
        return filterByPredicate(predicate, true);
    }

    private ByteStream filterByPredicate(final BytePredicate predicate, final boolean stopOnMismatch) {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ByteIteratorEx() { //NOSONAR
            private byte state;
            private byte next;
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
                        final byte candidate = elements[cursor++];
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
                    final byte candidate = elements[cursor++];
                    if (predicate.test(candidate)) {
                        next = candidate;
                        return true;
                    }
                }

                return false;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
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
            public byte[] toArray() {
                if (state == EXHAUSTED) {
                    return N.EMPTY_BYTE_ARRAY;
                }
                checkSelection(state == SELECTING);
                final int maxLen = toIndex - cursor + (state == BUFFERED ? 1 : 0);
                byte[] a = maxLen == 0 ? N.EMPTY_BYTE_ARRAY : new byte[Math.min(maxLen, 16)];
                int len = 0;
                if (state == BUFFERED) {
                    a[len++] = next;
                }

                state = SELECTING;
                try {
                    if (stopOnMismatch) {
                        while (cursor < toIndex) {
                            final byte candidate = elements[cursor++];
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
                            final byte candidate = elements[cursor++];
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
            public ByteList toList() {
                return ByteList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns a stream that skips elements as long as the given predicate is {@code true},
     * then includes all remaining elements. The predicate is evaluated only during the
     * initial drop phase; once it returns {@code false} for the first time, all subsequent
     * elements are included regardless of the predicate.
     *
     * @param predicate the non-interfering, stateless predicate applied during the drop phase
     * @return a new {@code ByteStream} with the initial matching prefix removed
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public ByteStream dropWhile(final BytePredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        final class DropWhileIterator extends ByteIteratorEx {
            private boolean hasNext = false;
            private int cursor = fromIndex;
            private BytePredicate prefix;
            private boolean selecting;

            // A constructor parameter avoids a permanent synthetic capture of the predicate.
            DropWhileIterator(final BytePredicate prefix) {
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
            public byte nextByte() throws NoSuchElementException {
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

            @Override
            public byte[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_BYTE_ARRAY;
                }

                final byte[] ret = N.copyOfRange(elements, cursor, toIndex);
                cursor = toIndex;
                hasNext = false;
                return ret;
            }

            @Override
            public ByteList toList() {
                return ByteList.of(toArray());
            }

            // deep review 2026-11-30 G45: bulk advance, completing the bulk paths above (count/toArray/toList). Only hasNext()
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
        }

        return newStream(new DropWhileIterator(predicate), isSorted());
    }

    /**
     * Returns a stream consisting of every {@code step}-th element of this stream.
     * The first element (index 0 within this stream) is always included; after that,
     * every element at positions {@code step}, {@code 2*step}, {@code 3*step}, etc. is included.
     *
     * <pre>{@code
     * byte[] data = {1, 2, 3, 4, 5, 6};
     * // step(2) yields: 1, 3, 5
     * ByteStream.of(data).step(2).forEach(System.out::println);
     * }</pre>
     *
     * @param step the distance between successive elements; must be positive
     * @return a {@code ByteStream} containing every {@code step}-th element; this stream itself if {@code step} is 1 or the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code step} is less than 1.
     */
    @Override
    public ByteStream step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1 || fromIndex == toIndex) {
            return skip(0);
        }

        return newStream(new ByteIteratorEx() { //NOSONAR
            private final int stepToUse = (int) N.min(step, Integer.MAX_VALUE);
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

                final byte res = elements[cursor];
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

            @Override
            public byte[] toArray() {
                final int from = cursor;
                final int len = (int) remainingForCount();
                final byte[] a = new byte[len];

                for (int i = 0; i < len; i++) {
                    a[i] = elements[from + i * stepToUse];
                }

                cursor = toIndex;
                return a;
            }

            @Override
            public ByteList toList() {
                return ByteList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns a stream consisting of the results of applying the given function to each element.
     * The resulting stream has the same number of elements as the source but with each byte
     * transformed by the {@code mapper} function.
     *
     * @param mapper the non-interfering, stateless function to apply to each element
     * @return a new {@code ByteStream} containing the mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream map(final ByteUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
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

    /**
     * Returns an {@code IntStream} consisting of the results of applying the given
     * {@code byte}-to-{@code int} mapping function to each element of this stream.
     *
     * @param mapper the non-interfering, stateless function to apply to each element
     * @return a new {@code IntStream} containing the mapped int values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream mapToInt(final ByteToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
     * Returns an object-valued {@code Stream} consisting of the results of applying the given
     * function to each element of this stream. Each byte element is mapped to a reference type {@code T}.
     *
     * @param <T> the type of the elements of the returned stream
     * @param mapper the non-interfering, stateless function to apply to each element
     * @return a new {@code Stream<T>} containing the mapped object values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> mapToObj(final ByteFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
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
                final List<T> list = new ArrayList<>(len);

                while (cursor < toIndex) {
                    list.add(mapper.apply(elements[cursor++]));
                }

                return list;
            }
        }, false, null);
    }

    /**
     * Returns a stream formed by replacing each element of this stream with the contents
     * of a mapped stream produced by applying the given mapper function. The mapped streams
     * are closed after their contents are consumed. If the mapped stream is {@code null},
     * it is treated as an empty stream.
     *
     * @param mapper the non-interfering, stateless function returning a {@code ByteStream} for each element
     * @return a new {@code ByteStream} consisting of the concatenated mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream flatMap(final ByteFunction<? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
                    if (s == ArrayByteStream.this || (s instanceof final IteratorByteStream mapped && mapped.elements == this)) {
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
     * Returns a stream formed by replacing each element with the elements of a mapped
     * {@code Collection<Byte>}. This is a convenience variant of {@link #flatMap} that
     * accepts a collection-returning function instead of a stream-returning function.
     * {@code null} or empty collections result in no elements being contributed. A {@code null}
     * {@link Byte} element inside a returned collection is emitted as {@code (byte) 0}.
     *
     * @param mapper the non-interfering, stateless function returning a collection for each element
     * @return a new {@code ByteStream} consisting of the concatenated collection elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream flatmap(final ByteFunction<? extends Collection<Byte>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ByteIteratorEx iter = new CollectionMappedByteIterator() {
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
     * Returns a stream formed by replacing each element with the elements of a mapped
     * {@code byte[]} array. This is a convenience variant of {@link #flatMap} that
     * accepts an array-returning function. {@code null} or empty arrays contribute no elements.
     *
     * @param mapper the non-interfering, stateless function returning a {@code byte[]} for each element
     * @return a new {@code ByteStream} consisting of the concatenated array elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream flatMapArray(final ByteFunction<byte[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Review 2026-11-26 (I4d): closed flag + closeResource() as in ArrayIntStream.distinct(), so an iterator obtained
        // before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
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
     * Returns an {@code IntStream} formed by replacing each element with the contents
     * of a mapped {@code IntStream}. Mapped streams are closed after their contents
     * are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param mapper the non-interfering, stateless function returning an {@code IntStream} for each element
     * @return a new {@code IntStream} consisting of the concatenated mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapToInt(final ByteFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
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
     * Returns an object-valued {@code Stream<T>} formed by replacing each element with the
     * contents of a mapped {@code Stream<? extends T>}. Mapped streams are closed after
     * their contents are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param <T> the type of elements in the returned stream
     * @param mapper the non-interfering, stateless function returning a {@code Stream} for each element
     * @return a new {@code Stream<T>} consisting of the concatenated mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final ByteFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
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
     * Returns an object-valued {@code Stream<T>} formed by replacing each element with
     * the elements of a mapped {@code Collection<? extends T>}. This is a convenience
     * variant of {@link #flatMapToObj} that accepts a collection-returning function.
     * {@code null} or empty collections contribute no elements.
     *
     * @param <T> the type of elements in the returned stream
     * @param mapper the non-interfering, stateless function returning a collection for each element
     * @return a new {@code Stream<T>} consisting of the concatenated collection elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatmapToObj(final ByteFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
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
     * If the stream is already sorted, an optimized single-pass algorithm is used;
     * otherwise a 256-entry presence table is used to track seen elements. The relative order of
     * first occurrences is preserved.
     *
     * @return a new {@code ByteStream} without duplicate elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public ByteStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (toIndex - fromIndex <= 1) {
            return newStream(elements, fromIndex, toIndex, true);
        }

        if (isSorted()) {
            // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in the unsorted branch below and the sorted
            // branch of IteratorByteStream.distinct(), so an iterator obtained before close() reports no further elements.
            final ByteIteratorEx iter = new ByteIteratorEx() { //NOSONAR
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
                public byte nextByte() throws NoSuchElementException {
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
            /*
             * Tracks seen values in a 256-entry presence table instead of a HashSet of boxed Bytes:
             * no hashing per element and a fixed 256-byte footprint.
             */
            // Review 2026-11-26 (I4d): closed flag + closeResource() as in ArrayIntStream.distinct(), so an iterator
            // obtained before close() stops instead of emitting the remaining distinct elements after the stream is closed.
            final ByteIteratorEx iter = new ByteIteratorEx() { //NOSONAR
                private boolean[] seen = null;
                private int distinctCount = 0;
                private boolean hasNext = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;
                private int cursor = fromIndex;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        seen = null;
                        return false;
                    }

                    int c = cursor;

                    if (!hasNext && c < toIndex) {
                        if (distinctCount == 256) {
                            cursor = toIndex;
                            seen = null;
                            return false;
                        }

                        boolean[] s = seen;

                        if (s == null) {
                            s = new boolean[256];
                            seen = s;
                        }

                        do {
                            if (closed) {
                                seen = null;
                                return false;
                            }

                            final int idx = elements[c] & 0xFF;

                            if (!s[idx]) {
                                s[idx] = true;
                                distinctCount++;

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                cursor = c;
                                hasNext = true;
                                break;
                            }
                        } while (++c < toIndex);

                        if (!hasNext) {
                            cursor = c;
                            seen = null;
                        }
                    }

                    return hasNext;
                }

                @Override
                public byte nextByte() throws NoSuchElementException {
                    final int c;

                    if (closed || (!hasNext && !hasNext()) || (c = cursor) >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    final byte ret = elements[c];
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
     * Returns a stream consisting of no more than {@code maxSize} elements from the start
     * of this stream. If the stream has fewer elements than {@code maxSize}, all elements
     * are included. For array-backed streams this is implemented as a range restriction
     * with no additional iteration cost.
     *
     * @param maxSize the maximum number of elements the returned stream may contain; must be &gt;= 0
     * @return a {@code ByteStream} truncated to at most {@code maxSize} elements; this stream itself if it has no more than
     *         {@code maxSize} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    @Override
    public ByteStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (toIndex - fromIndex <= maxSize) {
            return this;
        }

        if (maxSize == 0) {
            return newStream(N.EMPTY_BYTE_ARRAY, 0, 0, true);
        }

        return newStream(elements, fromIndex, (int) (fromIndex + maxSize), isSorted());
    }

    /**
     * Returns a stream that skips the first {@code n} elements of this stream.
     * If the stream contains fewer than {@code n} elements, an empty stream is returned.
     * For array-backed streams this is implemented as a range offset with no iteration cost.
     *
     * @param n the number of leading elements to skip; must be &gt;= 0
     * @return a {@code ByteStream} with the first {@code n} elements omitted; this stream itself if {@code n} is zero or
     *         the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public ByteStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0 || fromIndex == toIndex) {
            return this;
        }

        if (n >= toIndex - fromIndex) {
            return newStream(N.EMPTY_BYTE_ARRAY, 0, 0, true);
        } else {
            return newStream(elements, (int) (fromIndex + n), toIndex, isSorted());
        }
    }

    /**
     * Returns a stream consisting of the elements of this stream, additionally performing
     * the provided action on each element as elements are consumed from the resulting stream.
     * This is primarily a debugging aid; the action is applied in encounter order.
     *
     * @param action the non-interfering action to perform on each element as it is consumed
     * @return a new {@code ByteStream} with the side-effect action attached
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public ByteStream onEach(final ByteConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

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

                final byte next = elements[cursor++];
                action.accept(next);

                return next;
            }

            @Override
            public byte[] toArray() {
                final int len = toIndex - cursor;
                final byte[] a = new byte[len];
                int i = 0;

                while (cursor < toIndex) {
                    final byte next = elements[cursor++];
                    action.accept(next);

                    a[i++] = next;
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public ByteList toList() {
                return ByteList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Performs the given action for each element of this stream in encounter order,
     * then closes the stream. Any exception thrown by the action is propagated to the caller.
     *
     * @param <E> the type of exception the action may throw
     * @param action the non-interfering action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    @Override
    public <E extends Exception> void forEach(final Throwables.ByteConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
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
     * Returns a copy of the backing array slice as a new {@code byte[]}. Optionally closes
     * the stream after collecting. Directly copies the sub-range without additional iteration.
     *
     * @param closeStream {@code true} to close the stream after the array is collected
     * @return a new {@code byte[]} containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected byte[] toArray(final boolean closeStream) throws IllegalStateException {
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
     * Collects the elements of this stream into a {@code ByteList} and closes the stream.
     * Creates the list directly from the backing array range for efficiency.
     *
     * @return a {@code ByteList} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public ByteList toByteList() throws IllegalStateException {
        assertNotClosed();

        try {
            return ByteList.of(N.copyOfRange(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects the elements of this stream into a {@code List<Byte>} and closes the stream.
     * The list is pre-allocated with the exact capacity of this stream's element range.
     *
     * @return a mutable {@code List<Byte>} containing all elements of this stream in encounter order
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public List<Byte> toList() throws IllegalStateException {
        assertNotClosed();

        try {
            final List<Byte> result = new ArrayList<>(toIndex - fromIndex);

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
     * Collects the elements of this stream into a {@code Set<Byte>} and closes the stream.
     * Duplicate elements are silently discarded.
     *
     * @return a mutable {@code Set<Byte>} containing the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Set<Byte> toSet() throws IllegalStateException {
        assertNotClosed();

        try {
            // Repeated input values cannot exceed the primitive type's finite distinct-value domain.
            final Set<Byte> result = N.newHashSet(Math.min(toIndex - fromIndex, 256));

            if (isSorted()) {
                if (fromIndex < toIndex) {
                    byte prev = elements[fromIndex];
                    result.add(prev);

                    for (int i = fromIndex + 1; i < toIndex; i++) {
                        final byte val = elements[i];

                        if (val != prev) {
                            result.add(prev = val);
                        }
                    }
                }
            } else if (toIndex - fromIndex > 512) {
                // Skip repeated values before the boxed hash lookup: adding a value that is already present
                // leaves a HashSet unchanged, so the result (content, capacity, iteration order) is identical.
                // Above 512 elements at least half of them are repeats (only 256 distinct bytes), so this always pays off.
                final boolean[] seen = new boolean[256];
                int distinctCount = 0;

                for (int i = fromIndex; i < toIndex; i++) {
                    final int idx = elements[i] & 0xFF;

                    if (!seen[idx]) {
                        seen[idx] = true;
                        result.add(elements[i]);

                        if (++distinctCount == 256) {
                            break;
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
     * Collects the elements of this stream into a collection created by the given supplier,
     * then closes the stream.
     *
     * @param <C> the type of the resulting collection
     * @param supplier a function that returns a new, empty collection into which results are inserted
     * @return the collection populated with all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null} or returns a non-empty collection
     * @throws NullPointerException if {@code supplier} returns {@code null}
     */
    @Override
    public <C extends Collection<Byte>> C toCollection(final Supplier<? extends C> supplier)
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
     * Collects the elements of this stream into a {@code Multiset<Byte>} and closes the stream.
     * Elements with equal values will have their counts incremented accordingly.
     *
     * @return a {@code Multiset<Byte>} representing element frequencies in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Multiset<Byte> toMultiset() throws IllegalStateException {
        assertNotClosed();

        try {
            final Multiset<Byte> result;

            if (toIndex - fromIndex > 1024) {
                // Count in a 256-entry table first, then add each distinct value once with its count, in first-occurrence
                // order: the backing HashMap receives the same new keys in the same order as with one add per element, so
                // counts, capacity and iteration order are identical. Above 1024 elements at least 3/4 of them are repeats
                // (only 256 distinct bytes), which is where the extra 1.3 KB of tables reliably pays off.
                final int[] counts = new int[256];
                final byte[] firstOccurrenceOrder = new byte[256];
                int distinctCount = 0;

                for (int i = fromIndex; i < toIndex; i++) {
                    if (counts[elements[i] & 0xFF]++ == 0) {
                        firstOccurrenceOrder[distinctCount++] = elements[i];
                    }
                }

                // Same initial capacity as the per-element path uses above 128 elements (min(64, size / 2) == 64): a table
                // sized to distinctCount alone can be smaller than 128 slots, which reorders byte keys in iteration.
                result = N.newMultiset(64);

                for (int i = 0; i < distinctCount; i++) {
                    result.add(firstOccurrenceOrder[i], counts[firstOccurrenceOrder[i] & 0xFF]);
                }
            } else {
                // Same small bounded initial capacity as the table path above.
                result = N.newMultiset(N.min(64, (toIndex - fromIndex) / 2));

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
     * Collects the elements of this stream into a map and closes the stream. Each element is
     * mapped to a key via {@code keyMapper} and a value via {@code valueMapper}. When two
     * elements map to the same key, {@code mergeFunction} resolves the conflict.
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @param <M> the type of the resulting map
     * @param <E> the exception type that {@code keyMapper} may throw
     * @param <E2> the exception type that {@code valueMapper} may throw
     * @param keyMapper function to derive the map key from each element
     * @param valueMapper function to derive the map value from each element
     * @param mergeFunction function to resolve collisions between values with the same key
     * @param mapFactory supplier that creates a new, empty map of the desired type
     * @return a map containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, or
     *         {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if {@code keyMapper} throws
     * @throws E2 if {@code valueMapper} throws
     */
    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.ByteFunction<? extends K, E> keyMapper,
            final Throwables.ByteFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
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
     * Groups the elements of this stream by a key extracted by {@code keyMapper}, applies a
     * downstream collector to each group, and closes the stream. The result is a map from
     * each key to the collected value for that group.
     *
     * <p>A {@code null} key is allowed when the map created by {@code mapFactory} permits it.
     *
     * @param <K> the type of map keys
     * @param <D> the type of downstream reduction result
     * @param <M> the type of the resulting map
     * @param <E> the exception type that {@code keyMapper} may throw
     * @param keyMapper function to classify each element into a group key
     * @param downstream collector for aggregating elements within each group
     * @param mapFactory a supplier of a fresh map, either empty or containing only keys mapped to {@code null}.
     *        Each unseen key retains its {@code null} placeholder, which is passed to any non-identity finisher.
     * @return a map from group key to downstream collection result
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream} or {@code mapFactory} is {@code null},
     *         or if {@code mapFactory} returns a map with a non-null value.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if {@code keyMapper} throws
     */
    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.ByteFunction<? extends K, E> keyMapper,
            final Collector<? super Byte, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = Collectors.checkStreamGroupMap(mapFactory.get());

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Byte> downstreamAccumulator = (BiConsumer<Object, ? super Byte>) downstream.accumulator();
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
     * Returns the first element of this stream as an {@code OptionalByte}, or an empty optional
     * if the stream is empty. Closes the stream after the result is determined.
     *
     * @return an {@code OptionalByte} containing the first element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalByte first() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalByte.of(elements[fromIndex]) : OptionalByte.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the last element of this stream as an {@code OptionalByte}, or an empty optional
     * if the stream is empty. Closes the stream after the result is determined.
     *
     * @return an {@code OptionalByte} containing the last element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalByte last() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalByte.of(elements[toIndex - 1]) : OptionalByte.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the element at the given zero-based {@code position} within this stream,
     * or an empty optional if the position is beyond the stream's length. Closes the stream.
     *
     * @param position the zero-based index of the desired element; must be &gt;= 0
     * @return an {@code OptionalByte} containing the element at {@code position}, or empty if out of range
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code position} is negative.
     */
    @Override
    public OptionalByte elementAt(final long position) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        try {
            if (position < toIndex - fromIndex) {
                return OptionalByte.of(elements[fromIndex + (int) position]);
            } else {
                return OptionalByte.empty();
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the single element of this stream, or an empty optional if the stream is empty.
     * Throws {@code TooManyElementsException} if the stream contains more than one element.
     * Closes the stream after the result is determined.
     *
     * @return an {@code OptionalByte} containing the single element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws TooManyElementsException if the stream contains more than one element
     */
    @SuppressWarnings("DuplicateThrows")
    @Override
    public OptionalByte onlyOne() throws IllegalStateException, TooManyElementsException {
        assertNotClosed();

        try {
            final int size = toIndex - fromIndex;

            if (size == 0) {
                return OptionalByte.empty();
            } else if (size == 1) {
                return OptionalByte.of(elements[fromIndex]);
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
     * <pre>{@code
     * byte sum = ByteStream.of((byte) 1, (byte) 2, (byte) 3).reduce((byte) 0, (a, b) -> (byte) (a + b));
     * }</pre>
     *
     * @param identity the identity value for the accumulating function
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public byte reduce(final byte identity, final ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            byte result = identity;

            for (int i = fromIndex; i < toIndex; i++) {
                result = accumulator.applyAsByte(result, elements[i]);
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
     * Performs a reduction on the elements of this stream using an associative accumulation
     * function, returning an {@code OptionalByte} describing the result, or an empty optional
     * if the stream is empty. Closes the stream.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return an {@code OptionalByte} with the reduction result, or empty if stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public OptionalByte reduce(final ByteBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (fromIndex == toIndex) {
                return OptionalByte.empty();
            }

            byte result = elements[fromIndex];

            for (int i = fromIndex + 1; i < toIndex; i++) {
                result = accumulator.applyAsByte(result, elements[i]);
            }

            return OptionalByte.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a mutable reduction on the elements of this stream and closes the stream.
     * A mutable reduction accumulates input elements into a mutable result container.
     * The {@code combiner} is used only in parallel executions and is ignored here.
     *
     * <pre>{@code
     * ByteList list = ByteStream.of((byte) 1, (byte) 2, (byte) 3).collect(ByteList::new, ByteList::add, ByteList::addAll);
     * }</pre>
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new result container
     * @param accumulator a function that folds an element into the result container
     * @param combiner a function that combines two result containers (used in parallel)
     * @return the populated result container
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked once per container, also for an
     *         empty stream; the stream is closed).
     */
    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjByteConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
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
     * Returns the minimum element of this stream, or an empty optional if the stream is empty.
     * If the stream is already sorted, the first element is returned directly; otherwise the
     * minimum is computed in a single pass. Closes the stream.
     *
     * @return an {@code OptionalByte} containing the minimum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalByte min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalByte.empty();
            } else if (isSorted()) {
                return OptionalByte.of(elements[fromIndex]);
            }

            return OptionalByte.of(N.min(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the maximum element of this stream, or an empty optional if the stream is empty.
     * If the stream is already sorted, the last element is returned directly; otherwise the
     * maximum is computed in a single pass. Closes the stream.
     *
     * @return an {@code OptionalByte} containing the maximum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalByte max() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalByte.empty();
            } else if (isSorted()) {
                return OptionalByte.of(elements[toIndex - 1]);
            }

            return OptionalByte.of(N.max(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the k-th largest element of this stream, or an empty optional if the stream
     * contains fewer than {@code k} elements. If the stream is already sorted, the result is
     * obtained by direct index access; otherwise large slices use a 256-bucket counting pass and
     * small slices delegate to {@code N.kthLargest}. Closes the stream.
     *
     * @param k the rank of the desired element (1 = largest, 2 = second largest, etc.); must be positive
     * @return an {@code OptionalByte} containing the k-th largest element, or empty if not enough elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is less than 1.
     */
    @Override
    public OptionalByte kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        try {
            final int len = toIndex - fromIndex;

            if (k > len) {
                return OptionalByte.empty();
            } else if (isSorted()) {
                return OptionalByte.of(elements[toIndex - k]);
            } else if (k == 1) {
                return OptionalByte.of(N.max(elements, fromIndex, toIndex));
            } else if (k == len) {
                return OptionalByte.of(N.min(elements, fromIndex, toIndex));
            } else if (len > 64) {
                final int[] counts = new int[256];

                for (int i = fromIndex; i < toIndex; i++) {
                    counts[elements[i] + 128]++;
                }

                int remaining = k;

                for (int v = 255; v >= 0; v--) {
                    remaining -= counts[v];

                    if (remaining <= 0) {
                        return OptionalByte.of((byte) (v - 128));
                    }
                }
            }

            return OptionalByte.of(N.kthLargest(elements, fromIndex, toIndex, k));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the sum of all elements in this stream as an {@code int}. Closes the stream.
     * Returns 0 if the stream is empty.
     *
     * @return the sum of all elements
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the sum overflows the {@code int} range
     */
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

    /**
     * Returns the arithmetic mean of all elements as an {@code OptionalDouble},
     * or an empty optional if the stream is empty. Closes the stream.
     *
     * @return an {@code OptionalDouble} containing the average, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalDouble average() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalDouble.empty();
            }

            // N.average accumulates into a long, so a large byte stream whose sum exceeds Integer.MAX_VALUE (where sum()
            // throws) still has its well-defined average (matches IteratorByteStream.average and summaryStatistics).
            return OptionalDouble.of(N.average(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the count of elements in this stream and closes the stream.
     * For array-backed streams this is a constant-time operation based on the index range.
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
     * Returns a {@code ByteSummaryStatistics} describing various summary data about the
     * elements of this stream (count, sum, min, max, average), then closes the stream.
     *
     * @return a {@code ByteSummaryStatistics} for all elements in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public ByteSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final int count = toIndex - fromIndex;

            if (count == 0) {
                return new ByteSummaryStatistics();
            }

            long sum = 0;
            byte min;
            byte max;

            if (isSorted()) {
                min = elements[fromIndex];
                max = elements[toIndex - 1];

                for (int i = fromIndex; i < toIndex; i++) {
                    sum += elements[i];
                }
            } else {
                min = Byte.MAX_VALUE;
                max = Byte.MIN_VALUE;

                for (int i = fromIndex; i < toIndex; i++) {
                    final byte v = elements[i];
                    sum += v;

                    if (v < min) {
                        min = v;
                    }

                    if (v > max) {
                        max = v;
                    }
                }
            }

            return new ByteSummaryStatistics(count, min, max, sum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns {@code true} if any element of this stream matches the provided predicate.
     * Evaluates the predicate in encounter order and short-circuits on the first match.
     * Closes the stream after evaluation.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if at least one element matches, {@code false} otherwise (including empty stream)
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.BytePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
     * Returns {@code true} if all elements of this stream match the provided predicate.
     * Evaluates the predicate in encounter order and short-circuits on the first non-match.
     * Returns {@code true} for empty streams. Closes the stream after evaluation.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if all elements match (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.BytePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
     * Returns {@code true} if no element of this stream matches the provided predicate.
     * Evaluates the predicate in encounter order and short-circuits on the first match.
     * Returns {@code true} for empty streams. Closes the stream after evaluation.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return {@code true} if no elements match (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.BytePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
     * Returns the first element matching the given predicate as an {@code OptionalByte},
     * or an empty optional if no match is found. Evaluates elements in encounter order
     * and short-circuits on the first match. Closes the stream after evaluation.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return an {@code OptionalByte} with the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalByte findFirst(final Throwables.BytePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i])) {
                    return OptionalByte.of(elements[i]);
                }
            }

            return OptionalByte.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the last element matching the given predicate as an {@code OptionalByte},
     * or an empty optional if no match is found. Evaluates elements in reverse encounter order
     * and short-circuits on the first match found from the end. Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate the predicate to apply to elements
     * @return an {@code OptionalByte} with the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalByte findLast(final Throwables.BytePredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = toIndex - 1; i >= fromIndex; i--) {
                if (predicate.test(elements[i])) {
                    return OptionalByte.of(elements[i]);
                }
            }

            return OptionalByte.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an {@code IntStream} that contains the same elements as this stream,
     * with each byte value widened to an {@code int}. The resulting stream preserves
     * the sorted order of the original if applicable.
     *
     * @return an {@code IntStream} consisting of the elements of this stream widened to {@code int}
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public IntStream asIntStream() throws IllegalStateException {
        assertNotClosed();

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

            // deep review 2026-12-04 G45 (as G23, ArrayIntStream.asLongStream()): the copy loop runs on locals and moves the
            // cursor once at the end (it wrote the cursor field per element), so the JIT can vectorize the widening copy.
            // This stage runs no callback, so nothing can observe the cursor during the loop.
            @Override
            public int[] toArray() {
                final byte[] src = elements;
                final int from = cursor;
                final int len = toIndex - from;
                final int[] a = new int[len];

                for (int i = 0; i < len; i++) {
                    a[i] = src[from + i];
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

    /**
     * Returns a {@code Stream<Byte>} of the boxed elements of this stream's backing array range, in encounter order.
     * Nothing is copied or boxed until the returned stream is traversed. The sorted state is kept: a sorted stream yields
     * a stream sorted by natural order.
     *
     * @return a {@code Stream<Byte>} of the boxed elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Stream<Byte> boxed() throws IllegalStateException {
        assertNotClosed();

        // deep review 2026-11-30 G45 (sibling of G23's ArrayIntStream.boxed()): array-specific boxed(). The inherited
        // AbstractByteStream.boxed() hands iteratorEx() to the object stream as a plain Iterator<Byte>, so
        // boxed().toList() / toArray() went through the generic adapter (ObjIteratorEx.of(Iterator)) and filled an unsized
        // ArrayList element by element, although the remaining size is known here. Same elements, order, sorted
        // flag/comparator, close-handler chain, O(1) count()/advance() and release of the array on exhaustion as before;
        // only the bulk operations are presized.
        return newStream(new BoxedIterator(elements, fromIndex, toIndex), isSorted(), isSorted() ? BYTE_COMPARATOR : null);
    }

    // Static, with its own array reference (not an anonymous class reading the stream's fields): like the array iterator
    // of iteratorEx(), an exhausted iterator then retains neither the backing array nor this stream.
    private static final class BoxedIterator extends ObjIteratorEx<Byte> {
        private byte[] arr;
        private int cursor;
        private final int endIndex;

        BoxedIterator(final byte[] array, final int startIndex, final int endIndex) {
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
        public Byte next() throws NoSuchElementException {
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
            final byte[] src = arr;

            // Commit only after every store succeeds so the caller can retry with a wider array.
            for (int i = 0, j = cursor; i < len; i++, j++) {
                out[i] = src[j];
            }

            cursor = endIndex;
            arr = null;
            return nullTerminate(result, len);
        }

        @Override
        public List<Byte> toList() {
            final int len = endIndex - cursor;

            if (len <= 0) {
                arr = null;
                return new ArrayList<>(0);
            }

            final List<Byte> result = new ArrayList<>(len);
            final byte[] src = arr;

            for (int i = cursor; i < endIndex; i++) {
                result.add(src[i]);
            }

            cursor = endIndex;
            arr = null;
            return result;
        }
    }

    /**
     * Returns the internal {@code ByteIteratorEx} for this stream, backed directly by the
     * underlying array range. This is an internal method used by the stream implementation.
     *
     * @return a {@code ByteIteratorEx} over the array range {@code [fromIndex, toIndex)}
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    ByteIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return ByteIteratorEx.of(elements, fromIndex, toIndex);
    }

    /**
     * Returns this stream if it is non-empty; otherwise a new stream of the elements of the stream produced by the given
     * supplier. The supplier is only invoked if this stream is empty, and then lazily, when the returned stream is first
     * consumed; a {@code null} result contributes no elements. The returned stream carries a close handler that closes
     * the supplier's stream when the returned stream is closed.
     *
     * @param supplier a supplier of a fallback {@code ByteStream} to use if this stream is empty
     * @return this stream if non-empty; otherwise a stream of the fallback stream's elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    @Override
    public ByteStream appendIfEmpty(final Supplier<? extends ByteStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        return fromIndex == toIndex ? withFallback(null, supplier) : this;
    }

    /**
     * Executes the given action if this stream is empty, then returns a stream with the same
     * elements as this stream. The action is invoked at most once, lazily when the returned
     * stream is consumed.
     *
     * @param action the action to run if this stream has no elements
     * @return a stream equivalent to this stream, with the side-effect action attached if empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public ByteStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return fromIndex == toIndex ? withEmptyAction(null, action) : this;
    }

    /**
     * Returns the underlying array together with its {@code fromIndex} and {@code toIndex}
     * bounds, for use by intermediate operators that can work directly on the backing array.
     * This is an internal optimization method.
     *
     * @return a {@code Tuple3} of the backing array and its inclusive start and exclusive end indices
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected Tuple3<byte[], Integer, Integer> arrayForIntermediateOp() throws IllegalStateException {
        assertNotClosed();

        return Tuple.of(elements, fromIndex, toIndex);
    }

    /**
     * Creates a parallel version of this stream using the given thread pool configuration.
     * Returns a {@link ParallelArrayByteStream} that operates on the same array range.
     *
     * @param maxThreadNum the maximum number of threads to use for parallel execution
     * @param splitStrategy the strategy for splitting work across threads
     * @param asyncExecutor the executor to use for parallel tasks
     * @param cancelUncompletedThreads whether a short-circuiting terminal operation should try to cancel the workers that are
     *        still running
     * @return a parallel {@code ByteStream} backed by the same array range
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected ByteStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelArrayByteStream(elements, fromIndex, toIndex, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    /**
     * Returns an infinite stream that cycles through the elements of this stream repeatedly.
     * The stream will endlessly loop over the elements in the array range. If the array range
     * is empty, an empty stream is returned.
     *
     * <pre>{@code
     * byte[] data = {1, 2, 3};
     * // limit(7) yields: 1, 2, 3, 1, 2, 3, 1
     * ByteStream.of(data).cycled().limit(7).forEach(System.out::println);
     * }</pre>
     *
     * @return an infinite {@code ByteStream} that cycles through the elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public ByteStream cycled() throws IllegalStateException {
        assertNotClosed();

        if (fromIndex == toIndex) {
            return limit(0);
        }

        final class InfiniteCycle extends ByteIteratorEx implements UnboundedCycle {
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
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

        return newStream(new InfiniteCycle(), toIndex - fromIndex <= 1);
    }

    /**
     * Returns a stream that cycles through the elements of this stream exactly {@code rounds} times.
     * The total number of elements in the returned stream equals this stream's element count multiplied by {@code rounds}.
     * If {@code rounds} is 0 an empty stream is returned.
     *
     * <pre>{@code
     * byte[] data = {1, 2, 3};
     * // yields: 1, 2, 3, 1, 2, 3
     * ByteStream.of(data).cycled(2).forEach(System.out::println);
     * }</pre>
     *
     * @param rounds the number of times to cycle through the elements; must be &gt;= 0
     * @return a {@code ByteStream} repeating the elements {@code rounds} times
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code rounds} is negative.
     */
    @Override
    public ByteStream cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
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
    static final class ArrayCycleIterator extends ByteIteratorEx implements PartialCycle {
        private final ArrayCycle<byte[]> cycle;

        ArrayCycleIterator(final byte[] elements, final int fromIndex, final int toIndex, final long rounds) {
            cycle = new ArrayCycle<>(elements, fromIndex, toIndex, rounds);
        }

        @Override
        public boolean hasNext() {
            return cycle.values != null;
        }

        @Override
        public byte nextByte() throws NoSuchElementException {
            final byte[] values = cycle.values;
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
        public byte[] toArray() {
            if (!hasNext()) {
                return N.EMPTY_BYTE_ARRAY;
            }

            final byte[] result = new byte[cycle.arraySize()];
            cycle.copyTo(result, result.length);
            return result;
        }

        @Override
        public ByteList toList() {
            return hasNext() ? ByteList.of(toArray()) : new ByteList();
        }
    }

    /**
     * Returns {@code true} if this stream contains no elements (i.e., {@code fromIndex >= toIndex}).
     * This is a constant-time check against the array bounds.
     *
     * @return {@code true} if the stream is empty, {@code false} otherwise
     */
    @Override
    protected boolean isEmpty() {
        return fromIndex >= toIndex;
    }
}
