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
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.ShortList;
import com.landawn.abacus.util.ShortSummaryStatistics;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalShort;
import com.landawn.abacus.util.function.ObjShortConsumer;
import com.landawn.abacus.util.function.ShortBinaryOperator;
import com.landawn.abacus.util.function.ShortConsumer;
import com.landawn.abacus.util.function.ShortFunction;
import com.landawn.abacus.util.function.ShortPredicate;
import com.landawn.abacus.util.function.ShortToIntFunction;
import com.landawn.abacus.util.function.ShortUnaryOperator;

/**
 * An array-backed implementation of ShortStream that provides efficient sequential access to a short array
 * or a portion of it. This implementation is optimized for working with primitive short arrays and offers
 * high performance for operations on contiguous short sequences.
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
 * the public ShortStream factory methods rather than instantiating this class directly.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * short[] data = {1, 2, 3, 4, 5};
 * ShortStream stream = ShortStream.of(data);
 * short max = stream.max().orElse((short) 0);
 *
 * // Filtering and mapping
 * ShortStream evenDoubled = ShortStream.of(data)
 *     .filter(n -> n % 2 == 0)
 *     .map(n -> (short) (n * 2));
 *
 * // Statistical operations
 * ShortStream stats = ShortStream.of(data);
 * ShortSummaryStatistics summary = stats.summaryStatistics();
 * System.out.println("Average: " + summary.getAverage());
 * }</pre>
 *
 * @see ShortStream
 */
class ArrayShortStream extends AbstractShortStream {

    /** The backing array. It is used directly, not copied, so callers must not mutate it afterwards. */
    final short[] elements;

    /** Index of the first element of this stream within {@link #elements}, inclusive. */
    final int fromIndex;

    /** Index one past the last element of this stream within {@link #elements}, exclusive. */
    final int toIndex;

    /**
     * Constructs an ArrayShortStream from the entire short array.
     * This constructor creates a stream that processes all elements in the provided array
     * from index 0 to the end of the array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] data = {1, 2, 3, 4, 5};
     * ShortStream stream = new ArrayShortStream(data);
     * }</pre>
     *
     * @param values the short array to stream over
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayShortStream(final short[] values) throws NullPointerException {
        this(values, 0, values.length);
    }

    /**
     * Constructs an ArrayShortStream from the entire short array with close handlers.
     * The close handlers will be executed when the stream is closed, allowing for
     * resource cleanup or other post-processing operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] data = {1, 2, 3, 4, 5};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * ShortStream stream = new ArrayShortStream(data, handlers);
     * }</pre>
     *
     * @param values the short array to stream over
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayShortStream(final short[] values, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an ArrayShortStream from the entire short array with sorting state and close handlers.
     * The sorted flag indicates whether the array is already in sorted order, which can be used
     * to optimize certain stream operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] sortedData = {1, 2, 3, 4, 5};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * ShortStream stream = new ArrayShortStream(sortedData, true, handlers);
     * }</pre>
     *
     * @param values the short array to stream over
     * @param sorted whether the array elements are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws NullPointerException if {@code values} is {@code null}
     */
    ArrayShortStream(final short[] values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) throws NullPointerException {
        super(sorted, closeHandlers);

        if (values == null) {
            final NullPointerException e = new NullPointerException();
            closeAfterFailure(e);
            throw e;
        }

        elements = values.length == 0 ? N.EMPTY_SHORT_ARRAY : values;
        fromIndex = 0;
        toIndex = values.length;
    }

