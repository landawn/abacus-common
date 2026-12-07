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
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharSummaryStatistics;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.CharBinaryOperator;
import com.landawn.abacus.util.function.CharConsumer;
import com.landawn.abacus.util.function.CharFunction;
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.function.CharToIntFunction;
import com.landawn.abacus.util.function.CharUnaryOperator;
import com.landawn.abacus.util.function.ObjCharConsumer;

/**
 * An array-backed implementation of CharStream that provides efficient sequential access to a char array
 * or a portion of it. This implementation is optimized for working with primitive char arrays and offers
 * high performance for operations on contiguous char sequences.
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
 * the public CharStream factory methods rather than instantiating this class directly.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * char[] data = {'a', 'b', 'c', 'd', 'e'};
 * CharStream stream = CharStream.of(data);
 * char max = stream.max().orElse('\0');
 *
 * // Filtering and mapping
 * CharStream uppercased = CharStream.of(data)
 *     .filter(c -> c != 'c')
 *     .map(Character::toUpperCase);
 *
 * // Statistical operations
 * CharStream stats = CharStream.of(data);
 * CharSummaryStatistics summary = stats.summaryStatistics();
 * System.out.println("Average: " + summary.getAverage());
 * }</pre>
 *
 * @see CharStream
 */
class ArrayCharStream extends AbstractCharStream {

    /** The backing array. It is used directly, not copied, so callers must not mutate it afterwards. */
    final char[] elements;

    /** Index of the first element of this stream within {@link #elements}, inclusive. */
    final int fromIndex;

    /** Index one past the last element of this stream within {@link #elements}, exclusive. */
    final int toIndex;

