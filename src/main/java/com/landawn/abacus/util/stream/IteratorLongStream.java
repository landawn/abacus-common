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

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.LongSummaryStatistics;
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
import java.util.stream.StreamSupport;

import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.LongList;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.function.LongToFloatFunction;

/**
 * An iterator-based implementation of LongStream that processes long elements sequentially.
 * It wraps a LongIterator: sequential streams over an iterator-like source (a {@code LongIterator}, a generator,
 * most ranges) are of this class, and so is the result of most intermediate operations of any sequential long
 * stream (a stream over an array starts as an {@code ArrayLongStream}).
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public LongStream factory methods rather than instantiating this class directly.
 *
 * @see LongStream
 * @see LongIteratorEx
 */
class IteratorLongStream extends AbstractLongStream {

    // review 2026-11-26: top()'s init() reads its plain closed flag once per this many source pulls on its batched paths.
    private static final int TOP_CLOSED_CHECK_INTERVAL = 1024;
    // deep review 2026-11-30 G27: a scan loop that runs without emitting (flatmap, flatmapToObj, distinct, top) reads its
    // volatile closeRequested flag once per SCAN_CLOSE_CHECK_MASK + 1 consecutive source pulls. The plain closed flag it
    // reads on every pull may be read only once for the whole loop by the JIT once the source and the callback are
    // inlined, so a close() from another thread (the consumer of a downstream buffered(), say) was never seen by a
    // producer scanning an endless source. Counting in a local keeps the per-element path free of volatile reads.
    // flatMapArray is left with its plain flag: every form of this check slowed its scan loop measurably.
    private static final int SCAN_CLOSE_CHECK_MASK = TOP_CLOSED_CHECK_INTERVAL - 1;
    /** The backing iterator supplying this stream's elements; it is consumed lazily as the stream is traversed. */
    final LongIteratorEx elements;

    //    OptionalLong head;
    //    LongStream tail;

    //    LongStream head2;
    //    OptionalLong tail2;

