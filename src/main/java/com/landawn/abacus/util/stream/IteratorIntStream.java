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
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.IntSummaryStatistics;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.Spliterators;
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
import java.util.stream.StreamSupport;

import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Numbers;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.function.IntToByteFunction;
import com.landawn.abacus.util.function.IntToCharFunction;
import com.landawn.abacus.util.function.IntToFloatFunction;
import com.landawn.abacus.util.function.IntToShortFunction;

/**
 * An iterator-based implementation of IntStream that processes int elements sequentially.
 * It wraps an IntIterator: sequential streams over an iterator-like source (an {@code IntIterator}, a generator,
 * most ranges) are of this class, and so is the result of most intermediate operations of any sequential int
 * stream (a stream over an array starts as an {@code ArrayIntStream}).
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public IntStream factory methods rather than instantiating this class directly.
 *
 * @see IntStream
 * @see IntIteratorEx
 */
class IteratorIntStream extends AbstractIntStream {

    // review 2026-11-26: top()'s init() reads its plain closed flag once per this many source pulls on its batched paths.
    private static final int TOP_CLOSED_CHECK_INTERVAL = 1024;
    // deep review 2026-11-30 G22: a scan loop that runs without emitting (flatmap, flatmapToObj, distinct, top) reads its
    // volatile closeRequested flag once per SCAN_CLOSE_CHECK_MASK + 1 consecutive source pulls. The plain closed flag it
    // reads on every pull may be read only once for the whole loop by the JIT once the source and the callback are
    // inlined, so a close() from another thread (the consumer of a downstream buffered(), say) was never seen by a
    // producer scanning an endless source. Counting in a local keeps the per-element path free of volatile reads.
    // flatMapArray is left with its plain flag: every form of this check slowed its scan loop measurably.
    private static final int SCAN_CLOSE_CHECK_MASK = TOP_CLOSED_CHECK_INTERVAL - 1;
    /** The backing iterator supplying this stream's elements; it is consumed lazily as the stream is traversed. */
    final IntIteratorEx elements;

    //    OptionalInt head;
    //    IntStream tail;

    //    IntStream head2;
    //    OptionalInt tail2;