    /**
     * Constructs an ArrayCharStream from the entire char array.
     * This constructor creates a stream that processes all elements in the provided array
     * from index 0 to the end of the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] data = {'a', 'b', 'c', 'd', 'e'};
     * CharStream stream = new ArrayCharStream(data);
     * }</pre>
     *
     * @param values the char array to stream over
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayCharStream(final char[] values) throws NullPointerException {
        this(values, 0, values.length);
    }

    /**
     * Constructs an ArrayCharStream from the entire char array with close handlers.
     * The close handlers will be executed when the stream is closed, allowing for
     * resource cleanup or other post-processing operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] data = {'a', 'b', 'c', 'd', 'e'};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * CharStream stream = new ArrayCharStream(data, handlers);
     * }</pre>
     *
     * @param values the char array to stream over
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayCharStream(final char[] values, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an ArrayCharStream from the entire char array with sorting state and close handlers.
     * The sorted flag indicates whether the array is already in sorted order, which can be used
     * to optimize certain stream operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] sortedData = {'a', 'b', 'c', 'd', 'e'};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * CharStream stream = new ArrayCharStream(sortedData, true, handlers);
     * }</pre>
     *
     * @param values the char array to stream over
     * @param sorted whether the array elements are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayCharStream(final char[] values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        super(sorted, closeHandlers);

        if (values == null) {
            final NullPointerException e = new NullPointerException();
            closeAfterFailure(e);
            throw e;
        }

        elements = values.length == 0 ? N.EMPTY_CHAR_ARRAY : values;
        fromIndex = 0;
        toIndex = values.length;
    }

    /**
     * Constructs an ArrayCharStream from a range within the char array.
     * This allows streaming over a subset of the array elements, from the specified
     * start index (inclusive) to the end index (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] data = {'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'};
     * // Stream over elements from index 2 to 5 (exclusive): {'c', 'd', 'e'}
     * CharStream stream = new ArrayCharStream(data, 2, 5);
     * }</pre>
     *
     * @param values the char array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayCharStream(final char[] values, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, null);
    }

    /**
     * Constructs an ArrayCharStream from a range within the char array with close handlers.
     * Combines range specification with close handler support for resource management.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] data = {'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over elements from index 2 to 5 with close handlers
     * CharStream stream = new ArrayCharStream(data, 2, 5, handlers);
     * }</pre>
     *
     * @param values the char array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayCharStream(final char[] values, final int fromIndex, final int toIndex, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, false, closeHandlers);
    }

    /**
     * Constructs an ArrayCharStream from a range within the char array with all configuration options.
     * It provides full control over the stream configuration including range, sorting state, and close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] sortedData = {'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over sorted elements from index 2 to 6 with close handlers
     * CharStream stream = new ArrayCharStream(sortedData, 2, 6, true, handlers);
     * }</pre>
     *
     * @param values the char array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param sorted whether the array elements in the range are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayCharStream(final char[] values, final int fromIndex, final int toIndex, final boolean sorted, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        super(sorted, closeHandlers);

        checkFromToIndex(fromIndex, toIndex, N.len(values));

        if (values == null || fromIndex == toIndex) {
            elements = N.EMPTY_CHAR_ARRAY;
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
     *
     * @param predicate the non-interfering, stateless predicate to apply to each element
     * @return a new {@code CharStream} containing only matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public CharStream filter(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new CharIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private char next;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    while (cursor < toIndex) {
                        final char candidate = elements[cursor++];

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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }

            // deep review 2026-11-30 G42: bulk count()/toArray()/toList() scan the backing array in a loop of their own.
            // The inherited loops call hasNext()/nextChar() through CharIterator's shared (megamorphic) call sites, which
            // costs two virtual calls per element. Same elements, same predicate calls in the same order, and the same
            // cursor position if the predicate throws.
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
            public char[] toArray() {
                // (toIndex - cursor) + (hasNext ? 1 : 0) is the largest possible result, so the buffer never grows past it.
                final int maxLen = toIndex - cursor + (hasNext ? 1 : 0);
                char[] a = maxLen == 0 ? N.EMPTY_CHAR_ARRAY : new char[Math.min(maxLen, 16)];
                int len = 0;

                if (hasNext) {
                    hasNext = false;
                    a[len++] = next;
                }

                while (cursor < toIndex) {
                    final char candidate = elements[cursor++];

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
            public CharList toList() {
                return CharList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns a stream of elements taken while the predicate holds; stops at the first failure.
     *
     * @param predicate the non-interfering, stateless predicate applied to each element
     * @return a new {@code CharStream} of the initial matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public CharStream takeWhile(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new CharIteratorEx() { //NOSONAR
            private boolean hasMore = true;
            private boolean hasNext = false;
            private char next;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                if (!hasNext && hasMore && cursor < toIndex) {
                    final char candidate = elements[cursor++];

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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }

            // deep review 2026-11-30 G42: bulk count()/toArray()/toList() with a loop of their own, as in filter(..) above.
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
            public char[] toArray() {
                final int maxLen = (hasMore ? toIndex - cursor : 0) + (hasNext ? 1 : 0);
                char[] a = maxLen == 0 ? N.EMPTY_CHAR_ARRAY : new char[Math.min(maxLen, 16)];
                int len = 0;

                if (hasNext) {
                    hasNext = false;
                    a[len++] = next;
                }

                while (hasMore && cursor < toIndex) {
                    final char candidate = elements[cursor++];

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
            public CharList toList() {
                return CharList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns a stream that skips elements while the predicate is {@code true}, then includes all remaining elements.
     *
     * @param predicate the non-interfering, stateless predicate applied during the drop phase
     * @return a new {@code CharStream} with the initial matching prefix removed
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public CharStream dropWhile(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new CharIteratorEx() { //NOSONAR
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
            public char nextChar() throws NoSuchElementException {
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
            public char[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_CHAR_ARRAY;
                }

                final char[] ret = N.copyOfRange(elements, cursor, toIndex);
                cursor = toIndex;
                hasNext = false;
                return ret;
            }

            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }

            // deep review 2026-11-30 G42: bulk advance, completing the bulk paths above (count/toArray/toList). Only hasNext()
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
        }, isSorted());
    }

    /**
     * Returns a stream consisting of every {@code step}-th element of this stream.
     *
     * @param step the distance between successive elements; must be positive
     * @return a {@code CharStream} containing every {@code step}-th element; this stream itself if {@code step} is 1 or the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code step} is less than 1.
     */
    @Override
    public CharStream step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1 || fromIndex == toIndex) {
            return skip(0);
        }

        return newStream(new CharIteratorEx() { //NOSONAR
            private final int stepToUse = (int) N.min(step, Integer.MAX_VALUE);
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

                final char res = elements[cursor];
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

            // deep review 2026-12-04 G42 (as G23-1, ArrayIntStream): the copy loop runs on locals and moves the cursor once at
            // the end (it wrote the cursor field per element); no callback runs here. from + i * stepToUse <= toIndex - 1 for
            // every i < len.
            @Override
            public char[] toArray() {
                final char[] src = elements;
                final int from = cursor;
                final int rem = toIndex - from;
                final int len = rem % stepToUse == 0 ? rem / stepToUse : rem / stepToUse + 1;
                final char[] a = new char[len];

                for (int i = 0; i < len; i++) {
                    a[i] = src[from + i * stepToUse];
                }

                cursor = toIndex;
                return a;
            }

            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Returns a stream consisting of the results of applying the given function to each element.
     *
     * @param mapper the non-interfering, stateless function to apply to each element
     * @return a new {@code CharStream} containing the mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream map(final CharUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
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

    /**
     * Returns an {@code IntStream} consisting of the results of applying the given
     * {@code char}-to-{@code int} mapping function to each element of this stream.
     *
     * @param mapper the non-interfering, stateless function to apply to each element
     * @return a new {@code IntStream} containing the mapped int values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream mapToInt(final CharToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
     * Returns an object-valued {@code Stream} by applying the given function to each element.
     *
     * @param <T> the type of the elements of the returned stream
     * @param mapper the non-interfering, stateless function to apply to each element
     * @return a new {@code Stream<T>} containing the mapped object values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> mapToObj(final CharFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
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
                final List<T> list = new ArrayList<>(len);

                while (cursor < toIndex) {
                    list.add(mapper.apply(elements[cursor++]));
                }

                return list;
            }
        }, false, null);
    }

    /**
     * Returns a stream formed by replacing each element with the contents of a mapped {@code CharStream}.
     * Mapped streams are closed after their contents are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param mapper the non-interfering, stateless function returning a {@code CharStream} for each element
     * @return a new {@code CharStream} consisting of the concatenated mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatMap(final CharFunction<? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = new CharIteratorEx() {
            private int cursor = fromIndex;
            private CharIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G36: set by closeResource() so an iterator obtained before close() stops instead of
            // emitting the rest of the current (already closed) mapped stream, as flatMapArray/flatmap do. A plain field
            // (no per-element volatile read): a close() from another thread is seen on a best-effort basis, and cur stays
            // producer-owned (only hasNext() clears it), as SequentialMappedStreamHolder requires. Only hasNext() checks it:
            // an element hasNext() reported before close() is still returned by nextChar() (pinned by
            // StreamFlatMapCleanupReview20261009Test).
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
                        @SuppressWarnings("resource")
                        final CharStream s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 8, F-2): as ArrayStream.flatMap (round 5, S-1) and Seq.flatMap. This stream itself
                        // would be closed by its own flatMap stage after the first mapped round (opening it again for the next element then
                        // failed as "already terminated"), and the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked once per mapped stream,
                        // before it is adopted: this stage must not close the stream it is part of.
                        if (s == ArrayCharStream.this || (s instanceof final IteratorCharStream mapped && mapped.elements == this)) {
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
            public char nextChar() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextChar();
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
     * Returns a stream formed by replacing each element with the elements of a mapped
     * {@code Collection<Character>}. {@code null} or empty collections contribute no elements.
     * A {@code null} {@link Character} element inside a returned collection is emitted as {@code '\0'}.
     *
     * @param mapper the non-interfering, stateless function returning a collection for each element
     * @return a new {@code CharStream} consisting of the concatenated collection elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatmap(final CharFunction<? extends Collection<Character>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Review 2026-11-27 (I4d, as IteratorCharStream.flatmap): closed flag + closeResource(), so an iterator obtained before
        // close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private Iterator<Character> cur = null;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                Iterator<Character> it = cur;

                while (it == null || !it.hasNext()) {
                    // An exhausted iterator can retain the entire mapped collection.
                    cur = null;

                    if (closed || cursor >= toIndex) {
                        return false;
                    }

                    final Collection<Character> c = mapper.apply(elements[cursor++]);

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
            public char nextChar() throws NoSuchElementException {
                if (closed) {
                    cur = null;
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                Iterator<Character> it = cur;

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

                final Character v = it.next();
                return v == null ? (char) 0 : v;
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
     * Returns a stream formed by replacing each element with the elements of a mapped {@code char[]}.
     * {@code null} or empty arrays contribute no elements.
     *
     * @param mapper the non-interfering, stateless function returning a {@code char[]} for each element
     * @return a new {@code CharStream} consisting of the concatenated array elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatMapArray(final CharFunction<char[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Review 2026-11-26 (I4d): closed flag + closeResource() as in ArrayIntStream.distinct(), so an iterator obtained
        // before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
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
                        final char[] a = mapper.apply(elements[cursor++]);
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

    /**
     * Returns an {@code IntStream} formed by replacing each element with the contents of a mapped {@code IntStream}.
     * Mapped streams are closed after their contents are consumed. {@code null} mapped streams are treated as empty.
     *
     * @param mapper the non-interfering, stateless function returning an {@code IntStream} for each element
     * @return a new {@code IntStream} consisting of the concatenated mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapToInt(final CharFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new IntIteratorEx() {
            private int cursor = fromIndex;
            private IntIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G36: stops this iterator after close(), as in flatMap(CharFunction) above.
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
                        @SuppressWarnings("resource")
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
     * Returns an object-valued {@code Stream<T>} formed by replacing each element with the contents of a mapped
     * {@code Stream<? extends T>}. Mapped streams are closed after consumption. {@code null} mapped streams are empty.
     *
     * @param <T> the type of elements in the returned stream
     * @param mapper the non-interfering, stateless function returning a {@code Stream} for each element
     * @return a new {@code Stream<T>} consisting of the concatenated mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final CharFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new SequentialFlatMapObjIterator<>() {
            private int cursor = fromIndex;
            private Iterator<? extends T> cur = null;
            private boolean hasMappedStream;

            @Override
            public boolean hasNext() {
                // deep review 2026-11-27 G36: stop after close() instead of emitting the rest of the current (already closed)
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
                        @SuppressWarnings("resource")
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
     * Returns an object-valued {@code Stream<T>} formed by replacing each element with the elements of a mapped
     * {@code Collection<? extends T>}. {@code null} or empty collections contribute no elements.
     *
     * @param <T> the type of elements in the returned stream
     * @param mapper the non-interfering, stateless function returning a collection for each element
     * @return a new {@code Stream<T>} consisting of the concatenated collection elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatmapToObj(final CharFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Review 2026-11-27 (I4d, as IteratorCharStream.flatmapToObj): closed flag + closeResource(), so an iterator obtained before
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
     * Uses an optimized adjacent-check for sorted streams, or a presence bitset of seen values otherwise.
     *
     * @return a new {@code CharStream} without duplicate elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public CharStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (toIndex - fromIndex <= 1) {
            return newStream(elements, fromIndex, toIndex, true);
        }

        if (isSorted()) {
            // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in the unsorted branch below and the sorted
            // branch of IteratorCharStream.distinct(), so an iterator obtained before close() reports no further elements.
            final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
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
                public char nextChar() throws NoSuchElementException {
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
             * Tracks seen values in a presence bitset over the char domain instead of a HashSet of boxed
             * Characters: no boxing or hashing per element, and at most 8 KB instead of up to 65536 set entries.
             * The bitset starts at 128 bits and grows on demand, so ASCII-only input keeps it tiny.
             */
            // Review 2026-11-26 (I4d): closed flag + closeResource() as in ArrayIntStream.distinct(), so an iterator
            // obtained before close() stops instead of emitting the remaining distinct elements after the stream is closed.
            final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
                private long[] seen = null;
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
                        long[] s = seen;

                        if (s == null) {
                            s = new long[2];
                            seen = s;
                        }

                        do {
                            if (closed) {
                                seen = null;
                                return false;
                            }

                            final char value = elements[c];
                            final int wordIndex = value >>> 6;

                            if (wordIndex >= s.length) {
                                s = N.copyOf(s, Math.min(1024, Math.max(wordIndex + 1, s.length * 2)));
                                seen = s;
                            }

                            final long bit = 1L << value;

                            if ((s[wordIndex] & bit) == 0) {
                                s[wordIndex] |= bit;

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
                public char nextChar() throws NoSuchElementException {
                    final int c;

                    if (closed || (!hasNext && !hasNext()) || (c = cursor) >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    final char ret = elements[c];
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
     * Returns a stream of no more than {@code maxSize} elements. Implemented as a range restriction.
     *
     * @param maxSize the maximum number of elements; must be &gt;= 0
     * @return a {@code CharStream} truncated to at most {@code maxSize} elements; this stream itself if it has no more than
     *         {@code maxSize} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    @Override
    public CharStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (toIndex - fromIndex <= maxSize) {
            return this;
        }

        if (maxSize == 0) {
            return newStream(N.EMPTY_CHAR_ARRAY, 0, 0, true);
        }

        return newStream(elements, fromIndex, (int) (fromIndex + maxSize), isSorted());
    }

    /**
     * Returns a stream that skips the first {@code n} elements. Implemented as a range offset.
     *
     * @param n the number of leading elements to skip; must be &gt;= 0
     * @return a {@code CharStream} with the first {@code n} elements omitted; this stream itself if {@code n} is zero or
     *         the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public CharStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0 || fromIndex == toIndex) {
            return this;
        }

        if (n >= toIndex - fromIndex) {
            return newStream(N.EMPTY_CHAR_ARRAY, 0, 0, true);
        } else {
            return newStream(elements, (int) (fromIndex + n), toIndex, isSorted());
        }
    }

    /**
     * Returns a stream with the same elements, additionally performing the given action on each
     * element as elements are consumed.
     *
     * @param action the non-interfering action to perform on each element as it is consumed
     * @return a new {@code CharStream} with the side-effect action attached
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public CharStream onEach(final CharConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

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

                final char next = elements[cursor++];
                action.accept(next);

                return next;
            }

            @Override
            public char[] toArray() {
                final int len = toIndex - cursor;
                final char[] a = new char[len];
                int i = 0;

                while (cursor < toIndex) {
                    final char next = elements[cursor++];
                    action.accept(next);

                    a[i++] = next;
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }
        }, isSorted());
    }

    /**
     * Performs the given action for each element in encounter order, then closes the stream.
     *
     * @param <E> the type of exception the action may throw
     * @param action the non-interfering action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    @Override
    public <E extends Exception> void forEach(final Throwables.CharConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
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
     * Returns a copy of the backing array slice. Optionally closes the stream.
     *
     * @param closeStream {@code true} to close the stream after collecting
     * @return a new {@code char[]} containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected char[] toArray(final boolean closeStream) throws IllegalStateException {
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
     * Collects the elements into a {@code CharList} and closes the stream.
     *
     * @return a {@code CharList} containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public CharList toCharList() throws IllegalStateException {
        assertNotClosed();

        try {
            return CharList.of(N.copyOfRange(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Collects the elements into a {@code List<Character>} and closes the stream.
     *
     * @return a mutable {@code List<Character>} containing all elements in encounter order
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public List<Character> toList() throws IllegalStateException {
        assertNotClosed();

        try {
            final List<Character> result = new ArrayList<>(toIndex - fromIndex);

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
     * Collects the elements into a {@code Set<Character>} and closes the stream.
     * Duplicate elements are silently discarded.
     *
     * @return a mutable {@code Set<Character>} containing the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Set<Character> toSet() throws IllegalStateException {
        assertNotClosed();

        try {
            // deep review 2026-11-27 (owner decision): initial capacity capped at 1024 as in the other primitive array streams;
            // a large slice with few distinct values no longer allocates a table sized for all 65536 possible values.
            final Set<Character> result = N.newHashSet(Math.min(toIndex - fromIndex, 1024));

            if (isSorted()) {
                if (fromIndex < toIndex) {
                    char prev = elements[fromIndex];
                    result.add(prev);

                    for (int i = fromIndex + 1; i < toIndex; i++) {
                        final char val = elements[i];

                        if (val != prev) {
                            result.add(prev = val);
                        }
                    }
                }
            } else if (toIndex - fromIndex > 131072) {
                // Skip repeated values before the boxed hash lookup: re-adding a value that is already present leaves a
                // HashSet unchanged, so the result (content, capacity, iteration order) is identical. Above 2 * 65536
                // elements at least half of them are repeats, so the 8 KB presence table always pays off; below that,
                // input with (almost) no repeats measured slower with the table.
                final long[] seen = new long[1024];

                for (int i = fromIndex; i < toIndex; i++) {
                    final char value = elements[i];
                    final long mask = 1L << value;
                    final int word = value >>> 6;

                    if ((seen[word] & mask) == 0) {
                        seen[word] |= mask;
                        result.add(value);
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
     * Collects the elements into a collection created by the given supplier, then closes the stream.
     *
     * @param <C> the type of the resulting collection
     * @param supplier a function that returns a new, empty collection to populate
     * @return the collection populated with all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public <C extends Collection<Character>> C toCollection(final Supplier<? extends C> supplier)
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
     * Above this many elements, an unsorted {@link #toMultiset()} counts into a 65536-slot histogram (256 KB, at most 8 times the
     * size of the slice itself) instead of a hash lookup per element. Measured break-even: about 4,000 elements of text.
     */
    private static final int TO_MULTISET_HISTOGRAM_THRESHOLD = 16384;

    /**
     * Collects the elements into a {@code Multiset<Character>} and closes the stream.
     *
     * @return a {@code Multiset<Character>} representing element frequencies in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Multiset<Character> toMultiset() throws IllegalStateException {
        assertNotClosed();

        try {
            final int len = toIndex - fromIndex;
            // Small bounded initial capacity (a large table for low-cardinality text makes iterating the result slow).
            final Multiset<Character> result = N.newMultiset(N.min(64, len / 2));

            if (isSorted()) {
                // deep review 2026-11-30 G42: equal values are adjacent in a sorted stream, so each run is added once with its
                // length (no histogram, no boxed hash lookup per element), as ArrayShortStream/ArrayIntStream.toMultiset() do.
                // Same keys in the same order with the same counts as element-by-element adds.
                int i = fromIndex;

                while (i < toIndex) {
                    final char value = elements[i++];
                    int count = 1;

                    while (i < toIndex && elements[i] == value) {
                        count++;
                        i++;
                    }

                    result.add(value, count);
                }
            } else if (len > TO_MULTISET_HISTOGRAM_THRESHOLD) {
                // deep review 2026-11-27 G36: count into a 65536-slot histogram, then add each distinct value once with its
                // count, in first-occurrence order, instead of a boxed hash lookup per element (2x to 7x faster on large text,
                // measured 2026-11-27). The backing map receives the same keys in the same order as with element-by-element
                // adds, so the result (counts and iteration order) is unchanged.
                final int[] counts = new int[65536];
                char[] firstOccurrenceOrder = new char[64];
                int distinctCount = 0;

                for (int i = fromIndex; i < toIndex; i++) {
                    final char value = elements[i];

                    if (counts[value]++ == 0) {
                        if (distinctCount == firstOccurrenceOrder.length) {
                            firstOccurrenceOrder = N.copyOf(firstOccurrenceOrder, Math.min(65536, distinctCount * 2));
                        }

                        firstOccurrenceOrder[distinctCount++] = value;
                    }
                }

                for (int i = 0; i < distinctCount; i++) {
                    result.add(firstOccurrenceOrder[i], counts[firstOccurrenceOrder[i]]);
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
     * Collects the elements into a {@code Multiset<Character>} created by the given supplier, then closes the stream.
     *
     * @param supplier a function that returns a new, empty {@code Multiset} to populate
     * @return the {@code Multiset<Character>} populated with all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     */
    @Override
    public Multiset<Character> toMultiset(final Supplier<? extends Multiset<Character>> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final Multiset<Character> result = N.requireNonNull(supplier.get(), "supplier returned null");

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
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}, with collision resolution via
     * {@code mergeFunction}. Closes the stream.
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
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.CharFunction<? extends K, E> keyMapper,
            final Throwables.CharFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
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
     * Groups elements by {@code keyMapper}, applies a downstream collector to each group, and closes the stream.
     *
     * @param <K> the type of map keys
     * @param <D> the type of downstream reduction result
     * @param <M> the type of the resulting map
     * @param <E> the exception type that {@code keyMapper} may throw
     * @param keyMapper function to classify each element into a group key; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream collector for aggregating elements within each group
     * @param mapFactory supplier that creates a new, empty map of the desired type
     * @return a map from group key to downstream collection result
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream} or {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if {@code keyMapper} throws
     */
    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.CharFunction<? extends K, E> keyMapper,
            final Collector<? super Character, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Character> downstreamAccumulator = (BiConsumer<Object, ? super Character>) downstream.accumulator();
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
     * Returns the first element as an {@code OptionalChar}, or empty if the stream is empty. Closes the stream.
     *
     * @return an {@code OptionalChar} containing the first element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalChar first() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalChar.of(elements[fromIndex]) : OptionalChar.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the last element as an {@code OptionalChar}, or empty if the stream is empty. Closes the stream.
     *
     * @return an {@code OptionalChar} containing the last element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalChar last() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalChar.of(elements[toIndex - 1]) : OptionalChar.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the element at the given zero-based {@code position}, or empty if out of range. Closes the stream.
     *
     * @param position the zero-based index of the desired element; must be &gt;= 0
     * @return an {@code OptionalChar} containing the element at {@code position}, or empty if out of range
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code position} is negative.
     */
    @Override
    public OptionalChar elementAt(final long position) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        try {
            if (position < toIndex - fromIndex) {
                return OptionalChar.of(elements[fromIndex + (int) position]);
            } else {
                return OptionalChar.empty();
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the single element as an {@code OptionalChar}, empty if the stream is empty,
     * or throws if more than one element exists. Closes the stream.
     *
     * @return an {@code OptionalChar} containing the single element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws TooManyElementsException if the stream contains more than one element
     */
    @SuppressWarnings("DuplicateThrows")
    @Override
    public OptionalChar onlyOne() throws IllegalStateException, TooManyElementsException {
        assertNotClosed();

        try {
            final int size = toIndex - fromIndex;

            if (size == 0) {
                return OptionalChar.empty();
            } else if (size == 1) {
                return OptionalChar.of(elements[fromIndex]);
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
    public char reduce(final char identity, final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            char result = identity;

            for (int i = fromIndex; i < toIndex; i++) {
                result = accumulator.applyAsChar(result, elements[i]);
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
     * and returns an {@code OptionalChar} describing the reduced value, or empty if the stream is empty.
     * Closes the stream.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return an {@code OptionalChar} containing the result, or empty if the stream has no elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public OptionalChar reduce(final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (fromIndex == toIndex) {
                return OptionalChar.empty();
            }

            char result = elements[fromIndex];

            for (int i = fromIndex + 1; i < toIndex; i++) {
                result = accumulator.applyAsChar(result, elements[i]);
            }

            return OptionalChar.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Performs a mutable reduction on the elements of this stream using the provided supplier,
     * accumulator, and combiner functions, and returns the resulting container. Closes the stream.
     *
     * <pre>{@code
     * CharList list = CharStream.of('a', 'b', 'c').collect(CharList::new, CharList::add, CharList::addAll);
     * }</pre>
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new result container
     * @param accumulator a function that folds an element into the container
     * @param combiner a function that combines two partial containers (used in parallel; ignored here)
     * @return the populated result container
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked once per container, also for an
     *         empty stream; the stream is closed).
     */
    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjCharConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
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
     * Returns the minimum element of this stream, or an empty {@code OptionalChar} if the stream is empty.
     * If the stream is sorted, the minimum is read directly from the first position in constant time;
     * otherwise the entire backing array range is scanned. Closes the stream.
     *
     * @return an {@code OptionalChar} containing the minimum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalChar min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalChar.empty();
            } else if (isSorted()) {
                return OptionalChar.of(elements[fromIndex]);
            }

            return OptionalChar.of(N.min(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the maximum element of this stream, or an empty {@code OptionalChar} if the stream is empty.
     * If the stream is sorted, the maximum is read directly from the last position in constant time;
     * otherwise the entire backing array range is scanned. Closes the stream.
     *
     * @return an {@code OptionalChar} containing the maximum element, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalChar max() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalChar.empty();
            } else if (isSorted()) {
                return OptionalChar.of(elements[toIndex - 1]);
            }

            return OptionalChar.of(N.max(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the k-th largest element of this stream (1-based), or an empty {@code OptionalChar}
     * if the stream contains fewer than {@code k} elements. If the stream is sorted, the result is
     * retrieved via index arithmetic in constant time; otherwise it is selected with a bounded heap,
     * or from a sorted copy of the range when both {@code k} and {@code count - k} are large. The backing
     * array is not modified. Closes the stream.
     *
     * @param k the 1-based rank of the desired largest element (e.g. 1 = largest, 2 = second largest)
     * @return an {@code OptionalChar} containing the k-th largest element, or empty if there are fewer than {@code k} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is not positive.
     */
    @Override
    public OptionalChar kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        try {
            if (k > toIndex - fromIndex) {
                return OptionalChar.empty();
            } else if (isSorted()) {
                return OptionalChar.of(elements[toIndex - k]);
            }

            return OptionalChar.of(N.kthLargest(elements, fromIndex, toIndex, k));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the sum of the char values (treated as unsigned integers) in this stream.
     * Closes the stream.
     *
     * @return the integer sum of all elements in this stream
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
     * Returns the arithmetic average of the elements in this stream as an {@code OptionalDouble},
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

            // N.average accumulates into a long, so a large char stream whose sum exceeds Integer.MAX_VALUE (where sum()
            // throws) still has its well-defined average (matches IteratorCharStream.average and summaryStatistics).
            return OptionalDouble.of(N.average(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the number of elements in this stream. This is a constant-time operation
     * based on the index range of the backing array ({@code toIndex - fromIndex}). Closes the stream.
     *
     * @return the element count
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
     * Returns a {@code CharSummaryStatistics} describing various aggregate values (count, sum, min, max, average)
     * of the elements in this stream. Closes the stream.
     *
     * @return a {@code CharSummaryStatistics} for this stream's elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public CharSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final int count = toIndex - fromIndex;

            if (count == 0) {
                return new CharSummaryStatistics();
            }

            long sum = 0;
            char min;
            char max;

            if (isSorted()) {
                min = elements[fromIndex];
                max = elements[toIndex - 1];

                for (int i = fromIndex; i < toIndex; i++) {
                    sum += elements[i];
                }
            } else {
                min = Character.MAX_VALUE;
                max = Character.MIN_VALUE;

                for (int i = fromIndex; i < toIndex; i++) {
                    final char v = elements[i];
                    sum += v;

                    if (v < min) {
                        min = v;
                    }

                    if (v > max) {
                        max = v;
                    }
                }
            }

            return new CharSummaryStatistics(count, min, max, sum);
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
    public <E extends Exception> boolean anyMatch(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
    public <E extends Exception> boolean allMatch(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
    public <E extends Exception> boolean noneMatch(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
     * Returns the first element that matches the given predicate as an {@code OptionalChar},
     * or empty if no element matches. Iterates the backing array from {@code fromIndex} forward.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return an {@code OptionalChar} containing the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalChar findFirst(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i])) {
                    return OptionalChar.of(elements[i]);
                }
            }

            return OptionalChar.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the last element that matches the given predicate as an {@code OptionalChar},
     * or empty if no element matches. Iterates the backing array from {@code toIndex - 1} backward.
     * Closes the stream.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to stream elements
     * @return an {@code OptionalChar} containing the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws
     */
    @Override
    public <E extends Exception> OptionalChar findLast(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = toIndex - 1; i >= fromIndex; i--) {
                if (predicate.test(elements[i])) {
                    return OptionalChar.of(elements[i]);
                }
            }

            return OptionalChar.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an {@code IntStream} consisting of the {@code int} values of the elements of this stream.
     * Each {@code char} element is widened to an {@code int} without sign-extension.
     *
     * @return an {@code IntStream} with the same elements widened to {@code int}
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

            // deep review 2026-12-04 G42 (as G23-1, ArrayIntStream): the copy loop runs on locals and moves the cursor once at
            // the end (it wrote the cursor field per element), so the JIT can vectorize the widening copy. This stage runs no
            // callback, so nothing can observe the cursor during the loop.
            @Override
            public int[] toArray() {
                final char[] src = elements;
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
     * Returns a {@code Stream<Character>} of this stream's elements, each boxed to a {@code Character}, in the same
     * order and with the same sorted state.
     *
     * @return a {@code Stream<Character>} with the boxed elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    // deep review 2026-11-30 G42: array-specific boxed(). The inherited AbstractCharStream.boxed() hands iteratorEx() to the
    // object stream as a plain Iterator<Character>, so boxed().toList() / toArray() went through the generic adapter
    // (ObjIteratorEx.of(Iterator)) and filled an unsized list element by element. The remaining size is known here, so the
    // bulk operations are presized. Same elements, order, sorted state, O(1) count()/advance() and release of the array on
    // exhaustion as before.
    @Override
    public Stream<Character> boxed() throws IllegalStateException {
        assertNotClosed();

        return newStream(new BoxedIterator(elements, fromIndex, toIndex), isSorted(), isSorted() ? CHAR_COMPARATOR : null);
    }

    // Static, with its own array reference (not an anonymous class reading the stream's fields): like the array iterator
    // of iteratorEx(), an exhausted iterator then retains neither the backing array nor this stream.
    private static final class BoxedIterator extends ObjIteratorEx<Character> {
        private char[] arr;
        private int cursor;
        private final int endIndex;

        BoxedIterator(final char[] array, final int startIndex, final int endIndex) {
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
        public Character next() throws NoSuchElementException {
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
            final char[] src = arr;

            // An array that cannot hold Character fails on the first store (ArrayStoreException), as Collection.toArray(T[]) does.
            for (int i = 0, j = cursor; i < len; i++, j++) {
                out[i] = (A) (Character) src[j];
            }

            if (out.length > len) {
                out[len] = null;
            }

            cursor = endIndex;
            arr = null;
            return out;
        }

        @Override
        public List<Character> toList() {
            final int len = endIndex - cursor;

            if (len <= 0) {
                arr = null;
                return new ArrayList<>(0);
            }

            final List<Character> result = new ArrayList<>(len);
            final char[] src = arr;

            for (int i = cursor; i < endIndex; i++) {
                result.add(src[i]);
            }

            cursor = endIndex;
            arr = null;
            return result;
        }
    }

    /**
     * Returns a {@code CharIteratorEx} over the elements in this stream's backing array range.
     * This is an internal method used by stream infrastructure.
     *
     * @return a {@code CharIteratorEx} covering [{@code fromIndex}, {@code toIndex}) of the backing array
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    CharIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return CharIteratorEx.of(elements, fromIndex, toIndex);
    }

    /**
     * Returns this stream if it is non-empty, or a new stream that lazily invokes the given supplier
     * on first consumption if this stream is empty. A {@code null} supplier result is treated as an
     * empty stream. Any supplied stream is closed when the returned stream is closed.
     *
     * @param supplier a supplier of a substitute {@code CharStream} to use when this stream is empty
     * @return this stream if non-empty, or a lazy fallback stream otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    @Override
    public CharStream appendIfEmpty(final Supplier<? extends CharStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        if (fromIndex == toIndex) {
            final MappedStreamHolder holder = new MappedStreamHolder();

            final CharIteratorEx appendIter = new CharIteratorEx() { //NOSONAR
                private CharIteratorEx iter;
                private Throwable initFailure;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis. Only init() asks the holder, which guards adopting the supplied stream.
                private boolean closed = false;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        iter = CharIteratorEx.empty();
                        return false;
                    }

                    if (iter == null) {
                        init();
                    }

                    return !closed && iter.hasNext();
                }

                @Override
                public char nextChar() throws NoSuchElementException {
                    if (closed) {
                        iter = CharIteratorEx.empty();
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    if (iter == null) {
                        init();
                    }

                    if (closed) {
                        iter = CharIteratorEx.empty();
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    return iter.nextChar();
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

                // deep review 2026-12-04 G42 (as G28-1, ArrayLongStream): as IteratorCharStream.appendIfEmpty (round 8, T-2): the
                // supplied stream's own skip - its resumable skip, or its own advance(n) as before if it has one and no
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

                    final CharIteratorEx it = iter;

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
                        iter = CharIteratorEx.empty();
                        return 0;
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? 0 : iter.count();
                }

                @Override
                public char[] toArray() {
                    if (closed) {
                        iter = CharIteratorEx.empty();
                        return N.EMPTY_CHAR_ARRAY;
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? N.EMPTY_CHAR_ARRAY : iter.toArray();
                }

                @Override
                public CharList toList() {
                    if (closed) {
                        iter = CharIteratorEx.empty();
                        return new CharList();
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? new CharList() : iter.toList();
                }

                private void init() {
                    if (iter == null) {
                        if (initFailure != null) {
                            throw rethrowCachedFailure(initFailure);
                        }

                        if (holder.isClosed()) {
                            iter = CharIteratorEx.empty();
                            return;
                        }

                        // Pre-assign so a supplier that re-enters this iterator sees it empty; the supplier is invoked at most once.
                        iter = CharIteratorEx.empty();
                        @SuppressWarnings("resource")
                        CharStream s = null;
                        final CharIteratorEx suppliedIter;
                        try {
                            s = supplier.get();
                            if (s == null || holder.isClosed()) {
                                suppliedIter = CharIteratorEx.empty(); // a null result appends nothing, like defer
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

            // Review 2026-11-27 (I4d, as IteratorCharStream.appendIfEmpty): an iterator obtained before close() stops after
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
     * Executes the given action if this stream is empty, then returns a stream with the same
     * elements as this stream. The action is invoked at most once, lazily when the returned
     * stream is consumed.
     *
     * @param action a {@code Runnable} to execute if the stream is empty
     * @return this stream if non-empty, or an empty stream that invokes {@code action} once when iterated
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public CharStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (fromIndex == toIndex) {
            final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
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
                public char nextChar() throws NoSuchElementException {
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
     * This is an internal optimization method.
     *
     * @return a {@code Tuple3} containing the backing {@code char[]}, the inclusive start index, and the exclusive end index
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected Tuple3<char[], Integer, Integer> arrayForIntermediateOp() throws IllegalStateException {
        assertNotClosed();

        return Tuple.of(elements, fromIndex, toIndex);
    }

    /**
     * Returns a new {@link ParallelArrayCharStream} that processes this stream's backing array
     * range in parallel using the specified configuration.
     *
     * @param maxThreadNum the maximum number of threads to use
     * @param splitStrategy the strategy for splitting the work among threads
     * @param asyncExecutor the executor for asynchronous parallel tasks
     * @param cancelUncompletedThreads whether a short-circuiting terminal operation should try to cancel the workers that are
     *        still running
     * @return a parallel {@code CharStream} backed by the same array range
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected CharStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelArrayCharStream(elements, fromIndex, toIndex, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    /**
     * Returns an infinite stream that cycles through the elements of this stream repeatedly.
     * If this stream is empty, the returned stream is also empty.
     *
     * <pre>{@code
     * // CharStream.of('a', 'b', 'c').cycled().limit(7) => 'a', 'b', 'c', 'a', 'b', 'c', 'a'
     * }</pre>
     *
     * @return an infinite {@code CharStream} cycling through the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public CharStream cycled() throws IllegalStateException {
        assertNotClosed();

        if (fromIndex == toIndex) {
            return limit(0);
        }

        return newStream(new CharIteratorEx() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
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
        }, toIndex - fromIndex <= 1);
    }

    /**
     * Returns a stream that cycles through the elements of this stream exactly {@code rounds} times.
     * If {@code rounds} is 0, returns an empty stream. If this stream is empty, the returned stream is empty.
     *
     * <pre>{@code
     * // CharStream.of('a', 'b').cycled(3) => 'a', 'b', 'a', 'b', 'a', 'b'
     * }</pre>
     *
     * @param rounds the number of times to cycle through the elements; must be &gt;= 0
     * @return a {@code CharStream} that repeats the elements of this stream {@code rounds} times
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code rounds} is negative.
     */
    @Override
    public CharStream cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(rounds, cs.rounds);

        if (rounds == 0 || fromIndex == toIndex) {
            return limit(0);
        } else if (rounds == 1) {
            return skip(0);
        }

        return newStream(new CharIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private long roundsCompleted = 0;

            @Override
            public boolean hasNext() {
                return roundsCompleted < rounds && (cursor < toIndex || rounds - roundsCompleted > 1);
            }

            @Override
            public char nextChar() throws NoSuchElementException {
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

                if (cursor >= toIndex) {
                    cursor = fromIndex;
                    roundsCompleted++;
                }

                final int remInCurRound = toIndex - cursor;

                if (n < remInCurRound) {
                    cursor += (int) n;
                    return;
                }

                final long afterCurRound = n - remInCurRound;
                final int len = toIndex - fromIndex;
                final long extraRounds = afterCurRound / len;
                final long remRounds = rounds - 1 - roundsCompleted;

                if (extraRounds >= remRounds) {
                    cursor = toIndex;
                    roundsCompleted = rounds;
                } else {
                    roundsCompleted += 1 + extraRounds;
                    cursor = fromIndex + (int) (afterCurRound % len);
                }
            }

            @Override
            public long count() {
                if (!hasNext()) {
                    return 0L;
                }

                final int len = toIndex - fromIndex;
                final long remInCurRound = toIndex - cursor;
                final long fullRoundsRemaining = rounds - roundsCompleted - 1;
                // Fail fast on long overflow instead of falling back to element-by-element super.count().
                // Compute before consuming, so an overflow leaves the iterator untouched.
                final long total = Math.addExact(remInCurRound, Math.multiplyExact(fullRoundsRemaining, (long) len));
                cursor = toIndex;
                roundsCompleted = rounds;
                return total;
            }

            @Override
            public char[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_CHAR_ARRAY;
                }

                final int len = toIndex - fromIndex;
                final int remInCurRound = toIndex - cursor;
                final long fullRoundsRemaining = rounds - roundsCompleted - 1;
                final long totalLong;

                // deep review 2026-11-27 (owner decision): the size is checked before allocating, so an over-limit result
                // throws the IllegalStateException of repeat(..)/range(..).toArray() (was OutOfMemoryError).
                try {
                    totalLong = Math.addExact(remInCurRound, Math.multiplyExact(fullRoundsRemaining, (long) len));
                } catch (final ArithmeticException e) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE", e);
                }

                if (totalLong > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + totalLong);
                }

                final int total = (int) totalLong;
                final char[] result = new char[total];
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

                cursor = toIndex;
                roundsCompleted = rounds;
                return result;
            }

            @Override
            public CharList toList() {
                if (!hasNext()) {
                    return new CharList();
                }

                return CharList.of(toArray());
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