    /**
     * Constructs an IteratorLongStream from a LongIterator.
     * Creates an unsorted stream with no close handlers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iterator = LongIterator.of(1L, 2L, 3L, 4L, 5L);
     * IteratorLongStream stream = new IteratorLongStream(iterator);
     * stream.forEach(System.out::println);   // prints 1, 2, 3, 4, 5
     * }</pre>
     *
     * @param values the long iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorLongStream(final LongIterator values) {
        this(values, null);
    }

    /**
     * Constructs an IteratorLongStream from a LongIterator with close handlers.
     * Creates an unsorted stream that will execute the provided close handlers when closed.
     * The close handlers are invoked in order when the stream's close() method is called,
     * ensuring proper resource cleanup.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iterator = LongIterator.of(1L, 2L, 3L, 4L, 5L);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Stream closed")));
     * IteratorLongStream stream = new IteratorLongStream(iterator, closeHandlers);
     * try {
     *     stream.forEach(System.out::println);
     * } finally {
     *     stream.close();   // invokes all close handlers
     * }
     * }</pre>
     *
     * @param values the long iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorLongStream(final LongIterator values, final Collection<LocalRunnable> closeHandlers) {
        this(values, false, closeHandlers);
    }

    /**
     * Constructs an IteratorLongStream from a LongIterator with sorting and close handlers.
     * This is the primary constructor that all other constructors delegate to. The sorted flag
     * allows optimization of operations like min(), max(), and distinct() when elements are
     * known to be in natural ascending order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create a sorted stream with close handlers
     * LongIterator sortedIterator = LongIterator.of(1L, 2L, 3L, 4L, 5L);
     * List<LocalRunnable> closeHandlers = new ArrayList<>();
     * closeHandlers.add(LocalRunnable.wrap((Runnable) () -> System.out.println("Cleanup complete")));
     *
     * IteratorLongStream stream = new IteratorLongStream(sortedIterator, true, closeHandlers);
     * try {
     *     OptionalLong min = stream.min();                // returns the first element (optimized for sorted input)
     *     System.out.println("Min: " + min.getAsLong());  // prints Min: 1
     * } finally {
     *     stream.close();
     * }
     * }</pre>
     *
     * @param values the long iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted in natural order, {@code false} otherwise
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorLongStream(final LongIterator values, final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);

        checkArgNotNull(values, cs.values);

        elements = LongIteratorEx.of(values);
    }

    @Override
    public LongStream filter(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new LongIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private long next = 0;

            @Override
            public boolean hasNext() {
                if (!hasNext && elements.hasNext()) {
                    next = elements.nextLong();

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
                    next = elements.nextLong();

                    if (predicate.test(next)) {
                        hasNext = true;
                        return true;
                    }

                    if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorLongStream.this.isClosed()) {
                        return false;
                    }
                }

                return false;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }

            // deep review 2026-11-30 G27 (hint S18): bulk count() with a loop of its own instead of the inherited loop over
            // this iterator's hasNext()/nextLong(), whose call sites are shared by every long iterator. Same source reads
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
                    if (predicate.test(elements.nextLong())) {
                        result++;
                    }
                }

                return result;
            }
        }, isSorted());
    }

    @Override
    public LongStream takeWhile(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new LongIteratorEx() { //NOSONAR
            private boolean hasMore = true;
            private boolean hasNext = false;
            private long next = 0;

            @Override
            public boolean hasNext() {
                if (!hasNext && hasMore && elements.hasNext()) {
                    next = elements.nextLong();

                    if (predicate.test(next)) {
                        hasNext = true;
                    } else {
                        hasMore = false;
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

                return next;
            }

            // deep review 2026-11-30 G27 (hint S18): bulk count()/toList() (and toArray(), which is built on toList()) with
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
                    if (predicate.test(elements.nextLong())) {
                        result++;
                    } else {
                        hasMore = false;
                    }
                }

                return result;
            }

            @Override
            public LongList toList() {
                final LongList result = new LongList();

                if (hasNext) {
                    hasNext = false;
                    result.add(next);
                }

                while (hasMore && elements.hasNext()) {
                    final long e = elements.nextLong();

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
    public LongStream dropWhile(final LongPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new LongIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private long next = 0;
            private boolean dropped = false;

            @Override
            public boolean hasNext() {
                if (!dropped) {
                    int fruitless = 0;

                    while (elements.hasNext()) {
                        next = elements.nextLong();

                        if (!predicate.test(next)) {
                            hasNext = true;
                            break;
                        }

                        // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a
                        // reader thread of a downstream buffered() or parallel stage runs this scan, where nothing else
                        // stops it.
                        if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorLongStream.this.isClosed()) {
                            return false;
                        }
                    }

                    dropped = true;
                    return hasNext;
                }

                return hasNext || elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (!dropped && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (hasNext) {
                    hasNext = false;
                    return next;
                }

                return elements.nextLong();
            }

        }, isSorted());
    }

    @Override
    public LongStream map(final LongUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new LongIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                return mapper.applyAsLong(elements.nextLong());
            }

        }, false);
    }

    @Override
    public IntStream mapToInt(final LongToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.nextLong());
            }

        }, false);
    }

    @Override
    public FloatStream mapToFloat(final LongToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new FloatIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return mapper.applyAsFloat(elements.nextLong());
            }

        }, false);
    }

    @Override
    public DoubleStream mapToDouble(final LongToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new DoubleIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return mapper.applyAsDouble(elements.nextLong());
            }

        }, false);
    }

    @Override
    public <T> Stream<T> mapToObj(final LongFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                return mapper.apply(elements.nextLong());
            }

        }, false, null);
    }

    @Override
    public LongStream flatMap(final LongFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new LongIteratorEx() {
            private LongIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G24: set by closeResource() so an iterator obtained before close() stops instead of
            // emitting the rest of the current (already closed) mapped stream, as flatMapArray/flatmap do. A plain field
            // (no per-element volatile read): a close() from another thread is seen on a best-effort basis, and cur stays
            // producer-owned (only hasNext() clears it), as SequentialMappedStreamHolder requires.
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
                        final LongStream s = mapper.apply(elements.nextLong());

                        // deep review 2026-11-30 (round 8, F-2): as IteratorStream.flatMap (round 5, S-1) and Seq.flatMap. The upstream
                        // itself would be drained and closed by its own flatMap stage (the result silently lost the elements read so far),
                        // and the returned stream itself - the stream whose iterator is this one - would make cur this iterator, so
                        // cur.hasNext() recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage
                        // must not close the stream it is part of.
                        if (s == IteratorLongStream.this || (s instanceof final IteratorLongStream mapped && mapped.elements == this)) {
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
    public LongStream flatmap(final LongFunction<? extends Collection<Long>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
            private Iterator<Long> cur = null;
            private boolean closed = false;
            // deep review 2026-11-30 G27: volatile copy of closed, read by the scan loop of hasNext() only and only once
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
                for (Iterator<Long> curIt = cur; curIt == null || !curIt.hasNext(); curIt = cur) {
                    // Release the exhausted collection even if querying the outer source fails.
                    cur = null;

                    // deep review 2026-11-30 G27 (hint S14): closed is re-checked after elements.hasNext() too (as distinct()
                    // does): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || ((++scanned & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested) || !elements.hasNext() || closed) {
                        return false;
                    }

                    final long nextElement = elements.nextLong();

                    if (closed) {
                        return false;
                    }

                    final Collection<Long> c = mapper.apply(nextElement);

                    if (closed) {
                        return false;
                    }

                    final boolean nonEmpty = N.notEmpty(c);

                    // deep review 2026-11-30 G27 (hint S14): the mapped collection's isEmpty() and iterator() are user code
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
            public long nextLong() throws NoSuchElementException {
                Iterator<Long> c = cur;

                if (closed || ((c == null || !c.hasNext()) && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                c = cur;

                if (closed || c == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Long v = c.next();
                return v == null ? 0L : v;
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
    public LongStream flatMapArray(final LongFunction<long[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
            private long[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Plain field so sequential traversal pays no volatile read per element; nextLong() captures cur locally before bounds checks.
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

                    // deep review 2026-11-30 G27 (hint S14): closed is re-checked after elements.hasNext() too (as distinct()
                    // does): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || !elements.hasNext() || closed) {
                        return false;
                    }

                    final long nextElement = elements.nextLong();

                    if (closed) {
                        return false;
                    }

                    final long[] mapped = mapper.apply(nextElement);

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
            public long nextLong() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final long[] a = cur;
                final int i = idx;

                if (closed || a == null || i >= a.length) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                final long ret = a[i];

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
    public IntStream flatMapToInt(final LongFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new IntIteratorEx() {
            private IntIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G24: stops this iterator after close(), as in flatMap(LongFunction) above.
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
                        final IntStream s = mapper.apply(elements.nextLong());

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
    public FloatStream flatMapToFloat(final LongFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = new FloatIteratorEx() {
            private FloatIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G24: stops this iterator after close(), as in flatMap(LongFunction) above.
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
                        final FloatStream s = mapper.apply(elements.nextLong());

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
    public DoubleStream flatMapToDouble(final LongFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final DoubleIteratorEx iter = new DoubleIteratorEx() {
            private DoubleIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G24: stops this iterator after close(), as in flatMap(LongFunction) above.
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
                        final DoubleStream s = mapper.apply(elements.nextLong());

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
    public <T> Stream<T> flatMapToObj(final LongFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new SequentialFlatMapObjIterator<>() {
            private Iterator<? extends T> cur = null;
            private boolean hasMappedStream;

            @Override
            public boolean hasNext() {
                // deep review 2026-11-27 G24: stop after close() instead of emitting the rest of the current (already closed)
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

                    if (elements.hasNext()) {
                        final Stream<? extends T> s = mapper.apply(elements.nextLong());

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
    public <T> Stream<T> flatmapToObj(final LongFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private Iterator<? extends T> cur = null;
            private boolean closed = false;
            // deep review 2026-11-30 G27: volatile copy of closed for the scan loop of hasNext() only, as in flatmap above.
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

                    // deep review 2026-11-30 G27 (hint S14): closed is re-checked after elements.hasNext() too (as distinct()
                    // does): an upstream callback may close this stream there, and no element is read after that.
                    if (closed || ((++scanned & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested) || !elements.hasNext() || closed) {
                        return false;
                    }

                    final long nextElement = elements.nextLong();

                    if (closed) {
                        return false;
                    }

                    final Collection<? extends T> c = mapper.apply(nextElement);

                    if (closed) {
                        return false;
                    }

                    final boolean nonEmpty = N.notEmpty(c);

                    // deep review 2026-11-30 G27 (hint S14): isEmpty()/iterator() of the mapped collection may close this
                    // stream, as in flatmap(LongFunction) above.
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
    public LongStream distinct() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
                private boolean closed = false;
                // deep review 2026-11-30 G27: volatile copy of closed for the scan loop of hasNext() only (a long run of
                // equal elements is skipped without emitting), as in flatmap above.
                private volatile boolean closeRequested = false;
                private boolean hasNext = false;
                // Latched once the source reports no more elements, like the unsorted branch below: a source that
                // yields more elements later is not read again.
                private boolean exhausted = false;
                private long prev = 0;
                private long next = 0;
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

                            next = elements.nextLong();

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
                public long nextLong() throws NoSuchElementException {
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
            final LongIteratorEx iter = new LongIteratorEx() {
                private LongDistinctSet seen;
                // Latched once the source reports no more elements: the seen-set is released then, so
                // polling a source that later yields more elements would restart with an empty set and emit duplicates.
                private boolean exhausted = false;
                // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
                // thread is seen on a best-effort basis.
                private boolean closed = false;
                // deep review 2026-11-30 G27: volatile copy of closed for the scan loop of hasNext() only (duplicates are
                // skipped without emitting), as in flatmap above.
                private volatile boolean closeRequested = false;
                private boolean hasNext = false;
                private long next = 0;

                @Override
                public boolean hasNext() {
                    if (closed) {
                        hasNext = false;
                        seen = null;
                        return false;
                    }

                    if (!hasNext && !exhausted) {
                        LongDistinctSet s = seen;

                        // The volatile flag is read between batches of pulls only, outside the inner loop (see SCAN_CLOSE_CHECK_MASK).
                        for (;;) {
                            int budget = SCAN_CLOSE_CHECK_MASK + 1;

                            while (budget > 0 && elements.hasNext()) {
                                budget--;

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                final long candidate = elements.nextLong();

                                if (closed) {
                                    seen = null;
                                    return false;
                                }

                                if (s == null) {
                                    s = new LongDistinctSet(16);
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
                public long nextLong() throws NoSuchElementException {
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
    public LongStream limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(LongIteratorEx.empty(), isSorted());
        }

        return newStream(new LongIteratorEx() { //NOSONAR
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < maxSize && elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (cnt >= maxSize) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final long next = elements.nextLong();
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
            // this iterator read element by element, in this class's own loop (hasNext()/nextLong() are bound
            // statically), as super.advance(n) reads it. The loop has the shape of LongIteratorEx.advanceResumably's.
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
                            nextLong();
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

                        nextLong();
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
    public LongStream skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        //    if (n == 0) {
        //        return newStream(elements, isSorted());
        //    }

        if (n == 0) {
            return this;
        }

        return newStream(new LongIteratorEx() { //NOSONAR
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
                            elements.nextLong();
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

                                if (IteratorLongStream.this.isClosed()) {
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
            public long nextLong() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.nextLong();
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
            public long[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_LONG_ARRAY : elements.toArray();
            }

            @Override
            public LongList toList() {
                skipElements();

                return remainingToSkip < 0 ? new LongList() : elements.toList();
            }
        }, isSorted());
    }

    @Override
    public LongStream top(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        return top(n, LONG_COMPARATOR);
    }

    @Override
    public LongStream top(final int n, final Comparator<? super Long> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0) {
            return newStream(LongIteratorEx.empty(), true);
        }

        // deep review 2026-11-27 (coordinator, as G14-3/G33-2): the sorted-tail path emits the n largest in this stream's
        // (ascending) order, so its result is marked sorted, as ArrayLongStream.top's sorted tail already is.
        final boolean sortedTail = isSorted() && isSameComparator(comparator, comparator());

        final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
            // Plain field so sequential traversal pays no volatile read per element; accessors capture aar locally before bounds checks.
            private boolean closed = false;
            // deep review 2026-11-30 G27: volatile copy of closed for the pull loops of init() only, read once per
            // TOP_CLOSED_CHECK_INTERVAL pulls (as in flatmap above): init() reads the whole source without emitting,
            // possibly on another thread than the one that closes.
            private volatile boolean closeRequested = false;
            private boolean initialized = false;
            private long[] aar = N.EMPTY_LONG_ARRAY;
            private int cursor = 0;
            private int to = 0;
            private LongList window;
            // Index of the oldest retained value once full; preserve it across failed source pulls.
            private int windowCursor;
            private long[] primitiveHeap;
            private int primitiveHeapSize;
            private Queue<Long> heap;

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

                cursor = c + 1;
                final long ret = a[c];

                if (c + 1 >= to) {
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

                if (closed) {
                    return 0;
                }

                final long ret = Math.max(0, to - cursor);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_LONG_ARRAY;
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

                final long[] a = aar;
                final int t = Math.min(to, a.length);
                final int c = cursor;

                if (closed || c >= t) {
                    cursor = 0;
                    to = 0;
                    aar = N.EMPTY_LONG_ARRAY;
                    return N.EMPTY_LONG_ARRAY;
                }

                // init() fills aar with a new array that this iterator never reads again once it is consumed, so an
                // unconsumed buffer is handed out without a copy.
                final long[] res = c == 0 && t == a.length ? a : N.copyOfRange(a, c, t);
                cursor = 0; // consume all elements
                to = 0;
                aar = N.EMPTY_LONG_ARRAY;
                return res;
            }

            @Override
            public LongList toList() {
                return LongList.of(toArray());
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

                        final LongList w = window;

                        if (closed || w == null || w.isEmpty()) {
                            aar = N.EMPTY_LONG_ARRAY;
                        } else {
                            final int size = w.size();
                            final long[] raw = w.internalArray();
                            final int wc = Math.min(windowCursor, size);

                            if (wc == 0) {
                                aar = raw;
                            } else {
                                final long[] res = new long[size];
                                final int tail = size - wc;
                                System.arraycopy(raw, wc, res, 0, tail);
                                System.arraycopy(raw, 0, res, tail, wc);
                                aar = res;
                            }

                            len = size;
                        }
                    } else {
                        final Comparator<? super Long> cmp = comparator;

                        if (cmp == LONG_COMPARATOR || cmp == NATURAL_COMPARATOR || (Comparator<?>) cmp == Comparator.naturalOrder()) {
                            // Boxing-free primitive min-heap using the exact PriorityQueue siftUp / poll+offer transitions so
                            // element order matches the comparator heap path identically.
                            long[] h = primitiveHeap;
                            int size = primitiveHeapSize;
                            final int last = n - 1;
                            int pulled = 0;

                            while (!closed && elements.hasNext()) {
                                final long value = elements.nextLong();

                                if (closed || ((++pulled & SCAN_CLOSE_CHECK_MASK) == 0 && closeRequested)) {
                                    break;
                                }

                                if (size < n) {
                                    if (h == null) {
                                        h = new long[Math.min(n, 16)];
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
                                aar = N.EMPTY_LONG_ARRAY;
                            } else {
                                aar = h;
                                len = size;
                            }
                        } else {
                            Queue<Long> q = heap;

                            if (q == null) {
                                q = new PriorityQueue<>(Math.min(n, 16), cmp);
                                heap = q;
                            }

                            while (!closeRequested && !closed && elements.hasNext()) {
                                offerTopByComparator(elements, q, n, cmp, TOP_CLOSED_CHECK_INTERVAL);
                            }

                            aar = closed ? N.EMPTY_LONG_ARRAY : Array.unbox(q.toArray(N.EMPTY_LONG_OBJ_ARRAY));
                            len = aar.length;
                        }
                    }

                    if (closed) {
                        aar = N.EMPTY_LONG_ARRAY;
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
                        IteratorLongStream.this.close();
                    }
                }
            }

            // Pulls at most maxPulls elements per call so init() can check closed between batches without per-element reads.
            private void fillWindow(final int maxPulls) {
                LongList w = window;

                for (int k = 0; k < maxPulls && elements.hasNext(); k++) {
                    final long next = elements.nextLong();

                    if (w == null) {
                        w = new LongList(Math.min(n, 16));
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
                aar = N.EMPTY_LONG_ARRAY;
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

    // Kept out of init() so JIT profile pollution from the natural-order loop does not slow custom comparators,
    // and bounded to maxPulls elements per call so init() can check its closed flag between batches.
    private static void offerTopByComparator(final LongIteratorEx iterator, final Queue<Long> heap, final int n, final Comparator<? super Long> comparator,
            final int maxPulls) {
        Long next = null;
        for (int k = 0; k < maxPulls && iterator.hasNext(); k++) {
            next = iterator.nextLong();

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
    public LongStream onEach(final LongConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        return newStream(new LongIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                final long next = elements.nextLong();
                action.accept(next);
                return next;
            }
        }, isSorted());
    }

    @Override
    public <E extends Exception> void forEach(final Throwables.LongConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        try {
            while (elements.hasNext()) {
                action.accept(elements.nextLong());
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
    public LongList toLongList() throws IllegalStateException {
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
    public List<Long> toList() throws IllegalStateException {
        assertNotClosed();

        return toCollection(Suppliers.ofList());
    }

    @Override
    public Set<Long> toSet() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            try {
                final Set<Long> result = Suppliers.<Long> ofSet().get();

                if (elements.hasNext()) {
                    long prev = elements.nextLong();
                    result.add(prev);

                    while (elements.hasNext()) {
                        final long next = elements.nextLong();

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
    public <C extends Collection<Long>> C toCollection(final Supplier<? extends C> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                result.add(elements.nextLong());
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

        return toMultiset(Suppliers.ofMultiset());
    }

    @Override
    public Multiset<Long> toMultiset(final Supplier<? extends Multiset<Long>> supplier)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final Multiset<Long> result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                result.add(elements.nextLong());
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
            long next = 0;

            while (elements.hasNext()) {
                next = elements.nextLong();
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
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.LongFunction<? extends K, E> keyMapper,
            final Collector<? super Long, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

            final Supplier<Object> downstreamSupplier = (Supplier<Object>) downstream.supplier();
            final BiConsumer<Object, ? super Long> downstreamAccumulator = (BiConsumer<Object, ? super Long>) downstream.accumulator();
            final boolean identityFinish = isIdentityFinish(downstream);
            final Function<Object, D> downstreamFinisher = identityFinish ? null : (Function<Object, D>) downstream.finisher();

            final Map<K, Object> intermediate = (Map<K, Object>) result;
            K key = null;
            Object v = null;
            long next = 0;

            while (elements.hasNext()) {
                next = elements.nextLong();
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
    public long reduce(final long identity, final LongBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        try {
            long result = identity;

            while (elements.hasNext()) {
                result = accumulator.applyAsLong(result, elements.nextLong());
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
            if (!elements.hasNext()) {
                return OptionalLong.empty();
            }

            long result = elements.nextLong();

            while (elements.hasNext()) {
                result = accumulator.applyAsLong(result, elements.nextLong());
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

            while (elements.hasNext()) {
                accumulator.accept(result, elements.nextLong());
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
            if (!elements.hasNext()) {
                return OptionalLong.empty();
            } else if (isSorted()) {
                return OptionalLong.of(elements.nextLong());
            }

            long candidate = elements.nextLong();
            long next = 0;

            while (elements.hasNext()) {
                next = elements.nextLong();

                if (next < candidate) {
                    candidate = next;
                }
            }

            return OptionalLong.of(candidate);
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
            if (!elements.hasNext()) {
                return OptionalLong.empty();
            } else if (isSorted()) {
                long next = 0;

                while (elements.hasNext()) {
                    next = elements.nextLong();
                }

                return OptionalLong.of(next);
            }

            long candidate = elements.nextLong();
            long next = 0;

            while (elements.hasNext()) {
                next = elements.nextLong();

                if (next > candidate) {
                    candidate = next;
                }
            }

            return OptionalLong.of(candidate);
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

        // k == 1 is answered here, so the code below never sees k == 1 (its former k == 1 branch was dead).
        if (k == 1) {
            return max();
        }

        try {
            if (isSorted()) {
                // For sorted ascending, kthLargest = (k-1)th from the end.
                // Use a ring buffer of size k while draining the iterator.
                long[] window = null;
                int idx = 0;
                int size = 0;
                while (elements.hasNext()) {
                    final long v = elements.nextLong();
                    if (window == null) {
                        window = new long[Math.min(k, 16)];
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
                    return OptionalLong.empty();
                }
                return OptionalLong.of(window[idx]);
            }

            if (!elements.hasNext()) {
                return OptionalLong.empty();
            }

            // Primitive min-heap of the k largest values seen so far; avoids boxed Stream<Long> + PriorityQueue<Long>.
            long[] heap = new long[Math.min(k, 16)];
            int size = 0;
            final int half = k >>> 1;

            while (elements.hasNext()) {
                final long v = elements.nextLong();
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
                        final long pVal = heap[parent];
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
                        long cVal = heap[child];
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

            return size < k ? OptionalLong.empty() : OptionalLong.of(heap[0]);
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
            long result = 0;

            while (elements.hasNext()) {
                result += elements.nextLong();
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
     * Returns the arithmetic mean of the elements of this stream.
     *
     * <p>The total is accumulated exactly, also when a running {@code long} sum overflows. As long as no running sum
     * overflows, the {@code long} total is converted to {@code double} and divided by the count; once one does, the exact
     * total is divided by the count and the quotient is rounded to {@code double} once (correctly rounded). This is the
     * algorithm of {@code N.average(long[], int, int)}, so an array-backed and an iterator-backed stream of the same
     * elements return the same mean.
     *
     * @return an {@code OptionalDouble} containing the arithmetic mean, or an empty optional if this stream is empty
     * @throws IllegalStateException if this stream is already closed
     */
    @Override
    public OptionalDouble average() throws IllegalStateException {
        assertNotClosed();

        try {
            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (signed): the exact total is carry * 2^64 + sum
            boolean overflowed = false;
            long count = 0;

            do {
                final long value = elements.nextLong();
                final long r = sum + value;

                // Math.addExact's overflow test, inlined so that the wrap is counted instead of switching to a BigInteger
                // accumulator (which allocated two BigIntegers per element once a partial sum had left the long range).
                if (((sum ^ r) & (value ^ r)) < 0) {
                    carry += value < 0 ? -1 : 1;
                    overflowed = true;
                }

                sum = r;
                count++;
            } while (elements.hasNext());

            // deep review 2026-11-27 G24: after an overflow, divide the exact total and round once, as N.average(long[], int, int)
            // (ArrayLongStream) does - also when a later element brings the total back into the long range. Converting the
            // total to double before dividing rounded twice and could differ from the array-backed result by one ulp.
            return OptionalDouble.of(overflowed ? exactMean(carry, sum, count) : (double) sum / count);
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
    public LongSummaryStatistics summaryStatistics() throws IllegalStateException {
        assertNotClosed();

        try {
            final LongSummaryStatistics result = new LongSummaryStatistics();

            while (elements.hasNext()) {
                result.accept(elements.nextLong());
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
    public <E extends Exception> boolean anyMatch(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextLong())) {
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
    public <E extends Exception> boolean allMatch(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (!predicate.test(elements.nextLong())) {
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
    public <E extends Exception> boolean noneMatch(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.nextLong())) {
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
    public <E extends Exception> OptionalLong findFirst(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            while (elements.hasNext()) {
                final long e = elements.nextLong();

                if (predicate.test(e)) {
                    return OptionalLong.of(e);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return OptionalLong.empty();
    }

    @Override
    public <E extends Exception> OptionalLong findLast(final Throwables.LongPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        try {
            boolean hasResult = false;
            long e = 0;
            long result = 0;

            while (elements.hasNext()) {
                e = elements.nextLong();

                if (predicate.test(e)) {
                    result = e;
                    hasResult = true;
                }
            }

            return hasResult ? OptionalLong.of(result) : OptionalLong.empty();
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
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return elements.nextLong();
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

            // deep review 2026-11-30 G27 (hint S15): no bulk toArray()/toList() here, unlike asDoubleStream() below. Converting
            // the source's long[] costs 8 bytes per element of transient memory against the 4 of the float buffer, so for a
            // source without an exact bulk toList() (filter, map, a plain iterator) it measured +75% allocation.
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
                return elements.nextLong();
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

            // deep review 2026-11-30 G27 (hint S15): convert the source's own bulk toList() into one exactly sized double[]
            // instead of growing a DoubleList element by element and trimming it: half the allocation and about twice as
            // fast when the source has an exact bulk toList() (array-backed, sorted, reversed, top ...), and no more
            // allocation than before when it has not (toList() rather than toArray(), which would add a trimming copy).
            // This stage runs no callback, so the order of upstream side effects is unchanged.
            // No toList() override: built on toArray() it would allocate the result array on top of the source list,
            // 32-37% more than the inherited toList() for a source without an exact bulk toList() (filter, a plain iterator).
            @SuppressWarnings("deprecation")
            @Override
            public double[] toArray() {
                final LongList list = elements.toList();
                final int len = list.size();

                if (len == 0) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final long[] a = list.internalArray();
                final double[] ret = new double[len];

                for (int i = 0; i < len; i++) {
                    ret[i] = a[i];
                }

                return ret;
            }
        }, isSorted());
    }

    @Override
    public java.util.stream.LongStream toJdkStream() throws IllegalStateException {
        assertNotClosed();

        final PrimitiveIterator.OfLong spliterator = new PrimitiveIterator.OfLong() {
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                return elements.nextLong();
            }
        };

        //noinspection MagicConstant
        return StreamSupport.longStream(Spliterators.spliteratorUnknownSize(spliterator, DEFAULT_CHARACTERISTICS_PRIMITIVE_JDK_STREAM), isParallel())
                .onClose(this::close);
    }

    /**
     * Returns the backing {@link LongIteratorEx} for internal stream pipeline operations.
     *
     * @return the underlying {@link LongIteratorEx}
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    LongIteratorEx iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return elements;
    }

    @Override
    public LongStream appendIfEmpty(final Supplier<? extends LongStream> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        final MappedStreamHolder holder = new MappedStreamHolder();

        final LongIteratorEx appendIter = new LongIteratorEx() { //NOSONAR
            private LongIteratorEx iter;
            private Throwable initFailure;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis. Only init() asks the holder, which guards adopting the supplied stream.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    iter = LongIteratorEx.empty();
                    return false;
                }

                if (iter == null) {
                    init();
                }

                return !closed && iter.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (closed) {
                    iter = LongIteratorEx.empty();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    iter = LongIteratorEx.empty();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextLong();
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

                final LongIteratorEx it = iter;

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
                    iter = LongIteratorEx.empty();
                    return 0;
                }

                if (iter == null) {
                    init();
                }

                return closed ? 0 : iter.count();
            }

            @Override
            public long[] toArray() {
                if (closed) {
                    iter = LongIteratorEx.empty();
                    return N.EMPTY_LONG_ARRAY;
                }

                if (iter == null) {
                    init();
                }

                return closed ? N.EMPTY_LONG_ARRAY : iter.toArray();
            }

            @Override
            public LongList toList() {
                if (closed) {
                    iter = LongIteratorEx.empty();
                    return new LongList();
                }

                if (iter == null) {
                    init();
                }

                return closed ? new LongList() : iter.toList();
            }

            private void init() {
                if (iter == null) {
                    if (initFailure != null) {
                        throw rethrowCachedFailure(initFailure);
                    }

                    // Check closed state before probing upstream so closing an unconsumed stream never polls closed resources.
                    if (holder.isClosed()) {
                        iter = LongIteratorEx.empty();
                        return;
                    }

                    final boolean nonEmpty = elements.hasNext();

                    // deep review 2026-11-30 G27 (as Seq.appendIfEmpty): an upstream callback may have re-entered this iterator
                    // during that probe and initialized it already. Keep that result, so the supplier is still invoked at
                    // most once and the fallback it supplied is not replaced (and left unclosed) by a second one.
                    if (iter != null) {
                        return;
                    } else if (initFailure != null) {
                        throw rethrowCachedFailure(initFailure);
                    }

                    // The probe may also have closed this stream (as ifEmpty() checks): the supplier is not asked for a
                    // fallback that could only be closed again at once.
                    if (holder.isClosed()) {
                        iter = LongIteratorEx.empty();
                    } else if (nonEmpty) {
                        iter = elements;
                    } else {
                        // Pre-assign so a supplier that re-enters this iterator sees it empty; the supplier is invoked at most once.
                        iter = LongIteratorEx.empty();
                        @SuppressWarnings("resource")
                        LongStream s = null;
                        final LongIteratorEx suppliedIter;
                        try {
                            s = supplier.get();

                            if (s == null || holder.isClosed()) {
                                suppliedIter = LongIteratorEx.empty(); // a null result appends nothing, like defer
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
    public LongStream ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        final LongIteratorEx resultIter = new LongIteratorEx() { //NOSONAR
            private LongIteratorEx iter;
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
            public long nextLong() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.nextLong();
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

                final LongIteratorEx it = iter;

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
            public long[] toArray() {
                if (closed) {
                    return N.EMPTY_LONG_ARRAY;
                }

                if (iter == null) {
                    init();
                }

                return closed ? N.EMPTY_LONG_ARRAY : iter.toArray();
            }

            @Override
            public LongList toList() {
                if (closed) {
                    return new LongList();
                }

                if (iter == null) {
                    init();
                }

                return closed ? new LongList() : iter.toList();
            }

            private void init() {
                if (iter == null) {
                    if (closed || closeRequested) {
                        closed = true;
                        iter = LongIteratorEx.empty();
                        return;
                    }

                    final boolean empty = !elements.hasNext();

                    if (closed || closeRequested) {
                        closed = true;
                        iter = LongIteratorEx.empty();
                        return;
                    }

                    iter = empty ? LongIteratorEx.empty() : elements;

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
    protected LongStream parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorLongStream(elements, isSorted(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    @Override
    protected boolean isEmpty() {
        return !elements.hasNext();
    }
}
