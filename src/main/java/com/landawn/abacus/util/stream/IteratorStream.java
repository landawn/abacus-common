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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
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
import java.util.stream.StreamSupport;

import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IntFunctions;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.ToByteFunction;
import com.landawn.abacus.util.function.ToCharFunction;
import com.landawn.abacus.util.function.ToFloatFunction;
import com.landawn.abacus.util.function.ToShortFunction;
import com.landawn.abacus.util.function.TriFunction;

/**
 * An iterator-based implementation of Stream that processes elements sequentially.
 * This class serves as the default sequential stream implementation for object references,
 * wrapping an Iterator to provide stream operations.
 *
 * <p>This is an internal implementation class. Users should create streams through
 * the public Stream factory methods rather than instantiating this class directly.
 *
 * <p>{@link ParallelIteratorStream} extends this class, so every operation that it does not override runs the
 * sequential implementation below on a parallel stream as well (and {@code newStream(..)} keeps the result parallel).
 * Such an implementation must therefore not assume {@code isParallel() == false}; where the parallel stream should
 * use another path, it checks {@link #isParallel()} (see {@code flatMapArrayToChar} and its siblings).
 *
 * @param <T> the type of stream elements
 * @see Stream
 * @see ObjIteratorEx
 * @see ParallelIteratorStream
 */
class IteratorStream<T> extends AbstractStream<T> {

    // review 2026-11-26: top()'s init() reads its plain closed flag once per this many source pulls, not per element.
    // deep review 2026-11-30 (round 11, E9): distinct() skipping duplicates and split(..) reading a chunk or group read
    // their volatile closeRequested once per this many source elements (round 12, D8: distinctBy(keyMapper) too); must be
    // a power of 2.
    private static final int TOP_CLOSED_CHECK_INTERVAL = 1024;

    // deep review 2026-11-30 G15: a gap skip of slidingMap/sliding (increment > window size) that is longer than this
    // many elements reads its volatile closed flag once per this many skipped elements; a shorter gap is skipped as
    // before, without any check. A gap can be up to Integer.MAX_VALUE elements long, and when a parallel downstream
    // stage pulls this iterator, the pool worker inside the skip is not the thread that closes the stream: without the
    // check it kept reading the closed source to the end of the gap.
    private static final int GAP_CLOSED_CHECK_INTERVAL = 1024;

    // Keep iterator state simple for ordinary, short-lived object pipelines. Do not add
    // per-element reference clearing, eager child detachment, or field-to-local rewrites
    // solely for earlier GC; resource ownership and close/cancellation cleanup still apply.

    /**
     * The backing element source. A source that is already an {@link ObjIteratorEx} is used as-is;
     * any other {@link Iterator} is wrapped. It is consumed lazily, so it must not be advanced
     * externally once this stream has been created.
     */
    final ObjIteratorEx<T> elements;

    /**
     * Largest chunk/window size for which {@code split}/{@code sliding} pre-size the list they read a chunk or
     * window into to exactly that size. A larger size is only an upper bound (e.g. {@code split(Integer.MAX_VALUE)}
     * on a 3-element source), so the list starts at this capacity and grows only for chunks that actually hold more
     * elements. Either way a default-factory chunk that ends up holding fewer elements than its capacity (the last
     * chunk, a short source, or a grown list) is trimmed before it is emitted, so no emitted list keeps spare capacity.
     */
    private static final int EXACT_PRESIZE_THRESHOLD = 1 << 16;

    /**
     * Constructs an IteratorStream from an Iterator.
     * Creates an unsorted stream with no close handlers.
     *
     * @param values the iterator to wrap as a stream; must not be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorStream(final Iterator<? extends T> values) throws IllegalArgumentException {
        this(values, null);
    }

    /**
     * Constructs an IteratorStream from an Iterator with close handlers.
     * Creates an unsorted stream with no comparator that will execute the provided close handlers when closed.
     *
     * @param values the iterator to wrap as a stream; must not be {@code null}
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    IteratorStream(final Iterator<? extends T> values, final Collection<LocalRunnable> closeHandlers) throws IllegalArgumentException {
        this(values, false, null, closeHandlers);
    }

    /**
     * Constructs an IteratorStream from an Iterator with sorting, comparator, and close handlers.
     * This is the primary constructor that all other constructors delegate to.
     *
     * @param values the iterator to wrap as a stream; must not be {@code null}
     * @param sorted {@code true} if the elements are already sorted according to the comparator, {@code false} otherwise
     * @param comparator the comparator used for ordering, may be {@code null} for natural ordering
     * @param closeHandlers collection of close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    IteratorStream(final Iterator<? extends T> values, final boolean sorted, final Comparator<? super T> comparator,
            final Collection<LocalRunnable> closeHandlers) throws IllegalArgumentException {
        super(sorted, comparator, closeHandlers);

        try {
            checkArgNotNull(values, cs.values);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        elements = ObjIteratorEx.of((Iterator<T>) values);
    }

    /**
     * Constructs an IteratorStream over the elements of another {@code Stream}.
     * The source stream's iterator is adopted, and the source stream's own close handlers are
     * merged with the specified ones, so closing this stream also closes the source stream.
     *
     * @param stream the source stream to iterate over; a {@code null} stream is treated as empty
     * @param sorted {@code true} if the elements are already sorted according to the comparator, {@code false} otherwise
     * @param comparator the comparator used for ordering, may be {@code null} for natural ordering
     * @param closeHandlers additional close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalStateException if {@code stream} is already closed
     */
    IteratorStream(final Stream<T> stream, final boolean sorted, final Comparator<? super T> comparator, final Deque<LocalRunnable> closeHandlers)
            throws IllegalStateException {
        super(sorted, comparator, mergeCloseHandlers(closeHandlers, stream));

        try {
            elements = iterate(stream);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }
    }

    /**
     * Returns a stream consisting of the elements of this stream that match the given predicate.
     *
     * <p>This is a stateless intermediate operation. The sorted state and comparator of this
     * stream are preserved in the returned stream.
     *
     * @param predicate the predicate to apply to each element
     * @return a new stream containing only the elements that match the predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> filter(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private T next = null;

            @Override
            public boolean hasNext() {
                if (!hasNext && elements.hasNext()) {
                    next = elements.next();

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
                    next = elements.next();

                    if (predicate.test(next)) {
                        hasNext = true;
                        return true;
                    }

                    if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorStream.this.isClosed()) {
                        return false;
                    }
                }

                return false;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;

                return next;
            }
        }, isSorted(), comparator());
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
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasMore = true;
            private boolean hasNext = false;
            private T next = null;

            @Override
            public boolean hasNext() {
                if (!hasNext && hasMore && elements.hasNext()) {
                    next = elements.next();

                    if (predicate.test(next)) {
                        hasNext = true;
                    } else {
                        hasMore = false;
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

                return next;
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

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private T next = null;
            private boolean dropped = false;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    if (!dropped) {
                        int fruitless = 0;

                        while (elements.hasNext()) {
                            next = elements.next();

                            if (!predicate.test(next)) {
                                hasNext = true;
                                break;
                            }

                            // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed -
                            // a reader thread of a downstream buffered() or parallel stage runs this scan, where
                            // nothing else stops it.
                            if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && IteratorStream.this.isClosed()) {
                                return false;
                            }
                        }
                        dropped = true;
                    } else if (elements.hasNext()) {
                        next = elements.next();
                        hasNext = true;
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

                return next;
            }

        }, isSorted(), comparator());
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

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public R next() throws NoSuchElementException {
                return mapper.apply(elements.next());
            }

        }, false, null);
    }

    @Override
    public <R> Stream<R> slidingMap(final int increment, final boolean ignoreNotPaired, final BiFunction<? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        final int windowSize = 2;

        final ObjIteratorEx<R> iter = new ObjIteratorEx<>() { //NOSONAR
            @SuppressWarnings("unchecked")
            private final T none = (T) NONE;

            private T prev = none;
            // deep review 2026-11-30 G15: as Seq.slidingMap, a source failure on the second element of a window (without
            // ignoreNotPaired) no longer drops the first one, which made a retried next() return a shifted window. The
            // first element is stored here only by a catch block of next(), i.e. only when that read has failed; the
            // retry is nextAfterFailedRead(). The normal path keeps the code it had and only tests this field.
            private T bufA = none;
            private int remainingGap = 0;
            // All three set by closeResource(), which every sequential slidingMap(..) stream registers as a close handler.
            // closed is the flag of round 1's gap skip (see GAP_CLOSED_CHECK_INTERVAL), volatile for that scanning loop.
            // deep review 2026-11-30 (round 3, after close): as sliding(..) since round 2 (see SlidingIterator), an
            // iterator obtained before close() (stream.iterator(), or the one a downstream buffered()/parallel stage
            // pulls) then reports no further window instead of reading the closed source on - also when a failed next()
            // has kept an element for its retry (bufA) - and the inherited count()/advance(n), which go through
            // hasNext(), give 0 / do nothing. hasNext() tests this before and after asking the source and next() not at
            // all, so a window that is being read when the stream is closed is completed and returned. hasNext() runs
            // once or twice per window, i.e. per source element for increment 1, so it reads plain fields only, as
            // split(int, ..): a close() from another thread is seen on a best-effort basis (buffered() and the parallel
            // stages stop their own pull loops). Reading the volatile flag there measured 15-30% slower than the
            // unchecked code (slidingMap(1, ..) over 2,000,000 elements). The kept elements are released by hasNext() on
            // the pulling thread, not by closeResource(): a downstream worker may still be inside next().
            private volatile boolean closed = false;
            // deep review 2026-11-30 (round 14, H4): also set, with slow, once the source has reported its end, as the
            // exhausted latch of Seq.slidingMap: no window can follow then, so hasNext() reports the end from then on
            // through the slow block, as after close(), without asking the source again. It asked again after every end,
            // so a source that reports its end once and then delivers more got windows that are not windows of the source
            // (slidingMap(1, false, ..) went on after (0, null)), with ignoreNotPaired an element read after the end could
            // start a window (a triple came out as (1, 0, 2)), and hasNext() could return true for a next() that then
            // threw NoSuchElementException. No field was added: a separate latch tested in hasNext() measured up to
            // 1.3-1.5x slower (round 10, P17). The two fields are written in place on every path where the source has
            // just answered false: with a small helper method called there (not inlined by C2 at such a rarely taken
            // call site, which stays a call inside the loop of the terminal operation) slidingMap(1, false, ..).count()
            // measured 1.4x slower and slidingMap(6, false, TriFunction).count() 2.5x slower in a JVM running only that.
            private boolean closedMirror = false;
            // True at least while the stream is closed, bufA holds an element or remainingGap > 0, i.e. whenever
            // hasNext() has more to do than to ask the source. Set by closeResource() and by next() where it stores
            // bufA or remainingGap, cleared by hasNext() only. The common path of hasNext() so tests one plain field
            // before it asks the source and the same one after (before round 3: bufA and remainingGap). A separate test
            // of closedMirror in front of those two cost every form of slidingMap(1, ..) 3-9%; with this flag the forms
            // measure between 8% faster and 2% slower than the unchecked code, except the pair form with
            // ignoreNotPaired (about 8% slower). A stream with a gap passes the slow block once per window (1-3% for
            // increment 6, nothing measurable for increment 3000). Round 14 (H4): also set at the end of the source.
            private boolean slow = false;

            @Override
            public void closeResource() {
                closedMirror = true;
                slow = true;
                closed = true;
            }

            /**
             * Skips a gap of more than {@code GAP_CLOSED_CHECK_INTERVAL} elements down to at most that many, in chunks of
             * that size, reading {@code closed} once per chunk. Kept out of {@code hasNext()}, whose own skip loop (for the
             * rest, and for every shorter gap) is the plain one. A source failure leaves the unfinished rest of the gap for
             * the next call.
             *
             * @return {@code false} if the stream was closed while the gap was being skipped, or if the source has ended
             *         inside the gap (round 14, H5: recorded, so that it is not asked again)
             */
            private boolean skipLongGap() {
                do {
                    final int stop = remainingGap - GAP_CLOSED_CHECK_INTERVAL;

                    while (remainingGap > stop && elements.hasNext()) {
                        elements.next();
                        remainingGap--;
                    }

                    if (remainingGap > stop) {
                        remainingGap = 0; // the source has ended (round 14, H5: recorded as in hasNext())
                        closedMirror = true;
                        slow = true;
                        return false;
                    }

                    if (closed) {
                        return false;
                    }
                } while (remainingGap > GAP_CLOSED_CHECK_INTERVAL);

                return true;
            }

            @Override
            public boolean hasNext() {
                if (slow) {
                    // The stream has been closed or the source has ended, a failed next() has kept elements for its
                    // retry, or the gap after the last window has not been skipped yet.
                    if (closedMirror) {
                        prev = none;
                        bufA = none;
                        return false;
                    }

                    if (bufA != none) {
                        return true;
                    }

                    if (remainingGap > 0) {
                        if (remainingGap > GAP_CLOSED_CHECK_INTERVAL && !skipLongGap()) {
                            return false;
                        }

                        while (remainingGap > 0 && elements.hasNext()) {
                            elements.next();
                            remainingGap--;
                        }

                        // deep review 2026-11-30 (round 14, H5): a gap that ran into the end of the source ends the
                        // iteration (the source used to be asked once more below).
                        if (remainingGap > 0) {
                            remainingGap = 0;
                            closedMirror = true;
                            slow = true;
                            return false;
                        }
                    }

                    // Nothing is pending any more. closedMirror is read after the write, so that a close() from another
                    // thread between the test above and this write is not lost.
                    slow = false;

                    if (closedMirror) {
                        slow = true;
                        return false;
                    }
                }

                if (ignoreNotPaired && prev == none && !readAhead()) {
                    return false;
                }

                // slow is tested again after elements.hasNext(): an upstream callback may close the stream there, and on
                // this path nothing but a close can have set it.
                if (elements.hasNext()) {
                    return !slow; // || (!ignoreNotPaired && prev != none);
                }

                closedMirror = true; // the source has ended (round 14, H4): see closedMirror
                slow = true;
                return false;
            }

            /**
             * Reads the first element of the next window ahead if the source has one ({@code ignoreNotPaired} only). Kept
             * out of {@code hasNext()}: with the close test in line there, {@code slidingMap(1, true, ..)} measured about
             * 11% slower than the unchecked code instead of about 8%.
             *
             * @return {@code false} if the stream was closed by the source's {@code hasNext()} (nothing is read then), or
             *         if the source has ended (round 14, H4: recorded, and the source is not asked a second time)
             */
            private boolean readAhead() {
                if (elements.hasNext()) {
                    if (slow) {
                        return false;
                    }

                    prev = elements.next();
                    return true;
                }

                closedMirror = true; // the source has ended (round 14, H4): see closedMirror
                slow = true;
                return false;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Read the required elements first (the already-pulled ones stay in prev, or go to bufA when a read
                // fails), then commit cursor/gap state before invoking mapper, so a throwing upstream read or mapper
                // cannot corrupt subsequent windows on retry.
                if (ignoreNotPaired) {
                    return nextIgnoringNotPaired();
                } else if (bufA != none) {
                    return nextAfterFailedRead();
                } else if (increment == 1) {
                    final T first = prev == none ? elements.next() : prev;
                    final T second;

                    // round 14 (H4): a missing second element ends the iteration (closedMirror and slow), here and
                    // below.
                    try {
                        if (elements.hasNext()) {
                            second = elements.next();
                        } else {
                            second = none;
                            closedMirror = true;
                            slow = true;
                        }
                    } catch (final Throwable e) {
                        bufA = first;
                        slow = true;
                        throw e;
                    }

                    prev = second;

                    return mapper.apply(first, second == none ? null : second);
                } else {
                    final T first = elements.next();
                    final T second;

                    try {
                        if (elements.hasNext()) {
                            second = elements.next();
                        } else {
                            second = null;
                            closedMirror = true;
                            slow = true;
                        }
                    } catch (final Throwable e) {
                        bufA = first;
                        slow = true;
                        throw e;
                    }

                    if (increment > windowSize) {
                        remainingGap = increment - windowSize;
                        slow = true;
                    }

                    return mapper.apply(first, second);
                }
            }

            /**
             * The window of {@code next()} with {@code ignoreNotPaired}: {@code hasNext()} has read its first element
             * into {@code prev} and seen the second one.
             */
            // deep review 2026-11-30 (round 14, H4): kept out of next(), so that next() stays within 325 bytes of bytecode
            // (C2's FreqInlineSize) with the end latches written in place; above that it is no longer inlined into the
            // loop of the terminal operation (at 326 bytes slidingMap(1, false, ..).count() measured 1.9x slower).
            private R nextIgnoringNotPaired() {
                final T first = prev;
                final T second = elements.next();

                if (increment == 1) {
                    prev = second;
                } else {
                    prev = none;
                    if (increment > windowSize) {
                        remainingGap = increment - windowSize;
                        slow = true;
                    }
                }

                return mapper.apply(first, second);
            }

            /**
             * The retry of a {@code next()} whose read of the second element failed: the first element of the window
             * is in {@code bufA} (and stays there if the read fails again).
             */
            private R nextAfterFailedRead() {
                final T second;

                if (elements.hasNext()) {
                    second = elements.next();
                } else {
                    second = none;
                    closedMirror = true; // round 14 (H4), as in next()
                    slow = true;
                }

                final T first = bufA;
                bufA = none;

                if (increment == 1) {
                    prev = second;
                } else if (increment > windowSize) {
                    remainingGap = increment - windowSize;
                    slow = true;
                }

                return mapper.apply(first, second == none ? null : second);
            }
        };