    /**
     * Constructs an IteratorIntStream from an IntIterator.
     * Creates an unsorted stream with no close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator iterator = IntIterator.of(1, 2, 3, 4, 5);
     * IteratorIntStream stream = new IteratorIntStream(iterator);
     * stream.forEach(System.out::println);   // prints 1, 2, 3, 4, 5
     * }</pre>
     *
     * @param values the int iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorIntStream(final IntIterator values) {
        this(values, null);
    }

    /**
     * Constructs an IteratorIntStream from an IntIterator with close handlers.
     * Creates an unsorted stream that will execute the provided close handlers when closed.
     * The close handlers are invoked in order when the stream's close() method is called,
     * ensuring proper resource cleanup.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator iterator = IntIterator.of(1, 2, 3, 4, 5);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * IteratorIntStream stream = new IteratorIntStream(iterator, closeHandlers);
     * try {
     *     stream.forEach(System.out::println);
     * } finally {
     *     stream.close();   // invokes all close handlers
     * }
     * }</pre>
     *
     * @param values the int iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorIntStream(final IntIterator values, final Collection<LocalRunnable> closeHandlers) {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an IteratorIntStream from an IntIterator with sorting and close handlers.
     * This is the primary constructor that all other constructors delegate to. The sorted flag
     * allows optimization of operations like min(), max(), and distinct() when elements are
     * known to be in natural ascending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a sorted stream with close handlers
     * IntIterator sortedIterator = IntIterator.of(1, 2, 3, 4, 5);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Cleanup complete")));
     *
     * IteratorIntStream stream = new IteratorIntStream(sortedIterator, true, closeHandlers);
     * try {
     *     OptionalInt min = stream.min();           // returns the first element (optimized for sorted input)
     *     System.out.println("Min: " + min.get());  // prints Min: 1
     * } finally {
     *     stream.close();
     * }
     * }</pre>
     *
     * @param values the int iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted in natural order, {@code false} otherwise
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorIntStream(final IntIterator values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);

        checkArgNotNull(values, cs.values);

        elements = IntIteratorEx.of(values);
    }

    @Override
    public IntStream filter(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new IntIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private int next = 0;

            @Override
            public boolean hasNext() {
                if (!hasNext && elements.hasNext()) {
                    next = elements.nextInt();

                    if (predicate.test(next)) {
                        hasNext = true;
                    } else {
                        return scan();
                    }
                }

                return hasNext;
            }

            // The rest of a run of rejected elements. Deep review 2026-11-30 (round 19): stop once the stream is closed
            // - a reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else stops
            // it. The first element is tested in hasNext() itself, without the counter, so that a filter that passes
            // most elements pays nothing for it.
            private boolean scan() {
                int fruitless = 1;

                while (elements.hasNext()) {
                    next = elements.nextInt();

                    if (predicate.test(next)) {
                        hasNext = true;
                        return true;
                    }

                    if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorIntStream.this.isClosed()) {
                        return false;
                    }
                }

                return false;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }

            // deep review 2026-11-30 G22 (hint S18): bulk count() with a loop of its own instead of the inherited loop over
            // this iterator's hasNext()/nextInt(), whose call sites are shared by every int iterator. Same source reads
            // and predicate calls in the same order; when the predicate throws, only the failing element has been
            // consumed beyond the ones already counted. No toList() override here: measured for this stage it gained
            // nothing over the inherited loop (and lost 1.3-1.6x when that loop had seen no other iterator type).
            @Override
            public long count() {
                long result = 0;

                if (hasNext) {
                    hasNext = false;
                    result++;
                }

                while (elements.hasNext()) {
                    if (predicate.test(elements.nextInt())) {
                        result++;
                    }
                }

                return result;
            }
        }, isSorted());
    }

    @Override
    public IntStream takeWhile(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new IntIteratorEx() { //NOSONAR
            private boolean hasMore = true;
            private boolean hasNext = false;
            private int next = 0;

            @Override
            public boolean hasNext() {
                if (!hasNext && hasMore && elements.hasNext()) {
                    next = elements.nextInt();

                    if (predicate.test(next)) {
                        hasNext = true;
                    } else {
                        hasMore = false;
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

                return next;
            }

            // deep review 2026-11-30 G22 (hint S18): bulk count()/toList() (and toArray(), which is built on toList()) with
            // a loop of their own, as count() in filter(..) above: the same source reads and predicate calls in the same
            // order, and the element that fails the predicate is consumed as before.
            @Override
            public long count() {
                long result = 0;

                if (hasNext) {
                    hasNext = false;
                    result++;
                }

                while (hasMore && elements.hasNext()) {
                    if (predicate.test(elements.nextInt())) {
                        result++;
                    } else {
                        hasMore = false;
                    }
                }

                return result;
            }

            @Override
            public IntList toList() {
                final IntList result = new IntList();

                if (hasNext) {
                    hasNext = false;
                    result.add(next);
                }

                while (hasMore && elements.hasNext()) {
                    final int e = elements.nextInt();

                    if (predicate.test(e)) {
                        result.add(e);
                    } else {
                        hasMore = false;
                    }
                }

                return result;
            }

        }, isSorted());
    }

    @Override
    public IntStream dropWhile(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new IntIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private int next = 0;
            private boolean dropped = false;

            @Override
            public boolean hasNext() {
                if (!dropped) {
                    int fruitless = 0;

                    while (elements.hasNext()) {
                        next = elements.nextInt();

                        if (!predicate.test(next)) {
                            hasNext = true;
                            break;
                        }

                        // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                        // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                        // stops it.
                        if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorIntStream.this.isClosed()) {
                            return false;
                        }
                    }

                    dropped = true;
                    return hasNext;
                }

                return hasNext || elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!dropped && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (hasNext) {
                    hasNext = false;
                    return next;
                }

                return elements.nextInt();
            }

        }, isSorted());
    }

    @Override
    public IntStream map(final IntUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.nextInt());
            }

        }, false);
    }

    @Override
    public CharStream mapToChar(final IntToCharFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new CharIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                return mapper.applyAsChar(elements.nextInt());
            }

        }, false);
    }

    @Override
    public ByteStream mapToByte(final IntToByteFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ByteIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                return mapper.applyAsByte(elements.nextInt());
            }

        }, false);
    }

    @Override
    public ShortStream mapToShort(final IntToShortFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ShortIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                return mapper.applyAsShort(elements.nextInt());
            }

        }, false);
    }

    @Override
    public LongStream mapToLong(final IntToLongFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new LongIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                return mapper.applyAsLong(elements.nextInt());
            }

        }, false);
    }

    @Override
    public FloatStream mapToFloat(final IntToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new FloatIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return mapper.applyAsFloat(elements.nextInt());
            }

        }, false);
    }

    @Override
    public DoubleStream mapToDouble(final IntToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new DoubleIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return mapper.applyAsDouble(elements.nextInt());
            }

        }, false);
    }

    @Override
    public <T> Stream<T> mapToObj(final IntFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return mapper.apply(elements.nextInt());
            }

        }, false, null);
    }

    @Override
    public IntStream flatMap(final IntFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new IntIteratorEx() {
            private IntIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G21: set by closeResource() so an iterator obtained before close() stops instead of
            // emitting the rest of the current (already closed) mapped stream, as flatMapArray/flatmap do. Checked in hasNext()
            // only: an element hasNext() reported before close() is still returned by next*() (StreamFlatMapCleanupReview20261009Test).
            // A plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis, and
            // cur stays producer-owned (only hasNext() clears it), as SequentialMappedStreamHolder requires.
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

                    if (elements.hasNext()) {
                        final IntStream s = mapper.apply(elements.nextInt());

                        // deep review 2026-11-30 (round 8, F-2): as IteratorStream.flatMap (round 5, S-1) and Seq.flatMap. The upstream
                        // itself would be drained and closed by its own flatMap stage (the result silently lost the elements read so far),
                        // and the returned stream itself - the stream whose iterator is this one - would make cur this iterator, so
                        // cur.hasNext() recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage
                        // must not close the stream it is part of.
                        if (s == IteratorIntStream.this || (s instanceof final IteratorIntStream mapped && mapped.elements == this)) {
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
    public IntStream flatmap(final IntFunction<? extends Collection<Integer>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new IntIteratorEx() { //NOSONAR
            private Iterator<Integer> cur = null;
            private boolean closed = false;
            // deep review 2026-11-30 G22: volatile copy of closed, read by the scan loop of hasNext() only and only once
            // per SCAN_CLOSE_CHECK_MASK + 1 pulls. closeResource() writes it last, so a reader that sees it also sees closed.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                int scanned = 0;

                // cur is read once per check: closeResource() may clear it at any time.
                for (Iterator<Integer> curIt = cur; curIt == null || !curIt.hasNext(); curIt = cur) {
                    // Release the exhausted collection even if querying the outer source fails.
                    cur = null;

                    // deep review 2026-11-30 G22 (hint S14): closed is re-checked after elements.hasNext() too (as distinct()
                    // does): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || ((++scanned & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested) || !elements.hasNext() || closed) {
                        return false;
                    }

                    final int nextElement = elements.nextInt();

                    if (closed) {
                        return false;
                    }

                    final Collection<Integer> c = mapper.apply(nextElement);

                    if (closed) {
                        return false;
                    }

                    final boolean nonEmpty = N.notEmpty(c);

                    // deep review 2026-11-30 G22 (hint S14): the mapped collection's isEmpty() and iterator() are user code
                    // too and may close this stream: its iterator is then neither obtained nor polled, and a closeResource()
                    // that already cleared cur is not undone by the assignment below.
                    if (closed) {
                        return false;
                    }

                    if (nonEmpty) {
                        cur = c.iterator();

                        if (closed) {
                            cur = null;
                            return false;
                        }
                    }
                }

                // Review 2026-11-28: as Array*Stream.flatmap - the mapped iterator's hasNext() may itself close this stream.
                if (closed) {
                    cur = null;
                    return false;
                }

                return true;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                Iterator<Integer> c = cur;

                if (closed || ((c == null || !c.hasNext()) && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                c = cur;

                if (closed || c == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Integer v = c.next();
                return v == null ? 0 : v;
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                closeRequested = true;
            }
        };

        return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public IntStream flatMapArray(final IntFunction<int[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new IntIteratorEx() { //NOSONAR
            private int[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Plain field so sequential traversal pays no volatile read per element; nextInt() captures cur locally before bounds checks.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                while (idx >= len) {
                    cur = null;
                    idx = 0;
                    len = 0;

                    // deep review 2026-11-30 G22 (hint S14): closed is re-checked after elements.hasNext() too (as distinct()
                    // does): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || !elements.hasNext() || closed) {
                        return false;
                    }

                    final int nextElement = elements.nextInt();

                    if (closed) {
                        return false;
                    }

                    final int[] mapped = mapper.apply(nextElement);

                    if (closed) {
                        return false;
                    }

                    cur = mapped;
                    len = N.len(mapped);
                    idx = 0;
                }

                return true;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int[] a = cur;
                final int i = idx;

                if (closed || a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                final int ret = a[i];

                if (i + 1 >= a.length) {
                    cur = null;
                    len = 0;
                    idx = 0;
                }

                return ret;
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

        final CharIteratorEx iter = new CharIteratorEx() {
            private CharIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G21: stops this iterator after close(), as in flatMap(IntFunction) above.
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

                    if (elements.hasNext()) {
                        final CharStream s = mapper.apply(elements.nextInt());

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked as in flatMap above; a mapped
                        // stream of another type cannot be the upstream.
                        if (s instanceof final IteratorCharStream mapped && mapped.elements == this) {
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
    public ByteStream flatMapToByte(final IntFunction<? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ByteIteratorEx iter = new ByteIteratorEx() {
            private ByteIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G21: stops this iterator after close(), as in flatMap(IntFunction) above.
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

                    if (elements.hasNext()) {
                        final ByteStream s = mapper.apply(elements.nextInt());

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked as in flatMap above; a mapped
                        // stream of another type cannot be the upstream.
                        if (s instanceof final IteratorByteStream mapped && mapped.elements == this) {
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
    public ShortStream flatMapToShort(final IntFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ShortIteratorEx iter = new ShortIteratorEx() {
            private ShortIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G21: stops this iterator after close(), as in flatMap(IntFunction) above.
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

                    if (elements.hasNext()) {
                        final ShortStream s = mapper.apply(elements.nextInt());

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked as in flatMap above; a mapped
                        // stream of another type cannot be the upstream.
                        if (s instanceof final IteratorShortStream mapped && mapped.elements == this) {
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
    public LongStream flatMapToLong(final IntFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new LongIteratorEx() {
            private LongIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G21: stops this iterator after close(), as in flatMap(IntFunction) above.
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

                    if (elements.hasNext()) {
                        final LongStream s = mapper.apply(elements.nextInt());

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

    @Override
    public FloatStream flatMapToFloat(final IntFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = new FloatIteratorEx() {
            private FloatIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G21: stops this iterator after close(), as in flatMap(IntFunction) above.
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

                    if (elements.hasNext()) {
                        final FloatStream s = mapper.apply(elements.nextInt());

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself - the stream whose iterator is this one - would
                        // make cur this iterator, so cur.hasNext() recursed until StackOverflowError. Checked as in flatMap above; a mapped
                        // stream of another type cannot be the upstream.
                        if (s instanceof final IteratorFloatStream mapped && mapped.elements == this) {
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
    public DoubleStream flatMapToDouble(final IntFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final DoubleIteratorEx iter = new DoubleIteratorEx() {
            private DoubleIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G21: stops this iterator after close(), as in flatMap(IntFunction) above.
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

                    if (elements.hasNext()) {
                        final DoubleStream s = mapper.apply(elements.nextInt());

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

    @Override
    public <T> Stream<T> flatMapToObj(final IntFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new SequentialFlatMapObjIterator<>() {
            private Iterator<? extends T> cur = null;
            private boolean hasMappedStream;

            @Override
            public boolean hasNext() {
                // deep review 2026-11-27 G21: stop after close() instead of emitting the rest of the current (already closed)
                // mapped stream, as flatmapToObj/flatMapArrayToObj do. closeResource() is final in SequentialFlatMapObjIterator,
                // so its own closed flag is read here, in hasNext() only (an element already reported is still returned by next());
                // cur stays producer-owned (only this method clears it).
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

                    if (elements.hasNext()) {
                        final Stream<? extends T> s = mapper.apply(elements.nextInt());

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
    public <T> Stream<T> flatmapToObj(final IntFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private Iterator<? extends T> cur = null;
            private boolean closed = false;
            // deep review 2026-11-30 G22: volatile copy of closed for the scan loop of hasNext() only, as in flatmap above.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                int scanned = 0;

                // cur is read once per check: closeResource() may clear it at any time.
                for (Iterator<? extends T> curIt = cur; curIt == null || !curIt.hasNext(); curIt = cur) {
                    // Release the exhausted collection even if querying the outer source fails.
                    cur = null;

                    // deep review 2026-11-30 G22 (hint S14): closed is re-checked after elements.hasNext() too (as distinct()
                    // does): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || ((++scanned & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested) || !elements.hasNext() || closed) {
                        return false;
                    }

                    final int nextElement = elements.nextInt();

                    if (closed) {
                        return false;
                    }

                    final Collection<? extends T> c = mapper.apply(nextElement);

                    if (closed) {
                        return false;
                    }

                    final boolean nonEmpty = N.notEmpty(c);

                    // deep review 2026-11-30 G22 (hint S14): isEmpty()/iterator() of the mapped collection may close this
                    // stream, as in flatmap(IntFunction) above.
                    if (closed) {
                        return false;
                    }

                    if (nonEmpty) {
                        cur = c.iterator();

                        if (closed) {
                            cur = null;
                            return false;
                        }
                    }
                }

                // Review 2026-11-28: as Array*Stream.flatmap - the mapped iterator's hasNext() may itself close this stream.
                if (closed) {
                    cur = null;
                    return false;
                }

                return true;
            }

            @Override
            public T next() throws NoSuchElementException {
                Iterator<? extends T> c = cur;

                if (closed || ((c == null || !c.hasNext()) && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                c = cur;

                if (closed || c == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return c.next();
            }

            @Override
            public void closeResource() {
                closed = true;
                cur = null;
                closeRequested = true;
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    public IntStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            final IntIteratorEx iter = new IntIteratorEx() { //NOSONAR
                private boolean closed = false;
                // deep review 2026-11-30 G22: volatile copy of closed for the scan loop of hasNext() only (a long run of
                // equal elements is skipped without emitting), as in flatmap above.
                private volatile boolean closeRequested = false;
                private boolean hasNext = false;
                // Latched once the source reports no more elements, like the unsorted branch below: a source that
                // yields more elements later is not read again.
                private boolean exhausted = false;
                private int prev = 0;
                private int next = 0;
                private boolean isFirst = true;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        return false;
                    }

                    if (!hasNext && !exhausted) {
                        int scanned = 0;

                        while (!closed && elements.hasNext()) {
                            if (closed || ((++scanned & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested)) {
                                return false;
                            }

                            next = elements.nextInt();

                            if (closed) {
                                return false;
                            }

                            if (isFirst) {
                                isFirst = false;
                                hasNext = true;
                                break;
                            } else if (next != prev) {
                                hasNext = true;
                                break;
                            }
                        }

                        if (!hasNext && !closed) {
                            exhausted = true;
                        }
                    }

                    return hasNext;
                }

                @Override
                public int nextInt() throws NoSuchElementException {
                    if (closed || (!hasNext && !hasNext())) {
                        hasNext = false;
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    prev = next;

                    return next;
                }

                @Override
                public void closeResource() {
                    closed = true;
                    hasNext = false;
                    closeRequested = true;
                }
            };

            return newStream(iter, isSorted(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
        } else {
            final IntIteratorEx iter = new IntIteratorEx() {
                private IntDistinctSet seen;
                // Latched once the source reports no more elements: the seen-set is released then, so
                // polling a source that later yields more elements would restart with an empty set and emit duplicates.
                private boolean exhausted = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;
                // deep review 2026-11-30 G22: volatile copy of closed for the scan loop of hasNext() only (duplicates are
                // skipped without emitting), as in flatmap above.
                private volatile boolean closeRequested = false;
                private boolean hasNext = false;
                private int next = 0;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        seen = null;
                        return false;
                    }

                    if (!hasNext && !exhausted) {
                        IntDistinctSet s = seen;

                        // The volatile flag is read between batches of pulls only, outside the inner loop (see SCAN_CLOSE_CHECK_MASK).
                        for (;;) {
                            int budget = SCAN_CLOSE_CHECK_MASK + 1;

                            while (budget > 0 && elements.hasNext()) {
                                budget--;

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                final int candidate = elements.nextInt();

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                if (s == null) {
                                    s = new IntDistinctSet(16);
                                    seen = s;
                                }

                                if (s.add(candidate)) {
                                    next = candidate;

                                    if (closed) {
                                        seen = null;
                                        return false;
                                    }

                                    hasNext = true;
                                    break;
                                }
                            }

                            if (hasNext || budget > 0) { // found one, or the source ended
                                break;
                            }

                            if (closeRequested) {
                                seen = null;
                                return false;
                            }
                        }

                        if (!hasNext) {
                            exhausted = true;
                            seen = null;
                        }
                    }

                    return hasNext;
                }

                @Override
                public int nextInt() throws NoSuchElementException {
                    if (closed || (!hasNext && !hasNext())) {
                        hasNext = false;
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    return next;
                }

                @Override
                public void closeResource() {
                    closed = true;
                    hasNext = false;
                    seen = null;
                    closeRequested = true;
                }
            };

            return newStream(iter, false, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
        }
    }

    @Override
    public IntStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(IntIteratorEx.empty(), isSorted());
        }

        return newStream(new IntIteratorEx() { //NOSONAR
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < maxSize && elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cnt >= maxSize) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int next = elements.nextInt();
                cnt++;
                return next;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return cnt >= maxSize || elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cnt >= maxSize) {
                    return;
                }

                if (!elements.supportsFailureAtomicAdvance()) {
                    super.advance(n);
                    return;
                }

                elements.advance(N.min(n, maxSize - cnt));

                cnt = n >= maxSize - cnt ? maxSize : cnt + n;
            }

            // deep review 2026-11-30 (round 8, T-2): exactly advance(n), counted, as IteratorStream.limit (round 7, step):
            // over a failure-atomic upstream its one bulk advance (which consumes nothing if it throws); over any other
            // this iterator read element by element, in this class's own loop (hasNext()/nextInt() are bound
            // statically), as super.advance(n) reads it. The loop has the shape of IntIteratorEx.advanceResumably's.
            @Override
            void advanceResumably(final long n, final long[] left) {
                if (n <= 0 || cnt >= maxSize) {
                    return;
                }

                if (elements.supportsFailureAtomicAdvance()) {
                    try {
                        advance(n);
                    } catch (final Throwable e) {
                        left[0] = n;
                        throw e;
                    }

                    return;
                }

                if (n == 1) {
                    try {
                        if (hasNext()) {
                            nextInt();
                        }
                    } catch (final Throwable e) {
                        left[0] = 1;
                        throw e;
                    }

                    return;
                }

                long rest = n;

                while (rest > 0) {
                    try {
                        if (!hasNext()) {
                            return;
                        }

                        nextInt();
                    } catch (final Throwable e) {
                        left[0] = rest;
                        throw e;
                    }

                    rest--;
                }
            }
        }, isSorted());
    }

    @Override
    public IntStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        //    if (n == 0) {
        //        return newStream(elements, isSorted());
        //    }

        if (n == 0) {
            return this;
        }

        return newStream(new IntIteratorEx() { //NOSONAR
            private long remainingToSkip = n;

            // deep review 2026-11-30 (round 21): remainingToSkip is -1 once the skip has ended without reaching its
            // count, because the source ended inside it or this stream was closed while it was being read (a reader
            // thread of a downstream buffered() or parallel stage runs this walk, where nothing else stops it: skip(n)
            // with a huge n over an endless source read on for ever after close()). The stream has then ended, and the
            // source is not asked again, as in Stream.skip (round 16). A bulk advance of a failure-atomic source does
            // not tell where it stopped: the source is asked as before after it.
            private void skipElements() {
                if (remainingToSkip > 0) {
                    if (elements.supportsFailureAtomicAdvance()) {
                        elements.advance(remainingToSkip);
                    } else {
                        while (remainingToSkip > 0 && elements.hasNext()) {
                            elements.nextInt();
                            remainingToSkip--;

                            // Re-check every 1024 elements: a source can become failure-atomic part-way (cycled() once its first
                            // round is cached), and the rest is then skipped by one advance() instead of element by element.
                            // Round 21: and whether this stream has been closed.
                            if ((remainingToSkip & 1023) == 0 && remainingToSkip > 0) {
                                if (elements.supportsFailureAtomicAdvance()) {
                                    elements.advance(remainingToSkip);
                                    remainingToSkip = 0;
                                    break;
                                }

                                if (IteratorIntStream.this.isClosed()) {
                                    remainingToSkip = -1;
                                    return;
                                }
                            }
                        }

                        if (remainingToSkip > 0) {
                            remainingToSkip = -1; // the source has ended inside the skip
                            return;
                        }
                    }
                    remainingToSkip = 0;
                }
            }

            @Override
            public boolean hasNext() {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        return false;
                    }
                }

                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.nextInt();
            }

            @Override
            public long count() {
                skipElements();

                return remainingToSkip < 0 ? 0 : elements.count();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n2) {
                if (n2 <= 0) {
                    return;
                }

                skipElements();

                if (remainingToSkip < 0) { // round 21: the skip has ended (see skipElements())
                    return;
                }

                elements.advance(n2);
            }

            // deep review 2026-11-30 (round 8, T-2): as advance(n2), as IteratorStream.skip (round 7, step): the rest of the
            // prefix first, then the upstream's own skip - its resumable skip, or its own advance(n) as before if it has
            // one and no resumable one (see ObjIteratorEx.skipKind). upstreamKind: 0 until looked up.
            private int upstreamKind = 0;

            @Override
            void advanceResumably(final long n2, final long[] left) {
                if (n2 <= 0) {
                    return;
                }

                if (remainingToSkip > 0) {
                    left[0] = n2; // a failure while the prefix is skipped skipped nothing of n2
                    skipElements();
                }

                if (remainingToSkip < 0) { // round 21: the skip has ended (see skipElements())
                    return;
                }

                if (upstreamKind == 0) {
                    upstreamKind = ObjIteratorEx.skipKind(elements);
                }

                if (upstreamKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                    ObjIteratorEx.advanceAsBefore(elements, n2, left);
                } else {
                    elements.advanceResumably(n2, left);
                }
            }

            @Override
            public int[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_INT_ARRAY : elements.toArray();
            }

            @Override
            public IntList toList() {
                skipElements();

                return remainingToSkip < 0 ? new IntList() : elements.toList();
            }
        }, isSorted());
    }

    @Override
    public IntStream top(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return top(n, INT_COMPARATOR);
    }

    @Override
    public IntStream top(final int n, final Comparator<? super Integer> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0) {
            return newStream(IntIteratorEx.empty(), true);
        }

        // deep review 2026-11-27 (coordinator, as G14-3/G33-2): the sorted-tail path emits the n largest in this stream's
        // (ascending) order, so its result is marked sorted, as ArrayIntStream.top's sorted tail already is.
        final boolean sortedTail = isSorted() && isSameComparator(comparator, comparator());

        final IntIteratorEx iter = new IntIteratorEx() { //NOSONAR
            // Plain field so sequential traversal pays no volatile read per element; accessors capture aar locally before bounds checks.
            private boolean closed = false;
            // deep review 2026-11-30 G22: volatile copy of closed for the pull loops of init() only, read once per
            // TOP_CLOSED_CHECK_INTERVAL pulls (as in flatmap above): init() reads the whole source without emitting,
            // possibly on another thread than the one that closes.
            private volatile boolean closeRequested = false;
            private boolean initialized = false;
            private int[] aar = N.EMPTY_INT_ARRAY;
            private int cursor = 0;
            private int to = 0;
            private IntList window;
            // Index of the oldest retained value once full; preserve it across failed source pulls.
            private int windowCursor;
            private int[] primitiveHeap;
            private int primitiveHeapSize;
            private Queue<Integer> heap;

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

                cursor = c + 1;
                final int ret = a[c];

                if (c + 1 >= to) {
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

                if (closed) {
                    return 0;
                }

                final long ret = Math.max(0, to - cursor);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_INT_ARRAY;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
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

                if (cursor >= to) {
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

                final int[] a = aar;
                final int t = Math.min(to, a.length);
                final int c = cursor;

                if (closed || c >= t) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_INT_ARRAY;
                    return N.EMPTY_INT_ARRAY;
                }

                // init() fills aar with a new array that this iterator never reads again once it is consumed, so an
                // unconsumed buffer is handed out without a copy.
                final int[] res = c == 0 && t == a.length ? a : N.copyOfRange(a, c, t);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_INT_ARRAY;
                return res;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }

            @SuppressWarnings("deprecation")
            private void init() {
                if (!initialized) {
                    int len = 0;

                    // Keep the window/heap across retries so a failed source read does not drop already-accepted candidates.
                    // Every pull loop stops once closed is set (e.g. from an upstream onEach/peek/map callback during init()):
                    // the window and comparator loops check closed once per TOP_CLOSED_CHECK_INTERVAL pulls, while the natural
                    // primitive-heap loop checks closed per element.
                    if (sortedTail) {
                        while (!closeRequested && !closed && elements.hasNext()) {
                            fillWindow(TOP_CLOSED_CHECK_INTERVAL);
                        }

                        final IntList w = window;

                        if (closed || w == null || w.isEmpty()) {
                            aar = N.EMPTY_INT_ARRAY;
                        } else {
                            final int size = w.size();
                            final int[] raw = w.internalArray();
                            final int wc = Math.min(windowCursor, size);

                            if (wc == 0) {
                                aar = raw;
                            } else {
                                final int[] res = new int[size];
                                final int tail = size - wc;
                                System.arraycopy(raw, wc, res, 0, tail);
                                System.arraycopy(raw, 0, res, tail, wc);
                                aar = res;
                            }

                            len = size;
                        }
                    } else {
                        final Comparator<? super Integer> cmp = comparator;

                        if (cmp == INT_COMPARATOR || cmp == NATURAL_COMPARATOR || (Comparator<?>) cmp == Comparator.naturalOrder()) {
                            // Boxing-free primitive min-heap using the exact PriorityQueue siftUp / poll+offer transitions so
                            // element order matches the comparator heap path identically.
                            int[] h = primitiveHeap;
                            int size = primitiveHeapSize;
                            final int last = n - 1;
                            int pulled = 0;

                            while (!closed && elements.hasNext()) {
                                final int value = elements.nextInt();

                                if (closed || ((++pulled & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested)) {
                                    break;
                                }

                                if (size < n) {
                                    if (h == null) {
                                        h = new int[Math.min(n, 16)];
                                        primitiveHeap = h;
                                    } else if (size == h.length) {
                                        // Grow by doubling, but never ask for more than the largest array the VM allows (review 2026-11-27).
                                        final int newLength = (int) Math.min(Math.min(n, (long) h.length << 1), Integer.MAX_VALUE - 8);

                                        if (newLength <= h.length) {
                                            throw new OutOfMemoryError("Required array size too large");
                                        }

                                        h = Arrays.copyOf(h, newLength);
                                        primitiveHeap = h;
                                    }

                                    siftUp(h, size, value);
                                    primitiveHeapSize = ++size;
                                } else if (value > h[0]) {
                                    if (last > 0) {
                                        siftDown(h, 0, last, h[last]);
                                    }

                                    siftUp(h, last, value);
                                }
                            }

                            if (closed || size == 0) {
                                aar = N.EMPTY_INT_ARRAY;
                            } else {
                                aar = h;
                                len = size;
                            }
                        } else {
                            Queue<Integer> q = heap;

                            if (q == null) {
                                q = new PriorityQueue<>(Math.min(n, 16), cmp);
                                heap = q;
                            }

                            while (!closeRequested && !closed && elements.hasNext()) {
                                offerTopByComparator(elements, q, n, cmp, TOP_CLOSED_CHECK_INTERVAL);
                            }

                            aar = closed ? N.EMPTY_INT_ARRAY : Array.unbox(q.toArray(N.EMPTY_INT_OBJ_ARRAY));
                            len = aar.length;
                        }
                    }

                    if (closed) {
                        aar = N.EMPTY_INT_ARRAY;
                        len = 0;
                    }

                    to = len;
                    window = null;
                    primitiveHeap = null;
                    primitiveHeapSize = 0;
                    heap = null;
                    initialized = true;

                    if (!closed) {
                        // deep review 2026-11-30 (round 9, B3): this stream has been read completely, so it is
                        // closed now, before the first element is returned, as sorted()/reversed() close it once
                        // they have loaded it and as Stream.top does - not only when the returned stream is closed.
                        // Only after a complete read: after a failed read it stays open, so that a retried traversal
                        // resumes, and the close handlers of the returned stream close it. Each handler still runs
                        // once (they are run-once, and a second close() does nothing). A close handler of this
                        // stream that closes the returned stream empties the buffer through closeResource(), and
                        // every accessor re-checks closed after init().
                        IteratorIntStream.this.close();
                    }
                }
            }

            // Pulls at most maxPulls elements per call so init() can check closed between batches without per-element reads.
            private void fillWindow(final int maxPulls) {
                IntList w = window;

                for (int k = 0; k < maxPulls && elements.hasNext(); k++) {
                    final int next = elements.nextInt();

                    if (w == null) {
                        w = new IntList(Math.min(n, 16));
                        window = w;
                    }

                    if (w.size() < n) {
                        w.add(next);
                    } else {
                        w.set(windowCursor, next);

                        if (++windowCursor == n) {
                            windowCursor = 0;
                        }
                    }
                }
            }

            @Override
            public void closeResource() {
                closed = true;
                aar = N.EMPTY_INT_ARRAY;
                to = 0;
                window = null;
                primitiveHeap = null;
                primitiveHeapSize = 0;
                heap = null;
                closeRequested = true;
            }
        };

        return newStream(iter, sortedTail, mergeCloseHandlers(iter::closeResource, closeHandlers(), true)); //NOSONAR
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

    // Kept out of init() so JIT profile pollution from the natural-order loop does not slow custom comparators,
    // and bounded to maxPulls elements per call so init() can check its closed flag between batches.
    private static void offerTopByComparator(final IntIteratorEx iterator, final Queue<Integer> heap, final int n, final Comparator<? super Integer> comparator,
            final int maxPulls) {
        Integer next = null;
        for (int k = 0; k < maxPulls && iterator.hasNext(); k++) {
            next = iterator.nextInt();

            if (heap.size() >= n) {
                if (comparator.compare(next, heap.peek()) > 0) {
                    heap.poll();
                    heap.offer(next);
                }
            } else {
                heap.offer(next);
            }
        }
    }

    @Override
    public IntStream onEach(final IntConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                final int next = elements.nextInt();
                action.accept(next);
                return next;
            }
        }, isSorted());
    }

    @Override
    public <E extends Exception> void forEach(final Throwables.IntConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            while (elements.hasNext()) {
                action.accept(elements.nextInt());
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
            return elements.toArray();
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
            return elements.toList();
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

        return toCollection(Suppliers.ofList());
    }

    @Override
    public Set<Integer> toSet() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            try {
                final Set<Integer> result = Suppliers.<Integer> ofSet().get();

                if (elements.hasNext()) {
                    int prev = elements.nextInt();
                    result.add(prev);

                    while (elements.hasNext()) {
                        final int next = elements.nextInt();

                        if (next != prev) {
                            prev = next;
                            result.add(next);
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

        return toCollection(Suppliers.ofSet());
    }

    @Override
    public <C extends Collection<Integer>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                result.add(elements.nextInt());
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

        return toMultiset(Suppliers.ofMultiset());
    }

    @Override
    public Multiset<Integer> toMultiset(final Supplier<? extends Multiset<Integer>> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final Multiset<Integer> result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                result.add(elements.nextInt());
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
            int next = 0;

            while (elements.hasNext()) {
                next = elements.nextInt();
                Collectors.merge(result, keyMapper.apply(next), valueMapper.apply(next), mergeFunction);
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
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Integer> downstreamAccumulator = (BiConsumer<Object, ? super Integer>) downstream.accumulator();
            final boolean identityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = identityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;
            K key = null;
            Object v = null;
            int next = 0;

            while (elements.hasNext()) {
                next = elements.nextInt();
                // deep review 2026-11-30 (round 12, D1): a null key is an ordinary key, as in Seq.groupTo.
                key = keyMapper.apply(next);

                if ((v = intermediate.get(key)) == null) {
                    v = downstreamSupplier.get();
                    intermediate.put(key, v);
                }

                downstreamAccumulator.accept(v, next);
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
    public int reduce(final int identity, final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            int result = identity;

            while (elements.hasNext()) {
                result = accumulator.applyAsInt(result, elements.nextInt());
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
            if (!elements.hasNext()) {
                return OptionalInt.empty();
            }

            int result = elements.nextInt();

            while (elements.hasNext()) {
                result = accumulator.applyAsInt(result, elements.nextInt());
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

            while (elements.hasNext()) {
                accumulator.accept(result, elements.nextInt());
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
            if (!elements.hasNext()) {
                return OptionalInt.empty();
            } else if (isSorted()) {
                return OptionalInt.of(elements.nextInt());
            }

            int candidate = elements.nextInt();
            int next = 0;

            while (elements.hasNext()) {
                next = elements.nextInt();

                if (next < candidate) {
                    candidate = next;
                }
            }

            return OptionalInt.of(candidate);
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
            if (!elements.hasNext()) {
                return OptionalInt.empty();
            } else if (isSorted()) {
                int next = 0;

                while (elements.hasNext()) {
                    next = elements.nextInt();
                }

                return OptionalInt.of(next);
            }

            int candidate = elements.nextInt();
            int next = 0;

            while (elements.hasNext()) {
                next = elements.nextInt();

                if (next > candidate) {
                    candidate = next;
                }
            }

            return OptionalInt.of(candidate);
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

        // k == 1 is answered here, so the code below never sees k == 1 (its former k == 1 branch was dead).
        if (k == 1) {
            return max();
        }

        try {
            if (isSorted()) {
                // For sorted ascending, kthLargest = (k-1)th from the end.
                // Use a ring buffer of size k while draining the iterator.
                int[] window = null;
                int idx = 0;
                int size = 0;
                while (elements.hasNext()) {
                    final int v = elements.nextInt();
                    if (window == null) {
                        window = new int[Math.min(k, 16)];
                    }
                    if (size < k) {
                        if (size == window.length) {
                            final int newLength = (int) Math.min(Math.min(k, (long) window.length << 1), Integer.MAX_VALUE - 8);

                            if (newLength <= window.length) {
                                throw new OutOfMemoryError("Required array size too large");
                            }

                            window = Arrays.copyOf(window, newLength);
                        }

                        window[size++] = v;
                    } else {
                        window[idx] = v;
                        // Wrap with a compare instead of a per-element integer division ('%' by a non-constant k).
                        if (++idx == k) {
                            idx = 0;
                        }
                    }
                }
                if (size < k) {
                    return OptionalInt.empty();
                }
                return OptionalInt.of(window[idx]);
            }

            if (!elements.hasNext()) {
                return OptionalInt.empty();
            }

            // Primitive min-heap of the k largest values seen so far; avoids boxed Stream<Integer> + PriorityQueue<Integer>.
            int[] heap = new int[Math.min(k, 16)];
            int size = 0;
            final int half = k >>> 1;

            while (elements.hasNext()) {
                final int v = elements.nextInt();
                if (size < k) {
                    if (size == heap.length) {
                        final int newLength = (int) Math.min(Math.min(k, (long) heap.length << 1), Integer.MAX_VALUE - 8);

                        if (newLength <= heap.length) {
                            throw new OutOfMemoryError("Required array size too large");
                        }

                        heap = Arrays.copyOf(heap, newLength);
                    }
                    int i = size++;
                    while (i > 0) {
                        final int parent = (i - 1) >>> 1;
                        final int pVal = heap[parent];
                        if (v >= pVal) {
                            break;
                        }
                        heap[i] = pVal;
                        i = parent;
                    }
                    heap[i] = v;
                } else if (v > heap[0]) {
                    int i = 0;
                    while (i < half) {
                        int child = (i << 1) + 1;
                        int cVal = heap[child];
                        final int right = child + 1;
                        if (right < k && heap[right] < cVal) {
                            child = right;
                            cVal = heap[right];
                        }
                        if (v <= cVal) {
                            break;
                        }
                        heap[i] = cVal;
                        i = child;
                    }
                    heap[i] = v;
                }
            }

            return size < k ? OptionalInt.empty() : OptionalInt.of(heap[0]);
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
            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (signed)

            while (elements.hasNext()) {
                // An iterator-backed stream can hold more than 2^32 elements, so the long accumulator itself can wrap.
                // Math.addExact threw "long overflow" as soon as a PARTIAL sum left the long range,
                // even when the exact total fits the documented int. Same wrap-safe accumulation as average(): detect the
                // wrap with the addExact bit test (no exception, no allocation per element) and count it, so the exact
                // total is carry * 2^64 + sum and the documented ArithmeticException is thrown only for a total outside
                // the int range.
                final int value = elements.nextInt();
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry += value < 0 ? -1 : 1;
                }

                sum = r;
            }

            if (carry != 0) {
                // The exact total carry * 2^64 + sum (with sum in the long range) is at least 2^63 in magnitude, so it
                // cannot fit an int; same message as Math.toIntExact below. Reaching this branch takes more than
                // 2^32 elements, which no unit test can afford (see PrimitiveStreamsReview20260925Test).
                throw new ArithmeticException("integer overflow");
            }

            return Numbers.toIntExact(sum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the arithmetic mean of the elements in this stream as an {@code OptionalDouble}, or an empty
     * {@code OptionalDouble} if the stream is empty. The underlying iterator is fully consumed. Closes the stream.
     *
     * <p>The elements are summed exactly: the {@code long} accumulator's wraps are counted, so the total
     * {@code carry * 2^64 + sum} cannot overflow however many elements there are (a wrap needs more than about
     * 2^32 {@code int} elements). The exact total is then converted to {@code double} and divided by the element count.</p>
     *
     * @return an {@code OptionalDouble} containing the average, or empty if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public OptionalDouble average() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (signed)
            long count = 0;

            do {
                // Detect a long wrap with Math.addExact's bit test (no exception, no allocation per element) and count it,
                // so the exact total is carry * 2^64 + sum. A try/catch around Math.addExact cannot be used: the
                // iterator itself may throw ArithmeticException.
                final int value = elements.nextInt();
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry += value < 0 ? -1 : 1;
                }

                sum = r;
                count++;
            } while (elements.hasNext());

            // Owner decision 2026-11-27 (do not change): keep this rounding - the exact BigInteger total rounded to double, then
            // divided. Routing this overflow path through StreamBase.exactMean (as IteratorLongStream.average() does) was
            // applied in review and rolled back on 2026-11-28; it changes the last bit of some overflowed results.
            // This method is kept identical in IteratorIntStream, IteratorShortStream, IteratorCharStream and IteratorByteStream.
            if (carry == 0) {
                return OptionalDouble.of(((double) sum) / count);
            }

            return OptionalDouble.of(BigInteger.valueOf(carry).shiftLeft(64).add(BigInteger.valueOf(sum)).doubleValue() / count);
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
            return elements.count();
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
            final IntSummaryStatistics result = new IntSummaryStatistics();

            while (elements.hasNext()) {
                result.accept(elements.nextInt());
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
    public <E extends Exception> boolean anyMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextInt())) {
                    return true;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return false;
    }

    @Override
    public <E extends Exception> boolean allMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (!predicate.test(elements.nextInt())) {
                    return false;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return true;
    }

    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextInt())) {
                    return false;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return true;
    }

    @Override
    public <E extends Exception> OptionalInt findFirst(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                final int e = elements.nextInt();

                if (predicate.test(e)) {
                    return OptionalInt.of(e);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return OptionalInt.empty();
    }

    @Override
    public <E extends Exception> OptionalInt findLast(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            boolean hasResult = false;
            int e = 0;
            int result = 0;

            while (elements.hasNext()) {
                e = elements.nextInt();

                if (predicate.test(e)) {
                    result = e;
                    hasResult = true;
                }
            }

            return hasResult ? OptionalInt.of(result) : OptionalInt.empty();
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
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                return elements.nextInt();
            }

            @Override
            public long count() {
                return elements.count();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                elements.advance(n);
            }

            // deep review 2026-11-30 G22 (hint S15): widen the source's own bulk toArray() into one exactly sized long[]
            // instead of growing a LongList element by element and trimming it. This stage runs no callback, so the
            // order of upstream side effects is unchanged.
            @Override
            public long[] toArray() {
                final int[] a = elements.toArray();
                final int len = a.length;

                if (len == 0) {
                    return N.EMPTY_LONG_ARRAY;
                }

                final long[] ret = new long[len];

                for (int i = 0; i < len; i++) {
                    ret[i] = a[i];
                }

                return ret;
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
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return elements.nextInt();
            }

            @Override
            public long count() {
                return elements.count();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                elements.advance(n);
            }

            // deep review 2026-11-30 G22 (hint S15): convert the source's own bulk toList() into one exactly sized float[]
            // instead of growing a FloatList element by element and trimming it: about half the allocation and several
            // times as fast when the source has an exact bulk toList() (array-backed, sorted, reversed, top ...), and no
            // more allocation than before when it has not (toList() rather than toArray(), which would add a trimming
            // copy: an int is as wide as a float, unlike in asLongStream() / asDoubleStream()).
            // This stage runs no callback, so the order of upstream side effects is unchanged.
            // No toList() override: built on toArray() it would allocate the result array on top of the source list,
            // 32-37% more than the inherited toList() for a source without an exact bulk toList() (filter, a plain iterator).
            @SuppressWarnings("deprecation")
            @Override
            public float[] toArray() {
                final IntList list = elements.toList();
                final int len = list.size();

                if (len == 0) {
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final int[] a = list.internalArray();
                final float[] ret = new float[len];

                for (int i = 0; i < len; i++) {
                    ret[i] = a[i];
                }

                return ret;
            }
        }, isSorted());
    }

    @Override
    public DoubleStream asDoubleStream() throws IllegalStateException {
        assertNotClosed();

        return newStream(new DoubleIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return elements.nextInt();
            }

            @Override
            public long count() {
                return elements.count();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                elements.advance(n);
            }

            // deep review 2026-11-30 G22 (hint S15): widen the source's own bulk toArray() into one exactly sized double[]
            // instead of growing a DoubleList element by element and trimming it. This stage runs no callback, so the
            // order of upstream side effects is unchanged.
            @Override
            public double[] toArray() {
                final int[] a = elements.toArray();
                final int len = a.length;

                if (len == 0) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final double[] ret = new double[len];

                for (int i = 0; i < len; i++) {
                    ret[i] = a[i];
                }

                return ret;
            }

            @Override
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }
        }, isSorted());
    }

    @Override
    public java.util.stream.IntStream toJdkStream() throws IllegalStateException {
        assertNotClosed();

        final PrimitiveIterator.OfInt spliterator = new PrimitiveIterator.OfInt() {
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return elements.nextInt();
            }
        };

        //noinspection MagicConstant
        return StreamSupport.intStream(Spliterators.spliteratorUnknownSize(spliterator, DEFAULT_CHARACTERISTICS_PRIMITIVE_JDK_STREAM), isParallel())
                .onClose(this::close);
    }

    /**
     * Returns the backing {@link IntIteratorEx} for internal stream pipeline operations.
     *
     * @return the underlying {@link IntIteratorEx}
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    IntIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return elements;
    }

    @Override
    public IntStream appendIfEmpty(final Supplier<? extends IntStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        final MappedStreamHolder holder = new MappedStreamHolder();

        final IntIteratorEx appendIter = new IntIteratorEx() { //NOSONAR
            private IntIteratorEx iter;
            private Throwable initFailure;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis. Only init() asks the holder, which guards adopting the supplied stream.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    iter = IntIteratorEx.empty();
                    return false;
                }

                if (iter == null) {
                    init();
                }

                return !closed && iter.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (closed) {
                    iter = IntIteratorEx.empty();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    iter = IntIteratorEx.empty();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextInt();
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

            // deep review 2026-11-30 (round 8, T-2): as advance(n), as IteratorStream.appendIfEmpty (round 7, step): the
            // skip of the iterator read (the upstream, or the supplied stream's) - its resumable skip, or its own
            // advance(n) as before if it has one and no resumable one (see ObjIteratorEx.skipKind). iterKind: 0 until
            // looked up; iter does not change once it is set (but to the empty iterator after a close, see above).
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

                final IntIteratorEx it = iter;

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
                    iter = IntIteratorEx.empty();
                    return 0;
                }

                if (iter == null) {
                    init();
                }

                return closed ? 0 : iter.count();
            }

            @Override
            public int[] toArray() {
                if (closed) {
                    iter = IntIteratorEx.empty();
                    return N.EMPTY_INT_ARRAY;
                }

                if (iter == null) {
                    init();
                }

                return closed ? N.EMPTY_INT_ARRAY : iter.toArray();
            }

            @Override
            public IntList toList() {
                if (closed) {
                    iter = IntIteratorEx.empty();
                    return new IntList();
                }

                if (iter == null) {
                    init();
                }

                return closed ? new IntList() : iter.toList();
            }

            private void init() {
                if (iter == null) {
                    if (initFailure != null) {
                        throw rethrowCachedFailure(initFailure);
                    }

                    // Check closed state before probing upstream so closing an unconsumed stream never polls closed resources.
                    if (holder.isClosed()) {
                        iter = IntIteratorEx.empty();
                        return;
                    }

                    final boolean nonEmpty = elements.hasNext();

                    // deep review 2026-11-30 G22 (hint S13, as Seq.appendIfEmpty): an upstream callback may have re-entered
                    // this iterator during that probe and initialized it already. Keep that result, so the supplier is still
                    // invoked at most once and the fallback it supplied is not replaced (and left unclosed) by a second one.
                    if (iter != null) {
                        return;
                    } else if (initFailure != null) {
                        throw rethrowCachedFailure(initFailure);
                    }

                    // The probe may also have closed this stream (as ifEmpty() checks): the supplier is not asked for a
                    // fallback that could only be closed again at once.
                    if (holder.isClosed()) {
                        iter = IntIteratorEx.empty();
                    } else if (nonEmpty) {
                        iter = elements;
                    } else {
                        // Pre-assign so a supplier that re-enters this iterator sees it empty; the supplier is invoked at most once.
                        iter = IntIteratorEx.empty();
                        @SuppressWarnings("resource")
                        IntStream s = null;
                        final IntIteratorEx suppliedIter;
                        try {
                            s = supplier.get();

                            if (s == null || holder.isClosed()) {
                                suppliedIter = IntIteratorEx.empty(); // a null result appends nothing, like defer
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
            }

            @Override
            public void closeResource() {
                closed = true;
            }
        };

        // Child first, as the other appendIfEmpty implementations and flatMap: the supplied stream is closed before the
        // upstream onClose handlers (review 2026-11-27).
        return newStream(appendIter, false, mergeCloseHandlers(() -> {
            appendIter.closeResource();
            holder.close();
        }, closeHandlers(), true));
    }

    @Override
    public IntStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        final IntIteratorEx resultIter = new IntIteratorEx() { //NOSONAR
            private IntIteratorEx iter;
            private boolean closed = false;
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (iter == null) {
                    init();
                }

                return !closed && iter.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextInt();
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

            // deep review 2026-11-30 (round 8, T-2): as advance(n), as IteratorStream.ifEmpty (round 7, step): the
            // upstream's own skip - its resumable skip, or its own advance(n) as before if it has one and no resumable one
            // (see ObjIteratorEx.skipKind). iterKind: 0 until looked up.
            private int iterKind = 0;

            @Override
            void advanceResumably(final long n, final long[] left) {
                if (n <= 0 || closed) {
                    return;
                }

                if (iter == null) {
                    left[0] = n; // a failing first look at the upstream skipped nothing
                    init();
                }

                if (closed) {
                    return;
                }

                final IntIteratorEx it = iter;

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
                    return 0;
                }

                if (iter == null) {
                    init();
                }

                return closed ? 0 : iter.count();
            }

            @Override
            public int[] toArray() {
                if (closed) {
                    return N.EMPTY_INT_ARRAY;
                }

                if (iter == null) {
                    init();
                }

                return closed ? N.EMPTY_INT_ARRAY : iter.toArray();
            }

            @Override
            public IntList toList() {
                if (closed) {
                    return new IntList();
                }

                if (iter == null) {
                    init();
                }

                return closed ? new IntList() : iter.toList();
            }

            private void init() {
                if (iter == null) {
                    if (closed || closeRequested) {
                        closed = true;
                        iter = IntIteratorEx.empty();
                        return;
                    }

                    final boolean empty = !elements.hasNext();

                    if (closed || closeRequested) {
                        closed = true;
                        iter = IntIteratorEx.empty();
                        return;
                    }

                    iter = empty ? IntIteratorEx.empty() : elements;

                    if (empty) {
                        action.run();
                    }
                }
            }

            @Override
            public void closeResource() {
                closed = true;
                closeRequested = true;
            }
        };

        return newStream(resultIter, isSorted(), mergeCloseHandlers(resultIter::closeResource, closeHandlers(), true)); //NOSONAR
    }

    @Override
    protected IntStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorIntStream(elements, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    @Override
    protected boolean isEmpty() {
        return !elements.hasNext();
    }
}