    /**
     * Constructs an ArrayShortStream from a range within the short array.
     * This allows streaming over a subset of the array elements, from the specified
     * start index (inclusive) to the end index (exclusive).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] data = {1, 2, 3, 4, 5, 6, 7, 8};
     * // Stream over elements from index 2 to 5 (exclusive): {3, 4, 5}
     * ShortStream stream = new ArrayShortStream(data, 2, 5);
     * }</pre>
     *
     * @param values the short array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayShortStream(final short[] values, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, null);
    }

    /**
     * Constructs an ArrayShortStream from a range within the short array with close handlers.
     * Combines range specification with close handler support for resource management.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] data = {1, 2, 3, 4, 5, 6, 7, 8};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over elements from index 2 to 5 with close handlers
     * ShortStream stream = new ArrayShortStream(data, 2, 5, handlers);
     * }</pre>
     *
     * @param values the short array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayShortStream(final short[] values, final int fromIndex, final int toIndex, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        this(values, fromIndex, toIndex, false, closeHandlers);
    }

    /**
     * Constructs an ArrayShortStream from a range within the short array with all configuration options.
     * It provides full control over the stream configuration including range, sorting state, and close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] sortedData = {1, 2, 3, 4, 5, 6, 7, 8};
     * List<LocalRunnable> handlers = new ArrayList<>();
     * handlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * // Stream over sorted elements from index 2 to 6 with close handlers
     * ShortStream stream = new ArrayShortStream(sortedData, 2, 6, true, handlers);
     * }</pre>
     *
     * @param values the short array to stream over
     * @param fromIndex the start index (inclusive) of the range to stream
     * @param toIndex the end index (exclusive) of the range to stream
     * @param sorted whether the array elements in the range are in sorted order
     * @param closeHandlers handlers to execute when the stream is closed, can be null
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     */
    ArrayShortStream(final short[] values, final int fromIndex, final int toIndex, final boolean sorted, final Collection<LocalRunnable> closeHandlers)
            throws IndexOutOfBoundsException {
        super(sorted, closeHandlers);

        checkFromToIndex(fromIndex, toIndex, N.len(values));

        if (values == null || fromIndex == toIndex) {
            elements = N.EMPTY_SHORT_ARRAY;
            this.fromIndex = 0;
            this.toIndex = 0;
        } else {
            elements = values;
            this.fromIndex = fromIndex;
            this.toIndex = toIndex;
        }
    }