        // deep review 2026-11-30 (round 3, after close): the close hook is registered for every increment (round 1: only
        // when there was a gap to skip), because the iterator now ends when the stream is closed.
        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public <R> Stream<R> slidingMap(final int increment, final boolean ignoreNotPaired, final TriFunction<? super T, ? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        final int windowSize = 3;

        final ObjIteratorEx<R> iter = new ObjIteratorEx<>() { //NOSONAR
            @SuppressWarnings("unchecked")
            private final T none = (T) NONE;
            private T prev = none;
            private T prevPrev = none;
            // deep review 2026-11-30 G15: as Seq.slidingMap, a source failure part-way through a window (without
            // ignoreNotPaired) no longer drops the elements already pulled for it, which made a retried next() return a
            // shifted window. They are stored here only by a catch block of next(), i.e. only when a read has failed;
            // the retry is nextAfterFailedRead(). The normal path keeps the code it had and only tests bufA.
            private T bufA = none;
            private T bufB = none;
            private int remainingGap = 0;
            // All three set by closeResource(), which every sequential slidingMap(..) stream registers as a close handler.
            // deep review 2026-11-30 (round 3, after close): the iterator ends when the stream is closed; see the pair
            // form above for the contract, for why hasNext() reads plain copies of the volatile flag of the gap skip and
            // for the slow flag: true at least while the stream is closed, bufA holds an element or remainingGap > 0.
            // deep review 2026-11-30 (round 14, H4): closedMirror and slow are also set once the source has reported its
            // end, as in the pair form (and written in place for the same reason): hasNext() then reports the end without
            // asking the source again.
            private volatile boolean closed = false;
            private boolean closedMirror = false;
            private boolean slow = false;

            @Override
            public void closeResource() {
                closedMirror = true;
                slow = true;
                closed = true;
            }

            /**
             * Skips a gap of more than {@code GAP_CLOSED_CHECK_INTERVAL} elements down to at most that many, in chunks of
             * that size, reading {@code closed} once per chunk. Kept out of {@code hasNext()}, whose own skip loop (for the
             * rest, and for every shorter gap) is the plain one. A source failure leaves the unfinished rest of the gap for
             * the next call.
             *
             * @return {@code false} if the stream was closed while the gap was being skipped, or if the source has ended
             *         inside the gap (round 14, H5: recorded, so that it is not asked again)
             */
            private boolean skipLongGap() {
                do {
                    final int stop = remainingGap - GAP_CLOSED_CHECK_INTERVAL;

                    while (remainingGap > stop && elements.hasNext()) {
                        elements.next();
                        remainingGap--;
                    }

                    if (remainingGap > stop) {
                        remainingGap = 0; // the source has ended (round 14, H5: recorded as in hasNext())
                        closedMirror = true;
                        slow = true;
                        return false;
                    }

                    if (closed) {
                        return false;
                    }
                } while (remainingGap > GAP_CLOSED_CHECK_INTERVAL);

                return true;
            }

            @Override
            public boolean hasNext() {
                if (slow) {
                    // The stream has been closed or the source has ended, a failed next() has kept elements for its
                    // retry, or the gap after the last window has not been skipped yet.
                    if (closedMirror) {
                        prev = none;
                        prevPrev = none;
                        bufA = none;
                        bufB = none;
                        return false;
                    }

                    if (bufA != none) {
                        return true;
                    }

                    if (remainingGap > 0) {
                        if (remainingGap > GAP_CLOSED_CHECK_INTERVAL && !skipLongGap()) {
                            return false;
                        }

                        while (remainingGap > 0 && elements.hasNext()) {
                            elements.next();
                            remainingGap--;
                        }

                        // deep review 2026-11-30 (round 14, H5): a gap that ran into the end of the source ends the
                        // iteration (the source used to be asked once more below).
                        if (remainingGap > 0) {
                            remainingGap = 0;
                            closedMirror = true;
                            slow = true;
                            return false;
                        }
                    }

                    // Nothing is pending any more. closedMirror is read after the write, so that a close() from another
                    // thread between the test above and this write is not lost.
                    slow = false;

                    if (closedMirror) {
                        slow = true;
                        return false;
                    }
                }

                if (ignoreNotPaired && (prevPrev == none || prev == none) && !readAhead()) {
                    return false;
                }

                // slow is tested again after elements.hasNext(): an upstream callback may close the stream there, and on
                // this path nothing but a close can have set it.
                if (elements.hasNext()) {
                    return !slow; // || (!ignoreNotPaired && prev != none);
                }

                closedMirror = true; // the source has ended (round 14, H4): see the pair form
                slow = true;
                return false;
            }

            /**
             * Reads the first two elements of the next window ahead as far as the source has them
             * ({@code ignoreNotPaired} only). Kept out of {@code hasNext()}: see the pair form.
             *
             * @return {@code false} if the stream was closed by the source's {@code hasNext()} (nothing more is read then),
             *         or if the source has ended (round 14, H4: recorded, and the source is not asked again; it was asked
             *         up to three times, and an element it delivered after the end could start the window)
             */
            private boolean readAhead() {
                if (prevPrev == none) {
                    if (!elements.hasNext()) {
                        closedMirror = true; // the source has ended (round 14, H4): see the pair form
                        slow = true;
                        return false;
                    }

                    if (slow) {
                        return false;
                    }

                    prevPrev = elements.next();
                }

                if (prev == none) {
                    if (!elements.hasNext()) {
                        closedMirror = true;
                        slow = true;
                        return false;
                    }

                    if (slow) {
                        return false;
                    }

                    prev = elements.next();
                }

                return true;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (ignoreNotPaired) {
                    final T first = prevPrev;
                    final T second = prev;
                    final T third = elements.next();

                    if (increment == 1) {
                        prevPrev = second;
                        prev = third;
                    } else if (increment == 2) {
                        prevPrev = third;
                        prev = none;
                    } else {
                        prevPrev = none;
                        prev = none;
                        if (increment > windowSize) {
                            remainingGap = increment - windowSize;
                            slow = true;
                        }
                    }

                    return mapper.apply(first, second, third);
                } else if (bufA != none) {
                    return nextAfterFailedRead();
                } else if (increment == 1) {
                    // In the three branches below the third element is asked for only when there is a second one: a
                    // missing second element means that the source has just reported its end.
                    final T first;
                    T second;

                    if (prevPrev == none) {
                        first = elements.next();
                        second = none;
                    } else {
                        first = prevPrev;
                        second = prev;
                    }

                    final T third;

                    // round 14 (H4): a missing element ends the iteration (closedMirror and slow), here and below.
                    try {
                        if (second == none && elements.hasNext()) {
                            second = elements.next();
                        }

                        if (second != none && elements.hasNext()) {
                            third = elements.next();
                        } else {
                            third = none;
                            closedMirror = true;
                            slow = true;
                        }
                    } catch (final Throwable e) {
                        bufA = first;
                        slow = true;
                        bufB = second;
                        throw e;
                    }

                    prevPrev = second;
                    prev = third;

                    return mapper.apply(first, second == none ? null : second, third == none ? null : third);
                } else if (increment == 2) {
                    final T first = prev == none ? elements.next() : prev;
                    T second = none;
                    final T third;

                    try {
                        if (elements.hasNext()) {
                            second = elements.next();
                        }

                        if (second != none && elements.hasNext()) {
                            third = elements.next();
                        } else {
                            third = none;
                            closedMirror = true;
                            slow = true;
                        }
                    } catch (final Throwable e) {
                        bufA = first;
                        slow = true;
                        bufB = second;
                        throw e;
                    }

                    prev = third;

                    return mapper.apply(first, second == none ? null : second, third == none ? null : third);
                } else {
                    final T first = elements.next();
                    T second = none;
                    final T third;

                    try {
                        if (elements.hasNext()) {
                            second = elements.next();
                        }

                        if (second != none && elements.hasNext()) {
                            third = elements.next();
                        } else {
                            third = null;
                            closedMirror = true;
                            slow = true;
                        }
                    } catch (final Throwable e) {
                        bufA = first;
                        slow = true;
                        bufB = second;
                        throw e;
                    }

                    if (increment > windowSize) {
                        remainingGap = increment - windowSize;
                        slow = true;
                    }

                    return mapper.apply(first, second == none ? null : second, third);
                }
            }

            /**
             * The retry of a {@code next()} in which a read failed: the first element of the window is in {@code bufA},
             * the second one in {@code bufB} if it had been read. What is read here is kept as well if a read fails again.
             */
            private R nextAfterFailedRead() {
                T second = bufB;

                if (second == none && elements.hasNext()) {
                    second = elements.next();
                    bufB = second;
                }

                final T third;

                if (second != none && elements.hasNext()) {
                    third = elements.next();
                } else {
                    third = none;
                    closedMirror = true; // round 14 (H4), as in next()
                    slow = true;
                }
                final T first = bufA;
                bufA = none;
                bufB = none;

                if (increment == 1) {
                    prevPrev = second;
                    prev = third;
                } else if (increment == 2) {
                    prev = third;
                } else if (increment > windowSize) {
                    remainingGap = increment - windowSize;
                    slow = true;
                }

                return mapper.apply(first, second == none ? null : second, third == none ? null : third);
            }
        };

        // Registered for every increment: see slidingMap(int, boolean, BiFunction).
        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public Stream<T> mapFirst(final Function<? super T, ? extends T> mapperForFirst) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForFirst, cs.mapperForFirst);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean isFirst = true;

            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                if (isFirst) {
                    final T first = elements.next();
                    isFirst = false;
                    return mapperForFirst.apply(first);
                } else {
                    return elements.next();
                }
            }

            // deep review 2026-11-30 G15: once the first element is done, advance(..) is the upstream's own, so it is
            // failure-atomic exactly when that is (as Seq.mapFirst): skip(..) re-checks periodically and then skips the
            // rest with one advance() instead of walking it element by element.
            @Override
            boolean supportsFailureAtomicAdvance() {
                return !isFirst && elements.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                if (isFirst) {
                    if (hasNext()) {
                        next();
                        elements.advance(n - 1);
                    }
                } else {
                    elements.advance(n);
                }
            }

            // deep review 2026-11-30 (round 15): as advance(n), telling whether the upstream reported its end inside the
            // skip (see ObjIteratorEx.skipReportingEnd), so that forEachPair/forEachTriple end there without asking it
            // again (they asked once more, and a source that reports its end once and then delivers more went on after
            // the gap). Before the first element (never the case for those, which read a window before any gap): exactly
            // advance(n), which does not tell.
            @Override
            protected boolean advanceReportingEnd(final long n) {
                if (isFirst || n <= 0) {
                    advance(n);
                    return false;
                }

                if (upstreamKind == 0) {
                    upstreamKind = ObjIteratorEx.skipKind(elements);
                }

                return ObjIteratorEx.skipReportingEnd(elements, n, upstreamKind);
            }

            // deep review 2026-11-30 (round 7, step): as advance(n), the upstream's own skip once the first element is done:
            // its resumable skip, or its own advance(n) as before if it has one and no resumable one (see
            // ObjIteratorEx.skipKind). Before the first element (never the case for step, which takes one before any
            // gap): exactly advance(n), as before. upstreamKind: 0 until looked up.
            private int upstreamKind = 0;

            @Override
            void advanceResumably(final long n, final long[] left) {
                if (isFirst) {
                    ObjIteratorEx.advanceAsBefore(this, n, left);
                    return;
                }

                if (upstreamKind == 0) {
                    upstreamKind = ObjIteratorEx.skipKind(elements);
                }

                if (upstreamKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                    ObjIteratorEx.advanceAsBefore(elements, n, left);
                } else {
                    elements.advanceResumably(n, left);
                }
            }

            @Override
            public long count() {
                if (isFirst) {
                    if (hasNext()) {
                        next();
                        // deep review 2026-11-30 G15: addExact (as Seq.mapFirst): a remaining count of Long.MAX_VALUE
                        // (cycled(..)) wrapped to Long.MIN_VALUE here, and a following skip(n).count() then returned 0.
                        return Math.addExact(elements.count(), 1);
                    }

                    return 0;
                }

                return elements.count();
            }

            // deep review 2026-11-30 G15: a terminal count is passed on as a terminal count (skipLast then keeps only a
            // counter), and a skipped prefix is passed on too, so that cycled(..).mapFirst(..).skip(n).count() returns
            // a count that fits in a long, as it does without mapFirst. The mapper still runs exactly once.
            @Override
            long countForTerminal() {
                return countForTerminal(0);
            }

            @Override
            long countForTerminal(final long skipped) {
                if (isFirst) {
                    if (!hasNext()) {
                        return 0;
                    }

                    next();

                    return skipped > 0 ? elements.countForTerminal(skipped - 1) : Math.addExact(elements.countForTerminal(), 1);
                }

                return elements.countForTerminal(skipped);
            }
        }, false, null);
    }

    @Override
    public <R> Stream<R> mapFirstOrElse(final Function<? super T, ? extends R> mapperForFirst, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForFirst, cs.mapperForFirst);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean isFirst = true;

            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public R next() throws NoSuchElementException {
                if (isFirst) {
                    final T first = elements.next();
                    isFirst = false;
                    return mapperForFirst.apply(first);
                } else {
                    return mapperForElse.apply(elements.next());
                }
            }

        }, false, null);
    }

    @Override
    public Stream<T> mapLast(final Function<? super T, ? extends T> mapperForLast) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForLast, cs.mapperForLast);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            // deep review 2026-11-30 G15: as Seq.mapLast. The element pulled by next() is held in pending until the
            // look-ahead elements.hasNext() has completed, so a source whose hasNext() fails there no longer loses it
            // (a retried next() returns it); the look-ahead result is kept for the following hasNext(), so the source
            // is asked once per element instead of twice, and not again after it reported its end.
            @SuppressWarnings("unchecked")
            private final T none = (T) NONE;
            private T pending = none;
            private boolean hasNext = false;
            private boolean exhausted = false;

            @Override
            public boolean hasNext() {
                if (pending != none) {
                    return true;
                }

                if (exhausted) {
                    return false;
                }

                if (!hasNext) {
                    if (elements.hasNext()) {
                        hasNext = true;
                    } else {
                        exhausted = true;
                    }
                }

                return hasNext;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (pending == none) {
                    if (!hasNext && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    pending = elements.next();
                }

                final boolean more = elements.hasNext();
                final T cur = pending;
                pending = none;

                if (more) {
                    hasNext = true;
                    return cur;
                } else {
                    exhausted = true;
                    return mapperForLast.apply(cur);
                }
            }

        }, false, null);
    }

    @Override
    public <R> Stream<R> mapLastOrElse(final Function<? super T, ? extends R> mapperForLast, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForLast, cs.mapperForLast);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            // deep review 2026-11-30 G15: as Seq.mapLastOrElse - see mapLast above (the pulled element survives a failing
            // look-ahead hasNext(), and the source is asked once per element).
            @SuppressWarnings("unchecked")
            private final T none = (T) NONE;
            private T pending = none;
            private boolean hasNext = false;
            private boolean exhausted = false;

            @Override
            public boolean hasNext() {
                if (pending != none) {
                    return true;
                }

                if (exhausted) {
                    return false;
                }

                if (!hasNext) {
                    if (elements.hasNext()) {
                        hasNext = true;
                    } else {
                        exhausted = true;
                    }
                }

                return hasNext;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (pending == none) {
                    if (!hasNext && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    pending = elements.next();
                }

                final boolean more = elements.hasNext();
                final T cur = pending;
                pending = none;

                if (more) {
                    hasNext = true;
                    return mapperForElse.apply(cur);
                } else {
                    exhausted = true;
                    return mapperForLast.apply(cur);
                }
            }

        }, false, null);
    }

    @Override
    public CharStream mapToChar(final ToCharFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new CharIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                return mapper.applyAsChar(elements.next());
            }

        }, false);
    }

    @Override
    public ByteStream mapToByte(final ToByteFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ByteIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                return mapper.applyAsByte(elements.next());
            }

        }, false);
    }

    @Override
    public ShortStream mapToShort(final ToShortFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new ShortIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                return mapper.applyAsShort(elements.next());
            }

        }, false);
    }

    @Override
    public IntStream mapToInt(final ToIntFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return mapper.applyAsInt(elements.next());
            }

        }, false);
    }

    @Override
    public LongStream mapToLong(final ToLongFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new LongIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                return mapper.applyAsLong(elements.next());
            }

        }, false);
    }

    @Override
    public FloatStream mapToFloat(final ToFloatFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new FloatIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return mapper.applyAsFloat(elements.next());
            }

        }, false);
    }

    @Override
    public DoubleStream mapToDouble(final ToDoubleFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return newStream(new DoubleIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return mapper.applyAsDouble(elements.next());
            }

        }, false);
    }

    @Override
    public <R> Stream<R> flatMap(final Function<? super T, ? extends Stream<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<R> iter = new SequentialFlatMapObjIterator<>() {
            private Iterator<? extends R> cur = null;
            private boolean hasMappedStream;

            @Override
            public boolean hasNext() {
                // deep review 2026-11-27 G14: stop after close() instead of emitting the rest of the current (already closed)
                // mapped stream, as flatmap/flatMapArray do. closeResource() is final in SequentialFlatMapObjIterator, so its
                // own closed flag is read here; cur stays producer-owned (only this method clears it). next() deliberately
                // does not check it: an element that hasNext() already reported before close() is still returned
                // (StreamFlatMapCleanupReview20261009Test.closeLeavesTheTraversingIteratorIntact / cancellationPreserves..).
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
                        final Stream<? extends R> s = mapper.apply(elements.next());

                        // deep review 2026-11-30 (round 5, S-1): as Seq.flatMap. The upstream itself would be drained and
                        // closed by its own flatMap stage (the result silently lost the elements read so far), and the
                        // returned stream itself - the stream whose iterator is this one - would make cur this iterator,
                        // so cur.hasNext() recursed until StackOverflowError. Checked once per mapped stream, before it is
                        // adopted: this stage must not close the stream it is part of.
                        if (s == IteratorStream.this || (s instanceof final IteratorStream<?> mapped && mapped.elements == this)) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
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
            public R next() throws NoSuchElementException {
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
    public <R> Stream<R> flatmap(final Function<? super T, ? extends Collection<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<R> iter = new ObjIteratorEx<>() { //NOSONAR
            private Iterator<? extends R> cur = null;
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                // cur is read once per check (closeResource() may clear it at any time), and the loop exits with curIt
                // non-null only after curIt.hasNext() returned true, so it is not asked a second time.
                Iterator<? extends R> curIt = cur;

                while (!closed && (curIt == null || !curIt.hasNext())) {
                    // Release the exhausted collection even if querying the outer source fails.
                    cur = null;
                    curIt = null;
                    if (!elements.hasNext() || closed) {
                        break;
                    }
                    final T next = elements.next();
                    // deep review 2026-11-30 (round 9, B5): an upstream callback may close this stream while the element is
                    // read: the mapper is not called then (as Seq.flatmap and the primitive flatmap stages).
                    if (closed) {
                        break;
                    }
                    final Collection<? extends R> c = mapper.apply(next);
                    if (closed) {
                        break;
                    }
                    cur = N.isEmpty(c) ? null : c.iterator();
                    curIt = cur;
                }

                // The mapped iterator's hasNext() may itself close this stream.
                if (closed || curIt == null) {
                    cur = null;
                    return false;
                }

                return true;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (closed) {
                    cur = null;
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                Iterator<? extends R> it = cur;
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

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @SuppressFBWarnings
    @Override
    public <R> Stream<R> flatMapArray(final Function<? super T, R[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ObjIteratorEx<R> iter = new ObjIteratorEx<>() { //NOSONAR
            private R[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Set by closeResource(): an iterator obtained before close() reports no further elements.
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    cur = null;
                    return false;
                }

                while (idx >= len) {
                    // Re-check closed around the mapper (as the primitive Iterator*Stream.flatMapArray do): a mapper that
                    // closes the stream must not make hasNext() report an element that next() then refuses.
                    // deep review 2026-12-04 G15: and after elements.hasNext(), as Seq.flatMapArray and IntStream.flatMapArray:
                    // an upstream callback that closes the stream there made this read one more element from the source.
                    if (!closed && elements.hasNext() && !closed) {
                        final T next = elements.next();

                        // deep review 2026-11-30 (round 9, B5): an upstream callback may close this stream while the element
                        // is read: the mapper is not called then (as Seq.flatMapArray and the primitive flatMapArray stages).
                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        final R[] mapped = mapper.apply(next);

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        cur = mapped;
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        cur = null;
                        break;
                    }
                }

                return !closed && idx < len;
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
                if (i + 1 >= a.length) {
                    cur = null;
                }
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

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public CharStream flatMapToChar(final Function<? super T, ? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = new CharIteratorEx() {
            private CharIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G14: set by closeResource() so an iterator obtained before close() stops instead of
            // emitting the rest of the current (already closed) mapped stream, as flatMapArrayToChar/flatmap do. A plain
            // field (no per-element volatile read): a close() from another thread is seen on a best-effort basis, and cur
            // stays producer-owned (only hasNext() clears it), as SequentialMappedStreamHolder requires. Only hasNext()
            // checks it, as in flatMap(Function): an element that hasNext() already reported before close() is still returned.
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
                        final CharStream s = mapper.apply(elements.next());

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no CharStream, so it cannot be returned.)
                        if (s instanceof final IteratorCharStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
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
    public CharStream flatMapArrayToChar(final Function<? super T, char[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToChar(mapper);
        }

        final CharIteratorEx iter = new CharIteratorEx() { //NOSONAR
            private char[] cur = null;
            private int len = 0;
            private int idx = 0;
            // review 2026-11-26: set by closeResource(), as in flatMapArray(..), so an iterator obtained before close()
            // reports no further elements (this iterator had no close hook and kept emitting after close).
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                while (idx >= len) {
                    // Re-check closed around the mapper: a mapper that closes the stream must not make hasNext()
                    // report an element that nextChar() then refuses.
                    // deep review 2026-12-04 G15: closed is also re-checked after elements.hasNext() and elements.next(), as in
                    // flatMapArray(..), Seq.flatMapArray and CharStream.flatMapArray: an upstream callback that closes the
                    // stream there made this read one more element from the source, or call the mapper once more.
                    if (!closed && elements.hasNext() && !closed) {
                        final T next = elements.next();

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        final char[] mapped = mapper.apply(next);

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        cur = mapped;
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        cur = null;
                        break;
                    }
                }

                return !closed && idx < len;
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
                if (i + 1 >= a.length) {
                    cur = null;
                }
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
    public ByteStream flatMapToByte(final Function<? super T, ? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ByteIteratorEx iter = new ByteIteratorEx() {
            private ByteIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G14: stops this iterator after close(), as in flatMapToChar above.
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
                        final ByteStream s = mapper.apply(elements.next());

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no ByteStream, so it cannot be returned.)
                        if (s instanceof final IteratorByteStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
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
    public ByteStream flatMapArrayToByte(final Function<? super T, byte[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToByte(mapper);
        }

        final ByteIteratorEx iter = new ByteIteratorEx() { //NOSONAR
            private byte[] cur = null;
            private int len = 0;
            private int idx = 0;
            // review 2026-11-26: set by closeResource(), as in flatMapArray(..), so an iterator obtained before close()
            // reports no further elements (this iterator had no close hook and kept emitting after close).
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                while (idx >= len) {
                    // Re-check closed around the mapper: a mapper that closes the stream must not make hasNext()
                    // report an element that nextByte() then refuses.
                    // deep review 2026-12-04 G15: closed is also re-checked after elements.hasNext() and elements.next(), as in
                    // flatMapArrayToChar(..) above.
                    if (!closed && elements.hasNext() && !closed) {
                        final T next = elements.next();

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        final byte[] mapped = mapper.apply(next);

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        cur = mapped;
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        cur = null;
                        break;
                    }
                }

                return !closed && idx < len;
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
                if (i + 1 >= a.length) {
                    cur = null;
                }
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
    public ShortStream flatMapToShort(final Function<? super T, ? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final ShortIteratorEx iter = new ShortIteratorEx() {
            private ShortIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G14: stops this iterator after close(), as in flatMapToChar above.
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
                        final ShortStream s = mapper.apply(elements.next());

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no ShortStream, so it cannot be returned.)
                        if (s instanceof final IteratorShortStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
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
    public ShortStream flatMapArrayToShort(final Function<? super T, short[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToShort(mapper);
        }

        final ShortIteratorEx iter = new ShortIteratorEx() { //NOSONAR
            private short[] cur = null;
            private int len = 0;
            private int idx = 0;
            // review 2026-11-26: set by closeResource(), as in flatMapArray(..), so an iterator obtained before close()
            // reports no further elements (this iterator had no close hook and kept emitting after close).
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                while (idx >= len) {
                    // Re-check closed around the mapper: a mapper that closes the stream must not make hasNext()
                    // report an element that nextShort() then refuses.
                    // deep review 2026-12-04 G15: closed is also re-checked after elements.hasNext() and elements.next(), as in
                    // flatMapArrayToChar(..) above.
                    if (!closed && elements.hasNext() && !closed) {
                        final T next = elements.next();

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        final short[] mapped = mapper.apply(next);

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        cur = mapped;
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        cur = null;
                        break;
                    }
                }

                return !closed && idx < len;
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
                if (i + 1 >= a.length) {
                    cur = null;
                }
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
    public IntStream flatMapToInt(final Function<? super T, ? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final IntIteratorEx iter = new IntIteratorEx() {
            private IntIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G14: stops this iterator after close(), as in flatMapToChar above.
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
                        final IntStream s = mapper.apply(elements.next());

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no IntStream, so it cannot be returned.)
                        if (s instanceof final IteratorIntStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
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
    public IntStream flatMapArrayToInt(final Function<? super T, int[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToInt(mapper);
        }

        final IntIteratorEx iter = new IntIteratorEx() { //NOSONAR
            private int[] cur = null;
            private int len = 0;
            private int idx = 0;
            // review 2026-11-26: set by closeResource(), as in flatMapArray(..), so an iterator obtained before close()
            // reports no further elements (this iterator had no close hook and kept emitting after close).
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                while (idx >= len) {
                    // Re-check closed around the mapper: a mapper that closes the stream must not make hasNext()
                    // report an element that nextInt() then refuses.
                    // deep review 2026-12-04 G15: closed is also re-checked after elements.hasNext() and elements.next(), as in
                    // flatMapArrayToChar(..) above.
                    if (!closed && elements.hasNext() && !closed) {
                        final T next = elements.next();

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        final int[] mapped = mapper.apply(next);

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        cur = mapped;
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        cur = null;
                        break;
                    }
                }

                return !closed && idx < len;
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
                if (i + 1 >= a.length) {
                    cur = null;
                }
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
    public LongStream flatMapToLong(final Function<? super T, ? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final LongIteratorEx iter = new LongIteratorEx() {
            private LongIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G14: stops this iterator after close(), as in flatMapToChar above.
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
                        final LongStream s = mapper.apply(elements.next());

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no LongStream, so it cannot be returned.)
                        if (s instanceof final IteratorLongStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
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
    public LongStream flatMapArrayToLong(final Function<? super T, long[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToLong(mapper);
        }

        final LongIteratorEx iter = new LongIteratorEx() { //NOSONAR
            private long[] cur = null;
            private int len = 0;
            private int idx = 0;
            // review 2026-11-26: set by closeResource(), as in flatMapArray(..), so an iterator obtained before close()
            // reports no further elements (this iterator had no close hook and kept emitting after close).
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                while (idx >= len) {
                    // Re-check closed around the mapper: a mapper that closes the stream must not make hasNext()
                    // report an element that nextLong() then refuses.
                    // deep review 2026-12-04 G15: closed is also re-checked after elements.hasNext() and elements.next(), as in
                    // flatMapArrayToChar(..) above.
                    if (!closed && elements.hasNext() && !closed) {
                        final T next = elements.next();

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        final long[] mapped = mapper.apply(next);

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        cur = mapped;
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        cur = null;
                        break;
                    }
                }

                return !closed && idx < len;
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
                if (i + 1 >= a.length) {
                    cur = null;
                }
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
    public FloatStream flatMapToFloat(final Function<? super T, ? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = new FloatIteratorEx() {
            private FloatIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G14: stops this iterator after close(), as in flatMapToChar above.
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
                        final FloatStream s = mapper.apply(elements.next());

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no FloatStream, so it cannot be returned.)
                        if (s instanceof final IteratorFloatStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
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
    public FloatStream flatMapArrayToFloat(final Function<? super T, float[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToFloat(mapper);
        }

        final FloatIteratorEx iter = new FloatIteratorEx() { //NOSONAR
            private float[] cur = null;
            private int len = 0;
            private int idx = 0;
            // review 2026-11-26: set by closeResource(), as in flatMapArray(..), so an iterator obtained before close()
            // reports no further elements (this iterator had no close hook and kept emitting after close).
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                while (idx >= len) {
                    // Re-check closed around the mapper: a mapper that closes the stream must not make hasNext()
                    // report an element that nextFloat() then refuses.
                    // deep review 2026-12-04 G15: closed is also re-checked after elements.hasNext() and elements.next(), as in
                    // flatMapArrayToChar(..) above.
                    if (!closed && elements.hasNext() && !closed) {
                        final T next = elements.next();

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        final float[] mapped = mapper.apply(next);

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        cur = mapped;
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        cur = null;
                        break;
                    }
                }

                return !closed && idx < len;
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
                if (i + 1 >= a.length) {
                    cur = null;
                }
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
    public DoubleStream flatMapToDouble(final Function<? super T, ? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        final DoubleIteratorEx iter = new DoubleIteratorEx() {
            private DoubleIterator cur = null;
            private boolean hasMappedStream;
            private final SequentialMappedStreamHolder mappedStream = new SequentialMappedStreamHolder();
            // deep review 2026-11-27 G14: stops this iterator after close(), as in flatMapToChar above.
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
                        final DoubleStream s = mapper.apply(elements.next());

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function) (round 5, S-1) and Seq.flatMap. The returned
                        // stream itself - the stream whose iterator is this one - would make cur this iterator, so cur.hasNext()
                        // recursed until StackOverflowError. Checked once per mapped stream, before it is adopted: this stage must
                        // not close the stream it is part of. (The upstream itself is no DoubleStream, so it cannot be returned.)
                        if (s instanceof final IteratorDoubleStream mapped && mapped.elements == this) {
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        if (!mappedStream.adoptOrClose(s)) {
                            cur = null;
                            break;
                        }

                        hasMappedStream = s != null;

                        if (s == null) {
                            cur = null;
                        } else {
                            try {
                                cur = s.iteratorEx();
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                // Release the adopted child now and attach its close failure to this opening failure, as the
                                // primitive streams do, instead of leaving it to the next hasNext() or the outer close().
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
    public DoubleStream flatMapArrayToDouble(final Function<? super T, double[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.flatMapArrayToDouble(mapper);
        }

        final DoubleIteratorEx iter = new DoubleIteratorEx() { //NOSONAR
            private double[] cur = null;
            private int len = 0;
            private int idx = 0;
            // review 2026-11-26: set by closeResource(), as in flatMapArray(..), so an iterator obtained before close()
            // reports no further elements (this iterator had no close hook and kept emitting after close).
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                while (idx >= len) {
                    // Re-check closed around the mapper: a mapper that closes the stream must not make hasNext()
                    // report an element that nextDouble() then refuses.
                    // deep review 2026-12-04 G15: closed is also re-checked after elements.hasNext() and elements.next(), as in
                    // flatMapArrayToChar(..) above.
                    if (!closed && elements.hasNext() && !closed) {
                        final T next = elements.next();

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        final double[] mapped = mapper.apply(next);

                        if (closed) {
                            cur = null;
                            len = 0;
                            idx = 0;
                            return false;
                        }

                        cur = mapped;
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        cur = null;
                        break;
                    }
                }

                return !closed && idx < len;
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
                if (i + 1 >= a.length) {
                    cur = null;
                }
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
     * Advances by {@code groups * groupSize - buffered} source elements without truncating a
     * product that exceeds {@link Long#MAX_VALUE}. The source may contain more than that many
     * elements, so oversized requests are divided into representable advances until the request
     * is satisfied or the source is exhausted.
     *
     * @param source the source iterator
     * @param groups the positive number of groups to skip
     * @param groupSize the positive number of source elements per group
     * @param buffered the non-negative prefix already removed from the source; must not exceed the product
     */
    private static void advanceSource(final ObjIteratorEx<?> source, long groups, final int groupSize, int buffered) {
        final long groupsPerAdvance = Long.MAX_VALUE / groupSize;

        while (groups > 0) {
            final long batch = Math.min(groups, groupsPerAdvance);
            final long distance = batch * groupSize;
            final int bufferedInBatch = (int) Math.min(distance, buffered);

            if (distance > bufferedInBatch) {
                source.advance(distance - bufferedInBatch);
            }

            buffered -= bufferedInBatch;
            groups -= batch;

            if (groups > 0 && !source.hasNext()) {
                return;
            }
        }
    }

    @Override
    public <C extends Collection<T>> Stream<C> split(final int chunkSize, final IntFunction<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(chunkSize, cs.chunkSize);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        final boolean isDefaultFactory = collectionSupplier == IntFunctions.ofList();

        final ObjIteratorEx<C> iter = new ObjIteratorEx<>() { //NOSONAR
            // Reused read buffer for a non-default collectionSupplier (see toChunkCollection).
            private ArrayList<T> scratch = null;
            // deep review 2026-11-30 (round 2, split/sliding after close): set by closeResource(), as in Seq.split(int, ..)
            // since r169: an iterator obtained before close() (stream.iterator(), or the one a downstream buffered()/
            // parallel stage pulls) reports no further chunks instead of reading the closed source on, count() is 0 and
            // advance(n) does nothing. A plain field, as in flatmap(..)/top(..) of this class: hasNext() reads it before
            // and after asking the source, i.e. per chunk and never per source element (next() has no check of its own),
            // and a close() from another thread is seen on a best-effort basis (buffered() and the parallel stages stop
            // their own pull loops). The read buffer is released by hasNext()/count() on the pulling thread, not by
            // closeResource(): a downstream worker may still be inside next().
            // deep review 2026-11-30 (round 11, E9): next() has a check of its own now, once per TOP_CLOSED_CHECK_INTERVAL
            // elements of the chunk it reads: see closeRequested.
            private boolean closed = false;
            // deep review 2026-11-30 (round 11, E9): also set by closeResource(), last. Read by next() only, once per
            // TOP_CLOSED_CHECK_INTERVAL elements of the chunk it reads (a fill emits nothing, and on an endless source
            // split(Integer.MAX_VALUE) never ends it), as Seq.split(int, ..) does.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    scratch = null;
                    return false;
                }

                // closed is re-checked after elements.hasNext(): an upstream callback may close the stream there.
                return elements.hasNext() && !closed;
            }

            @Override
            public C next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Read the chunk first and size the container from the actual count (as ArrayStream does): the
                // chunk size is only an upper bound, and pre-sizing to it (e.g. split(Integer.MAX_VALUE)) ran out
                // of memory for a 3-element source. A bounded supplier such as ofArrayBlockingQueue still gets a
                // capacity >= the number of elements it receives.
                final ArrayList<T> chunk = chunkBuffer(isDefaultFactory ? null : scratch, chunkSize);

                // deep review 2026-11-30 (round 11, E9): the volatile closeRequested is read once per
                // TOP_CLOSED_CHECK_INTERVAL (a power of 2) elements of the chunk, so that a close() - also one from another
                // thread - ends a longer chunk within that many further source elements; the elements read for it so far
                // are returned as the last chunk. A shorter chunk is completed, as before. One loop for every chunk size,
                // as before and as Seq.split(int, ..): a separate method for long chunks, or a loop nested in steps, made
                // split(1)/split(100) traversals 15-30% slower (measured).
                while (chunk.size() < chunkSize && elements.hasNext()) {
                    chunk.add(elements.next());

                    if ((chunk.size() & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) {
                        closed = true; // as closeResource(): makes the close visible to the plain reads of this thread
                        break;
                    }
                }

                // deep review 2026-11-30 (round 21): a chunk cut short by the end of the source is the last one: closed is
                // set as by a close, so that hasNext()/count()/advance(n) do not ask the source again (hasNext() asked it
                // once more, so a source that reports its end once and then delivers more went on after the short chunk).
                if (chunk.size() < chunkSize) {
                    closed = true;
                }

                final C result = toChunkCollection(chunk, collectionSupplier, isDefaultFactory);

                if (!isDefaultFactory) {
                    scratch = releaseChunkBuffer(chunk);
                }

                return result;
            }

            @Override
            public long count() {
                if (closed) {
                    scratch = null;
                    return 0;
                }

                final long len = elements.count();
                return len % chunkSize == 0 ? len / chunkSize : len / chunkSize + 1;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || closed) {
                    return;
                }

                advanceSource(elements, n, chunkSize, 0);
            }

            @Override
            public void closeResource() {
                closed = true;
                closeRequested = true;
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public <R> Stream<R> split(final int chunkSize, final Collector<? super T, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(chunkSize, cs.chunkSize);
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

        final ObjIteratorEx<R> iter = new ObjIteratorEx<>() { //NOSONAR
            // deep review 2026-11-30 (round 2, split/sliding after close): set by closeResource(); see
            // split(int, IntFunction) for the contract and for why this is a plain field.
            private boolean closed = false;
            // deep review 2026-11-30 (round 11, E9): for the read of a long chunk, as in split(int, IntFunction).
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                // closed is re-checked after elements.hasNext(): an upstream callback may close the stream there.
                return !closed && elements.hasNext() && !closed;
            }

            @Override
            public R next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Object container = supplier.get();
                int cnt = 0;

                // deep review 2026-11-30 (round 11, E9): as in split(int, IntFunction); once a close() is seen, the
                // elements accumulated so far are finished and returned as the last chunk.
                while (cnt < chunkSize && elements.hasNext()) {
                    accumulator.accept(container, elements.next());

                    if ((++cnt & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) {
                        closed = true; // as closeResource(): makes the close visible to the plain reads of this thread
                        break;
                    }
                }

                // deep review 2026-11-30 (round 21): a chunk cut short by the end of the source is the last one: closed is
                // set as by a close, so that hasNext()/count()/advance(n) do not ask the source again (hasNext() asked it
                // once more, so a source that reports its end once and then delivers more went on after the short chunk).
                if (cnt < chunkSize) {
                    closed = true;
                }

                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return identityFinish ? (R) container : finisher.apply(container);
            }

            @Override
            public long count() {
                if (closed) {
                    return 0;
                }

                final long len = elements.count();
                return len % chunkSize == 0 ? len / chunkSize : len / chunkSize + 1;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || closed) {
                    return;
                }

                advanceSource(elements, n, chunkSize, 0);
            }

            @Override
            public void closeResource() {
                closed = true;
                closeRequested = true;
            }
        };

        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public <C extends Collection<T>> Stream<C> split(final Predicate<? super T> predicate, final Supplier<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        final ObjIteratorEx<C> iter = new PredicateSplitIterator<C, C>(predicate) { //NOSONAR
            @Override
            C newGroup() {
                return N.requireNonNull(collectionSupplier.get(), "collectionSupplier returned null");
            }

            @Override
            void add(final C group, final T element) {
                group.add(element);
            }

            @Override
            C finish(final C group) {
                return group;
            }
        };

        // deep review 2026-11-30 (round 3, after close): the close hook ends the iterator when the stream is closed; see
        // PredicateSplitIterator.
        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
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

        final PredicateSplitIterator<Object, R> iter = new PredicateSplitIterator<>(predicate) { //NOSONAR
            @Override
            Object newGroup() {
                return supplier.get();
            }

            @Override
            void add(final Object group, final T element) {
                accumulator.accept(group, element);
            }

            @Override
            R finish(final Object group) {
                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return identityFinish ? (R) group : finisher.apply(group);
            }
        };

        // Ends the iterator when the stream is closed: see split(Predicate, Supplier).
        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    /**
     * The grouping loop shared by {@code split(Predicate, Supplier)} and {@code split(Predicate, Collector)}
     * (deep review 2026-11-27 G14: the two copies were identical apart from how a group is created, filled and finished).
     * Each group is a maximal run of consecutive elements for which the predicate gives the same result. A subclass only
     * creates, fills and finishes a group.
     *
     * @param <W> the type of the container a group is read into
     * @param <R> the type of the emitted group
     */
    private abstract class PredicateSplitIterator<W, R> extends ObjIteratorEx<R> {
        private final Predicate<? super T> predicate;
        // deep review 2026-11-30 G15: as Seq.split(Predicate, ..), the group being read is kept in fields and released
        // only when it is returned, so a failure of the source (hasNext()/next()), the predicate or the accumulation in
        // the middle of a group no longer loses the elements already read for it: the next call of next() continues
        // the same group. (The group used to be a local of next(), so a retry returned a truncated group.)
        //
        // The loop keeps the shape it had: a version that tracked every step in flags, as Seq does, measured 20-40%
        // slower, and one that cleared `next` before every read about 10%.
        //
        // `next` is an element already read from the source whose handling is not complete (NONE when there is none):
        // the element that ended the previous group, or one whose test/accumulation failed. `nextTested` is true when
        // it is the element that ended the previous group: preCondition already holds its result, so the predicate is
        // evaluated exactly once per element (an element whose accumulation failed after its test is tested again by
        // the retry, as before). `nextAdded` is true when it is already in the group in progress: an untested element
        // that starts a group (the first element of the stream) is added before it is tested, so it must not be added
        // again when its test failed and next() is retried.
        private T next = (T) NONE;
        private boolean nextTested = false;
        private boolean nextAdded = false;
        private boolean preCondition = false;
        // The container of the group in progress; a collector may supply null, hence the separate flag.
        private W group = null;
        private boolean hasGroup = false;
        // True once the group in progress holds at least one element (preCondition is then that group's condition).
        private boolean groupOpen = false;
        // deep review 2026-11-30 (round 3, after close): set by closeResource(), which both split(Predicate, ..) streams
        // register as a close handler. As split(int, ..) since round 2: an iterator obtained before close()
        // (stream.iterator(), or the one a downstream buffered()/parallel stage pulls) reports no further group instead
        // of reading the closed source on - also when the element that ended the previous group, or a group that a
        // failed next() left in progress, is pending - and the inherited count()/advance(n), which go through hasNext(),
        // give 0 / do nothing. A plain field, as in split(int, ..): hasNext() reads it once per group (twice when it has
        // to ask the source) and next() has no check of its own, so a group that is being read when the stream is closed
        // is completed and returned; a close() from another thread is seen on a best-effort basis (buffered() and the
        // parallel stages stop their own pull loops). The pending state is released by hasNext() on the pulling thread,
        // not by closeResource(): a downstream worker may still be inside next().
        // deep review 2026-11-30 (round 11, E9): next() has a check of its own now, for a group of more than
        // TOP_CLOSED_CHECK_INTERVAL elements only: see closeRequested.
        private boolean closed = false;
        // deep review 2026-11-30 (round 11, E9): also set by closeResource(), last. Read by next() only, once per
        // TOP_CLOSED_CHECK_INTERVAL elements that it adds to the group it reads (a fill emits nothing, and on an endless
        // source a predicate that never changes its result never ends it), as Seq.split(Predicate, ..) does: a close() -
        // also one from another thread - ends a longer group within that many further source elements, and the elements
        // read for it so far are returned as the last group. A group of at most that many elements is completed.
        private volatile boolean closeRequested = false;

        PredicateSplitIterator(final Predicate<? super T> predicate) {
            this.predicate = predicate;
        }

        /** Returns the empty container that the next group is read into. */
        abstract W newGroup();

        /** Adds the next element of the group being read. */
        abstract void add(W group, T element);

        /** Returns the emitted value for a completely read group. */
        abstract R finish(W group);

        @Override
        public boolean hasNext() {
            if (closed) {
                next = (T) NONE;
                group = null;
                hasGroup = false;
                groupOpen = false;
                return false;
            }

            // closed is re-checked after elements.hasNext(): an upstream callback may close the stream there.
            return next != NONE || groupOpen || (elements.hasNext() && !closed);
        }

        @Override
        public void closeResource() {
            closed = true;
            closeRequested = true;
        }

        @Override
        public R next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            if (!hasGroup) {
                group = newGroup();
                hasGroup = true;
            }

            final W g = group;

            // Normally the first call. After a failed call it is the retry of the read that failed: the element before
            // it has already been handled, and the group in progress ends here if the source has no more elements.
            if (next == NONE && (!groupOpen || elements.hasNext())) {
                next = elements.next();
            }

            boolean isFirst = !groupOpen;
            int added = 0;

            while (next != NONE) {
                if (isFirst) {
                    // The first element of a group is added first and tested afterwards - unless it was already tested
                    // as the element that ended the previous group.
                    if (!nextAdded) {
                        add(g, next);
                        nextAdded = true;
                    }

                    if (nextTested) {
                        nextTested = false;
                    } else {
                        preCondition = predicate.test(next);
                    }

                    nextAdded = false;
                    groupOpen = true;
                    isFirst = false;
                } else if (predicate.test(next) == preCondition) {
                    add(g, next);
                } else {
                    preCondition = !preCondition;
                    nextTested = true;
                    break;
                }

                // round 11, E9: see closeRequested (TOP_CLOSED_CHECK_INTERVAL is a power of 2). Counted as in
                // Seq.split(Predicate, ..): every element added in this call, so both cut a long group at the same element.
                if ((++added & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) {
                    next = (T) NONE; // the element in hand is done
                    closed = true; // as closeResource(): makes the close visible to the plain reads of this thread
                    break;
                }

                try {
                    next = elements.hasNext() ? elements.next() : (T) NONE;
                } catch (final Throwable e) {
                    // The element in hand is done and only the read of the following one failed: forget it, so that
                    // a retried next() does not handle it twice. (In the catch block, not as a second field write per
                    // element in the loop.)
                    next = (T) NONE;
                    throw e;
                }
            }

            // Release the group before finishing it: if the finisher throws, a retried next() starts the following group
            // (with the pending boundary element, if any) instead of adding to the container of the failed one.
            group = null;
            hasGroup = false;
            groupOpen = false;

            return finish(g);
        }
    }

    @Override
    public <C extends Collection<T>> Stream<C> sliding(final int windowSize, final int increment, final IntFunction<? extends C> collectionSupplier)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgument(windowSize > 0 && increment > 0, "windowSize=%s and increment=%s must be bigger than 0", windowSize, increment);
        checkArgNotNull(collectionSupplier, cs.collectionSupplier);

        final boolean isDefaultFactory = collectionSupplier == IntFunctions.ofList();

        final ObjIteratorEx<C> iter = new SlidingIterator<ArrayList<T>, C>(windowSize, increment) { //NOSONAR
            // Reused read buffer for a non-default collectionSupplier (see toChunkCollection).
            private ArrayList<T> scratch = null;

            @Override
            ArrayList<T> newWindow() {
                // Collect the window first and size the container from the actual count - see split(int, IntFunction).
                return chunkBuffer(isDefaultFactory ? null : scratch, windowSize);
            }

            @Override
            void add(final ArrayList<T> window, final T element) {
                window.add(element);
            }

            @Override
            C finish(final ArrayList<T> window) {
                final C result = toChunkCollection(window, collectionSupplier, isDefaultFactory);

                if (!isDefaultFactory) {
                    scratch = releaseChunkBuffer(window);
                }

                return result;
            }

            @Override
            void releaseBuffer() {
                scratch = null;
            }
        };

        // deep review 2026-11-30 (round 2, split/sliding after close): the close hook is registered for every increment
        // (round 1: only when there was a gap to skip), because the iterator now ends when the stream is closed.
        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public <R> Stream<R> sliding(final int windowSize, final int increment, final Collector<? super T, ?, R> collector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgument(windowSize > 0 && increment > 0, "windowSize=%s and increment=%s must be bigger than 0", windowSize, increment);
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

        final SlidingIterator<Object, R> iter = new SlidingIterator<>(windowSize, increment) { //NOSONAR
            @Override
            Object newWindow() {
                return supplier.get();
            }

            @Override
            void add(final Object window, final T element) {
                accumulator.accept(window, element);
            }

            @Override
            R finish(final Object window) {
                // review 2026-11-26: a non-identity collector whose finisher() returned null must fail when applied (NPE, as
                // in groupTo and java.util.stream), not silently return the raw container: test the characteristic.
                return identityFinish ? (R) window : finisher.apply(window);
            }
        };

        // Registered for every increment: see sliding(int, int, IntFunction).
        return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    /**
     * The window bookkeeping shared by {@code sliding(int, int, IntFunction)} and {@code sliding(int, int, Collector)}
     * (deep review 2026-11-27 G14: the two copies were identical apart from how a window is created, filled and
     * finished): the elements kept for the next window, the gap deferred after a window, {@code count()} and
     * {@code advance(long)}. A subclass only creates, fills and finishes a window.
     *
     * @param <W> the type of the container a window is read into
     * @param <R> the type of the emitted window
     */
    private abstract class SlidingIterator<W, R> extends ObjIteratorEx<R> {
        private final int windowSize;
        private final int increment;
        /**
         * The elements shared with the next window. An ArrayDeque rather than a LinkedList, so no node is
         * allocated per element; ArrayDeque rejects null, so a null element is stored as the private NONE
         * sentinel and restored when it is copied into a window.
         */
        private Deque<Object> queue = null;
        // The gap to skip before the next window. deep review 2026-11-30 (round 14, H5): -1 once a gap skip has run into
        // the end of the source: the iteration has ended, and hasNext()/count()/advance(n) do not ask the source again
        // (they asked it once more, so a source that reports its end once and then delivers more went on after the gap).
        // A value rather than a flag, so that the window path tests nothing new (remainingGap != 0 instead of > 0).
        private int remainingGap = 0;
        // Set by closeResource(), which every sliding(..) stream registers as a close handler.
        // deep review 2026-11-30 (round 2, split/sliding after close): as in Seq.sliding since r169, an iterator obtained
        // before close() (stream.iterator(), or the one a downstream buffered()/parallel stage pulls) then reports no
        // further windows instead of reading the closed source on, count() is 0 and advance(n) does nothing. It is the
        // flag of round 1's gap skip (see GAP_CLOSED_CHECK_INTERVAL), which has to be volatile for that scanning loop, so
        // no second (plain) flag is kept beside it: hasNext() reads it before and after asking the source, i.e. per
        // window and never per source element (next() has no check of its own), which measured at parity with the
        // unchecked code (sliding(4, 1) and sliding(4, 4) over 2,000,000 elements). The overlap queue and the read
        // buffer are released by hasNext()/count() on the pulling thread, not by closeResource(): a downstream worker
        // may still be inside next().
        private volatile boolean closed = false;

        SlidingIterator(final int windowSize, final int increment) {
            this.windowSize = windowSize;
            this.increment = increment;
        }

        /** Returns the empty container that the next window is read into. */
        abstract W newWindow();

        /** Adds the next element of the window being read. */
        abstract void add(W window, T element);

        /** Returns the emitted value for a completely read window. */
        abstract R finish(W window);

        /**
         * Releases a read buffer that the subclass reuses between windows; called by {@code hasNext()}/{@code count()}
         * once the stream has been closed.
         */
        void releaseBuffer() {
            // No buffer by default.
        }

        @Override
        public boolean hasNext() {
            if (closed) {
                queue = null;
                releaseBuffer();
                return false;
            }

            if (remainingGap != 0) {
                if (remainingGap < 0 || (remainingGap > GAP_CLOSED_CHECK_INTERVAL && !skipLongGap())) {
                    return false; // the source has ended inside a gap (round 14, H5), or the stream was closed
                }

                while (remainingGap > 0 && elements.hasNext()) {
                    elements.next();
                    remainingGap--;
                }

                if (remainingGap > 0) {
                    return endInGap();
                }
            }

            // closed is re-checked after elements.hasNext(): an upstream callback may close the stream there.
            final boolean more = elements.hasNext() && !closed;
            if (!more) {
                queue = null;
            }
            return more;
        }

        @Override
        public void closeResource() {
            closed = true;
        }

        /**
         * Skips a gap of more than {@code GAP_CLOSED_CHECK_INTERVAL} elements down to at most that many, in chunks of
         * that size, reading {@code closed} once per chunk. Kept out of {@code hasNext()}, whose own skip loop (for the
         * rest, and for every shorter gap) is the plain one. A source failure leaves the unfinished rest of the gap for
         * the next call.
         *
         * @return {@code false} if the stream was closed while the gap was being skipped, or if the source has ended
         *         inside the gap (round 14, H5: recorded by endInGap())
         */
        private boolean skipLongGap() {
            do {
                final int stop = remainingGap - GAP_CLOSED_CHECK_INTERVAL;

                while (remainingGap > stop && elements.hasNext()) {
                    elements.next();
                    remainingGap--;
                }

                if (remainingGap > stop) {
                    return endInGap(); // the source has ended
                }

                if (closed) {
                    return false;
                }
            } while (remainingGap > GAP_CLOSED_CHECK_INTERVAL);

            return true;
        }

        /**
         * Records that the source has ended inside a gap (deep review 2026-11-30, round 14, H5), or inside a window (round
         * 21): see {@code remainingGap}.
         * Releases the overlap, as {@code hasNext()} does at the end of the source.
         *
         * @return {@code false}, for {@code hasNext()} to return
         */
        private boolean endInGap() {
            remainingGap = -1;
            queue = null;
            return false;
        }

        @SuppressWarnings("unchecked")
        @Override
        public R next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            if (increment < windowSize && queue == null) {
                queue = new ArrayDeque<>();
            }

            final W window = newWindow();
            int cnt = 0;

            if (increment < windowSize && queue.size() > 0) {
                cnt = queue.size();

                for (final Object e : queue) {
                    add(window, e == NONE ? null : (T) e);
                }

                if (queue.size() <= increment) {
                    queue.clear();
                } else {
                    for (int i = 0; i < increment; i++) {
                        queue.removeFirst();
                    }
                }
            }

            T next = null;

            while (cnt < windowSize && elements.hasNext()) {
                next = elements.next();
                add(window, next);
                cnt++;

                if (cnt > increment) {
                    queue.add(next == null ? NONE : next);
                }
            }

            // deep review 2026-11-30 (round 21): a window cut short by the end of the source is the last one: the end
            // is latched as for a gap (round 14, H5), so that hasNext()/count()/advance(n) do not ask the source again
            // (hasNext() asked it once more, so a source that reports its end once and then delivers more went on after
            // the short window).
            if (cnt < windowSize) {
                endInGap();
            } else {
                remainingGap = Math.max(0, increment - windowSize);
            }

            return finish(window);
        }

        @Override
        public long count() {
            if (closed) {
                queue = null;
                releaseBuffer();
                return 0;
            }

            // next() defers the gap after a window until the following access.
            // Consume that gap before counting the remaining window starts. hasNext() returns false there if the source
            // has ended (no window is left) or if the stream was closed during the skip (the source is not read on).
            // Round 14 (H5): also once a gap has run into the end (remainingGap < 0).
            if (remainingGap != 0 && !hasNext()) {
                return 0;
            }

            final int prevSize = increment >= windowSize ? 0 : (queue == null ? 0 : queue.size());
            final long remaining = elements.count();
            // After advance(n), the queue may hold only leftover-prefix elements from a
            // previous window with no new source elements available; no new window can
            // start in that case.
            if (remaining == 0) {
                return 0;
            }

            return countSlidingWindows(remaining, windowSize, increment, prevSize);
        }

        @Override
        public void advance(final long n) {
            if (n <= 0 || closed) {
                return;
            }

            if (remainingGap != 0 && !hasNext()) { // round 14 (H5): != 0, see count()
                return;
            }

            if (increment >= windowSize) {
                //noinspection DuplicateExpressions
                advanceSource(elements, n, increment, 0);
            } else {
                final int prevSize = queue == null ? 0 : queue.size(); //NOSONAR

                if (n <= Long.MAX_VALUE / increment && n * increment < prevSize) {
                    final long m = n * increment;
                    for (int i = 0; i < m; i++) {
                        queue.removeFirst();
                    }
                } else {
                    if (N.notEmpty(queue)) {
                        queue.clear();
                    }

                    advanceSource(elements, n, increment, prevSize);
                }

                if (queue == null) {
                    queue = new ArrayDeque<>();
                }

                final int countToKeepInQueue = windowSize - increment;
                int cnt = queue.size();

                while (cnt++ < countToKeepInQueue && elements.hasNext()) {
                    final T next = elements.next();
                    queue.add(next == null ? NONE : next);
                }
            }
        }
    }

    /**
     * Returns a stream consisting of the distinct elements of this stream, preserving encounter order.
     * Equality and hashing, rather than ordering equivalence, determine whether elements are duplicates.
     * Array elements use deep content equality and hashing.
     * This remains true for naturally sorted streams because a type's natural ordering is not required
     * to be consistent with {@link Object#equals(Object)}.
     *
     * <p>This is a stateful intermediate operation that maintains a set of previously seen elements.
     *
     * @return a new stream containing only the distinct elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Stream<T> distinct() throws IllegalStateException {
        assertNotClosed();

        // A sorted stream cannot safely use adjacent equality alone: Comparable explicitly permits
        // orderings that are inconsistent with equals, so equal elements need not be adjacent.
        // Build the iterator directly rather than chaining filter().iteratorEx(), which would detach
        // closeHandlers into a discarded intermediate Stream.
        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private Set<Object> seen;
            private Object next = NONE;
            // Latched once the source reports no more elements, or by closeResource(): later calls never poll the
            // source again, so a source that resumes after reporting hasNext() == false cannot re-emit seen elements,
            // and an iterator obtained before close() reports no further elements.
            // deep review 2026-11-30 (round 11, E9): a plain field (no per-element volatile read), as in Seq.distinct now.
            // A close() made on the traversing thread (by an upstream callback, or by hashCode()/equals() of an element)
            // is seen at once; one from another thread (the consumer of a downstream buffered() or parallel stage) on a
            // best-effort basis while elements are emitted - those stages stop their own pull loops - and for sure
            // through closeRequested while hasNext() skips duplicates without emitting (an endless source of equal
            // elements), a loop that never leaves this iterator.
            private boolean exhausted = false;
            // deep review 2026-11-30 (round 11, E9): also set by closeResource(), last. Read by hasNext() once per
            // TOP_CLOSED_CHECK_INTERVAL duplicates it skips in one call (as closeRequested of Iterator<X>Stream.distinct),
            // so a close() from another thread stops that scan within that many further source elements; never read while
            // distinct elements are emitted.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (exhausted) {
                    return false;
                }

                if (next != NONE) {
                    return true;
                }

                if (elements.hasNext() && !exhausted) {
                    Set<Object> s = seen;
                    if (s == null) {
                        seen = s = N.newHashSet();
                    }

                    int skipped = 0;

                    do {
                        if (exhausted) {
                            seen = null;
                            next = NONE;
                            return false;
                        }

                        final T candidate = elements.next();

                        if (exhausted) {
                            seen = null;
                            next = NONE;
                            return false;
                        }

                        final boolean added = s.add(hashKey(candidate));

                        if (exhausted) {
                            seen = null;
                            next = NONE;
                            return false;
                        }

                        if (added) {
                            next = candidate;
                            return true;
                        }

                        // A duplicate, nothing to emit: see a close() from another thread (round 11, E9). The latch below
                        // makes it visible to the plain reads of this thread. TOP_CLOSED_CHECK_INTERVAL is a power of 2.
                        if ((++skipped & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) {
                            break;
                        }
                    } while (!exhausted && elements.hasNext());
                }

                exhausted = true;
                seen = null;
                next = NONE;
                return false;
            }

            @SuppressWarnings("unchecked")
            @Override
            public T next() throws NoSuchElementException {
                if (exhausted || !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Object result = next;
                if (result == NONE) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                next = NONE;
                return (T) result;
            }

            @Override
            public void closeResource() {
                exhausted = true;
                seen = null;
                next = NONE;
                closeRequested = true; // last: a reader that sees it also sees the writes above
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    @Override
    public Stream<T> distinctBy(final Function<? super T, ?> keyMapper) throws IllegalStateException, IllegalArgumentException {
        if (isParallel()) {
            // A parallel stream keeps the concurrent key set and the parallel filter of AbstractStream.distinctBy(..).
            return super.distinctBy(keyMapper);
        }

        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);

        // deep review 2026-11-30 (round 12, D8): an iterator of its own instead of filter(..), which read on after close(),
        // with the close handling and flag policy of distinct() (round 11, E9): after close() it reports no further
        // element, and while it skips elements whose key was seen before - reading the source without emitting - it reads
        // its volatile closeRequested once per TOP_CLOSED_CHECK_INTERVAL skipped elements, so a close() from another thread
        // ends that scan too. The elements read, the keyMapper calls and the result are those of the filter(..) form; the
        // key set is created on the first element and released at the end of the source and on close, as in distinct().
        // The pending element is kept as in the filter(..) form (a flag and the element), not as distinct()'s NONE
        // sentinel, so that emitting an element costs what it cost there.
        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private Set<Object> seen;
            // Whether next holds an element hasNext() has taken and next() has not handed out yet.
            private boolean hasNext = false;
            private T next = null;
            // Latched once the source reports no more elements, or by closeResource(): later calls never poll the source
            // again (the key set is released then). A plain field, as in distinct(): a close() made on the traversing thread
            // (by an upstream callback, the keyMapper or hashCode()/equals() of a key) is seen at once; one from another
            // thread on a best-effort basis while elements are emitted, and for sure through closeRequested while hasNext()
            // skips elements without emitting.
            private boolean exhausted = false;
            // Also set by closeResource(), last. Read by hasNext() once per TOP_CLOSED_CHECK_INTERVAL elements it skips in
            // one call; never read while elements are emitted.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (hasNext) {
                    return true;
                }

                if (exhausted) {
                    return false;
                }

                // exhausted is checked once after each call that can run user code: source.hasNext(), source.next() and
                // the keyMapper with hashCode()/equals() of the key.
                final ObjIteratorEx<T> source = elements;
                Set<Object> s = seen;
                int skipped = 0;

                while (source.hasNext() && !exhausted) {
                    if (s == null) {
                        seen = s = N.newHashSet();
                    }

                    final T candidate = source.next();

                    if (exhausted) {
                        break;
                    }

                    final boolean added = s.add(hashKey(keyMapper.apply(candidate)));

                    if (exhausted) {
                        break;
                    }

                    if (added) {
                        next = candidate;
                        hasNext = true;
                        return true;
                    }

                    // A key seen before, nothing to emit: see a close() from another thread. The latch below makes it
                    // visible to the plain reads of this thread. TOP_CLOSED_CHECK_INTERVAL is a power of 2.
                    if ((++skipped & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) {
                        break;
                    }
                }

                exhausted = true;
                seen = null;
                next = null;
                return false;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return next;
            }

            @Override
            public void closeResource() {
                exhausted = true;
                hasNext = false; // an element hasNext() had taken is not handed out after close(), as in distinct()
                seen = null;
                // next is left as it is (one element, as the filter(..) form kept it): a next() racing a close() from
                // another thread then hands out the element hasNext() reported, never a null that was not in the source.
                closeRequested = true; // last: a reader that sees it also sees the writes above
            }
        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    /**
     * Returns a stream consisting of at most {@code maxSize} elements from the start of this stream.
     *
     * <p>This is a short-circuit stateful intermediate operation. The sorted state and comparator
     * of this stream are preserved in the returned stream.
     *
     * @param maxSize the maximum number of elements the returned stream may contain; must be
     *                non-negative
     * @return a stream containing at most {@code maxSize} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code maxSize} is negative.
     */
    @Override
    public Stream<T> limit(final long maxSize) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(maxSize, cs.maxSize);

        if (maxSize == 0) {
            return newStream(ObjIteratorEx.empty(), isSorted(), comparator());
        }

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < maxSize && elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                if (cnt >= maxSize) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T next = elements.next();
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

            // deep review 2026-11-30 (round 15): as advance(n), telling whether the upstream reported its end inside the
            // skip (see mapFirst): this iterator's own walk over an upstream that is not failure-atomic (the calls of
            // super.advance(n), counted), the upstream's own report over one that is.
            @Override
            protected boolean advanceReportingEnd(final long n) {
                if (n <= 0 || cnt >= maxSize) {
                    return false;
                }

                if (!elements.supportsFailureAtomicAdvance()) {
                    return walkReportingEnd(n);
                }

                final boolean ended = elements.advanceReportingEnd(N.min(n, maxSize - cnt));

                cnt = n >= maxSize - cnt ? maxSize : cnt + n;

                return ended;
            }

            // deep review 2026-11-30 (round 7, step): exactly advance(n), counted: over a failure-atomic upstream its one
            // bulk advance (which consumes nothing if it throws); over any other this iterator read element by element, in
            // this class's own loop (hasNext()/next() are bound statically), as super.advance(n) reads it.
            // deep review 2026-11-30 (round 10, P18): deliberately not given the shape of ObjIteratorEx.advanceResumably's
            // (one try block per element): limit(n).step(64) then measured 7x slower in a JVM running about 60 stream
            // shapes (and no faster elsewhere).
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

                long rest = n;

                try {
                    while (rest > 0 && hasNext()) {
                        next();
                        rest--;
                    }
                } catch (final Throwable e) {
                    left[0] = rest;
                    throw e;
                }
            }
        }, isSorted(), comparator());
    }

    /**
     * Returns a stream that skips the first {@code n} elements of this stream.
     *
     * <p>This is a stateful intermediate operation. If {@code n} is zero, {@code this}
     * is returned unchanged. The sorted state and comparator of this stream are preserved.
     *
     * @param n the number of leading elements to skip; must be non-negative
     * @return a stream consisting of the remaining elements after skipping {@code n}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    @Override
    public Stream<T> skip(final long n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        //    if (n == 0) {
        //        return newStream(elements, isSorted(), comparator());
        //    }

        if (n == 0) {
            return this;
        }

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private long remainingToSkip = n;

            // deep review 2026-11-30 (round 16): -1 once the walk over the skipped elements has run into the end of the
            // source: the stream has ended, and the source is not asked again (hasNext() asked it once more, so a source
            // that reports its end once and then delivers more went on after it). A bulk advance of a failure-atomic
            // source does not tell where it stopped: the source is asked as before after it.
            // Deep review 2026-11-30 (round 21): also -1 once this stream has been closed while the walk was under way,
            // checked at the re-check point below: a reader thread of a downstream buffered() or parallel stage runs
            // the walk, where nothing else stops it (skip(n) with a huge n over an endless source read on for ever
            // after close()).
            private void skipElements() {
                if (remainingToSkip > 0) {
                    if (elements.supportsFailureAtomicAdvance()) {
                        elements.advance(remainingToSkip);
                    } else {
                        while (remainingToSkip > 0 && elements.hasNext()) {
                            elements.next();
                            remainingToSkip--;

                            // Re-check every 1024 elements: a source can become failure-atomic part-way (cycled() once its first
                            // round is cached), and the rest is then skipped by one advance() instead of element by element.
                            if ((remainingToSkip & 1023) == 0 && remainingToSkip > 0) {
                                if (elements.supportsFailureAtomicAdvance()) {
                                    elements.advance(remainingToSkip);
                                    remainingToSkip = 0;
                                    break;
                                }

                                if (IteratorStream.this.isClosed()) { // round 21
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
            public T next() throws NoSuchElementException {
                if (remainingToSkip != 0) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }
                }

                return elements.next();
            }

            @Override
            public long count() {
                skipElements();

                return remainingToSkip < 0 ? 0 : elements.count();
            }

            // Pass the prefix to the upstream terminal count. skipLast can count without buffering its tail,
            // and a cycle can subtract the prefix before computing the size of the repeated sequence.
            @Override
            long countForTerminal() {
                return countForTerminal(0);
            }

            @Override
            long countForTerminal(final long skipped) {
                if (remainingToSkip < 0) { // round 16: the source has ended inside the skip
                    return 0;
                }

                // Fold adjacent skips when possible. If their sum exceeds long, consume the first prefix separately.
                if (remainingToSkip > Long.MAX_VALUE - skipped) {
                    skipElements();

                    if (remainingToSkip < 0) {
                        return 0;
                    }
                }
                final long totalSkip = remainingToSkip + skipped;
                remainingToSkip = 0;
                return elements.countForTerminal(totalSkip);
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

                if (remainingToSkip < 0) { // round 16: the source has ended inside the skip
                    return;
                }

                elements.advance(n2);
            }

            // deep review 2026-11-30 (round 15): as advance(n2), telling whether the upstream reported its end inside the
            // skip (see mapFirst).
            @Override
            protected boolean advanceReportingEnd(final long n2) {
                if (n2 <= 0) {
                    return false;
                }

                skipElements();

                if (remainingToSkip < 0) { // round 16: the source has ended inside the skip
                    return true;
                }

                if (upstreamKind == 0) {
                    upstreamKind = ObjIteratorEx.skipKind(elements);
                }

                return ObjIteratorEx.skipReportingEnd(elements, n2, upstreamKind);
            }

            // deep review 2026-11-30 (round 7, step): as advance(n2): the rest of the prefix first, then the upstream's own
            // skip - its resumable skip, or its own advance(n) as before if it has one and no resumable one (see
            // ObjIteratorEx.skipKind). upstreamKind: 0 until looked up.
            private int upstreamKind = 0;

            @Override
            void advanceResumably(final long n2, final long[] left) {
                if (n2 <= 0) {
                    return;
                }

                if (remainingToSkip > 0) {
                    // a failure while the prefix is skipped skipped nothing of n2 (a try block here instead measured ~50%
                    // slower for skip(1).step(2) over an in-memory source in a JVM running only that)
                    left[0] = n2;
                    skipElements();
                }

                if (remainingToSkip < 0) { // round 16: the source has ended inside the skip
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

            // round 16: an end latched by skipElements() (remainingToSkip == -1) leaves nothing, without asking the
            // source again.
            @Override
            public Object[] toArray() {
                skipElements();

                return remainingToSkip < 0 ? N.EMPTY_OBJECT_ARRAY : elements.toArray();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                skipElements();

                return remainingToSkip < 0 ? ObjIteratorEx.<T> empty().toArray(a) : elements.toArray(a);
            }

            @SuppressWarnings("unchecked")
            @Override
            public List<T> toList() {
                skipElements();

                return remainingToSkip < 0 ? new ArrayList<>() : elements.toList();
            }
        }, isSorted(), comparator());
    }

    @Override
    public Stream<T> top(final int n, final Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(comparator, cs.comparator);

        if (n == 0) {
            return newStream(ObjIteratorEx.empty(), isSorted(), comparator());
        }

        // deep review 2026-11-27 G14: the sorted-tail path emits the n largest elements in encounter order, which is the
        // order of this sorted stream, so its result keeps the sorted state and comparator, as ArrayStream.top does.
        final boolean sortedTail = isSorted() && isSameComparator(comparator, comparator());

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            private boolean initialized = false;
            private T[] aar = null;
            private int cursor = 0;
            private int to;
            private ArrayList<T> window;
            // Index of the oldest retained value once full; preserve it across failed source pulls.
            private int windowCursor;
            private Queue<Holder<T>> heap;
            // Set by closeResource(): an iterator obtained before close() reports no further elements. The buffered
            // candidates are deliberately left in place, because a downstream parallel worker may still be inside next().
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;
            // deep review 2026-11-30 (round 9): volatile copy of closed for the fill loops of init() only, read once per
            // TOP_CLOSED_CHECK_INTERVAL pulls (as closeRequested of Iterator<X>Stream.top and Seq.top): init() reads the
            // whole source without emitting, possibly on another thread than the one that closes (the consumer of a
            // downstream buffered() or parallel stage), and a JIT-compiled fill may never re-read the plain closed.
            // closeResource() writes it last, so a reader that sees it also sees closed.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (!initialized) {
                    init();
                }

                return cursor < to;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                if (cursor >= to) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = aar[cursor++];

                if (cursor == to) {
                    // review 2026-11-26: release the up-to-n buffered candidates on exhaustion (as the primitive
                    // Iterator*Stream.top iterators do), so they are not kept reachable by a drained iterator.
                    cursor = 0;
                    to = 0;
                    aar = (T[]) N.EMPTY_OBJECT_ARRAY;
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

                final long ret = to - cursor;
                // review 2026-11-26: consume all elements and release the buffer (see next()).
                cursor = 0;
                to = 0;
                aar = (T[]) N.EMPTY_OBJECT_ARRAY;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return closed || initialized;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || closed) {
                    return;
                }

                if (!initialized) {
                    init();
                }

                final long remaining = to - cursor;
                cursor = n < remaining ? (int) (cursor + Math.min(n, Integer.MAX_VALUE - cursor)) : to;

                if (cursor == to) {
                    // review 2026-11-26: release the buffer on exhaustion (see next()).
                    cursor = 0;
                    to = 0;
                    aar = (T[]) N.EMPTY_OBJECT_ARRAY;
                }
            }

            @Override
            public Object[] toArray() {
                if (closed) {
                    return N.EMPTY_OBJECT_ARRAY;
                }

                if (!initialized) {
                    init();
                }

                if (cursor >= to) {
                    // review 2026-11-26: release the buffer on exhaustion (see next()).
                    cursor = 0;
                    to = 0;
                    aar = (T[]) N.EMPTY_OBJECT_ARRAY;
                    return N.EMPTY_OBJECT_ARRAY;
                }

                final Object[] result = java.util.Arrays.copyOfRange(aar, cursor, to, Object[].class);
                // review 2026-11-26: consume all elements and release the buffer (see next()).
                cursor = 0;
                to = 0;
                aar = (T[]) N.EMPTY_OBJECT_ARRAY;
                return result;
            }

            @Override
            public <A> A[] toArray(A[] a) {
                N.requireNonNull(a, cs.a);

                if (closed) {
                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                if (!initialized) {
                    init();
                }

                final int len = to - cursor;
                a = a.length >= len ? a : (A[]) N.newArray(a.getClass().getComponentType(), len);

                if (len > 0) {
                    N.copy(aar, cursor, a, 0, len);
                }

                if (a.length > len) {
                    a[len] = null;
                }

                // review 2026-11-26: consume all elements and release the buffer (see next()).
                cursor = 0;
                to = 0;
                aar = (T[]) N.EMPTY_OBJECT_ARRAY;
                return a;
            }

            @Override
            public void closeResource() {
                closed = true;
                closeRequested = true; // written last, see closeRequested
            }

            // review 2026-11-26: pulls at most maxPulls elements into the window, so init() can check closed between calls.
            private void fillWindow(final int maxPulls) {
                for (int k = 0; k < maxPulls && elements.hasNext(); k++) {
                    final T next = elements.next();
                    if (window.size() < n) {
                        window.add(next);
                    } else {
                        window.set(windowCursor, next);
                        if (++windowCursor == n) {
                            windowCursor = 0;
                        }
                    }
                }
            }

            private void init() {
                if (!initialized) {
                    // Keep the window/heap across retries so a failed source read does not drop already-accepted candidates.
                    // review 2026-11-26: every pull loop below also stops once closed is set (e.g. by close() from an upstream
                    // onEach/peek/map during this init()) instead of draining the rest of the source: closed is read once per
                    // TOP_CLOSED_CHECK_INTERVAL pulls (between calls of the batch helpers), not per element, so init() stops
                    // within that many further pulls. A closed init() builds no buffer (aar stays empty). The volatile
                    // closeRequested is read there too, so that a close from another thread is seen as well (round 9).
                    if (sortedTail) {
                        if (window == null) {
                            window = new ArrayList<>(Math.min(n, 16));
                        }

                        while (!closeRequested && !closed && elements.hasNext()) {
                            fillWindow(TOP_CLOSED_CHECK_INTERVAL);
                        }

                        if (closed) {
                            aar = (T[]) N.EMPTY_OBJECT_ARRAY;
                        } else {
                            aar = (T[]) new Object[window.size()];
                            int outputIndex = 0;
                            for (int i = windowCursor; i < window.size(); i++) {
                                aar[outputIndex++] = window.get(i);
                            }
                            for (int i = 0; i < windowCursor; i++) {
                                aar[outputIndex++] = window.get(i);
                            }
                        }
                    } else {
                        final Comparator<? super T> cmp = comparator;
                        // Do not preallocate from the caller-supplied limit. The source may be tiny
                        // even when n is very large, and PriorityQueue(int, ...) allocates eagerly.
                        // Wrap values because PriorityQueue rejects null elements even when its
                        // comparator supports them (as Abacus' natural comparator does).
                        if (heap == null) {
                            heap = new PriorityQueue<>((a, b) -> cmp.compare(a.value(), b.value()));
                        }

                        while (!closeRequested && !closed && elements.hasNext()) {
                            offerTop(elements, heap, n, cmp, TOP_CLOSED_CHECK_INTERVAL);
                        }

                        if (closed) {
                            aar = (T[]) N.EMPTY_OBJECT_ARRAY;
                        } else {
                            aar = (T[]) new Object[heap.size()];
                            int i = 0;

                            for (final Holder<T> e : heap) {
                                aar[i++] = e.value();
                            }
                        }
                    }

                    if (closed) {
                        // review 2026-11-26: closed during init() (e.g. from an upstream onEach): release the buffer, so
                        // hasNext()/count()/toArray() agree with next(), which already rejects a closed stream.
                        aar = (T[]) N.EMPTY_OBJECT_ARRAY;
                    }

                    to = aar.length;
                    window = null;
                    heap = null;
                    initialized = true;

                    if (!closed) {
                        closeSource();
                    }
                }
            }

            // deep review 2026-11-30 (round 9, B3): this stream has been read completely, so it is closed now, before the
            // first element is returned, as sorted()/reversed() close it once they have loaded it and as Seq.top does - not
            // only when the returned stream is closed. Only after a complete read: after a failed read it stays open, so that
            // a retried traversal resumes, and the close handlers of the returned stream close it. Each handler still runs
            // once: the handlers are run-once and a second close() of this stream does nothing. Not called once closed is
            // set: the close of the returned stream closes this stream itself.
            private void closeSource() {
                try {
                    IteratorStream.this.close();
                } finally {
                    if (closed) {
                        // A close handler of this stream closed the returned stream: no element is reported any more, so
                        // hasNext() does not report one that next() then refuses.
                        cursor = 0;
                        to = 0;
                        aar = (T[]) N.EMPTY_OBJECT_ARRAY;
                    }
                }
            }
        };

        return newStream(iter, sortedTail, sortedTail ? comparator() : null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    // review 2026-11-26: the heap loop of top(n, Comparator), pulling at most maxPulls elements per call so init() can check
    // its closed flag between calls.
    private static <T> void offerTop(final ObjIteratorEx<T> iterator, final Queue<Holder<T>> heap, final int n, final Comparator<? super T> comparator,
            final int maxPulls) {
        Holder<T> holder = null;
        T next = null;

        for (int k = 0; k < maxPulls && iterator.hasNext(); k++) {
            next = iterator.next();

            if (heap.size() >= n) {
                if (comparator.compare(next, heap.peek().value()) > 0) {
                    holder = heap.poll();
                    holder.setValue(next);
                    heap.offer(holder);
                }
            } else {
                heap.offer(Holder.of(next));
            }
        }
    }

    /**
     * Returns a stream that performs the given action on each element as elements are consumed.
     *
     * <p>This is a stateless intermediate operation. The sorted state and comparator are
     * preserved in the returned stream.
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

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            @Override
            public boolean hasNext() {
                return elements.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                final T next = elements.next();
                action.accept(next);
                return next;
            }
        }, isSorted(), comparator());
    }

    @Override
    public <E extends Exception, E2 extends Exception> void forEach(final Throwables.Consumer<? super T, E> action, final Throwables.Runnable<E2> onComplete)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(action, cs.action);
        checkArgNotNull(onComplete, cs.onComplete);

        try {
            while (elements.hasNext()) {
                action.accept(elements.next());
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
        T next = null;

        try {
            while (elements.hasNext()) {
                next = elements.next();
                c = flatMapper.apply(next);

                if (c != null) {
                    for (final U u : c) {
                        action.accept(next, u);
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
        T next = null;

        try {
            while (elements.hasNext()) {
                next = elements.next();
                c2 = flatMapper.apply(next);

                if (c2 != null) {
                    for (final T2 t2 : c2) {
                        c3 = flatMapper2.apply(t2);

                        if (c3 != null) {
                            for (final T3 t3 : c3) {
                                action.accept(next, t2, t3);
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
            // deep review 2026-11-30 (round 14, H5): a gap skip that runs into the end of the source ends the loop: the
            // source is not asked again (it was asked once more, so a source that reports its end once and then delivers
            // more went on after the gap: [0..4] with the end reported at 3 gave (0,1)(3,4) for increment 4). The skip has
            // to tell that it stopped short: an upstream whose advance(n) is the inherited next() loop (map, filter ...;
            // looked up once) is walked by the same hasNext()/next() calls, counted, in a loop of its own
            // (forEachPairWalkingGaps); any other upstream by advanceReportingEnd(n), its own advance(n), which
            // tells it for the wrapper of a plain iterator (Stream.of(Iterator)) and is asked hasNext() as before
            // otherwise (an array, a sorted or a skip stage, ...). Two loops, not a branch between the two skips inside
            // one: with that branch forEachPair(4, ..) over Stream.of(iterator) measured 11-17% slower than r169.
            if (increment > windowSize && ObjIteratorEx.skipKind(elements) == ObjIteratorEx.SKIP_BY_NEXT) {
                forEachPairWalkingGaps(increment - windowSize, action);
                return;
            }

            boolean isFirst = true;
            T prev = null;

            // deep review 2026-11-30 (round 5, S-9): as Seq.forEachPair. A window that could not be filled is the last one:
            // the loop ends there instead of asking a source again that has already reported its end (a source that
            // reports the end once and then delivers more made this emit (a,null)(null,b)(b,c).., which are not windows
            // of sliding(2, increment)), and the gap between two windows is skipped by one advance(), so an upstream
            // with a bulk advance (array-backed, sorted, skip ...) does not read the skipped elements.
            while (elements.hasNext()) {
                if (increment > windowSize && !isFirst) {
                    if (elements.advanceReportingEnd(increment - windowSize) || !elements.hasNext()) {
                        break;
                    }
                }

                if (increment == 1) {
                    final T a = isFirst ? elements.next() : prev;
                    final boolean hasB = elements.hasNext();
                    prev = hasB ? elements.next() : null;
                    action.accept(a, prev);

                    if (!hasB) {
                        break;
                    }
                } else {
                    final T a = elements.next();
                    final boolean hasB = elements.hasNext();
                    action.accept(a, hasB ? elements.next() : null);

                    if (!hasB) {
                        break;
                    }
                }

                isFirst = false;
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * {@code forEachPair(increment, action)} with a gap ({@code increment > 2}) over an upstream whose
     * {@code advance(n)} is the inherited {@code next()} loop: each gap is walked by the same {@code hasNext()}/{@code next()}
     * calls, counted, and a walk that runs into the end ends the loop without asking the upstream again. The caller
     * closes the stream.
     */
    // deep review 2026-11-30 (round 14, H5): see forEachPair(int, BiConsumer). The walk is written out here rather than
    // called as elements.walkReportingEnd(gap): Stream.of(iterator).map(..).forEachPair(4, ..) measured 1.10x of r169
    // instead of 1.18x, forEachPair(64, ..) 0.45x instead of 1.0x.
    private <E extends Exception> void forEachPairWalkingGaps(final int gap, final Throwables.BiConsumer<? super T, ? super T, E> action) throws E {
        boolean isFirst = true;

        while (elements.hasNext()) {
            if (!isFirst) {
                int rest = gap;

                while (rest > 0 && elements.hasNext()) {
                    elements.next();
                    rest--;
                }

                if (rest > 0 || !elements.hasNext()) {
                    break;
                }
            }

            final T a = elements.next();
            final boolean hasB = elements.hasNext();
            action.accept(a, hasB ? elements.next() : null);

            if (!hasB) {
                break;
            }

            isFirst = false;
        }
    }

    /**
     * {@code forEachTriple(increment, action)} with a gap ({@code increment > 3}) over an upstream whose
     * {@code advance(n)} is the inherited {@code next()} loop: see {@link #forEachPairWalkingGaps(int, Throwables.BiConsumer)}.
     */
    // deep review 2026-11-30 (round 14, H5): see forEachPair(int, BiConsumer).
    private <E extends Exception> void forEachTripleWalkingGaps(final int gap, final Throwables.TriConsumer<? super T, ? super T, ? super T, E> action)
            throws E {
        boolean isFirst = true;

        while (elements.hasNext()) {
            if (!isFirst) {
                int rest = gap;

                while (rest > 0 && elements.hasNext()) {
                    elements.next();
                    rest--;
                }

                if (rest > 0 || !elements.hasNext()) {
                    break;
                }
            }

            final T a = elements.next();
            final boolean hasB = elements.hasNext();
            final T b = hasB ? elements.next() : null;
            final boolean hasC = hasB && elements.hasNext();
            final T c = hasC ? elements.next() : null;
            action.accept(a, b, c);

            if (!hasC) {
                break;
            }

            isFirst = false;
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
            // deep review 2026-11-30 (round 14, H5): a gap skip that runs into the end of the source ends the loop; see
            // forEachPair above.
            if (increment > windowSize && ObjIteratorEx.skipKind(elements) == ObjIteratorEx.SKIP_BY_NEXT) {
                forEachTripleWalkingGaps(increment - windowSize, action);
                return;
            }

            boolean isFirst = true;
            T prev = null;
            T prev2 = null;

            // deep review 2026-11-30 (round 5, S-9): as Seq.forEachTriple. A window that could not be filled is the last
            // one (a missing second element is never followed by a read for the third), and the gap between two windows
            // is skipped by one advance(): see forEachPair above.
            while (elements.hasNext()) {
                if (increment > windowSize && !isFirst) {
                    if (elements.advanceReportingEnd(increment - windowSize) || !elements.hasNext()) {
                        break;
                    }
                }

                if (increment == 1) {
                    final T a = isFirst ? elements.next() : prev2;
                    final boolean hasB = !isFirst || elements.hasNext();
                    prev2 = isFirst ? (hasB ? elements.next() : null) : prev;
                    final boolean hasC = hasB && elements.hasNext();
                    prev = hasC ? elements.next() : null;
                    action.accept(a, prev2, prev);

                    if (!hasC) {
                        break;
                    }
                } else if (increment == 2) {
                    final T a = isFirst ? elements.next() : prev;
                    final boolean hasB = elements.hasNext();
                    final T b = hasB ? elements.next() : null;
                    final boolean hasC = hasB && elements.hasNext();
                    prev = hasC ? elements.next() : null;
                    action.accept(a, b, prev);

                    if (!hasC) {
                        break;
                    }
                } else {
                    final T a = elements.next();
                    final boolean hasB = elements.hasNext();
                    final T b = hasB ? elements.next() : null;
                    final boolean hasC = hasB && elements.hasNext();
                    final T c = hasC ? elements.next() : null;
                    action.accept(a, b, c);

                    if (!hasC) {
                        break;
                    }
                }

                isFirst = false;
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
            return elements.toArray(N.EMPTY_OBJECT_ARRAY);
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
     * Collects all elements of this stream into a {@link List}, in encounter order.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @return a mutable {@link List} containing all stream elements
     * @throws IllegalStateException if the stream is already closed
     */
    @SuppressWarnings("unchecked")
    @Override
    public List<T> toList() throws IllegalStateException {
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
            final Set<T> result = N.newHashSet();

            while (elements.hasNext()) {
                result.add(elements.next());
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
    public <C extends Collection<T>> C toCollection(final Supplier<? extends C> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final C result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                result.add(elements.next());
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
            final Multiset<T> result = new Multiset<>();

            while (elements.hasNext()) {
                result.add(elements.next());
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
    public Multiset<T> toMultiset(final Supplier<? extends Multiset<T>> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        try {
            final Multiset<T> result = N.requireNonNull(supplier.get(), "supplier returned null");

            while (elements.hasNext()) {
                result.add(elements.next());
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
            T next = null;

            while (elements.hasNext()) {
                next = elements.next();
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
    public <K, V, C extends Collection<V>, M extends Multimap<K, V, C>, E extends Exception, E2 extends Exception> M toMultimap(
            final Throwables.Function<? super T, ? extends K, E> keyMapper, final Throwables.Function<? super T, ? extends V, E2> valueMapper,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        try {
            final M result = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
            T next = null;

            while (elements.hasNext()) {
                next = elements.next();
                result.put(keyMapper.apply(next), valueMapper.apply(next));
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
     * Performs a left fold on the elements of this stream using the given binary operator,
     * returning an Optional containing the result or an empty Optional if the stream is empty.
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
            if (!elements.hasNext()) {
                return Optional.empty();
            }

            T result = elements.next();

            while (elements.hasNext()) {
                result = accumulator.apply(result, elements.next());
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

            while (elements.hasNext()) {
                result = accumulator.apply(result, elements.next());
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
     * Performs a right fold on the elements of this stream using the given binary operator.
     * The elements are consumed in reverse order by first reversing the stream.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param accumulator the function to combine elements right-to-left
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

        //noinspection resource
        return reversed().foldLeft(accumulator);
    }

    /**
     * Performs a right fold on the elements of this stream using the given accumulator function
     * and an initial identity value.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param <U> the type of the accumulated result
     * @param identity the initial accumulation value
     * @param accumulator a function combining the running result with the next element right-to-left
     * @return the result of folding all elements right-to-left, starting from {@code identity}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public <U> U foldRight(final U identity, final BiFunction<? super U, ? super T, U> accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        //noinspection resource
        return reversed().foldLeft(identity, accumulator);
    }

    /**
     * Performs a reduction on the elements of this stream using the given binary operator,
     * returning an Optional with the result or an empty Optional if the stream is empty.
     * This method delegates to {@link #foldLeft(BinaryOperator)}.
     *
     * <p>This is a terminal operation.
     *
     * @param accumulator the associative, non-interfering, stateless function used to reduce
     *                    elements
     * @return an Optional describing the reduction result, or an empty Optional if the stream
     *         is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     * @throws NullPointerException if the result of the reduction is {@code null}
     */
    @Override
    public Optional<T> reduce(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        return foldLeft(accumulator);
    }

    /**
     * Performs a reduction on the elements of this stream using the given identity value,
     * accumulator function, and combiner. In sequential mode the combiner is not used.
     * This method delegates to {@link #foldLeft(Object, BiFunction)}.
     *
     * <p>This is a terminal operation.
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

            while (elements.hasNext()) {
                accumulator.accept(result, elements.next());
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

        try {
            final Object container = supplier.get();

            while (elements.hasNext()) {
                accumulator.accept(container, elements.next());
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
     * <p>This is a stateful intermediate operation that buffers up to {@code n} elements
     * from the tail of the underlying iterator. A terminal {@code count()} that follows directly or after
     * {@code skip(..)} buffers nothing: it is computed from the count of the source. After {@code mapFirst(..)}/
     * {@code onFirst(..)} the tail is buffered as for any other traversal, because their function runs on its first
     * element.
     *
     * @param n the maximum number of trailing elements to include; must be non-negative
     * @return a new stream containing at most the last {@code n} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #skipLast(int)
     */
    @Override
    public Stream<T> takeLast(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return limit(0);
        }

        final ObjIteratorEx<T> resultIter = new ObjIteratorEx<>() { //NOSONAR
            private Iterator<T> iter;
            private boolean initialized = false;
            // Set by closeResource(): an iterator obtained before close() reports no further elements and never retries a
            // partially failed init(). The buffered tail is deliberately left in place, because a downstream parallel
            // worker may still be inside next().
            // Deliberately a plain field (no per-element volatile read): a close() from another thread is seen on a best-effort basis.
            private boolean closed = false;
            // deep review 2026-11-30 (round 9): volatile copy of closed for the read of init() only, read once per
            // TOP_CLOSED_CHECK_INTERVAL pulls (as in top(..)): init() reads the whole source without emitting, possibly on
            // another thread than the one that closes. closeResource() writes it last, so a reader that sees it also sees
            // closed.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    return false;
                }

                if (!initialized) {
                    init();
                }

                return !closed && iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (!initialized) {
                    init();
                }

                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T ret = iter.next();
                if (!iter.hasNext()) {
                    iter = ObjIteratorEx.empty();
                    window = null;
                }
                return ret;
            }

            // deep review 2026-11-30 G15: a terminal count of an untouched takeLast(n) is min(n, source count), as
            // Seq.takeLast().count() computes it: the tail is not buffered just to be counted, and a source that knows
            // its size is not read at all. Only a terminal count takes the shortcut (see skipLast): a caller holding the
            // iterator can resume after a source failure, so the ordinary count() still goes through init()/next().
            @Override
            long countForTerminal() {
                if (closed) {
                    return 0;
                }

                if (initialized || window != null) {
                    return count();
                }

                iter = ObjIteratorEx.empty();
                initialized = true;

                final long total = elements.countForTerminal();

                if (!closed) {
                    // deep review 2026-11-30 (round 9, B3): this stream has been read completely: close it now, as init() does.
                    IteratorStream.this.close();
                }

                return closed ? 0 : Math.min(n, total);
            }

            @Override
            public void closeResource() {
                closed = true;
                closeRequested = true; // written last, see closeRequested
            }

            /**
             * The tail is kept in a ring buffer rather than a LinkedList, so no node is allocated per element: once
             * {@code window} holds {@code n} elements, each further element overwrites the oldest slot ({@code head}).
             * {@code headDropped} marks the oldest slot as already evicted before the next source read, exactly
             * like the former {@code pollFirst()} before {@code elements.next()}, so a failed read leaves the same
             * partial tail for a retry.
             */
            private ArrayList<T> window;
            private int head;
            private boolean headDropped;

            private void init() {
                if (initialized) {
                    return;
                }

                // Keep a partial tail across retries so a failed source read does not NPE. The parent is closed only once
                // it has been read completely (below): after a failed read it stays open for the retry, and the result
                // stream's close handlers close it.
                if (window == null) {
                    window = new ArrayList<>(Math.min(n, 16));
                }

                // deep review 2026-11-30 (round 9): read in batches of TOP_CLOSED_CHECK_INTERVAL pulls (fillTail), with the
                // volatile closeRequested read between batches only, so that a close from another thread stops the read
                // within that many further pulls; the plain closed is still checked at every pull, as before.
                boolean more = true;

                while (more && !closeRequested) {
                    more = fillTail(TOP_CLOSED_CHECK_INTERVAL);
                }

                if (closed) {
                    if (window != null) {
                        window.clear();
                        window = null;
                    }
                    head = 0;
                    headDropped = false;
                    iter = ObjIteratorEx.empty();
                    initialized = true;
                    return;
                }

                // In place, oldest first: moves the element at head to index 0.
                java.util.Collections.rotate(window, -head);
                head = 0;

                if (headDropped) {
                    window.remove(0);
                    headDropped = false;
                }

                iter = window.iterator();
                initialized = true;

                // deep review 2026-11-30 (round 9, B3): this stream has been read completely, so it is closed now, before
                // the first element is returned, as top(..) does (see there). hasNext()/next() re-check closed after init(),
                // so a close handler of this stream that closes the returned stream ends the traversal.
                IteratorStream.this.close();
            }

            // deep review 2026-11-30 (round 9): pulls at most maxPulls elements into the tail. Returns false once the source
            // is exhausted or this iterator is closed, so that init() reads the volatile closeRequested between calls only.
            private boolean fillTail(final int maxPulls) {
                for (int k = 0; k < maxPulls; k++) {
                    if (closed || !elements.hasNext()) {
                        return false;
                    }

                    if (window.size() >= n) {
                        headDropped = true;
                    }

                    final T next = elements.next();

                    if (closed) {
                        return false;
                    }

                    if (headDropped) {
                        window.set(head, next);
                        headDropped = false;

                        if (++head == n) {
                            head = 0;
                        }
                    } else {
                        window.add(next);
                    }
                }

                return true;
            }
        };

        return newStream(resultIter, isSorted(), comparator(), mergeCloseHandlers(resultIter::closeResource, closeHandlers(), true));
    }

    /**
     * Returns a stream that excludes the last {@code n} elements of this stream.
     * If {@code n == 0}, all elements are included. Elements are output as
     * they arrive, using an internal sliding buffer of size {@code n}.
     *
     * <p>This is a stateful intermediate operation. It holds up to {@code n} elements, because an element is known not
     * to be among the last {@code n} only once {@code n} more have arrived. A terminal {@code count()} that follows
     * directly or after {@code skip(..)}/{@code mapFirst(..)}/{@code onFirst(..)} keeps only a counter; over an array or
     * a collection it is computed from the size of the source.
     *
     * @param n the number of trailing elements to skip; must be non-negative
     * @return a new stream without the last {@code n} elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #takeLast(int)
     */
    @Override
    public Stream<T> skipLast(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return newStream(elements, isSorted(), comparator());
        }

        final ObjIteratorEx<T> iter = new ObjIteratorEx<>() { //NOSONAR
            /**
             * An ArrayDeque rather than a LinkedList: no node is allocated per element passing through. ArrayDeque
             * rejects null, so a null element is stored as the private NONE sentinel and restored on the way out.
             */
            private Deque<Object> deque = null;
            private boolean closed = false;
            // deep review 2026-11-30 (round 9): volatile copy of closed for the fill of the first n elements only (read
            // once per TOP_CLOSED_CHECK_INTERVAL pulls of that fill, as in top(..)/takeLast(..) and Seq.skipLast): the
            // fill reads without emitting, possibly on another thread than the one that closes. closeResource() writes it
            // last, so a reader that sees it also sees closed.
            private volatile boolean closeRequested = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    deque = null;
                    return false;
                }

                Deque<Object> q = deque;
                if (q == null) {
                    deque = q = new ArrayDeque<>();
                }

                int pulled = 0;

                while (!closed && q.size() < n) {
                    // A short source leaves a partial tail. Each later hasNext() still polls it once.
                    // round 9: the volatile closeRequested is read once per TOP_CLOSED_CHECK_INTERVAL (a power of 2) pulls.
                    if (((++pulled & (TOP_CLOSED_CHECK_INTERVAL - 1)) == 0 && closeRequested) || !elements.hasNext() || closed) {
                        return false;
                    }
                    final T next = elements.next();
                    if (closed) {
                        q.clear();
                        deque = null;
                        return false;
                    }
                    q.offerLast(next == null ? NONE : next);
                }

                if (closed) {
                    q.clear();
                    deque = null;
                    return false;
                }

                final boolean more = elements.hasNext();
                if (closed) {
                    q.clear();
                    deque = null;
                    return false;
                }

                // At the end of the source the buffered tail is kept (it is never emitted): dropping it made every later
                // hasNext() allocate a new deque and poll the source twice. A later call still asks the source once.
                return more;
            }

            @SuppressWarnings("unchecked")
            @Override
            public T next() throws NoSuchElementException {
                if (closed || !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-11-30 (round 9): the deque is read before elements.next(), because closeResource() clears
                // the field when an upstream callback closes this stream inside that call. The call then completes with the
                // element hasNext() promised (standing ruling 17, as Seq.skipLast) instead of failing with
                // NoSuchElementException; the element just read is dropped, and the next hasNext() reports no more.
                final Deque<Object> q = deque;

                if (q == null) { // closed by another thread since hasNext() (best effort)
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T next = elements.next();
                final Object first = q.pollFirst();

                if (closed) {
                    q.clear();
                    deque = null;
                } else {
                    q.offerLast(next == null ? NONE : next);
                }

                return first == NONE ? null : (T) first;
            }

            // Only a terminal count can discard the lookahead. A caller holding the iterator can resume after
            // a source failure, so its ordinary count() must advance through next() and preserve the pending tail.
            // deep review 2026-11-30 (round 10, P12): an in-memory source (an array or a collection: a BufferedIterator)
            // is counted by its own count(), size arithmetic or a plain read of the data, as Seq.skipLast(n).count() counts
            // its source (2,000,000 elements of a list: 28 ms -> 0.02 ms). Any other source is still read element by
            // element here, so that every upstream callback runs (review 2026-11-26d #5): its own count() may skip them,
            // as a JDK stream's count() skips its peek().
            @Override
            long countForTerminal() {
                if (closed) {
                    deque = null;
                    return 0;
                }

                final Deque<Object> q = deque;
                long total = q == null ? 0 : q.size();

                if (q != null) {
                    q.clear();
                    deque = null;
                }

                if (elements instanceof ObjIteratorEx.BufferedIterator) {
                    final long remaining = elements.countForTerminal();
                    final long needToSkip = n - total; // the buffered elements are counted, not subtracted twice

                    return closed || remaining <= needToSkip ? 0 : remaining - needToSkip;
                }

                while (!closed && elements.hasNext()) {
                    elements.next();
                    total++;
                }

                return closed || total <= n ? 0 : total - n;
            }

            @Override
            public void closeResource() {
                closed = true;
                deque = null;
                closeRequested = true; // written last, see closeRequested
            }

        };

        return newStream(iter, isSorted(), comparator(), mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
    }

    /**
     * Returns an Optional containing the minimum element of this stream according to the given
     * comparator, or an empty Optional if the stream is empty.
     *
     * <p>This is a terminal operation. When the stream is sorted according to the given comparator,
     * the first element is returned in O(1) time. The stream is closed after this call.
     *
     * @param comparator the comparator used to compare elements
     * @return an Optional containing the minimum element, or an empty Optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> min(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        try {
            if (!elements.hasNext()) {
                return Optional.empty();
            } else if (isSorted() && isSameComparator(comparator, comparator())) {
                return Optional.of(elements.next());
            }

            T candidate = elements.next();
            T next = null;

            while (elements.hasNext()) {
                next = elements.next();
                if (comparator.compare(next, candidate) < 0) {
                    candidate = next;
                }
            }

            return Optional.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns an Optional containing the maximum element of this stream according to the given
     * comparator, or an empty Optional if the stream is empty.
     *
     * <p>This is a terminal operation. Every element is compared (there is no sorted-stream shortcut), and ties
     * resolve to the first maximal element. The stream is closed after this call.
     *
     * @param comparator the comparator used to compare elements
     * @return an Optional containing the maximum element, or an empty Optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> max(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        try {
            // No sorted shortcut here: ties resolve to the FIRST maximal element (JDK max, Collections.max,
            // Collectors.max, maxBy), and an iterator cannot find the start of the trailing tie run without comparing
            // every adjacent pair - no cheaper than the scan below.
            if (!elements.hasNext()) {
                return Optional.empty();
            }

            T candidate = elements.next();
            T next = null;

            while (elements.hasNext()) {
                next = elements.next();
                if (comparator.compare(next, candidate) > 0) {
                    candidate = next;
                }
            }

            return Optional.of(candidate);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @SuppressWarnings("unchecked")
    @Override
    public Optional<T> kthLargest(final int k, Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgPositive(k, cs.k);
        checkArgNotNull(comparator, cs.comparator);

        try {
            if (!elements.hasNext()) {
                return Optional.empty();
            } else if (isSorted() && isSameComparator(comparator, comparator())) {
                // Ring buffer of the last k elements (as in the primitive streams) instead of a LinkedList, so no node
                // is allocated per element; once full, window[idx] is the oldest of the last k elements.
                Object[] window = null;
                int idx = 0;
                int size = 0;

                while (elements.hasNext()) {
                    final T next = elements.next();

                    if (window == null) {
                        window = new Object[Math.min(k, 16)];
                    }

                    if (size < k) {
                        if (size == window.length) {
                            window = java.util.Arrays.copyOf(window, (int) Math.min(k, (long) window.length * 2));
                        }

                        window[size++] = next;
                    } else {
                        window[idx] = next;

                        if (++idx == k) {
                            idx = 0;
                        }
                    }
                }

                return size < k ? Optional.empty() : Optional.of((T) window[idx]);
            }

            final Comparator<? super T> cmp = comparator;
            // Grow with the number of encountered elements instead of eagerly allocating k slots.
            // PriorityQueue itself forbids null, so store non-null wrappers and let the
            // supplied comparator decide where wrapped null values rank.
            final Queue<Holder<T>> queue = new PriorityQueue<>((a, b) -> cmp.compare(a.value(), b.value()));
            Holder<T> holder = null;
            T e = null;

            while (elements.hasNext()) {
                e = elements.next();

                if (queue.size() < k) {
                    queue.offer(Holder.of(e));
                } else {
                    if (cmp.compare(e, queue.peek().value()) > 0) {
                        holder = queue.poll();
                        holder.setValue(e);
                        queue.offer(holder);
                    }
                }
            }

            return queue.size() < k ? Optional.empty() : Optional.of(queue.peek().value());
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the count of elements in this stream. The underlying iterator is asked for a terminal count: an iterator
     * that knows its size answers without reading the elements, a {@code skipLast}/{@code takeLast} stage counts
     * without buffering, and any other iterator is drained.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @return the number of elements in this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public long count() throws IllegalStateException {
        assertNotClosed();

        try {
            return elements.countForTerminal();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Returns the average of the {@code long} values the mapper extracts from the elements of this stream: the exact
     * total divided by the count, as {@link LongStream#average()} computes it, or an empty {@code OptionalDouble} if this
     * stream is empty.
     *
     * <p>This is a terminal operation. The stream is closed after this call.
     *
     * @param mapper the function that extracts a {@code long} value from each element
     * @return the average, or an empty {@code OptionalDouble} if this stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    // deep review 2026-11-30 (round 10, P14): sequentially the loop of IteratorLongStream.average() runs here, over the
    // elements, as Seq.averageLong accumulates directly, instead of through a mapToLong(..) stage and a second stream. The
    // same algorithm, so the same result: the exact total (the sum plus a carry counted in units of 2^64), divided by the
    // count and rounded once after an overflow. The mapper runs once per element, in encounter order, as before. The
    // parallel streams and the array-backed one (whose mapToLong(..) stage is already a loop over its array) keep
    // AbstractStream's mapToLong(mapper).average().
    @Override
    public OptionalDouble averageLong(final ToLongFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return super.averageLong(mapper);
        }

        try {
            if (!elements.hasNext()) {
                return OptionalDouble.empty();
            }

            long sum = 0;
            long carry = 0; // number of times 'sum' wrapped, in units of 2^64 (signed): the exact total is carry * 2^64 + sum
            boolean overflowed = false;
            long count = 0;

            do {
                final long value = mapper.applyAsLong(elements.next());
                final long r = sum + value;

                if (((sum ^ r) & (value ^ r)) < 0) { // Math.addExact's overflow test, as in IteratorLongStream.average()
                    carry += value < 0 ? -1 : 1;
                    overflowed = true;
                }

                sum = r;
                count++;
            } while (elements.hasNext());

            return OptionalDouble.of(overflowed ? exactMean(carry, sum, count) : (double) sum / count);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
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
            while (elements.hasNext()) {
                if (predicate.test(elements.next())) {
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
            while (elements.hasNext()) {
                if (!predicate.test(elements.next())) {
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
            while (elements.hasNext()) {
                if (predicate.test(elements.next())) {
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
    public <E extends Exception> boolean hasMatchCountBetween(final long atLeast, final long atMost, final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNegative(atLeast, cs.atLeast);
        checkArgument(atLeast <= atMost, "'atLeast' (%s) must be <= 'atMost' (%s)", atLeast, atMost);
        checkArgNotNegative(atMost, cs.atMost);
        checkArgNotNull(predicate, cs.predicate);

        long cnt = 0;

        try {
            while (elements.hasNext()) {
                if (predicate.test(elements.next()) && (++cnt > atMost)) {
                    return false;
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return cnt >= atLeast && cnt <= atMost;
    }

    /**
     * Returns an Optional containing the first element of this stream that matches the given
     * predicate, or an empty Optional if no element matches.
     *
     * <p>This is a terminal short-circuit operation. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to test elements against
     * @return an Optional containing the first matching element, or an empty Optional if none match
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
            T e = null;

            while (elements.hasNext()) {
                e = elements.next();

                if (predicate.test(e)) {
                    return Optional.of(e);
                }
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return Optional.empty();
    }

    /**
     * Returns an Optional containing the last element of this stream that matches the given
     * predicate, or an empty Optional if no element matches.
     *
     * <p>This is a terminal operation that must consume the entire iterator to find the last
     * match. The stream is closed after this call.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate the predicate to test elements against
     * @return an Optional containing the last matching element, or an empty Optional if none match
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
            T result = (T) NONE;
            T next = null;

            while (elements.hasNext()) {
                next = elements.next();

                if (predicate.test(next)) {
                    result = next;
                }
            }

            return result == NONE ? Optional.empty() : Optional.of(result);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Stream<T> appendIfEmpty(final Collection<? extends T> c) throws IllegalStateException {
        assertNotClosed();

        final boolean emptyCollection;

        try {
            emptyCollection = N.isEmpty(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        if (emptyCollection) {
            return newStream(elements, isSorted(), comparator());
        }

        final ObjIteratorEx<T> appendIter = new ObjIteratorEx<>() { //NOSONAR
            private Iterator<? extends T> iter;
            // deep review 2026-11-27 G14: set by closeResource(), as in appendIfEmpty(Supplier) and the primitive
            // Iterator*Stream.appendIfEmpty, so an iterator obtained before close() reports no further elements (it kept
            // reading the source or the collection). Deliberately a plain field (no per-element volatile read): a close()
            // from another thread is seen on a best-effort basis.
            private boolean closed = false;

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
            public T next() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.next();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || closed) {
                    return;
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    return;
                }

                if (iter == elements) {
                    elements.advance(n);
                } else {
                    super.advance(n);
                }
            }

            // deep review 2026-11-30 (round 15): as advance(n), telling whether the iterator read reported its end inside
            // the skip (see mapFirst): the upstream's report, or this iterator's own walk over the appended collection
            // (the calls of super.advance(n), counted).
            @Override
            protected boolean advanceReportingEnd(final long n) {
                if (n <= 0 || closed) {
                    return false;
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    return false;
                }

                if (iter == elements) {
                    if (upstreamKind == 0) {
                        upstreamKind = ObjIteratorEx.skipKind(elements);
                    }

                    return ObjIteratorEx.skipReportingEnd(elements, n, upstreamKind);
                }

                return walkReportingEnd(n);
            }

            // deep review 2026-11-30 (round 7, step): as advance(n): the upstream's own skip when the upstream is read (its
            // resumable skip, or its own advance(n) as before if it has one and no resumable one - see
            // ObjIteratorEx.skipKind), and this iterator read element by element over the appended collection, as
            // super.advance(n) reads it. upstreamKind: 0 until looked up.
            private int upstreamKind = 0;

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
                } else if (iter == elements) {
                    if (upstreamKind == 0) {
                        upstreamKind = ObjIteratorEx.skipKind(elements);
                    }

                    if (upstreamKind == ObjIteratorEx.SKIP_BY_OWN_ADVANCE) {
                        ObjIteratorEx.advanceAsBefore(elements, n, left);
                    } else {
                        elements.advanceResumably(n, left);
                    }
                } else {
                    super.advanceResumably(n, left);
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

                if (closed) {
                    return 0;
                } else if (iter == elements) {
                    return elements.count();
                } else {
                    return super.count();
                }
            }

            @Override
            public void closeResource() {
                closed = true;
            }

            private void init() {
                if (iter == null) {
                    if (closed) {
                        iter = ObjIteratorEx.empty();
                    } else if (elements.hasNext()) {
                        iter = elements;
                    } else {
                        iter = c.iterator();
                    }
                }
            }
        };

        return newStream(appendIter, false, null, mergeCloseHandlers(appendIter::closeResource, closeHandlers(), true));
    }

    @Override
    public Stream<T> appendIfEmpty(final Supplier<? extends Stream<T>> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);

        final MappedStreamHolder holder = new MappedStreamHolder();

        final ObjIteratorEx<T> appendIter = new ObjIteratorEx<>() { //NOSONAR
            private ObjIteratorEx<? extends T> iter;
            private Throwable initFailure;
            // deep review 2026-11-27 G14: set by closeResource(), as in the primitive Iterator*Stream.appendIfEmpty, so an
            // iterator obtained before close() reports no further elements (it kept reading the source, or the supplied
            // stream after closing it). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis. Only init() asks the holder, which guards adopting the supplied stream.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                if (closed) {
                    iter = ObjIteratorEx.empty();
                    return false;
                }

                if (iter == null) {
                    init();
                }

                return !closed && iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                if (closed) {
                    iter = ObjIteratorEx.empty();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    iter = ObjIteratorEx.empty();
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.next();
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

            // deep review 2026-11-30 (round 15): as advance(n), telling whether the iterator read reported its end inside
            // the skip (see mapFirst).
            @Override
            protected boolean advanceReportingEnd(final long n) {
                if (n <= 0 || closed) {
                    return false;
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    return false;
                }

                if (iterKind == 0) {
                    iterKind = ObjIteratorEx.skipKind(iter);
                }

                return ObjIteratorEx.skipReportingEnd(iter, n, iterKind);
            }

            // deep review 2026-11-30 (round 7, step): as advance(n), the skip of the iterator read (the upstream, or the
            // supplied stream's): its resumable skip, or its own advance(n) as before if it has one and no resumable one
            // (see ObjIteratorEx.skipKind). iterKind: 0 until looked up; iter does not change once it is set.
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

                final ObjIteratorEx<? extends T> it = iter;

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
                    iter = ObjIteratorEx.empty();
                    return 0;
                }

                if (iter == null) {
                    init();
                }

                return closed ? 0 : iter.count();
            }

            @Override
            public Object[] toArray() {
                if (closed) {
                    iter = ObjIteratorEx.empty();
                    return N.EMPTY_OBJECT_ARRAY;
                }

                if (iter == null) {
                    init();
                }

                return closed ? N.EMPTY_OBJECT_ARRAY : iter.toArray();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                if (!closed && iter == null) {
                    init();
                }

                if (closed) {
                    iter = ObjIteratorEx.empty();

                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                return iter.toArray(a);
            }

            @SuppressWarnings("unchecked")
            @Override
            public List<T> toList() {
                if (closed) {
                    iter = ObjIteratorEx.empty();
                    return new ArrayList<>(0);
                }

                if (iter == null) {
                    init();
                }

                return closed ? new ArrayList<>(0) : (List<T>) iter.toList();
            }

            @Override
            public void closeResource() {
                closed = true;
            }

            private void init() {
                if (iter == null) {
                    if (initFailure != null) {
                        throw rethrowCachedFailure(initFailure);
                    }

                    // Check closed state before probing upstream so closing an unconsumed stream never polls closed resources.
                    if (holder.isClosed()) {
                        iter = ObjIteratorEx.empty();
                        return;
                    }

                    final boolean nonEmpty = elements.hasNext();

                    // deep review 2026-11-30 G15: as Seq.appendIfEmpty. An upstream callback (an ifEmpty action, say) may
                    // have re-entered this iterator during that call and initialized it already: keep that result. The
                    // supplier was otherwise invoked a second time, and the stream it had supplied first was replaced
                    // in the holder and never closed.
                    if (iter != null) {
                        return;
                    } else if (initFailure != null) {
                        throw rethrowCachedFailure(initFailure);
                    }

                    if (nonEmpty) {
                        iter = holder.isClosed() ? ObjIteratorEx.empty() : elements;
                    } else {
                        // Pre-assign so a supplier that re-enters this iterator sees it empty; the supplier is invoked at most once.
                        iter = ObjIteratorEx.empty();
                        @SuppressWarnings("resource")
                        Stream<T> s = null;
                        final ObjIteratorEx<T> suppliedIter;
                        try {
                            s = supplier.get();

                            if (s == null || holder.isClosed()) {
                                suppliedIter = ObjIteratorEx.empty(); // a null result appends nothing, like defer
                            } else {
                                suppliedIter = s.iteratorEx();

                                // As in the primitive streams: a supplier returning this very stream would make the iterator delegate
                                // to itself (StackOverflowError on the first hasNext()). Not closed here: it is the stream being read.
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
        };

        // Child first: the supplied stream is closed before the upstream onClose handlers.
        return newStream(appendIter, false, null, mergeCloseHandlers(() -> {
            appendIter.closeResource();
            holder.close();
        }, closeHandlers(), true));
    }

    @Override
    public Stream<T> ifEmpty(final Runnable action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        final ObjIteratorEx<T> resultIter = new ObjIteratorEx<>() { //NOSONAR
            private ObjIteratorEx<T> iter;
            // deep review 2026-11-27 G14: set by closeResource(), as in the primitive Iterator*Stream.ifEmpty, so an iterator
            // obtained before close() reports no further elements (it kept reading the source) and no longer runs the action
            // after close(). Deliberately a plain field (no per-element volatile read): a close() from another thread is seen
            // on a best-effort basis.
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
            public T next() throws NoSuchElementException {
                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return iter.next();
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

            // deep review 2026-11-30 (round 15): as advance(n), telling whether the iterator read reported its end inside
            // the skip (see mapFirst).
            @Override
            protected boolean advanceReportingEnd(final long n) {
                if (n <= 0 || closed) {
                    return false;
                }

                if (iter == null) {
                    init();
                }

                if (closed) {
                    return false;
                }

                if (iterKind == 0) {
                    iterKind = ObjIteratorEx.skipKind(iter);
                }

                return ObjIteratorEx.skipReportingEnd(iter, n, iterKind);
            }

            // deep review 2026-11-30 (round 7, step): as advance(n), the upstream's own skip: its resumable skip, or its own
            // advance(n) as before if it has one and no resumable one (see ObjIteratorEx.skipKind). iterKind: 0 until
            // looked up.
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

                final ObjIteratorEx<T> it = iter;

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
            public Object[] toArray() {
                if (closed) {
                    return N.EMPTY_OBJECT_ARRAY;
                }

                if (iter == null) {
                    init();
                }

                return closed ? N.EMPTY_OBJECT_ARRAY : iter.toArray();
            }

            @Override
            public <A> A[] toArray(final A[] a) {
                N.requireNonNull(a, cs.a);

                if (!closed && iter == null) {
                    init();
                }

                if (closed) {
                    if (a.length > 0) {
                        a[0] = null;
                    }

                    return a;
                }

                return iter.toArray(a);
            }

            @Override
            public List<T> toList() {
                if (closed) {
                    return new ArrayList<>(0);
                }

                if (iter == null) {
                    init();
                }

                return closed ? new ArrayList<>(0) : iter.toList();
            }

            @Override
            public void closeResource() {
                closed = true;
                closeRequested = true;
            }

            private void init() {
                if (iter == null) {
                    if (closed || closeRequested) {
                        closed = true;
                        iter = ObjIteratorEx.empty();
                        return;
                    }

                    final boolean empty = !elements.hasNext();

                    if (closed || closeRequested) {
                        closed = true;
                        iter = ObjIteratorEx.empty();
                        return;
                    }

                    iter = empty ? ObjIteratorEx.empty() : elements;

                    if (empty) {
                        action.run();
                    }
                }
            }
        };

        return newStream(resultIter, isSorted(), comparator(), mergeCloseHandlers(resultIter::closeResource, closeHandlers(), true));
    }

    /**
     * Returns the backing iterator itself, not a copy: reading it consumes the elements of this stream.
     *
     * @return the backing iterator {@link #elements}
     * @throws IllegalStateException if the stream is already closed.
     */
    @Override
    ObjIteratorEx<T> iteratorEx() throws IllegalStateException {
        assertNotClosed();

        return elements;
    }

    /**
     * Creates a parallel version of this iterator-backed stream using the specified parameters.
     *
     * @param maxThreadNum the maximum number of threads for parallel execution
     * @param splitStrategy the strategy used to split the iterator for parallel processing
     * @param asyncExecutor the executor for submitting parallel tasks
     * @param cancelUncompletedThreads whether a short-circuiting terminal operation should try to cancel the workers that are
     *        still running
     * @return a new {@link ParallelIteratorStream} wrapping the same underlying iterator
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    protected Stream<T> parallel(final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor,
            final boolean cancelUncompletedThreads) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorStream<>(elements, isSorted(), comparator(), maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    /**
     * Returns a standard JDK {@link java.util.stream.Stream} backed by this stream's underlying iterator.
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

        @SuppressWarnings("MagicConstant")
        final Spliterator<T> spliterator = Spliterators.spliteratorUnknownSize(elements, DEFAULT_CHARACTERISTICS_OBJ_JDK_STREAM);

        // Always attach this::close so closing the JDK stream marks this stream closed and runs handlers added on a sequential() view.
        return StreamSupport.stream(spliterator, isParallel()).onClose(this::close);
    }

    /**
     * Returns {@code true} if the underlying iterator has no more elements.
     *
     * @return {@code true} if this stream is empty
     */
    @Override
    protected boolean isEmpty() {
        return !elements.hasNext();
    }

    /**
     * Returns the empty list that {@code split}/{@code sliding} read the next chunk or window into.
     *
     * @param <T> the element type
     * @param scratch the reusable buffer of a non-default factory, or {@code null} to allocate a new list
     * @param maxSize the chunk or window size (an upper bound of the element count)
     * @return {@code scratch}, cleared, if it is not {@code null}; otherwise a new empty list with a capacity of
     *         {@code min(maxSize, EXACT_PRESIZE_THRESHOLD)}, i.e. exactly pre-sized when {@code maxSize} is at most
     *         {@link #EXACT_PRESIZE_THRESHOLD}
     */
    private static <T> ArrayList<T> chunkBuffer(final ArrayList<T> scratch, final int maxSize) {
        if (scratch != null) {
            // Reset before filling, not only after a successful copy: a previous read may have failed half-way.
            scratch.clear();
            return scratch;
        }

        return new ArrayList<>(Math.min(maxSize, EXACT_PRESIZE_THRESHOLD));
    }

    /**
     * Empties a buffer whose elements have been copied into a caller-supplied collection and returns it for reuse,
     * or {@code null} if it held more than {@link #EXACT_PRESIZE_THRESHOLD} elements, so that an unusually large
     * backing array is not kept alive for the rest of the traversal.
     *
     * @param <T> the element type
     * @param buffer the buffer whose contents have been copied
     * @return {@code buffer} (now empty), or {@code null}
     */
    private static <T> ArrayList<T> releaseChunkBuffer(final ArrayList<T> buffer) {
        if (buffer.size() > EXACT_PRESIZE_THRESHOLD) {
            return null;
        }

        buffer.clear();
        return buffer;
    }

    /**
     * Converts a chunk/window read by {@code split}/{@code sliding} into the collection type requested by
     * {@code collectionSupplier}, which receives the exact number of elements of that chunk. The default factory
     * ({@link IntFunctions#ofList()}) would just create an {@code ArrayList}, so the list is returned as is, trimmed to
     * its size: a full chunk of an exactly pre-sized list has no spare capacity (the trim is then a no-op), while a
     * short chunk (the last one, or a source shorter than {@code maxSize}) or a list grown beyond
     * {@link #EXACT_PRESIZE_THRESHOLD} is copied once into an exactly sized array. Any other factory gets the elements
     * copied from {@code chunk}, which the caller may then reuse.
     *
     * @param <T> the element type
     * @param <C> the collection type
     * @param chunk the elements of the chunk, in encounter order
     * @param collectionSupplier creates the collection from the element count
     * @param isDefaultFactory whether {@code collectionSupplier} is {@link IntFunctions#ofList()}
     * @return the chunk as a {@code C}
     * @throws NullPointerException if {@code collectionSupplier} returns {@code null}
     */
    @SuppressWarnings("unchecked")
    private static <T, C extends Collection<T>> C toChunkCollection(final ArrayList<T> chunk, final IntFunction<? extends C> collectionSupplier,
            final boolean isDefaultFactory) throws NullPointerException {
        if (isDefaultFactory) {
            // Unconditional (a no-op for a full, exactly pre-sized chunk): maxSize is only an upper bound, so a short
            // chunk would otherwise keep up to min(maxSize, EXACT_PRESIZE_THRESHOLD) - size spare slots for as long as
            // the caller retains it.
            chunk.trimToSize();

            return (C) chunk;
        }

        final C result = N.requireNonNull(collectionSupplier.apply(chunk.size()), "collectionSupplier returned null");
        result.addAll(chunk);
        return result;
    }
}