    @Override
    public ShortStream filter(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ShortIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private short next;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    while (cursor < toIndex) {
                        final short candidate = elements[cursor++];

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
            public short nextShort() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }

            // deep review 2026-11-30 G39: bulk count()/toArray()/toList() scan the backing array in a loop of their own.
            // The inherited loops call hasNext()/nextShort() through ShortIterator's shared (megamorphic) call sites,
            // which costs two virtual calls per element. Same elements, same predicate calls in the same order, and the
            // same cursor position if the predicate throws.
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
            public short[] toArray() {
                // (toIndex - cursor) + (hasNext ? 1 : 0) is the largest possible result, so the buffer never grows past it.
                final int maxLen = toIndex - cursor + (hasNext ? 1 : 0);
                short[] a = maxLen == 0 ? N.EMPTY_SHORT_ARRAY : new short[Math.min(maxLen, 16)];
                int len = 0;

                if (hasNext) {
                    hasNext = false;
                    a[len++] = next;
                }

                while (cursor < toIndex) {
                    final short candidate = elements[cursor++];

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
            public ShortList toList() {
                return ShortList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public ShortStream takeWhile(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ShortIteratorEx() { //NOSONAR
            private boolean hasMore = true;
            private boolean hasNext = false;
            private short next;
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                if (!hasNext && hasMore && cursor < toIndex) {
                    final short candidate = elements[cursor++];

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
            public short nextShort() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }

            // deep review 2026-11-30 G39: bulk count()/toArray()/toList() with a loop of their own, as in filter(..) above.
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
            public short[] toArray() {
                final int maxLen = (hasMore ? toIndex - cursor : 0) + (hasNext ? 1 : 0);
                short[] a = maxLen == 0 ? N.EMPTY_SHORT_ARRAY : new short[Math.min(maxLen, 16)];
                int len = 0;

                if (hasNext) {
                    hasNext = false;
                    a[len++] = next;
                }

                while (hasMore && cursor < toIndex) {
                    final short candidate = elements[cursor++];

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
            public ShortList toList() {
                return ShortList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public ShortStream dropWhile(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ShortIteratorEx() { //NOSONAR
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
            public short nextShort() throws NoSuchElementException {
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
            public short[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_SHORT_ARRAY;
                }

                final short[] ret = N.copyOfRange(elements, cursor, toIndex);
                cursor = toIndex;
                hasNext = false;
                return ret;
            }

            @Override
            public ShortList toList() {
                return ShortList.of(toArray());
            }

            // deep review 2026-11-30 G39 (as g45): bulk advance, completing the bulk paths above (count/toArray/toList). Only
            // hasNext() runs the predicate, and it consumes nothing of this stage's output, so a failing predicate leaves the
            // position where the element-by-element default would; once the prefix is dropped the rest is a plain index
            // move, which lets a downstream skip(n)/step(n) jump instead of reading every skipped element.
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

    @Override
    public ShortStream step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1 || fromIndex == toIndex) {
            return skip(0);
        }

        return newStream(new ShortIteratorEx() { //NOSONAR
            private final int stepToUse = (int) N.min(step, Integer.MAX_VALUE);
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

                final short res = elements[cursor];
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

            // deep review 2026-12-04 G39 (as G23): the copy loop runs on locals and moves the cursor once at the end (it wrote the
            // cursor field per element); no callback runs here. from + i * stepToUse <= toIndex - 1 for every i < len.
            @Override
            public short[] toArray() {
                final short[] src = elements;
                final int from = cursor;
                final int rem = toIndex - from;
                final int len = rem % stepToUse == 0 ? rem / stepToUse : rem / stepToUse + 1;
                final short[] a = new short[len];

                for (int i = 0; i < len; i++) {
                    a[i] = src[from + i * stepToUse];
                }

                cursor = toIndex;
                return a;
            }

            @Override
            public ShortList toList() {
                return ShortList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public ShortStream map(final ShortUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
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
    public IntStream mapToInt(final ShortToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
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
    public <T> Stream<T> mapToObj(final ShortFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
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

    @Override
    public ShortStream flatMap(final ShortFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ShortIteratorEx iter = new ShortIteratorEx() {
            private int cursor = fromIndex;
            private ShortIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G33: set by closeResource() so an iterator obtained before close() stops instead of
            // emitting the rest of the current (already closed) mapped stream, as flatMapArray/flatmap do. A plain field
            // (no per-element volatile read): a close() from another thread is seen on a best-effort basis, and cur stays
            // producer-owned (only hasNext() clears it), as SequentialMappedStreamHolder requires. Only hasNext() reads it: an
            // element hasNext() already reported before close() is still returned by next*() (StreamFlatMapCleanupReview20261009Test).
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
                        final ShortStream s = mapper.apply(elements[cursor++]);

                        // deep review 2026-11-30 (round 8, F-2): as ArrayStream.flatMap (round 5, S-1) and Seq.flatMap. This stream itself
                        // would be closed by its own flatMap stage after the first mapped round (opening it again for the next element then
                        // failed as "already terminated"), and the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked once per mapped stream,
                        // before it is adopted: this stage must not close the stream it is part of.
                        if (s == ArrayShortStream.this || (s instanceof final IteratorShortStream mapped && mapped.elements == this)) {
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
            public short nextShort() throws NoSuchElementException {
                if ((cur == null || !cur.hasNext()) && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return cur.nextShort();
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

    @Override
    public ShortStream flatmap(final ShortFunction<? extends Collection<Short>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Review 2026-11-27 (I4d, as IteratorShortStream.flatmap): closed flag + closeResource(), so an iterator obtained before
        // close() stops instead of mapping and emitting the remaining elements after the stream is closed.
        final ShortIteratorEx iter = new ShortIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private Iterator<Short> cur = null;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                Iterator<Short> it = cur;

                while (it == null || !it.hasNext()) {
                    // An exhausted iterator can retain the entire mapped collection.
                    cur = null;

                    if (closed || cursor >= toIndex) {
                        return false;
                    }

                    final Collection<Short> c = mapper.apply(elements[cursor++]);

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
            public short nextShort() throws NoSuchElementException {
                if (closed) {
                    cur = null;
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                Iterator<Short> it = cur;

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

                final Short v = it.next();
                return v == null ? (short) 0 : v;
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public ShortStream flatMapArray(final ShortFunction<short[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Review 2026-11-26 (I4d): closed flag + closeResource() as in ArrayIntStream.distinct(), so an iterator obtained
        // before close() stops instead of mapping and emitting the remaining elements after the stream is closed.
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
                        final short[] a = mapper.apply(elements[cursor++]);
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
    public IntStream flatMapToInt(final ShortFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new IntIteratorEx() {
            private int cursor = fromIndex;
            private IntIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G33: stops this iterator after close(), as in flatMap(ShortFunction) above.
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

    @Override
    public <T> Stream<T> flatMapToObj(final ShortFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new SequentialFlatMapObjIterator<>() {
            private int cursor = fromIndex;
            private Iterator<? extends T> cur = null;
            private boolean hasMappedStream;

            @Override
            public boolean hasNext() {
                // deep review 2026-11-27 G33: stop after close() instead of emitting the rest of the current (already closed)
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

    @Override
    public <T> Stream<T> flatmapToObj(final ShortFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // Review 2026-11-27 (I4d, as IteratorShortStream.flatmapToObj): closed flag + closeResource(), so an iterator obtained before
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

    @Override
    public ShortStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (toIndex - fromIndex <= 1) {
            return newStream(elements, fromIndex, toIndex, true);
        }

        if (isSorted()) {
            // Review 2026-11-26 (I4d sibling): closed flag + closeResource() as in the unsorted branches below and the sorted
            // branch of IteratorShortStream.distinct(), so an iterator obtained before close() reports no further elements.
            final ShortIteratorEx iter = new ShortIteratorEx() { //NOSONAR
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
                public short nextShort() throws NoSuchElementException {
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
        } else if (toIndex - fromIndex < 256) {
            // A small input is cheaper to track in a HashSet than in the fixed 8 KB presence table below.
            // Review 2026-11-26 (I4d): closed flag + closeResource() as in ArrayIntStream.distinct(), so an iterator
            // obtained before close() stops instead of emitting the remaining distinct elements after the stream is closed.
            final ShortIteratorEx iter = new ShortIteratorEx() { //NOSONAR
                private Set<Short> seen = null;
                private int cursor = fromIndex;
                private boolean hasNext = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        seen = null;
                        return false;
                    }

                    int c = cursor;

                    if (!hasNext && c < toIndex) {
                        Set<Short> s = seen;

                        if (s == null) {
                            s = N.newHashSet(toIndex - fromIndex);
                            seen = s;
                        }

                        while (c < toIndex) {
                            if (closed) {
                                seen = null;
                                return false;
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
                public short nextShort() throws NoSuchElementException {
                    final int c;

                    if (closed || (!hasNext && !hasNext()) || (c = cursor) >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    final short ret = elements[c];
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
        } else {
            /*
             * One presence bit per possible short value (1024 longs = 8 KB): a first occurrence is kept exactly as a
             * HashSet.add(Short) filter would keep it, without boxing each element or allocating a hash node.
             */
            // Review 2026-11-26 (I4d): closed flag + closeResource() as in ArrayIntStream.distinct(), so an iterator
            // obtained before close() stops instead of emitting the remaining distinct elements after the stream is closed.
            final ShortIteratorEx iter = new ShortIteratorEx() { //NOSONAR
                private long[] seen = null;
                private int cursor = fromIndex;
                private boolean hasNext = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;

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
                            s = new long[1024];
                            seen = s;
                        }

                        while (c < toIndex) {
                            if (closed) {
                                seen = null;
                                return false;
                            }

                            final int bit = elements[c] & 0xFFFF;
                            final long mask = 1L << bit;
                            final int word = bit >>> 6;

                            if ((s[word] & mask) == 0) {
                                s[word] |= mask;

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
                public short nextShort() throws NoSuchElementException {
                    final int c;

                    if (closed || (!hasNext && !hasNext()) || (c = cursor) >= toIndex) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    final short ret = elements[c];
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

    @Override
    public ShortStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (toIndex - fromIndex <= maxSize) {
            return this;
        }

        if (maxSize == 0) {
            return newStream(N.EMPTY_SHORT_ARRAY, 0, 0, true);
        }

        return newStream(elements, fromIndex, (int) (fromIndex + maxSize), isSorted());
    }

    @Override
    public ShortStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0 || fromIndex == toIndex) {
            return this;
        }

        if (n >= toIndex - fromIndex) {
            return newStream(N.EMPTY_SHORT_ARRAY, 0, 0, true);
        } else {
            return newStream(elements, (int) (fromIndex + n), toIndex, isSorted());
        }
    }

    @Override
    public ShortStream top(final int n, final Comparator<? super Short> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0 || fromIndex == toIndex) {
            return newStream(N.EMPTY_SHORT_ARRAY, 0, 0, true);
        }

        final boolean isNatural = comparator == SHORT_COMPARATOR || comparator == NATURAL_COMPARATOR || (Comparator<?>) comparator == Comparator.naturalOrder();
        // Comparators.naturalOrder() (NATURAL_COMPARATOR) stays on N.top, which has its own path and element order
        // for it (see topNatural). The sorted-tail shortcut below keeps r144's condition, which does not accept the
        // JDK Comparator.naturalOrder(): that comparator returns heap order even on a sorted stream.
        final boolean useTopNatural = isNatural && comparator != NATURAL_COMPARATOR;

        if (n >= toIndex - fromIndex) {
            return newStream(elements, fromIndex, toIndex, isSorted());
        } else if (isSorted() && isSameComparator(comparator, comparator())) { // exactly r144's condition
            return newStream(elements, toIndex - n, toIndex, true);
        }

        final ShortIteratorEx iter = new ShortIteratorEx() { //NOSONAR
            private boolean initialized = false;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;
            private short[] aar = N.EMPTY_SHORT_ARRAY;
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
            public short nextShort() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                final short[] a = aar;
                final int c = cursor;

                if (closed || c >= to || c >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final short ret = a[c];
                cursor = c + 1;

                if (c + 1 == to) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_SHORT_ARRAY;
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
                aar = N.EMPTY_SHORT_ARRAY;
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
                    aar = N.EMPTY_SHORT_ARRAY;
                }
            }

            @Override
            public short[] toArray() {
                if (closed) {
                    return N.EMPTY_SHORT_ARRAY;
                }

                if (!initialized) {
                    init();
                }

                final short[] current = aar;
                final int c = cursor;
                final int end = to;

                if (closed || c >= end || end > current.length) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_SHORT_ARRAY;
                    return N.EMPTY_SHORT_ARRAY;
                }

                if (c == 0 && end == current.length) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_SHORT_ARRAY;
                    return current;
                }

                final short[] a = new short[end - c];
                N.copy(current, c, a, 0, end - c);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_SHORT_ARRAY;
                return a;
            }

            @Override
            public ShortList toList() {
                return ShortList.of(toArray());
            }

            @Override
            public void closeResource() {
                closed = true;
                to = 0;
                aar = N.EMPTY_SHORT_ARRAY;
            }

            private void init() {
                if (!initialized) {
                    if (closed) {
                        initialized = true;
                        return;
                    }

                    final short[] selected = useTopNatural ? topNatural(elements, fromIndex, toIndex, n) : N.top(elements, fromIndex, toIndex, n, comparator);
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
    private static short[] topNatural(final short[] a, final int fromIndex, final int toIndex, final int n) {
        final short[] heap = new short[n];

        for (int i = 0; i < n; i++) {
            siftUp(heap, i, a[fromIndex + i]);
        }

        final int last = n - 1;

        for (int i = fromIndex + n; i < toIndex; i++) {
            final short v = a[i];

            if (v > heap[0]) {
                if (last > 0) {
                    siftDown(heap, 0, last, heap[last]);
                }

                siftUp(heap, last, v);
            }
        }

        return heap;
    }

    private static void siftUp(final short[] heap, int k, final short key) {
        while (k > 0) {
            final int parent = (k - 1) >>> 1;
            final short e = heap[parent];

            if (key >= e) {
                break;
            }

            heap[k] = e;
            k = parent;
        }

        heap[k] = key;
    }

    private static void siftDown(final short[] heap, int k, final int n, final short key) {
        final int half = n >>> 1;

        while (k < half) {
            int child = (k << 1) + 1;
            short c = heap[child];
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
    public ShortStream onEach(final ShortConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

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

                final short next = elements[cursor++];
                action.accept(next);

                return next;
            }

            @Override
            public short[] toArray() {
                final int len = toIndex - cursor;
                final short[] a = new short[len];
                int i = 0;

                while (cursor < toIndex) {
                    final short next = elements[cursor++];
                    action.accept(next);

                    a[i++] = next;
                }

                return i == len ? a : N.copyOfRange(a, 0, i);
            }

            @Override
            public ShortList toList() {
                return ShortList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public <E extends Exception> void forEach(final Throwables.ShortConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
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
    protected short[] toArray(final boolean closeStream) throws IllegalStateException {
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
    public ShortList toShortList() throws IllegalStateException {
        assertNotClosed();

        try {
            return ShortList.of(N.copyOfRange(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public List<Short> toList() throws IllegalStateException {
        assertNotClosed();

        try {
            final List<Short> result = new ArrayList<>(toIndex - fromIndex);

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
    public Set<Short> toSet() throws IllegalStateException {
        assertNotClosed();

        try {
            // deep review 2026-11-27 (owner decision): initial capacity capped at 1024 as in the other primitive array streams;
            // a large slice with few distinct values no longer allocates a table sized for all 65536 possible values.
            final Set<Short> result = N.newHashSet(Math.min(toIndex - fromIndex, 1024));

            if (isSorted()) {
                if (fromIndex < toIndex) {
                    short prev = elements[fromIndex];
                    result.add(prev);

                    for (int i = fromIndex + 1; i < toIndex; i++) {
                        final short val = elements[i];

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
                    final int bit = elements[i] & 0xFFFF;
                    final long mask = 1L << bit;
                    final int word = bit >>> 6;

                    if ((seen[word] & mask) == 0) {
                        seen[word] |= mask;
                        result.add(elements[i]);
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
    public <C extends Collection<Short>> C toCollection(final Supplier<? extends C> supplier)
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
     * Above this many elements, an unsorted {@link #toMultiset()} counts into a 65536-slot histogram (256 KB, at most 8
     * times the size of the slice itself) instead of a hash lookup per element; same table and threshold as
     * {@code ArrayCharStream}.
     */
    private static final int TO_MULTISET_HISTOGRAM_THRESHOLD = 16384;

    @Override
    public Multiset<Short> toMultiset() throws IllegalStateException {
        assertNotClosed();

        try {
            final int len = toIndex - fromIndex;
            final Multiset<Short> result = N.newMultiset(N.min(64, len / 2));

            if (isSorted()) {
                int i = fromIndex;
                while (i < toIndex) {
                    final short v = elements[i++];
                    int cnt = 1;
                    while (i < toIndex && elements[i] == v) {
                        cnt++;
                        i++;
                    }
                    result.add(v, cnt);
                }
            } else if (len > TO_MULTISET_HISTOGRAM_THRESHOLD) {
                final int[] counts = new int[65536];
                short[] firstOccurrenceOrder = new short[64];
                int distinctCount = 0;

                for (int i = fromIndex; i < toIndex; i++) {
                    final short value = elements[i];

                    if (counts[value & 0xFFFF]++ == 0) {
                        if (distinctCount == firstOccurrenceOrder.length) {
                            firstOccurrenceOrder = N.copyOf(firstOccurrenceOrder, Math.min(65536, firstOccurrenceOrder.length << 1));
                        }

                        firstOccurrenceOrder[distinctCount++] = value;
                    }
                }

                for (int i = 0; i < distinctCount; i++) {
                    final short value = firstOccurrenceOrder[i];
                    result.add(value, counts[value & 0xFFFF]);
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
    public Multiset<Short> toMultiset(final Supplier<? extends Multiset<Short>> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final Multiset<Short> result = N.requireNonNull(supplier.get(), "supplier returned null");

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
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.ShortFunction<? extends K, E> keyMapper,
            final Throwables.ShortFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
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
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.ShortFunction<? extends K, E> keyMapper,
            final Collector<? super Short, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Short> downstreamAccumulator = (BiConsumer<Object, ? super Short>) downstream.accumulator();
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
    public OptionalShort first() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalShort.of(elements[fromIndex]) : OptionalShort.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalShort last() throws IllegalStateException {
        assertNotClosed();

        try {
            return fromIndex < toIndex ? OptionalShort.of(elements[toIndex - 1]) : OptionalShort.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalShort elementAt(final long position) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(position, cs.position);

        try {
            if (position < toIndex - fromIndex) {
                return OptionalShort.of(elements[fromIndex + (int) position]);
            } else {
                return OptionalShort.empty();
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
    public OptionalShort onlyOne() throws IllegalStateException, TooManyElementsException {
        assertNotClosed();

        try {
            final int size = toIndex - fromIndex;

            if (size == 0) {
                return OptionalShort.empty();
            } else if (size == 1) {
                return OptionalShort.of(elements[fromIndex]);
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
    public short reduce(final short identity, final ShortBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            short result = identity;

            for (int i = fromIndex; i < toIndex; i++) {
                result = accumulator.applyAsShort(result, elements[i]);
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
    public OptionalShort reduce(final ShortBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            if (fromIndex == toIndex) {
                return OptionalShort.empty();
            }

            short result = elements[fromIndex];

            for (int i = fromIndex + 1; i < toIndex; i++) {
                result = accumulator.applyAsShort(result, elements[i]);
            }

            return OptionalShort.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjShortConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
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
    public OptionalShort min() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalShort.empty();
            } else if (isSorted()) {
                return OptionalShort.of(elements[fromIndex]);
            }

            return OptionalShort.of(N.min(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalShort max() throws IllegalStateException {
        assertNotClosed();

        try {
            if (fromIndex == toIndex) {
                return OptionalShort.empty();
            } else if (isSorted()) {
                return OptionalShort.of(elements[toIndex - 1]);
            }

            return OptionalShort.of(N.max(elements, fromIndex, toIndex));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalShort kthLargest(final int k) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(k, cs.k);

        try {
            if (k > toIndex - fromIndex) {
                return OptionalShort.empty();
            } else if (isSorted()) {
                return OptionalShort.of(elements[toIndex - k]);
            }

            return OptionalShort.of(N.kthLargest(elements, fromIndex, toIndex, k));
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

            // N.average accumulates into a long, so a large short stream whose sum exceeds Integer.MAX_VALUE (where sum()
            // throws) still has its well-defined average (matches IteratorShortStream.average and summaryStatistics).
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
    public ShortSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final int count = toIndex - fromIndex;

            if (count == 0) {
                return new ShortSummaryStatistics();
            }

            long sum = 0;
            short min;
            short max;

            if (isSorted()) {
                min = elements[fromIndex];
                max = elements[toIndex - 1];

                for (int i = fromIndex; i < toIndex; i++) {
                    sum += elements[i];
                }
            } else {
                min = Short.MAX_VALUE;
                max = Short.MIN_VALUE;

                for (int i = fromIndex; i < toIndex; i++) {
                    final short v = elements[i];
                    sum += v;

                    if (v < min) {
                        min = v;
                    }

                    if (v > max) {
                        max = v;
                    }
                }
            }

            return new ShortSummaryStatistics(count, min, max, sum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.ShortPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
    public <E extends Exception> boolean allMatch(final Throwables.ShortPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
    public <E extends Exception> boolean noneMatch(final Throwables.ShortPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
    public <E extends Exception> OptionalShort findFirst(final Throwables.ShortPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (predicate.test(elements[i])) {
                    return OptionalShort.of(elements[i]);
                }
            }

            return OptionalShort.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public <E extends Exception> OptionalShort findLast(final Throwables.ShortPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            for (int i = toIndex - 1; i >= fromIndex; i--) {
                if (predicate.test(elements[i])) {
                    return OptionalShort.of(elements[i]);
                }
            }

            return OptionalShort.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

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

            // deep review 2026-12-04 G39 (as G23): the copy loop runs on locals and moves the cursor once at the end (it wrote the
            // cursor field per element), so the JIT can vectorize the widening copy. This stage runs no callback, so
            // nothing can observe the cursor during the loop.
            @Override
            public int[] toArray() {
                final short[] src = elements;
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

    // deep review 2026-11-30 G39: array-specific boxed(). The inherited AbstractShortStream.boxed() hands iteratorEx() to the
    // object stream as a plain Iterator<Short>, so boxed().toList() / toArray() went through the generic adapter
    // (ObjIteratorEx.of(Iterator)) and filled an unsized ArrayList element by element. The remaining size is known here,
    // so the bulk operations are presized. Same elements, order, sorted state, O(1) count()/advance() and release of the
    // array on exhaustion as before.
    @Override
    public Stream<Short> boxed() throws IllegalStateException {
        assertNotClosed();

        return newStream(new BoxedIterator(elements, fromIndex, toIndex), isSorted(), isSorted() ? SHORT_COMPARATOR : null);
    }

    // Static, with its own array reference (not an anonymous class reading the stream's fields): like the array iterator
    // of iteratorEx(), an exhausted iterator then retains neither the backing array nor this stream.
    private static final class BoxedIterator extends ObjIteratorEx<Short> {
        private short[] arr;
        private int cursor;
        private final int endIndex;

        BoxedIterator(final short[] array, final int startIndex, final int endIndex) {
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
        public Short next() throws NoSuchElementException {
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
            final short[] src = arr;

            // An array that cannot hold Short fails on the first store (ArrayStoreException), as Collection.toArray(T[]) does.
            for (int i = 0, j = cursor; i < len; i++, j++) {
                out[i] = (A) (Short) src[j];
            }

            if (out.length > len) {
                out[len] = null;
            }

            cursor = endIndex;
            arr = null;
            return out;
        }

        @Override
        public List<Short> toList() {
            final int len = endIndex - cursor;

            if (len <= 0) {
                arr = null;
                return new ArrayList<>(0);
            }

            final List<Short> result = new ArrayList<>(len);
            final short[] src = arr;

            for (int i = cursor; i < endIndex; i++) {
                result.add(src[i]);
            }

            cursor = endIndex;
            arr = null;
            return result;
        }
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    ShortIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return ShortIteratorEx.of(elements, fromIndex, toIndex);
    }

    @Override
    public ShortStream appendIfEmpty(final Supplier<? extends ShortStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        if (fromIndex == toIndex) {
            final MappedStreamHolder holder = new MappedStreamHolder();

            final ShortIteratorEx appendIter = new ShortIteratorEx() { //NOSONAR
                private ShortIteratorEx iter;
                private Throwable initFailure;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis. Only init() asks the holder, which guards adopting the supplied stream.
                private boolean closed = false;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        iter = ShortIteratorEx.empty();
                        return false;
                    }

                    if (iter == null) {
                        init();
                    }

                    return !closed && iter.hasNext();
                }

                @Override
                public short nextShort() throws NoSuchElementException {
                    if (closed) {
                        iter = ShortIteratorEx.empty();
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    if (iter == null) {
                        init();
                    }

                    if (closed) {
                        iter = ShortIteratorEx.empty();
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    return iter.nextShort();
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

                // deep review 2026-12-04 G39 (as G32, from G28): as IteratorShortStream.appendIfEmpty (round 8, T-2): the supplied
                // stream's own skip - its resumable skip, or its own advance(n) as before if it has one and no resumable one
                // (see ObjIteratorEx.skipKind). Without it this class counted as SKIP_BY_OWN_ADVANCE, so a step(n) whose gap
                // failed inside a supplied stream that is not failure-atomic (a map, say) dropped the rest of the gap, and
                // every later element came from a shifted stride, unlike the iterator-backed appendIfEmpty and the supplied
                // stream on its own. iterKind: 0 until looked up; iter does not change once it is set (but to the empty
                // iterator after a close, which is checked first).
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

                    final ShortIteratorEx it = iter;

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
                        iter = ShortIteratorEx.empty();
                        return 0;
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? 0 : iter.count();
                }

                @Override
                public short[] toArray() {
                    if (closed) {
                        iter = ShortIteratorEx.empty();
                        return N.EMPTY_SHORT_ARRAY;
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? N.EMPTY_SHORT_ARRAY : iter.toArray();
                }

                @Override
                public ShortList toList() {
                    if (closed) {
                        iter = ShortIteratorEx.empty();
                        return new ShortList();
                    }

                    if (iter == null) {
                        init();
                    }

                    return closed ? new ShortList() : iter.toList();
                }

                private void init() {
                    if (iter == null) {
                        if (initFailure != null) {
                            throw rethrowCachedFailure(initFailure);
                        }

                        if (holder.isClosed()) {
                            iter = ShortIteratorEx.empty();
                            return;
                        }

                        // Pre-assign so a supplier that re-enters this iterator sees it empty; the supplier is invoked at most once.
                        iter = ShortIteratorEx.empty();
                        @SuppressWarnings("resource")
                        ShortStream s = null;
                        final ShortIteratorEx suppliedIter;
                        try {
                            s = supplier.get();
                            if (s == null || holder.isClosed()) {
                                suppliedIter = ShortIteratorEx.empty(); // a null result appends nothing, like defer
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

            // Review 2026-11-27 (I4d, as IteratorShortStream.appendIfEmpty): an iterator obtained before close() stops after
            // close(); child first: the supplied stream is closed before the upstream onClose handlers.
            return newStream(appendIter, false, mergeCloseHandlers(() -> {
                appendIter.closeResource();
                holder.close();
            }, closeHandlers(), true));
        } else {
            return this;
        }
    }

    @Override
    public ShortStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (fromIndex == toIndex) {
            final ShortIteratorEx iter = new ShortIteratorEx() { //NOSONAR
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
                public short nextShort() throws NoSuchElementException {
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

    @Override
    protected Tuple3<short[], Integer, Integer> arrayForIntermediateOp() throws IllegalStateException {
        assertNotClosed();

        return Tuple.of(elements, fromIndex, toIndex);
    }

    @Override
    protected ShortStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelArrayShortStream(elements, fromIndex, toIndex, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    @Override
    public ShortStream cycled() throws IllegalStateException {
        assertNotClosed();

        if (fromIndex == toIndex) {
            return limit(0);
        }

        return newStream(new ShortIteratorEx() { //NOSONAR
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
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

    @Override
    public ShortStream cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(rounds, cs.rounds);

        if (rounds == 0 || fromIndex == toIndex) {
            return limit(0);
        } else if (rounds == 1) {
            return skip(0);
        }

        return newStream(new ShortIteratorEx() { //NOSONAR
            private int cursor = fromIndex;
            private long roundsCompleted = 0;

            @Override
            public boolean hasNext() {
                return roundsCompleted < rounds && (cursor < toIndex || rounds - roundsCompleted > 1);
            }

            @Override
            public short nextShort() throws NoSuchElementException {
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
            public short[] toArray() {
                if (!hasNext()) {
                    return N.EMPTY_SHORT_ARRAY;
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
                final short[] result = new short[total];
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
            public ShortList toList() {
                if (!hasNext()) {
                    return new ShortList();
                }

                return ShortList.of(toArray());
            }
        }, toIndex - fromIndex <= 1);
    }

    @Override
    protected boolean isEmpty() {
        return fromIndex >= toIndex;
    }
}
