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
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.stream.Collector;

import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.function.ToByteFunction;
import com.landawn.abacus.util.function.ToCharFunction;
import com.landawn.abacus.util.function.ToFloatFunction;
import com.landawn.abacus.util.function.ToShortFunction;
import com.landawn.abacus.util.function.TriFunction;

/**
 * A parallel implementation of Stream backed by an array that enables concurrent processing
 * of elements across multiple threads. This class extends ArrayStream and overrides
 * key operations to execute them in parallel using a configurable thread pool.
 *
 * <p>The parallel execution model distributes work across multiple threads according to the configured
 * {@link BaseStream.SplitStrategy}:
 * <ul>
 * <li>{@link BaseStream.SplitStrategy#ARRAY} - divides the array into fixed-size slices, one per thread</li>
 * <li>{@link BaseStream.SplitStrategy#ITERATOR} - uses a shared cursor for load balancing: most terminal operations
 * and {@code filter} take a small run of consecutive indices per step, the other intermediate operations and
 * {@code forEachUntil} one index at a time</li>
 * </ul>
 *
 * <p>{@code takeWhile}, {@code dropWhile}, {@code slidingMap}, {@code forEachPair} and {@code forEachTriple} always
 * take their elements (or windows) one at a time from a shared cursor, whatever the strategy.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a parallel stream
 * String[] largeStringArray = { "alpha", "parallel" };
 * Stream<String> stream = Stream.of(largeStringArray).parallel();
 *
 * // Process elements in parallel
 * long count = stream.filter(s -> s.length() > 5).count();
 * }</pre>
 *
 * <p><b>Thread Safety:</b> A parallel operation coordinates its own worker threads when they
 * access shared state. The stream instance itself is not intended to be driven concurrently by
 * multiple callers or reused for independent operations.
 *
 * <p><b>Encounter Order:</b> Unless an operation explicitly states otherwise, parallel intermediate
 * operations may emit elements in a different order from the source.
 *
 * <p><b>Failure handling:</b> Terminal operations wait for every submitted worker before closing
 * the stream or a temporary executor. The primary failure is rethrown and additional failures are suppressed.
 *
 * @param <T> the type of elements in the stream
 * @see ArrayStream
 * @see Stream#parallel()
 */
@SuppressFBWarnings("NM_WRONG_PACKAGE")
@SuppressWarnings("java:S2184")
final class ParallelArrayStream<T> extends ArrayStream<T> {
    private final int maxThreadNum;
    private final SplitStrategy splitStrategy;
    private final AsyncExecutor asyncExecutor;
    private final boolean cancelUncompletedThreads;
    private volatile ArrayStream<T> sequential;

    /**
     * Constructs a ParallelArrayStream with the specified configuration for parallel processing.
     * This constructor initializes all parameters for controlling parallel execution behavior.
     *
     * @param values the array to stream; it is used directly, not copied, so callers must not mutate it afterwards
     * @param fromIndex the start index (inclusive) of the range to process
     * @param toIndex the end index (exclusive) of the range to process
     * @param sorted whether the array elements in the range are in sorted order
     * @param comparator the comparator used to order elements, or {@code null} if using natural ordering
     * @param maxThreadNum the maximum number of threads to use for parallel operations ({@code 0} uses the default)
     * @param splitStrategy the strategy for dividing work among threads ({@code null} uses the default)
     * @param asyncExecutor the executor for running parallel tasks ({@code null} uses the default)
     * @param cancelUncompletedThreads whether to request cancellation of unfinished worker threads when a buffered parallel stage stops early or closes
     * @param closeHandlers handlers to execute when the stream is closed, may be {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     * @throws IllegalArgumentException if {@code maxThreadNum} is negative
     */
    ParallelArrayStream(final T[] values, final int fromIndex, final int toIndex, final boolean sorted, final Comparator<? super T> comparator,
            final int maxThreadNum, final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor, final boolean cancelUncompletedThreads,
            final Collection<LocalRunnable> closeHandlers) throws IndexOutOfBoundsException, IllegalArgumentException {
        super(values, fromIndex, toIndex, sorted, comparator, closeHandlers);

        checkArgNotNegative(maxThreadNum, cs.maxThreadNum);

        this.asyncExecutor = asyncExecutor == null ? DEFAULT_ASYNC_EXECUTOR : asyncExecutor;
        this.maxThreadNum = checkMaxThreadNum(maxThreadNum, this.asyncExecutor);
        this.splitStrategy = splitStrategy == null ? DEFAULT_SPLIT_STRATEGY : splitStrategy;
        this.cancelUncompletedThreads = cancelUncompletedThreads;
    }

    /**
     * Returns a parallel stream consisting of the elements of this stream that match the given predicate.
     * Elements are tested concurrently across multiple threads; the output order is not guaranteed
     * to match the input order.
     *
     * @param predicate a non-interfering, stateless predicate to apply to each element to determine inclusion
     * @return a new parallel stream of matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> filter(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.filter(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<Iterator<T>> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15 (as ParallelIteratorStream.filter and the primitive parallel streams): set by a failing
        // predicate and by close(). The parallel buffer stops its workers only between the elements they hand over, so a
        // worker kept testing the rest of its slice (until its next match) after a sibling's failure or after close().
        final MutableBoolean stopped = MutableBoolean.of(false);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ObjIteratorEx<>() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private T next = null;
                    private boolean hasNext = false;

                    @Override
                    public boolean hasNext() {
                        if (!hasNext) {
                            try {
                                while (cursor < to && stopped.isFalse()) {
                                    next = elements[cursor++];

                                    if (predicate.test(next)) {
                                        hasNext = true;
                                        break;
                                    }
                                }
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                stopped.setTrue();
                                throw e;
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
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            // deep review 2026-12-04 G24: a worker claims a run of `chunk` consecutive indices per step (see
            // iteratorSplitChunkSize), as the terminal operations do. One contended update per element was most of the cost
            // of a selective filter, whose rejected elements never reach the buffer.
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {
                    private int cur = 0; // [cur, end): the indices this worker has claimed and not tested yet
                    private int end = 0;
                    private T next = null;
                    private boolean hasNext = false;

                    @Override
                    public boolean hasNext() {
                        if (!hasNext) {
                            try {
                                while (stopped.isFalse()) {
                                    if (cur >= end) {
                                        final long begin = cursor.getAndAdd(chunk);

                                        if (begin >= toIndex) {
                                            break;
                                        }

                                        cur = (int) begin;
                                        end = (int) Math.min(begin + chunk, toIndex);
                                    }

                                    next = elements[cur++];

                                    if (predicate.test(next)) {
                                        hasNext = true;
                                        break;
                                    }
                                }
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                stopped.setTrue();
                                throw e;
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

                });
            }
        }

        // stopped::setTrue runs first on close, so the workers stop before the upstream handlers run.
        return newStream(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));
    }

    /**
     * Returns a parallel stream of elements from this stream that match the given predicate until
     * a worker observes a non-matching element. Once any thread observes an element that does not match the predicate,
     * all threads stop taking further elements. The output order is not guaranteed to match the input order.
     *
     * <p><b>&#9888;&#65039; Parallel streams:</b> this operation does not guarantee encounter-order prefix
     * semantics; later matching elements may be returned. The threads take the elements one at a time in ascending
     * index order, and an element a thread has taken is still tested (and returned if it matches) after another thread
     * found a non-matching one, so every element before the first non-matching element is returned (unless the
     * stream is closed or the predicate fails first).
     *
     * @param predicate a non-interfering, stateless predicate applied to elements; once it returns
     *        {@code false} for any element, the stream terminates
     * @return a new parallel stream of matching elements selected by the parallel operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> takeWhile(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.takeWhile(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<Iterator<T>> iters = new ArrayList<>(threadNum);
        final AtomicBoolean hasMore = new AtomicBoolean(true);
        final MutableBoolean stopped = MutableBoolean.of(false);
        final AtomicLong cursor = new AtomicLong(fromIndex);

        for (int i = 0; i < threadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private T next = null;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext && hasMore.get() && stopped.isFalse()) {
                        final long idx = cursor.getAndIncrement();

                        // Once claimed, an index is tested even if a sibling has since cleared hasMore (its predicate failed, or it
                        // ran past toIndex): the claimed element may precede the failing one, or be the last element. Only the
                        // end of the array or a stop (failure, close) discards it, as when claim and check shared one lock.
                        if (idx >= toIndex || stopped.isTrue()) {
                            hasMore.set(false);
                            return false;
                        }

                        final T candidate = elements[(int) idx];

                        try {
                            if (predicate.test(candidate)) {
                                if (stopped.isFalse()) {
                                    next = candidate;
                                    hasNext = true;
                                }
                            } else {
                                hasMore.set(false);
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Stop sibling workers before rethrowing so none can enqueue a later match that a
                            // short-circuiting terminal would consume ahead of this failure.
                            hasMore.set(false);
                            stopped.setTrue();
                            throw e;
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
                    final T ret = next;
                    next = null;
                    return ret;
                }
            });
        }

        final Runnable stopWorkers = () -> {
            stopped.setTrue();
            hasMore.set(false);
            cursor.set(toIndex);
        };

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopWorkers, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel stream after dropping the leading elements that match the predicate.
     * Elements are pulled and tested under the same lock until the first non-matching element
     * is found. That element and all remaining elements are retained.
     *
     * <p>The retained elements are consumed concurrently, so their output order is not guaranteed
     * to match the source encounter order.
     *
     * @param predicate a non-interfering, stateless predicate applied to the leading elements
     * @return a new parallel stream of elements selected by the parallel drop operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> dropWhile(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.dropWhile(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<Iterator<T>> iters = new ArrayList<>(threadNum);
        final AtomicBoolean dropped = new AtomicBoolean(false);
        final AtomicLong cursor = new AtomicLong(fromIndex);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < threadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private T next = null;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext && stopped.isFalse()) {
                        if (!dropped.get()) {
                            // Claim and test the entire leading drop prefix under one private monitor, then publish
                            // dropped = true after cursor already points past the boundary element so all subsequent
                            // reads proceed lock-free via AtomicLong.
                            synchronized (dropped) {
                                while (!dropped.get()) {
                                    if (stopped.isTrue()) {
                                        return false;
                                    }

                                    final long idx = cursor.getAndIncrement();

                                    if (idx >= toIndex) {
                                        dropped.set(true);
                                        return false;
                                    }

                                    final T candidate = elements[(int) idx];

                                    try {
                                        if (!predicate.test(candidate)) {
                                            next = candidate;
                                            hasNext = true;
                                            dropped.set(true);
                                            return true;
                                        }
                                    } catch (final Throwable e) { // NOSONAR: precise rethrow
                                        stopped.setTrue();
                                        cursor.set(toIndex);
                                        dropped.set(true);
                                        throw e;
                                    }
                                }
                            }
                        }

                        if (stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                                hasNext = true;
                            }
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
                    final T ret = next;
                    next = null;
                    return ret;
                }
            });
        }

        final Runnable stopWorkers = () -> {
            stopped.setTrue();
            cursor.set(toIndex);
            dropped.set(true);
        };

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopWorkers, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel stream consisting of the results of applying the given function to the elements
     * of this stream. The mapping function is applied concurrently across multiple threads; the output
     * order is not guaranteed to match the input order.
     *
     * @param <R> the element type of the new stream
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel stream of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> map(final Function<? super T, ? extends R> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.map(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<Iterator<R>> iters = new ArrayList<>(threadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ObjIteratorEx<>() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @Override
                    public boolean hasNext() {
                        return stopped.isFalse() && cursor < to;
                    }

                    @Override
                    public R next() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T elem = elements[cursor++];

                        try {
                            return mapper.apply(elem);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {

                    private Object next = NONE;

                    @Override
                    public boolean hasNext() {
                        if (next == NONE && stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                            }
                        }

                        return stopped.isFalse() && next != NONE;
                    }

                    @Override
                    public R next() throws NoSuchElementException {
                        if (next == NONE && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T elem = (T) next;
                        next = NONE;

                        try {
                            return mapper.apply(elem);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }

                });
            }
        }

        return newStream(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));
    }

    /**
     * Returns a parallel stream by applying the given {@link BiFunction} to successive overlapping pairs
     * of elements with the specified increment. The window size is 2. Pairs are extracted in parallel
     * using a shared cursor; the output order is not guaranteed to match the input order.
     * When {@code ignoreNotPaired} is {@code false}, a null-padded partial pair is emitted only when
     * it is the initial window or introduces a source element not present in the preceding window.
     *
     * @param <R> the element type of the new stream
     * @param increment the step size between successive windows; must be positive
     * @param ignoreNotPaired if {@code true}, incomplete windows at the end are discarded; if {@code false},
     *        missing second elements are passed as {@code null}
     * @param mapper a non-interfering, stateless function applied to each pair of adjacent elements
     * @return a new parallel stream of results from the sliding pair mapping
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code increment} is not positive, or if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> slidingMap(final int increment, final boolean ignoreNotPaired, final BiFunction<? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        final int windowSize = 2;
        final int len = toIndex - fromIndex;
        final long windowCount = ignoreNotPaired ? (len < windowSize ? 0 : (long) (len - windowSize) / increment + 1)
                : countSlidingWindows(len, windowSize, increment);

        if (maxThreadNum <= 1 || windowCount <= 1) {
            return super.slidingMap(increment, ignoreNotPaired, mapper);
        }

        final int threadNum = (int) N.min(maxThreadNum, windowCount);

        final List<Iterator<R>> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15: window k starts at fromIndex + k * increment (k < windowCount), so a worker claims the
        // window number lock-free instead of stepping a cursor under a monitor. long: idle workers keep incrementing.
        final AtomicLong windowIndex = new AtomicLong();
        // Review 2026-11-27 (as ParallelIteratorStream.slidingMap): stops the sibling workers after a mapper failure, and on
        // close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < threadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private int cursor = -1;

                @Override
                public boolean hasNext() {
                    if (cursor == -1 && stopped.isFalse()) {
                        final long k = windowIndex.getAndIncrement();

                        if (k < windowCount) {
                            cursor = (int) (fromIndex + k * increment);
                        }
                    }

                    return cursor != -1;
                }

                @Override
                public R next() throws NoSuchElementException {
                    if (cursor == -1 && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final int c = cursor;
                    cursor = -1;

                    try {
                        return mapper.apply(elements[c], c < toIndex - 1 ? elements[c + 1] : null);
                    } catch (final Throwable e) {
                        stopped.setTrue();
                        throw e;
                    }
                }
            });
        }

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel stream by applying the given {@link TriFunction} to successive overlapping
     * triples of elements with the specified increment. The window size is 3. Triples are extracted
     * in parallel using a shared cursor; the output order is not guaranteed to match the input order.
     * When {@code ignoreNotPaired} is {@code false}, a null-padded partial triple is emitted only when
     * it is the initial window or introduces a source element not present in the preceding window.
     *
     * @param <R> the element type of the new stream
     * @param increment the step size between successive windows; must be positive
     * @param ignoreNotPaired if {@code true}, incomplete windows at the end are discarded; if {@code false},
     *        missing elements in the window are passed as {@code null}
     * @param mapper a non-interfering, stateless function applied to each triple of elements
     * @return a new parallel stream of results from the sliding triple mapping
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code increment} is not positive, or if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> slidingMap(final int increment, final boolean ignoreNotPaired, final TriFunction<? super T, ? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        final int windowSize = 3;
        final int len = toIndex - fromIndex;
        final long windowCount = ignoreNotPaired ? (len < windowSize ? 0 : (long) (len - windowSize) / increment + 1)
                : countSlidingWindows(len, windowSize, increment);

        if (maxThreadNum <= 1 || windowCount <= 1) {
            return super.slidingMap(increment, ignoreNotPaired, mapper);
        }

        final int threadNum = (int) N.min(maxThreadNum, windowCount);
        final List<Iterator<R>> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15: window k starts at fromIndex + k * increment (k < windowCount), so a worker claims the
        // window number lock-free instead of stepping a cursor under a monitor. long: idle workers keep incrementing.
        final AtomicLong windowIndex = new AtomicLong();
        // Review 2026-11-27 (as ParallelIteratorStream.slidingMap): stops the sibling workers after a mapper failure, and on
        // close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < threadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private int cursor = -1;

                @Override
                public boolean hasNext() {
                    if (cursor == -1 && stopped.isFalse()) {
                        final long k = windowIndex.getAndIncrement();

                        if (k < windowCount) {
                            cursor = (int) (fromIndex + k * increment);
                        }
                    }

                    return cursor != -1;
                }

                @Override
                public R next() throws NoSuchElementException {
                    if (cursor == -1 && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final int c = cursor;
                    cursor = -1;

                    try {
                        return mapper.apply(elements[c], c < toIndex - 1 ? elements[c + 1] : null, c < toIndex - 2 ? elements[c + 2] : null);
                    } catch (final Throwable e) {
                        stopped.setTrue();
                        throw e;
                    }
                }
            });
        }

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel stream where the first element is mapped using {@code mapperForFirst} and all
     * remaining elements are mapped using {@code mapperForElse}. If the stream is empty, an empty stream
     * is returned. If the stream contains exactly one element, {@code mapperForFirst} is used for it.
     *
     * <p>The mapping runs lazily in a single parallel stage that distributes the elements as {@link #map(Function)} does
     * (per {@link BaseStream.SplitStrategy}); the element at the start of this stream's range is mapped with
     * {@code mapperForFirst}. As for every parallel stream, the position of the first element's mapped value in the
     * output is not guaranteed.</p>
     *
     * @param <R> the element type of the resulting stream
     * @param mapperForFirst a non-interfering, stateless function to apply to the first element
     * @param mapperForElse a non-interfering, stateless function to apply to all other elements
     * @return a new parallel stream with differentiated first-element mapping
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapperForFirst} or {@code mapperForElse} is {@code null}.
     */
    @Override
    public <R> Stream<R> mapFirstOrElse(final Function<? super T, ? extends R> mapperForFirst, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForFirst, cs.mapperForFirst);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapFirstOrElse(mapperForFirst, mapperForElse);
        }

        // deep review 2026-11-27 G15: mapped directly over the array, as mapLastOrElse is. Delegating to a ParallelIteratorStream
        // over the slice started maxThreadNum workers whatever the slice length (16 for a two-element stream on parallel(16)),
        // ignored SplitStrategy.ARRAY and serialized every element on the shared iterator's monitor.
        return mapIndexOrElse(fromIndex, mapperForFirst, mapperForElse);
    }

    /**
     * Returns a parallel stream where the last element is mapped using {@code mapperForLast} and all
     * preceding elements are mapped using {@code mapperForElse}. If the stream is empty, an empty stream
     * is returned. If the stream contains exactly one element, {@code mapperForLast} is used for it.
     *
     * <p>In parallel mode, mapping of the preceding elements and the last element executes concurrently
     * across threads, so output encounter order is not guaranteed to match input order.</p>
     *
     * @param <R> the element type of the resulting stream
     * @param mapperForLast a non-interfering, stateless function to apply to the last element
     * @param mapperForElse a non-interfering, stateless function to apply to all preceding elements
     * @return a new parallel stream with differentiated last-element mapping
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapperForLast} or {@code mapperForElse} is {@code null}.
     */
    @Override
    public <R> Stream<R> mapLastOrElse(final Function<? super T, ? extends R> mapperForLast, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForLast, cs.mapperForLast);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapLastOrElse(mapperForLast, mapperForElse);
        }

        return mapIndexOrElse(toIndex - 1, mapperForLast, mapperForElse);
    }

    /**
     * The parallel stage of {@code mapFirstOrElse}/{@code mapLastOrElse}: maps the element at {@code specialIndex} with
     * {@code mapperForSpecial} and every other element with {@code mapperForElse}. The range holds at least two elements.
     */
    private <R> Stream<R> mapIndexOrElse(final int specialIndex, final Function<? super T, ? extends R> mapperForSpecial,
            final Function<? super T, ? extends R> mapperForElse) {
        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<Iterator<R>> iters = new ArrayList<>(workerNum);

        // Map directly across parallel worker iterators so this stream's close handlers stay attached to the
        // returned stream instead of firing prematurely when a prefix sub-stream finishes before the last element.
        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                iters.add(new ObjIteratorEx<>() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @Override
                    public boolean hasNext() {
                        return cursor < to;
                    }

                    @Override
                    public R next() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final int idx = cursor++;
                        return idx == specialIndex ? mapperForSpecial.apply(elements[idx]) : mapperForElse.apply(elements[idx]);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong curIndex = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {
                    private int cursor = -1;

                    @Override
                    public boolean hasNext() {
                        if (cursor == -1) {
                            final long idx = curIndex.getAndIncrement();

                            if (idx < toIndex) {
                                cursor = (int) idx;
                            }
                        }

                        return cursor != -1;
                    }

                    @Override
                    public R next() throws NoSuchElementException {
                        if (cursor == -1 && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final int idx = cursor;
                        cursor = -1;
                        return idx == specialIndex ? mapperForSpecial.apply(elements[idx]) : mapperForElse.apply(elements[idx]);
                    }
                });
            }
        }

        return newStream(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null);
    }

    /**
     * Returns a parallel {@link CharStream} consisting of the results of applying the given
     * function to the elements of this stream. The mapping is performed concurrently across
     * multiple threads; the output order is not guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element to produce a {@code char}
     * @return a new parallel {@code CharStream} of mapped char values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream mapToChar(final ToCharFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToChar(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<CharIterator> iters = new ArrayList<>(threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new CharIterator() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @Override
                    public boolean hasNext() {
                        return cursor < to;
                    }

                    @Override
                    public char nextChar() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        return mapper.applyAsChar(elements[cursor++]);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new CharIterator() {

                    private Object next = NONE;

                    @Override
                    public boolean hasNext() {
                        if (next == NONE) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                            }
                        }

                        return next != NONE;
                    }

                    @Override
                    public char nextChar() throws NoSuchElementException {
                        if (next == NONE && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T elem = (T) next;
                        next = NONE;
                        return mapper.applyAsChar(elem);
                    }

                });
            }
        }

        return new ParallelIteratorCharStream(ParallelPrimitiveBuffer.concatChar(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel {@link ByteStream} consisting of the results of applying the given
     * function to the elements of this stream. The mapping is performed concurrently across
     * multiple threads; the output order is not guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element to produce a {@code byte}
     * @return a new parallel {@code ByteStream} of mapped byte values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream mapToByte(final ToByteFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToByte(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ByteIterator> iters = new ArrayList<>(threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ByteIterator() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @Override
                    public boolean hasNext() {
                        return cursor < to;
                    }

                    @Override
                    public byte nextByte() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        return mapper.applyAsByte(elements[cursor++]);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ByteIterator() {

                    private Object next = NONE;

                    @Override
                    public boolean hasNext() {
                        if (next == NONE) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                            }
                        }

                        return next != NONE;
                    }

                    @Override
                    public byte nextByte() throws NoSuchElementException {
                        if (next == NONE && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T elem = (T) next;
                        next = NONE;
                        return mapper.applyAsByte(elem);
                    }

                });
            }
        }

        return new ParallelIteratorByteStream(ParallelPrimitiveBuffer.concatByte(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel {@link ShortStream} consisting of the results of applying the given
     * function to the elements of this stream. The mapping is performed concurrently across
     * multiple threads; the output order is not guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element to produce a {@code short}
     * @return a new parallel {@code ShortStream} of mapped short values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream mapToShort(final ToShortFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToShort(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ShortIterator> iters = new ArrayList<>(threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ShortIterator() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @Override
                    public boolean hasNext() {
                        return cursor < to;
                    }

                    @Override
                    public short nextShort() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        return mapper.applyAsShort(elements[cursor++]);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ShortIterator() {

                    private Object next = NONE;

                    @Override
                    public boolean hasNext() {
                        if (next == NONE) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                            }
                        }

                        return next != NONE;
                    }

                    @Override
                    public short nextShort() throws NoSuchElementException {
                        if (next == NONE && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T elem = (T) next;
                        next = NONE;
                        return mapper.applyAsShort(elem);
                    }

                });
            }
        }

        return new ParallelIteratorShortStream(ParallelPrimitiveBuffer.concatShort(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel {@link IntStream} consisting of the results of applying the given
     * function to the elements of this stream. The mapping is performed concurrently across
     * multiple threads; the output order is not guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element to produce an {@code int}
     * @return a new parallel {@code IntStream} of mapped int values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream mapToInt(final ToIntFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToInt(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<IntIterator> iters = new ArrayList<>(threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new IntIterator() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @Override
                    public boolean hasNext() {
                        return cursor < to;
                    }

                    @Override
                    public int nextInt() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        return mapper.applyAsInt(elements[cursor++]);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new IntIterator() {

                    private Object next = NONE;

                    @Override
                    public boolean hasNext() {
                        if (next == NONE) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                            }
                        }

                        return next != NONE;
                    }

                    @Override
                    public int nextInt() throws NoSuchElementException {
                        if (next == NONE && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T elem = (T) next;
                        next = NONE;
                        return mapper.applyAsInt(elem);
                    }

                });
            }
        }

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel {@link LongStream} consisting of the results of applying the given
     * function to the elements of this stream. The mapping is performed concurrently across
     * multiple threads; the output order is not guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element to produce a {@code long}
     * @return a new parallel {@code LongStream} of mapped long values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream mapToLong(final ToLongFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToLong(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<LongIterator> iters = new ArrayList<>(threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new LongIterator() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @Override
                    public boolean hasNext() {
                        return cursor < to;
                    }

                    @Override
                    public long nextLong() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        return mapper.applyAsLong(elements[cursor++]);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new LongIterator() {

                    private Object next = NONE;

                    @Override
                    public boolean hasNext() {
                        if (next == NONE) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                            }
                        }

                        return next != NONE;
                    }

                    @Override
                    public long nextLong() throws NoSuchElementException {
                        if (next == NONE && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T elem = (T) next;
                        next = NONE;
                        return mapper.applyAsLong(elem);
                    }

                });
            }
        }

        return new ParallelIteratorLongStream(ParallelPrimitiveBuffer.concatLong(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel {@link FloatStream} consisting of the results of applying the given
     * function to the elements of this stream. The mapping is performed concurrently across
     * multiple threads; the output order is not guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element to produce a {@code float}
     * @return a new parallel {@code FloatStream} of mapped float values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream mapToFloat(final ToFloatFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToFloat(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<FloatIterator> iters = new ArrayList<>(threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new FloatIterator() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @Override
                    public boolean hasNext() {
                        return cursor < to;
                    }

                    @Override
                    public float nextFloat() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        return mapper.applyAsFloat(elements[cursor++]);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new FloatIterator() {

                    private Object next = NONE;

                    @Override
                    public boolean hasNext() {
                        if (next == NONE) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                            }
                        }

                        return next != NONE;
                    }

                    @Override
                    public float nextFloat() throws NoSuchElementException {
                        if (next == NONE && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T elem = (T) next;
                        next = NONE;
                        return mapper.applyAsFloat(elem);
                    }

                });
            }
        }

        return new ParallelIteratorFloatStream(ParallelPrimitiveBuffer.concatFloat(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel {@link DoubleStream} consisting of the results of applying the given
     * function to the elements of this stream. The mapping is performed concurrently across
     * multiple threads; the output order is not guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element to produce a {@code double}
     * @return a new parallel {@code DoubleStream} of mapped double values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream mapToDouble(final ToDoubleFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToDouble(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<DoubleIterator> iters = new ArrayList<>(threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new DoubleIterator() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @Override
                    public boolean hasNext() {
                        return cursor < to;
                    }

                    @Override
                    public double nextDouble() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        return mapper.applyAsDouble(elements[cursor++]);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new DoubleIterator() {

                    private Object next = NONE;

                    @Override
                    public boolean hasNext() {
                        if (next == NONE) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                            }
                        }

                        return next != NONE;
                    }

                    @Override
                    public double nextDouble() throws NoSuchElementException {
                        if (next == NONE && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T elem = (T) next;
                        next = NONE;
                        return mapper.applyAsDouble(elem);
                    }

                });
            }
        }

        return new ParallelIteratorDoubleStream(ParallelPrimitiveBuffer.concatDouble(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel stream consisting of the results of replacing each element of this stream with
     * the contents of the stream produced by applying the given mapping function. Each sub-stream is
     * opened and consumed by the thread that obtained the corresponding source element. Each mapped
     * sub-stream is closed when it is exhausted or when the returned stream is closed. The output order
     * is not guaranteed to match the input order.
     *
     * @param <R> the element type of the new stream
     * @param mapper a non-interfering, stateless function that maps each element to a stream of results;
     *        {@code null} sub-streams are treated as empty
     * @return a new parallel stream formed by concatenating all mapped sub-streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream or the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> flatMap(final Function<? super T, ? extends Stream<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMap(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ObjIteratorEx<R>> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15 (as ParallelIteratorStream.flatMap and G25's ParallelArrayLongStream.flatMap): set by any
        // failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers (closeResource()
        // marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its remaining elements until
        // one of them produced a value: with mappers returning empty streams, the rest of its slice (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<Stream<R>> returned = new Holder<>();

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ObjIteratorEx<>() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private boolean hasNext = false;
                    private Iterator<? extends R> cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (true) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final Stream<? extends R> mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-1): as ArrayStream.flatMap (round 5, S-1) and Seq.flatMap, checked
                                    // before the mapped stream is read. This stream itself would be closed by its own stage after the first
                                    // mapped round (opening it again then failed as "already terminated"); the returned stream itself would
                                    // make this worker read the buffer that only the workers fill, waiting for its own output (a hang).
                                    // Thrown as any worker failure: the sibling workers stop (stopped) and the consumer rethrows it.
                                    if (mapped != null && (mapped == ParallelArrayStream.this || mapped == returned.value())) {
                                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                                    }

                                    try {
                                        // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                        // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                        cur = mapped == null ? null : mapped.iteratorEx();
                                    } catch (final Throwable e) {
                                        cur = null;

                                        if (mapped != null) {
                                            try {
                                                mapped.close();
                                            } catch (final Throwable suppressed) {
                                                addSuppressedIfDistinct(e, suppressed);
                                            }
                                        }

                                        throw e;
                                    }

                                    if (mapped == null) {
                                        if (stopped.isTrue() || mappedStream.isClosed()) {
                                            cursor = to;
                                            cur = null;
                                            break;
                                        }
                                    } else if (!mappedStream.adopt(mapped)) {
                                        // closeResource() already ran, so nothing else will ever close this one.
                                        // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                        // throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;
                                        mapped.close();
                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public R next() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.next();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private Iterator<? extends R> cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final T next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                @SuppressWarnings("resource")
                                final Stream<? extends R> mapped = mapper.apply(next);

                                // deep review 2026-11-30 (round 8, F-1): as ArrayStream.flatMap (round 5, S-1) and Seq.flatMap, checked
                                // before the mapped stream is read. This stream itself would be closed by its own stage after the first
                                // mapped round (opening it again then failed as "already terminated"); the returned stream itself would
                                // make this worker read the buffer that only the workers fill, waiting for its own output (a hang). Thrown
                                // as any worker failure: the sibling workers stop (stopped) and the consumer rethrows it.
                                if (mapped != null && (mapped == ParallelArrayStream.this || mapped == returned.value())) {
                                    throw new IllegalStateException("Cannot flatMap a stream into itself");
                                }

                                try {
                                    // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                    // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                    cur = mapped == null ? null : mapped.iteratorEx();
                                } catch (final Throwable e) {
                                    cur = null;

                                    if (mapped != null) {
                                        try {
                                            mapped.close();
                                        } catch (final Throwable suppressed) {
                                            addSuppressedIfDistinct(e, suppressed);
                                        }
                                    }

                                    throw e;
                                }

                                if (mapped == null) {
                                    if (stopped.isTrue() || mappedStream.isClosed()) {
                                        exhausted = true;
                                        cur = null;
                                        break;
                                    }
                                } else if (!mappedStream.adopt(mapped)) {
                                    // closeResource() already ran, so nothing else will ever close this one.
                                    // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                    // throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;
                                    mapped.close();
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public R next() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.next();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        }

        // Review 2026-11-26 (B4): close the worker iterators (which stops them mapping) BEFORE the upstream close handlers
        // run; the workers used to keep calling the mapper during the whole upstream teardown.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final Stream<R> result = new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel stream consisting of the results of replacing each element of this stream with
     * the contents of the collection produced by applying the given mapping function. The mapping is
     * performed concurrently; the output order is not guaranteed to match the input order.
     *
     * @param <R> the element type of the new stream
     * @param mapper a non-interfering, stateless function that maps each element to a collection of results;
     *        {@code null} or empty collections are treated as empty
     * @return a new parallel stream formed by concatenating all mapped collections
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> flatmap(final Function<? super T, ? extends Collection<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatmap(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ObjIteratorEx<R>> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15: stop flag, as in filter: set by a failing mapper or mapped iterator and by close(); a
        // worker otherwise kept mapping the rest of its elements while they mapped to empty collections.
        final MutableBoolean stopped = MutableBoolean.of(false);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ObjIteratorEx<>() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private boolean hasNext = false;
                    private Iterator<? extends R> cur = null;

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (true) {
                                if (cur != null && cur.hasNext()) {
                                    hasNext = true;
                                    return true;
                                }

                                // An exhausted iterator can retain the entire mapped collection.
                                cur = null;

                                if (cursor >= to || stopped.isTrue()) {
                                    return false;
                                }

                                final Collection<? extends R> c = mapper.apply(elements[cursor++]);
                                cur = N.isEmpty(c) ? null : c.iterator();
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            stopped.setTrue();
                            throw e;
                        }
                    }

                    @Override
                    public R next() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.next();
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private Iterator<? extends R> cur = null;

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted) {
                                if (cur != null && cur.hasNext()) {
                                    hasNext = true;
                                    return true;
                                }

                                // An exhausted iterator can retain the entire mapped collection.
                                cur = null;

                                if (stopped.isTrue()) {
                                    exhausted = true;
                                    break;
                                }

                                final T next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    break;
                                }

                                final Collection<? extends R> c = mapper.apply(next);
                                cur = N.isEmpty(c) ? null : c.iterator();
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public R next() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.next();
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        }

        // stopped::setTrue runs first on close, so the workers stop before the upstream handlers run.
        return newStream(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));
    }

    /**
     * Returns a parallel stream consisting of the results of replacing each element of this stream with
     * the contents of the array produced by applying the given mapping function. This is a convenience
     * method equivalent to calling {@link #flatmap(Function)} after wrapping arrays as lists.
     *
     * @param <R> the element type of the new stream
     * @param mapper a non-interfering, stateless function that maps each element to an array of results;
     *        {@code null} arrays are treated as empty
     * @return a new parallel stream formed by concatenating all mapped arrays
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public <R> Stream<R> flatMapArray(final Function<? super T, R[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapArray(mapper);
        }

        // The workers of flatmap(t -> Array.asList(mapper.apply(t))), except that each mapped array is indexed directly
        // (as ArrayStream.flatMapArray does): the List and Iterator wrapped around every mapped array were the only
        // per-source-element allocations. An exhausted array is dropped, as flatmap drops its exhausted iterator.
        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ObjIteratorEx<R>> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15: stop flag, as in flatmap: set by a failing mapper and by close().
        final MutableBoolean stopped = MutableBoolean.of(false);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ObjIteratorEx<>() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private R[] cur = null;
                    private int len = 0;
                    private int idx = 0;

                    @Override
                    public boolean hasNext() {
                        try {
                            while (idx >= len && cursor < to && stopped.isFalse()) {
                                cur = null;
                                cur = mapper.apply(elements[cursor++]);
                                len = N.len(cur);
                                idx = 0;
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            stopped.setTrue();
                            throw e;
                        }

                        if (idx < len) {
                            return true;
                        }

                        cur = null;
                        return false;
                    }

                    @Override
                    public R next() throws NoSuchElementException {
                        if (idx >= len && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final R ret = cur[idx++];

                        if (idx >= len) {
                            cur = null;
                        }

                        return ret;
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {
                    private boolean exhausted = false;
                    private R[] cur = null;
                    private int len = 0;
                    private int idx = 0;

                    @Override
                    public boolean hasNext() {
                        try {
                            while (idx >= len && !exhausted) {
                                cur = null;

                                if (stopped.isTrue()) {
                                    exhausted = true;
                                    break;
                                }

                                final T next;

                                final long nextIdx = cursor.getAndIncrement();

                                if (nextIdx < toIndex) {
                                    next = elements[(int) nextIdx];
                                } else {
                                    exhausted = true;
                                    break;
                                }

                                cur = mapper.apply(next);
                                len = N.len(cur);
                                idx = 0;
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            stopped.setTrue();
                            throw e;
                        }

                        if (idx < len) {
                            return true;
                        }

                        cur = null;
                        return false;
                    }

                    @Override
                    public R next() throws NoSuchElementException {
                        if (idx >= len && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final R ret = cur[idx++];

                        if (idx >= len) {
                            cur = null;
                        }

                        return ret;
                    }
                });
            }
        }

        // stopped::setTrue runs first on close, so the workers stop before the upstream handlers run.
        return newStream(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));
    }

    /**
     * Returns a parallel {@link CharStream} consisting of the results of replacing each element of this
     * stream with the contents of the {@code CharStream} produced by the mapping function. Sub-streams
     * are opened and consumed by the thread that obtained the corresponding source element. Each non-null
     * sub-stream is closed after its contents are consumed or when the resulting stream is closed.
     * Output order is not guaranteed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a {@code CharStream};
     *        {@code null} sub-streams are treated as empty
     * @return a new parallel {@code CharStream} formed by concatenating all mapped char sub-streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public CharStream flatMapToChar(final Function<? super T, ? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToChar(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<CharIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15 (as ParallelIteratorStream.flatMap and G25's ParallelArrayLongStream.flatMap): set by any
        // failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers (closeResource()
        // marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its remaining elements until
        // one of them produced a value: with mappers returning empty streams, the rest of its slice (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<CharStream> returned = new Holder<>();

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new CharIteratorEx() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private boolean hasNext = false;
                    private CharIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (true) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final CharStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is
                                    // read: the returned stream itself would make this worker read the buffer that only the workers fill,
                                    // waiting for its own output (a hang or a lost result). Thrown as any worker failure: the sibling
                                    // workers stop (stopped) and the consumer rethrows it. (The upstream itself is no CharStream, so it
                                    // cannot be returned.)
                                    if (mapped != null && mapped == returned.value()) {
                                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                                    }

                                    try {
                                        // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                        // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                        cur = mapped == null ? null : mapped.iteratorEx();
                                    } catch (final Throwable e) {
                                        cur = null;

                                        if (mapped != null) {
                                            try {
                                                mapped.close();
                                            } catch (final Throwable suppressed) {
                                                addSuppressedIfDistinct(e, suppressed);
                                            }
                                        }

                                        throw e;
                                    }

                                    if (mapped == null) {
                                        if (stopped.isTrue() || mappedStream.isClosed()) {
                                            cursor = to;
                                            cur = null;
                                            break;
                                        }
                                    } else if (!mappedStream.adopt(mapped)) {
                                        // closeResource() already ran, so nothing else will ever close this one.
                                        // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                        // throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;
                                        mapped.close();
                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public char nextChar() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextChar();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new CharIteratorEx() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private CharIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final T next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                @SuppressWarnings("resource")
                                final CharStream mapped = mapper.apply(next);

                                // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read:
                                // the returned stream itself would make this worker read the buffer that only the workers fill, waiting for
                                // its own output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop
                                // (stopped) and the consumer rethrows it. (The upstream itself is no CharStream, so it cannot be returned.)
                                if (mapped != null && mapped == returned.value()) {
                                    throw new IllegalStateException("Cannot flatMap a stream into itself");
                                }

                                try {
                                    // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                    // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                    cur = mapped == null ? null : mapped.iteratorEx();
                                } catch (final Throwable e) {
                                    cur = null;

                                    if (mapped != null) {
                                        try {
                                            mapped.close();
                                        } catch (final Throwable suppressed) {
                                            addSuppressedIfDistinct(e, suppressed);
                                        }
                                    }

                                    throw e;
                                }

                                if (mapped == null) {
                                    if (stopped.isTrue() || mappedStream.isClosed()) {
                                        exhausted = true;
                                        cur = null;
                                        break;
                                    }
                                } else if (!mappedStream.adopt(mapped)) {
                                    // closeResource() already ran, so nothing else will ever close this one.
                                    // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                    // throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;
                                    mapped.close();
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public char nextChar() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextChar();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        }

        // Review 2026-11-26 (B4): close the worker iterators (which stops them mapping) BEFORE the upstream close handlers
        // run; the workers used to keep calling the mapper during the whole upstream teardown.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final CharStream result = new ParallelIteratorCharStream(ParallelPrimitiveBuffer.concatChar(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link ByteStream} consisting of the results of replacing each element of this
     * stream with the contents of the {@code ByteStream} produced by the mapping function. Sub-streams
     * are opened and consumed by the thread that obtained the corresponding source element. Each non-null
     * sub-stream is closed after its contents are consumed or when the resulting stream is closed.
     * Output order is not guaranteed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a {@code ByteStream};
     *        {@code null} sub-streams are treated as empty
     * @return a new parallel {@code ByteStream} formed by concatenating all mapped byte sub-streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public ByteStream flatMapToByte(final Function<? super T, ? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToByte(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ByteIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15 (as ParallelIteratorStream.flatMap and G25's ParallelArrayLongStream.flatMap): set by any
        // failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers (closeResource()
        // marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its remaining elements until
        // one of them produced a value: with mappers returning empty streams, the rest of its slice (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<ByteStream> returned = new Holder<>();

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ByteIteratorEx() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private boolean hasNext = false;
                    private ByteIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (true) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final ByteStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is
                                    // read: the returned stream itself would make this worker read the buffer that only the workers fill,
                                    // waiting for its own output (a hang or a lost result). Thrown as any worker failure: the sibling
                                    // workers stop (stopped) and the consumer rethrows it. (The upstream itself is no ByteStream, so it
                                    // cannot be returned.)
                                    if (mapped != null && mapped == returned.value()) {
                                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                                    }

                                    try {
                                        // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                        // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                        cur = mapped == null ? null : mapped.iteratorEx();
                                    } catch (final Throwable e) {
                                        cur = null;

                                        if (mapped != null) {
                                            try {
                                                mapped.close();
                                            } catch (final Throwable suppressed) {
                                                addSuppressedIfDistinct(e, suppressed);
                                            }
                                        }

                                        throw e;
                                    }

                                    if (mapped == null) {
                                        if (stopped.isTrue() || mappedStream.isClosed()) {
                                            cursor = to;
                                            cur = null;
                                            break;
                                        }
                                    } else if (!mappedStream.adopt(mapped)) {
                                        // closeResource() already ran, so nothing else will ever close this one.
                                        // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                        // throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;
                                        mapped.close();
                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public byte nextByte() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextByte();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ByteIteratorEx() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private ByteIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final T next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                @SuppressWarnings("resource")
                                final ByteStream mapped = mapper.apply(next);

                                // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read:
                                // the returned stream itself would make this worker read the buffer that only the workers fill, waiting for
                                // its own output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop
                                // (stopped) and the consumer rethrows it. (The upstream itself is no ByteStream, so it cannot be returned.)
                                if (mapped != null && mapped == returned.value()) {
                                    throw new IllegalStateException("Cannot flatMap a stream into itself");
                                }

                                try {
                                    // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                    // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                    cur = mapped == null ? null : mapped.iteratorEx();
                                } catch (final Throwable e) {
                                    cur = null;

                                    if (mapped != null) {
                                        try {
                                            mapped.close();
                                        } catch (final Throwable suppressed) {
                                            addSuppressedIfDistinct(e, suppressed);
                                        }
                                    }

                                    throw e;
                                }

                                if (mapped == null) {
                                    if (stopped.isTrue() || mappedStream.isClosed()) {
                                        exhausted = true;
                                        cur = null;
                                        break;
                                    }
                                } else if (!mappedStream.adopt(mapped)) {
                                    // closeResource() already ran, so nothing else will ever close this one.
                                    // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                    // throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;
                                    mapped.close();
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public byte nextByte() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextByte();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        }

        // Review 2026-11-26 (B4): close the worker iterators (which stops them mapping) BEFORE the upstream close handlers
        // run; the workers used to keep calling the mapper during the whole upstream teardown.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final ByteStream result = new ParallelIteratorByteStream(ParallelPrimitiveBuffer.concatByte(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link ShortStream} consisting of the results of replacing each element of this
     * stream with the contents of the {@code ShortStream} produced by the mapping function. Sub-streams
     * are opened and consumed by the thread that obtained the corresponding source element. Each non-null
     * sub-stream is closed after its contents are consumed or when the resulting stream is closed.
     * Output order is not guaranteed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a {@code ShortStream};
     *        {@code null} sub-streams are treated as empty
     * @return a new parallel {@code ShortStream} formed by concatenating all mapped short sub-streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public ShortStream flatMapToShort(final Function<? super T, ? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToShort(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ShortIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15 (as ParallelIteratorStream.flatMap and G25's ParallelArrayLongStream.flatMap): set by any
        // failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers (closeResource()
        // marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its remaining elements until
        // one of them produced a value: with mappers returning empty streams, the rest of its slice (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<ShortStream> returned = new Holder<>();

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ShortIteratorEx() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private boolean hasNext = false;
                    private ShortIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (true) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final ShortStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is
                                    // read: the returned stream itself would make this worker read the buffer that only the workers fill,
                                    // waiting for its own output (a hang or a lost result). Thrown as any worker failure: the sibling
                                    // workers stop (stopped) and the consumer rethrows it. (The upstream itself is no ShortStream, so it
                                    // cannot be returned.)
                                    if (mapped != null && mapped == returned.value()) {
                                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                                    }

                                    try {
                                        // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                        // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                        cur = mapped == null ? null : mapped.iteratorEx();
                                    } catch (final Throwable e) {
                                        cur = null;

                                        if (mapped != null) {
                                            try {
                                                mapped.close();
                                            } catch (final Throwable suppressed) {
                                                addSuppressedIfDistinct(e, suppressed);
                                            }
                                        }

                                        throw e;
                                    }

                                    if (mapped == null) {
                                        if (stopped.isTrue() || mappedStream.isClosed()) {
                                            cursor = to;
                                            cur = null;
                                            break;
                                        }
                                    } else if (!mappedStream.adopt(mapped)) {
                                        // closeResource() already ran, so nothing else will ever close this one.
                                        // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                        // throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;
                                        mapped.close();
                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public short nextShort() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextShort();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ShortIteratorEx() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private ShortIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final T next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                @SuppressWarnings("resource")
                                final ShortStream mapped = mapper.apply(next);

                                // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read:
                                // the returned stream itself would make this worker read the buffer that only the workers fill, waiting for
                                // its own output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop
                                // (stopped) and the consumer rethrows it. (The upstream itself is no ShortStream, so it cannot be
                                // returned.)
                                if (mapped != null && mapped == returned.value()) {
                                    throw new IllegalStateException("Cannot flatMap a stream into itself");
                                }

                                try {
                                    // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                    // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                    cur = mapped == null ? null : mapped.iteratorEx();
                                } catch (final Throwable e) {
                                    cur = null;

                                    if (mapped != null) {
                                        try {
                                            mapped.close();
                                        } catch (final Throwable suppressed) {
                                            addSuppressedIfDistinct(e, suppressed);
                                        }
                                    }

                                    throw e;
                                }

                                if (mapped == null) {
                                    if (stopped.isTrue() || mappedStream.isClosed()) {
                                        exhausted = true;
                                        cur = null;
                                        break;
                                    }
                                } else if (!mappedStream.adopt(mapped)) {
                                    // closeResource() already ran, so nothing else will ever close this one.
                                    // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                    // throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;
                                    mapped.close();
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public short nextShort() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextShort();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        }

        // Review 2026-11-26 (B4): close the worker iterators (which stops them mapping) BEFORE the upstream close handlers
        // run; the workers used to keep calling the mapper during the whole upstream teardown.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final ShortStream result = new ParallelIteratorShortStream(ParallelPrimitiveBuffer.concatShort(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link IntStream} consisting of the results of replacing each element of this
     * stream with the contents of the {@code IntStream} produced by the mapping function. Sub-streams
     * are opened and consumed by the thread that obtained the corresponding source element. Each non-null
     * sub-stream is closed after its contents are consumed or when the resulting stream is closed.
     * Output order is not guaranteed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to an {@code IntStream};
     *        {@code null} sub-streams are treated as empty
     * @return a new parallel {@code IntStream} formed by concatenating all mapped int sub-streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public IntStream flatMapToInt(final Function<? super T, ? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToInt(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<IntIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15 (as ParallelIteratorStream.flatMap and G25's ParallelArrayLongStream.flatMap): set by any
        // failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers (closeResource()
        // marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its remaining elements until
        // one of them produced a value: with mappers returning empty streams, the rest of its slice (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<IntStream> returned = new Holder<>();

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new IntIteratorEx() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private boolean hasNext = false;
                    private IntIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (true) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final IntStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is
                                    // read: the returned stream itself would make this worker read the buffer that only the workers fill,
                                    // waiting for its own output (a hang or a lost result). Thrown as any worker failure: the sibling
                                    // workers stop (stopped) and the consumer rethrows it. (The upstream itself is no IntStream, so it
                                    // cannot be returned.)
                                    if (mapped != null && mapped == returned.value()) {
                                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                                    }

                                    try {
                                        // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                        // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                        cur = mapped == null ? null : mapped.iteratorEx();
                                    } catch (final Throwable e) {
                                        cur = null;

                                        if (mapped != null) {
                                            try {
                                                mapped.close();
                                            } catch (final Throwable suppressed) {
                                                addSuppressedIfDistinct(e, suppressed);
                                            }
                                        }

                                        throw e;
                                    }

                                    if (mapped == null) {
                                        if (stopped.isTrue() || mappedStream.isClosed()) {
                                            cursor = to;
                                            cur = null;
                                            break;
                                        }
                                    } else if (!mappedStream.adopt(mapped)) {
                                        // closeResource() already ran, so nothing else will ever close this one.
                                        // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                        // throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;
                                        mapped.close();
                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public int nextInt() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextInt();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new IntIteratorEx() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private IntIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final T next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                @SuppressWarnings("resource")
                                final IntStream mapped = mapper.apply(next);

                                // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read:
                                // the returned stream itself would make this worker read the buffer that only the workers fill, waiting for
                                // its own output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop
                                // (stopped) and the consumer rethrows it. (The upstream itself is no IntStream, so it cannot be returned.)
                                if (mapped != null && mapped == returned.value()) {
                                    throw new IllegalStateException("Cannot flatMap a stream into itself");
                                }

                                try {
                                    // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                    // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                    cur = mapped == null ? null : mapped.iteratorEx();
                                } catch (final Throwable e) {
                                    cur = null;

                                    if (mapped != null) {
                                        try {
                                            mapped.close();
                                        } catch (final Throwable suppressed) {
                                            addSuppressedIfDistinct(e, suppressed);
                                        }
                                    }

                                    throw e;
                                }

                                if (mapped == null) {
                                    if (stopped.isTrue() || mappedStream.isClosed()) {
                                        exhausted = true;
                                        cur = null;
                                        break;
                                    }
                                } else if (!mappedStream.adopt(mapped)) {
                                    // closeResource() already ran, so nothing else will ever close this one.
                                    // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                    // throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;
                                    mapped.close();
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public int nextInt() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextInt();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        }

        // Review 2026-11-26 (B4): close the worker iterators (which stops them mapping) BEFORE the upstream close handlers
        // run; the workers used to keep calling the mapper during the whole upstream teardown.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final IntStream result = new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link LongStream} consisting of the results of replacing each element of this
     * stream with the contents of the {@code LongStream} produced by the mapping function. Sub-streams
     * are opened and consumed by the thread that obtained the corresponding source element. Each non-null
     * sub-stream is closed after its contents are consumed or when the resulting stream is closed.
     * Output order is not guaranteed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a {@code LongStream};
     *        {@code null} sub-streams are treated as empty
     * @return a new parallel {@code LongStream} formed by concatenating all mapped long sub-streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public LongStream flatMapToLong(final Function<? super T, ? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToLong(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<LongIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15 (as ParallelIteratorStream.flatMap and G25's ParallelArrayLongStream.flatMap): set by any
        // failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers (closeResource()
        // marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its remaining elements until
        // one of them produced a value: with mappers returning empty streams, the rest of its slice (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<LongStream> returned = new Holder<>();

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new LongIteratorEx() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private boolean hasNext = false;
                    private LongIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (true) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final LongStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is
                                    // read: the returned stream itself would make this worker read the buffer that only the workers fill,
                                    // waiting for its own output (a hang or a lost result). Thrown as any worker failure: the sibling
                                    // workers stop (stopped) and the consumer rethrows it. (The upstream itself is no LongStream, so it
                                    // cannot be returned.)
                                    if (mapped != null && mapped == returned.value()) {
                                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                                    }

                                    try {
                                        // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                        // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                        cur = mapped == null ? null : mapped.iteratorEx();
                                    } catch (final Throwable e) {
                                        cur = null;

                                        if (mapped != null) {
                                            try {
                                                mapped.close();
                                            } catch (final Throwable suppressed) {
                                                addSuppressedIfDistinct(e, suppressed);
                                            }
                                        }

                                        throw e;
                                    }

                                    if (mapped == null) {
                                        if (stopped.isTrue() || mappedStream.isClosed()) {
                                            cursor = to;
                                            cur = null;
                                            break;
                                        }
                                    } else if (!mappedStream.adopt(mapped)) {
                                        // closeResource() already ran, so nothing else will ever close this one.
                                        // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                        // throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;
                                        mapped.close();
                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public long nextLong() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextLong();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new LongIteratorEx() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private LongIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final T next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                @SuppressWarnings("resource")
                                final LongStream mapped = mapper.apply(next);

                                // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read:
                                // the returned stream itself would make this worker read the buffer that only the workers fill, waiting for
                                // its own output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop
                                // (stopped) and the consumer rethrows it. (The upstream itself is no LongStream, so it cannot be returned.)
                                if (mapped != null && mapped == returned.value()) {
                                    throw new IllegalStateException("Cannot flatMap a stream into itself");
                                }

                                try {
                                    // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                    // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                    cur = mapped == null ? null : mapped.iteratorEx();
                                } catch (final Throwable e) {
                                    cur = null;

                                    if (mapped != null) {
                                        try {
                                            mapped.close();
                                        } catch (final Throwable suppressed) {
                                            addSuppressedIfDistinct(e, suppressed);
                                        }
                                    }

                                    throw e;
                                }

                                if (mapped == null) {
                                    if (stopped.isTrue() || mappedStream.isClosed()) {
                                        exhausted = true;
                                        cur = null;
                                        break;
                                    }
                                } else if (!mappedStream.adopt(mapped)) {
                                    // closeResource() already ran, so nothing else will ever close this one.
                                    // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                    // throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;
                                    mapped.close();
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public long nextLong() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextLong();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        }

        // Review 2026-11-26 (B4): close the worker iterators (which stops them mapping) BEFORE the upstream close handlers
        // run; the workers used to keep calling the mapper during the whole upstream teardown.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final LongStream result = new ParallelIteratorLongStream(ParallelPrimitiveBuffer.concatLong(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link FloatStream} consisting of the results of replacing each element of this
     * stream with the contents of the {@code FloatStream} produced by the mapping function. Sub-streams
     * are opened and consumed by the thread that obtained the corresponding source element. Each non-null
     * sub-stream is closed after its contents are consumed or when the resulting stream is closed.
     * Output order is not guaranteed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a {@code FloatStream};
     *        {@code null} sub-streams are treated as empty
     * @return a new parallel {@code FloatStream} formed by concatenating all mapped float sub-streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public FloatStream flatMapToFloat(final Function<? super T, ? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToFloat(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<FloatIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15 (as ParallelIteratorStream.flatMap and G25's ParallelArrayLongStream.flatMap): set by any
        // failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers (closeResource()
        // marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its remaining elements until
        // one of them produced a value: with mappers returning empty streams, the rest of its slice (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<FloatStream> returned = new Holder<>();

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new FloatIteratorEx() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private boolean hasNext = false;
                    private FloatIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (true) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final FloatStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is
                                    // read: the returned stream itself would make this worker read the buffer that only the workers fill,
                                    // waiting for its own output (a hang or a lost result). Thrown as any worker failure: the sibling
                                    // workers stop (stopped) and the consumer rethrows it. (The upstream itself is no FloatStream, so it
                                    // cannot be returned.)
                                    if (mapped != null && mapped == returned.value()) {
                                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                                    }

                                    try {
                                        // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                        // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                        cur = mapped == null ? null : mapped.iteratorEx();
                                    } catch (final Throwable e) {
                                        cur = null;

                                        if (mapped != null) {
                                            try {
                                                mapped.close();
                                            } catch (final Throwable suppressed) {
                                                addSuppressedIfDistinct(e, suppressed);
                                            }
                                        }

                                        throw e;
                                    }

                                    if (mapped == null) {
                                        if (stopped.isTrue() || mappedStream.isClosed()) {
                                            cursor = to;
                                            cur = null;
                                            break;
                                        }
                                    } else if (!mappedStream.adopt(mapped)) {
                                        // closeResource() already ran, so nothing else will ever close this one.
                                        // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                        // throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;
                                        mapped.close();
                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public float nextFloat() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextFloat();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new FloatIteratorEx() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private FloatIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final T next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                @SuppressWarnings("resource")
                                final FloatStream mapped = mapper.apply(next);

                                // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read:
                                // the returned stream itself would make this worker read the buffer that only the workers fill, waiting for
                                // its own output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop
                                // (stopped) and the consumer rethrows it. (The upstream itself is no FloatStream, so it cannot be
                                // returned.)
                                if (mapped != null && mapped == returned.value()) {
                                    throw new IllegalStateException("Cannot flatMap a stream into itself");
                                }

                                try {
                                    // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                    // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                    cur = mapped == null ? null : mapped.iteratorEx();
                                } catch (final Throwable e) {
                                    cur = null;

                                    if (mapped != null) {
                                        try {
                                            mapped.close();
                                        } catch (final Throwable suppressed) {
                                            addSuppressedIfDistinct(e, suppressed);
                                        }
                                    }

                                    throw e;
                                }

                                if (mapped == null) {
                                    if (stopped.isTrue() || mappedStream.isClosed()) {
                                        exhausted = true;
                                        cur = null;
                                        break;
                                    }
                                } else if (!mappedStream.adopt(mapped)) {
                                    // closeResource() already ran, so nothing else will ever close this one.
                                    // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                    // throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;
                                    mapped.close();
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public float nextFloat() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextFloat();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        }

        // Review 2026-11-26 (B4): close the worker iterators (which stops them mapping) BEFORE the upstream close handlers
        // run; the workers used to keep calling the mapper during the whole upstream teardown.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final FloatStream result = new ParallelIteratorFloatStream(ParallelPrimitiveBuffer.concatFloat(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link DoubleStream} consisting of the results of replacing each element of this
     * stream with the contents of the {@code DoubleStream} produced by the mapping function. Sub-streams
     * are opened and consumed by the thread that obtained the corresponding source element. Each non-null
     * sub-stream is closed after its contents are consumed or when the resulting stream is closed.
     * Output order is not guaranteed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a {@code DoubleStream};
     *        {@code null} sub-streams are treated as empty
     * @return a new parallel {@code DoubleStream} formed by concatenating all mapped double sub-streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public DoubleStream flatMapToDouble(final Function<? super T, ? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToDouble(mapper);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<DoubleIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G15 (as ParallelIteratorStream.flatMap and G25's ParallelArrayLongStream.flatMap): set by any
        // failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers (closeResource()
        // marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its remaining elements until
        // one of them produced a value: with mappers returning empty streams, the rest of its slice (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<DoubleStream> returned = new Holder<>();

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new DoubleIteratorEx() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private boolean hasNext = false;
                    private DoubleIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (true) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final DoubleStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is
                                    // read: the returned stream itself would make this worker read the buffer that only the workers fill,
                                    // waiting for its own output (a hang or a lost result). Thrown as any worker failure: the sibling
                                    // workers stop (stopped) and the consumer rethrows it. (The upstream itself is no DoubleStream, so it
                                    // cannot be returned.)
                                    if (mapped != null && mapped == returned.value()) {
                                        throw new IllegalStateException("Cannot flatMap a stream into itself");
                                    }

                                    try {
                                        // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                        // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                        cur = mapped == null ? null : mapped.iteratorEx();
                                    } catch (final Throwable e) {
                                        cur = null;

                                        if (mapped != null) {
                                            try {
                                                mapped.close();
                                            } catch (final Throwable suppressed) {
                                                addSuppressedIfDistinct(e, suppressed);
                                            }
                                        }

                                        throw e;
                                    }

                                    if (mapped == null) {
                                        if (stopped.isTrue() || mappedStream.isClosed()) {
                                            cursor = to;
                                            cur = null;
                                            break;
                                        }
                                    } else if (!mappedStream.adopt(mapped)) {
                                        // closeResource() already ran, so nothing else will ever close this one.
                                        // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                        // throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;
                                        mapped.close();
                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public double nextDouble() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextDouble();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new DoubleIteratorEx() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private DoubleIterator cur = null;
                    private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted) {
                                if (cur != null) {
                                    final boolean more;

                                    try {
                                        more = cur.hasNext();
                                    } catch (final Throwable e) {
                                        stopped.setTrue();
                                        closeMappedStreamOnFailure(e);
                                        throw e;
                                    }

                                    if (more) {
                                        hasNext = true;
                                        return true;
                                    }
                                }

                                closeMappedStream();

                                // review 2026-11-26 nit I4b (as the primitive parallel streams): stop calling the mapper once this stream is
                                // closed or a sibling worker failed (stopped); otherwise the worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final T next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                @SuppressWarnings("resource")
                                final DoubleStream mapped = mapper.apply(next);

                                // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read:
                                // the returned stream itself would make this worker read the buffer that only the workers fill, waiting for
                                // its own output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop
                                // (stopped) and the consumer rethrows it. (The upstream itself is no DoubleStream, so it cannot be
                                // returned.)
                                if (mapped != null && mapped == returned.value()) {
                                    throw new IllegalStateException("Cannot flatMap a stream into itself");
                                }

                                try {
                                    // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                                    // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                                    cur = mapped == null ? null : mapped.iteratorEx();
                                } catch (final Throwable e) {
                                    cur = null;

                                    if (mapped != null) {
                                        try {
                                            mapped.close();
                                        } catch (final Throwable suppressed) {
                                            addSuppressedIfDistinct(e, suppressed);
                                        }
                                    }

                                    throw e;
                                }

                                if (mapped == null) {
                                    if (stopped.isTrue() || mappedStream.isClosed()) {
                                        exhausted = true;
                                        cur = null;
                                        break;
                                    }
                                } else if (!mappedStream.adopt(mapped)) {
                                    // closeResource() already ran, so nothing else will ever close this one.
                                    // review 2026-11-26 nit I4b: clear worker state before close(), as the primitive parallel streams do, so a
                                    // throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;
                                    mapped.close();
                                    break;
                                }
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            // Any failure of this worker stops its siblings (the buffer reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public double nextDouble() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.nextDouble();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            closeMappedStreamOnFailure(e);
                            throw e;
                        }
                    }

                    @Override
                    public void closeResource() {
                        stopped.setTrue();
                        closeMappedStream(true);
                    }

                    private void closeMappedStream() {
                        if (cur != null) {
                            closeMappedStream(false);
                        } else {
                            hasNext = false;
                        }
                    }

                    // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                    // stream is closed; a failure of that close is attached to the iteration failure.
                    private void closeMappedStreamOnFailure(final Throwable e) {
                        hasNext = false;

                        try {
                            closeMappedStream();
                        } catch (final Throwable ce) {
                            addSuppressedIfDistinct(e, ce);
                        }
                    }

                    private void closeMappedStream(final boolean noMoreAdoptions) {
                        if (!noMoreAdoptions) {
                            // Only the owning worker thread may mutate non-volatile cur/hasNext; closeResource()
                            // calls closeMappedStream(true) from the closing thread concurrently with the worker.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        }

        // Review 2026-11-26 (B4): close the worker iterators (which stops them mapping) BEFORE the upstream close handlers
        // run; the workers used to keep calling the mapper during the whole upstream teardown.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final DoubleStream result = new ParallelIteratorDoubleStream(ParallelPrimitiveBuffer.concatDouble(iters, cancelUncompletedThreads, asyncExecutor),
                false, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel stream consisting of the elements of this stream, additionally performing the
     * provided action on each element. This is a lazy intermediate operation. On the parallel path the worker
     * threads apply the action, concurrently, when they take an element, ahead of the consumer by up to the bounded
     * buffer: a short-circuiting downstream operation such as {@code limit(1)} does not restrict the action to the
     * elements it consumes. On the sequential path (a single thread, or at most one element) the action is applied
     * only to the elements that are pulled.
     *
     * @param action a non-interfering action to perform on each element
     * @return a new parallel stream that invokes the action on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public Stream<T> onEach(final Consumer<? super T> action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.onEach(action);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<Iterator<T>> iters = new ArrayList<>(threadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ObjIteratorEx<>() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @Override
                    public boolean hasNext() {
                        return stopped.isFalse() && cursor < to;
                    }

                    @Override
                    public T next() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        // Consume first, then run the action (as ArrayStream.onEach and the primitive streams do): the action
                        // receives exactly the element returned, and a failed action does not leave the cursor on it.
                        final T next = elements[cursor++];

                        try {
                            action.accept(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        return next;
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {

                    private Object next = NONE;

                    @Override
                    public boolean hasNext() {
                        if (next == NONE && stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                            }
                        }

                        return stopped.isFalse() && next != NONE;
                    }

                    @Override
                    public T next() throws NoSuchElementException {
                        if (next == NONE && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        // Consume first, then run the action, as the ARRAY branch above does.
                        final T result = (T) next;
                        next = NONE;

                        try {
                            action.accept(result);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        return result;
                    }

                });
            }
        }

        return newStream(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));
    }

    /**
     * Performs the given action on each element of this stream in parallel, then runs the completion
     * callback after all elements have been processed successfully. The {@code action} is invoked
     * concurrently by multiple threads. The {@code onComplete} callback is invoked exactly once on
     * the calling thread after all workers finish successfully; it is not invoked if an action fails.
     * Element processing order is not guaranteed.
     *
     * @param <E> the type of exception that the action may throw
     * @param <E2> the type of exception that the completion callback may throw
     * @param action a non-interfering action to perform on each element
     * @param onComplete a callback to run after all elements have been processed successfully
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} or {@code onComplete} is {@code null}.
     * @throws E if the action throws an exception
     * @throws E2 if the completion callback throws an exception
     */
    @Override
    public <E extends Exception, E2 extends Exception> void forEach(final Throwables.Consumer<? super T, E> action, final Throwables.Runnable<E2> onComplete)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(action, cs.action);
        checkArgNotNull(onComplete, cs.onComplete);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            super.forEach(action, onComplete);
            return;
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            action.accept(elements[cursor++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            // deep review 2026-11-30 (round 2, chunked claims): a worker claims a run of `chunk` consecutive indices per step
            // (see iteratorSplitChunkSize) instead of one index, which cost one contended update per element.
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            action.accept(elements[cur++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        Throwable failure = null;

        try {
            complete(futureList, eHolder, (E) null);
            onComplete.run();
        } catch (final Throwable e) { // NOSONAR
            failure = e;
        }

        try {
            shutdownTempExecutor(asyncExecutorToUse, asyncExecutor);
        } catch (final Throwable e) { // NOSONAR
            if (failure == null) {
                failure = e;
            } else if (failure != e) {
                failure.addSuppressed(e);
            }
        }

        try {
            close();
        } catch (final Throwable e) { // NOSONAR
            if (failure == null) {
                failure = e;
            } else if (failure != e) {
                failure.addSuppressed(e);
            }
        }

        if (failure != null) {
            throwException(Holder.of(failure), (E) null);
        }
    }

    /**
     * Performs the given action on the elements of this stream in parallel until {@code flagToBreak} is set to
     * {@code true}. If the flag is already {@code true}, no element is processed and the stream is closed. The
     * workers check the flag before each element, so once the flag is set every worker finishes at most the action
     * it is already running. Element processing order is not guaranteed.
     *
     * <p>A stream with at most one element, or with a single thread, is processed on the calling thread, exactly as
     * the sequential stream does.
     *
     * @param <E> the type of exception that the action may throw
     * @param flagToBreak the flag that stops the iteration once it is set to {@code true}
     * @param action a non-interfering action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code flagToBreak} or {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    @Override
    public <E extends Exception> void forEachUntil(final MutableBoolean flagToBreak, final Throwables.Consumer<? super T, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(flagToBreak, cs.flagToBreak);
        checkArgNotNull(action, cs.action);

        if (flagToBreak.isTrue()) {
            close();
            return;
        }

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            // deep review 2026-11-30 G16: through the sequential view, not super.forEachUntil: the inherited method sees a
            // parallel stream and runs psp(takeWhile).forEach, which for an empty or single-element range started
            // maxThreadNum workers (16 tasks on parallel(16)) and ran the action on a worker thread, unlike every other
            // operation of this class. Terminating the view closes this stream.
            sequential().forEachUntil(flagToBreak, action);
            return;
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && flagToBreak.isFalse() && eHolder.value() == null) {
                            action.accept(elements[cursor++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    try {
                        while (flagToBreak.isFalse() && eHolder.value() == null) {
                            final long idx = cursor.getAndIncrement();

                            if (idx >= toIndex) {
                                break;
                            }

                            if (flagToBreak.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            action.accept(elements[(int) idx]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs a flat-then-join action on elements of this stream in parallel. For each element {@code t},
     * {@code flatMapper} produces an iterable of values {@code U}, and for each pair {@code (t, u)}
     * the {@code action} is invoked. Processing is concurrent; invocation order of the action is
     * not guaranteed.
     *
     * @param <U> the type of values produced by the flat mapper
     * @param <E> the type of exception that {@code flatMapper} may throw
     * @param <E2> the type of exception that the {@code action} may throw
     * @param flatMapper a non-interfering function that maps each element to an iterable of values;
     *        {@code null} iterables are skipped
     * @param action a non-interfering bi-consumer accepting each element and the corresponding flat value
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code flatMapper} or {@code action} is {@code null}.
     * @throws E if {@code flatMapper} throws an exception
     * @throws E2 if {@code action} throws an exception
     */
    @Override
    public <U, E extends Exception, E2 extends Exception> void forEach(final Throwables.Function<? super T, ? extends Iterable<? extends U>, E> flatMapper,
            final Throwables.BiConsumer<? super T, ? super U, E2> action) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(flatMapper, cs.flatMapper);
        checkArgNotNull(action, cs.action);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            super.forEach(flatMapper, action);
            return;
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        // Nested user iterables must observe peer failures too, so accepted workers can finish before source cleanup.
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    Iterable<? extends U> c = null;

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            c = flatMapper.apply(elements[cursor]);

                            if (c != null) {
                                for (final Iterator<? extends U> iter = c.iterator(); eHolder.value() == null && iter.hasNext();) {
                                    final U u = iter.next();
                                    action.accept(elements[cursor], u);
                                }
                            }

                            cursor++;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    Iterable<? extends U> c = null;
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            final T next = elements[cur++];

                            c = flatMapper.apply(next);

                            if (c != null) {
                                for (final Iterator<? extends U> iter = c.iterator(); eHolder.value() == null && iter.hasNext();) {
                                    final U u = iter.next();
                                    action.accept(next, u);
                                }
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs a two-level flat-then-join iteration in parallel. For each element {@code t}, applies
     * {@code flatMapper} to get an iterable of {@code T2} values; for each {@code T2} value, applies
     * {@code flatMapper2} to get an iterable of {@code T3} values; then invokes {@code action} for
     * each {@code (t, t2, t3)} triple. When using {@link SplitStrategy#ARRAY}, threads operate on
     * pre-assigned array slices; with {@link SplitStrategy#ITERATOR}, a shared cursor is used. If either
     * flat mapper returns {@code null}, no triples are produced at that level.
     *
     * @param <T2> the type of secondary values produced by the first flat mapper
     * @param <T3> the type of tertiary values produced by the second flat mapper
     * @param <E> the type of exception that {@code flatMapper} may throw
     * @param <E2> the type of exception that {@code flatMapper2} may throw
     * @param <E3> the type of exception that {@code action} may throw
     * @param flatMapper a function mapping each element to an iterable of {@code T2} values; may
     *        return {@code null}
     * @param flatMapper2 a function mapping each {@code T2} value to an iterable of {@code T3}
     *        values; may return {@code null}
     * @param action a tri-consumer invoked for each {@code (t, t2, t3)} triple
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code flatMapper}, {@code flatMapper2}, or {@code action} is
     *         {@code null}.
     * @throws E if {@code flatMapper} throws an exception
     * @throws E2 if {@code flatMapper2} throws an exception
     * @throws E3 if {@code action} throws an exception
     */
    @Override
    public <T2, T3, E extends Exception, E2 extends Exception, E3 extends Exception> void forEach(
            final Throwables.Function<? super T, ? extends Iterable<T2>, E> flatMapper,
            final Throwables.Function<? super T2, ? extends Iterable<T3>, E2> flatMapper2,
            final Throwables.TriConsumer<? super T, ? super T2, ? super T3, E3> action) throws IllegalStateException, IllegalArgumentException, E, E2, E3 {
        assertNotClosed();

        checkArgNotNull(flatMapper, cs.flatMapper);
        checkArgNotNull(flatMapper2, cs.flatMapper2);
        checkArgNotNull(action, cs.action);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            super.forEach(flatMapper, flatMapper2, action);
            return;
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        // Nested user iterables must observe peer failures too, so accepted workers can finish before source cleanup.
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    Iterable<T2> c2 = null;
                    Iterable<T3> c3 = null;

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            c2 = flatMapper.apply(elements[cursor]);

                            if (c2 != null) {
                                for (final Iterator<T2> iter2 = c2.iterator(); eHolder.value() == null && iter2.hasNext();) {
                                    final T2 t2 = iter2.next();
                                    c3 = flatMapper2.apply(t2);

                                    if (c3 != null) {
                                        for (final Iterator<T3> iter3 = c3.iterator(); eHolder.value() == null && iter3.hasNext();) {
                                            final T3 t3 = iter3.next();
                                            action.accept(elements[cursor], t2, t3);
                                        }
                                    }
                                }
                            }

                            cursor++;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    Iterable<T2> c2 = null;
                    Iterable<T3> c3 = null;
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            final T next = elements[cur++];

                            c2 = flatMapper.apply(next);

                            if (c2 != null) {
                                for (final Iterator<T2> iter2 = c2.iterator(); eHolder.value() == null && iter2.hasNext();) {
                                    final T2 t2 = iter2.next();
                                    c3 = flatMapper2.apply(t2);

                                    if (c3 != null) {
                                        for (final Iterator<T3> iter3 = c3.iterator(); eHolder.value() == null && iter3.hasNext();) {
                                            final T3 t3 = iter3.next();
                                            action.accept(next, t2, t3);
                                        }
                                    }
                                }
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs the given action for each overlapping or sliding pair of consecutive elements, in
     * parallel. The window size is 2 and the window advances by {@code increment} positions between
     * invocations. The threads take the windows from a shared lock-free counter, so the action is
     * invoked in no particular order. Missing positions are passed as {@code null}; a partial pair is
     * emitted only when it is the initial window or introduces a source element not present in the
     * preceding window.
     *
     * @param <E> the type of exception that {@code action} may throw
     * @param increment the number of positions to advance the window between consecutive pairs; must
     *        be positive
     * @param action a non-interfering bi-consumer invoked for each pair
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code increment} is not positive, or if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    @Override
    public <E extends Exception> void forEachPair(final int increment, final Throwables.BiConsumer<? super T, ? super T, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(action, cs.action);

        final int windowSize = 2;
        final long windowCount = countSlidingWindows(toIndex - fromIndex, windowSize, increment);

        if (maxThreadNum <= 1 || windowCount <= 1) {
            super.forEachPair(increment, action);
            return;
        }

        final int threadNum = (int) N.min(maxThreadNum, windowCount);
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(threadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        // deep review 2026-11-27 G15: window k starts at fromIndex + k * increment (k < windowCount), so a worker claims the
        // window number lock-free instead of stepping a cursor under a monitor. long: idle workers keep incrementing.
        final AtomicLong windowIndex = new AtomicLong();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, threadNum);

        for (int i = 0; i < threadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                try {
                    while (eHolder.value() == null) {
                        final long k = windowIndex.getAndIncrement();

                        if (k >= windowCount) {
                            break;
                        }

                        final int cursor = (int) (fromIndex + k * increment);

                        action.accept(elements[cursor], cursor < toIndex - 1 ? elements[cursor + 1] : null);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            });
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs the given action for each overlapping or sliding triple of consecutive elements, in
     * parallel. The window size is 3 and the window advances by {@code increment} positions between
     * invocations. The threads take the windows from a shared lock-free counter, so the action is
     * invoked in no particular order. Missing positions are passed as {@code null}; a partial triple
     * is emitted only when it is the initial window or introduces a source element not present in the
     * preceding window.
     *
     * @param <E> the type of exception that {@code action} may throw
     * @param increment the number of positions to advance the window between consecutive triples;
     *        must be positive
     * @param action a non-interfering tri-consumer invoked for each triple
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code increment} is not positive, or if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    @Override
    public <E extends Exception> void forEachTriple(final int increment, final Throwables.TriConsumer<? super T, ? super T, ? super T, E> action)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(action, cs.action);

        final int windowSize = 3;
        final long windowCount = countSlidingWindows(toIndex - fromIndex, windowSize, increment);

        if (maxThreadNum <= 1 || windowCount <= 1) {
            super.forEachTriple(increment, action);
            return;
        }

        final int threadNum = (int) N.min(maxThreadNum, windowCount);
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(threadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        // deep review 2026-11-27 G15: lock-free window claiming, as in forEachPair.
        final AtomicLong windowIndex = new AtomicLong();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, threadNum);

        for (int i = 0; i < threadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                try {
                    while (eHolder.value() == null) {
                        final long k = windowIndex.getAndIncrement();

                        if (k >= windowCount) {
                            break;
                        }

                        final int cursor = (int) (fromIndex + k * increment);

                        action.accept(elements[cursor], cursor < toIndex - 1 ? elements[cursor + 1] : null, cursor < toIndex - 2 ? elements[cursor + 2] : null);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            });
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Accumulates the elements of this stream into a map in parallel. Each element is mapped to a
     * key/value pair. When using {@link SplitStrategy#ARRAY}, each thread builds a partial map over its
     * slice; with {@link SplitStrategy#ITERATOR}, a shared lock-free cursor is used. All per-thread
     * partial maps are then merged using {@code mergeFunction} to resolve key collisions.
     *
     * <p>With {@link SplitStrategy#ITERATOR} (the default), threads take the elements in small runs of consecutive
     * indices from a shared cursor, so colliding values reach {@code mergeFunction} in no particular order. The merge function must
     * then be commutative as well as associative; for example {@code (a, b) -> a} does not reliably keep the
     * value of the first element in encounter order. With {@link SplitStrategy#ARRAY} each thread covers one
     * contiguous slice and the partial maps are merged in slice order, so an associative merge function sees
     * the values of a key in encounter order.
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @param <M> the type of the resulting map
     * @param <E> the type of exception that {@code keyMapper} may throw
     * @param <E2> the type of exception that {@code valueMapper} may throw
     * @param keyMapper a function to produce map keys from elements
     * @param valueMapper a function to produce map values from elements
     * @param mergeFunction a function to resolve collisions between values with the same key; if it returns
     *        {@code null}, the mapping for that key is removed
     * @param mapFactory a supplier providing a new empty map into which results are inserted
     * @return a map containing the accumulated key/value pairs
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered when
     *         using a throwing merger (such as {@code Fn.throwingMerger()})
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, or
     *         {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}, if {@code keyMapper} returns {@code null}
     *         and the map does not permit {@code null} keys, or if {@code valueMapper} returns {@code null} and the map
     *         does not permit {@code null} values.
     * @throws E if the key mapper throws an exception
     * @throws E2 if the value mapper throws an exception
     */
    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.toMap(keyMapper, valueMapper, mergeFunction, mapFactory);
        }

        // return collect(Collectors.toMap(keyMapper, valueMapper, mapFactory));

        //    final M res = mapFactory.get();
        //    res.putAll(collect(Collectors.toConcurrentMap(keyMapper, valueMapper, mergeFunction)));
        //    return res;

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ContinuableFuture<M>> futureList = new ArrayList<>(threadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Every worker, including one with an empty slice, contributes a container from the factory:
            // starting only the non-empty slices would change the result for a factory returning a non-empty container.

            for (int i = 0; i < threadNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    final M map = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            Collectors.merge(map, keyMapper.apply(elements[cursor]), valueMapper.apply(elements[cursor]), mergeFunction);
                            cursor++;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    final M map = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            final T next = elements[cur++];
                            Collectors.merge(map, keyMapper.apply(next), valueMapper.apply(next), mergeFunction);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        }

        return completeAndFinishResults(futureList, eHolder, partialMaps -> {
            M res = null;

            for (final M partialMap : partialMaps) {
                // review 2026-11-26 nit I4b (as the primitive parallel streams): adopt a partial map in place of an empty
                // result and skip empty partial maps instead of iterating them; the merged entries are the same.
                if (res == null || res.isEmpty()) {
                    res = partialMap;
                } else if (!partialMap.isEmpty()) {
                    for (final Map.Entry<K, V> entry : partialMap.entrySet()) {
                        Collectors.merge(res, entry.getKey(), entry.getValue(), mergeFunction);
                    }
                }
            }

            return res;
        }, this, asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Groups the elements of this stream in parallel using the given key and value mappers and a
     * downstream {@link Collector}. When using {@link SplitStrategy#ARRAY}, each thread groups its slice
     * independently; with {@link SplitStrategy#ITERATOR}, a shared lock-free cursor is used. Per-thread
     * partial grouping maps are then merged by combining per-key downstream containers using the
     * downstream collector's combiner. The downstream finisher (skipped for an IDENTITY_FINISH collector) is applied to each grouped container
     * at the end.
     *
     * <p>With {@link SplitStrategy#ITERATOR} (the default), threads take the elements in small runs of consecutive
     * indices from a shared cursor, so each downstream container receives an interleaved subset of its key's values;
     * an order-sensitive downstream result (for example {@code Collectors.toList()}) may not follow the encounter order.
     * With {@link SplitStrategy#ARRAY} each thread covers one contiguous slice and the partial results are combined in
     * slice order, so such a result follows the encounter order.
     *
     * @param <K> the type of grouping keys
     * @param <V> the type of values fed into the downstream collector
     * @param <D> the type of the downstream collector's result
     * @param <M> the type of the resulting map
     * @param <E> the type of exception that {@code keyMapper} may throw
     * @param <E2> the type of exception that {@code valueMapper} may throw
     * @param keyMapper a function to extract the grouping key from each element; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param valueMapper a function to extract the value to accumulate for each element
     * @param downstream a collector describing how per-key values are accumulated and finished
     * @param mapFactory a supplier providing a new empty map into which results are inserted
     * @return a map from keys to finished downstream results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code downstream}, or
     *         {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if the key mapper throws an exception
     * @throws E2 if the value mapper throws an exception
     */
    @Override
    public <K, V, D, M extends Map<K, D>, E extends Exception, E2 extends Exception> M groupTo(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper, final Collector<? super V, ?, D> downstream,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.groupTo(keyMapper, valueMapper, downstream, mapFactory);
        }

        // return collect(Collectors.groupingBy(keyMapper, downstream, mapFactory));

        //    final M res = mapFactory.get();
        //    res.putAll(collect(Collectors.groupingByConcurrent(keyMapper, downstream)));
        //    return res;

        final boolean isIdentityFinish;
        final Supplier<Object> downstreamSupplier;
        final BiConsumer<Object, ? super V> downstreamAccumulator;
        final BinaryOperator<Object> downstreamCombiner;
        final Function<Object, D> downstreamFinisher;

        // Accessor failures happen before workers exist, so close the source here.
        try {
            final Set<Collector.Characteristics> characteristics = downstream.characteristics();
            isIdentityFinish = N.notEmpty(characteristics) && characteristics.contains(Collector.Characteristics.IDENTITY_FINISH);
            downstreamSupplier = (Supplier<Object>) downstream.supplier();
            downstreamAccumulator = (BiConsumer<Object, ? super V>) downstream.accumulator();
            downstreamCombiner = (BinaryOperator<Object>) downstream.combiner();
            downstreamFinisher = isIdentityFinish ? null : (Function<Object, D>) downstream.finisher();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ContinuableFuture<Map<K, Object>>> futureList = new ArrayList<>(threadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Every worker, including one with an empty slice, contributes a container from the factory:
            // starting only the non-empty slices would change the result for a factory returning a non-empty container.

            for (int i = 0; i < threadNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @SuppressWarnings("rawtypes")
                    final Map<K, Object> map = (Map) N.requireNonNull(mapFactory.get(), "mapFactory returned null");
                    K key = null;
                    Object valueContainer = null;

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            // deep review 2026-11-30 (round 12, D1): a null key is an ordinary key, as in Seq.groupTo.
                            key = keyMapper.apply(elements[cursor]);

                            valueContainer = map.get(key);

                            if (valueContainer == null) {
                                valueContainer = downstreamSupplier.get();
                                map.put(key, valueContainer);
                            }

                            downstreamAccumulator.accept(valueContainer, valueMapper.apply(elements[cursor]));

                            cursor++;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    @SuppressWarnings("rawtypes")
                    final Map<K, Object> map = (Map) N.requireNonNull(mapFactory.get(), "mapFactory returned null");
                    K key = null;
                    Object valueContainer = null;
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            final T next = elements[cur++];

                            // deep review 2026-11-30 (round 12, D1): a null key is an ordinary key, as in Seq.groupTo.
                            key = keyMapper.apply(next);
                            valueContainer = map.get(key);

                            if (valueContainer == null) {
                                valueContainer = downstreamSupplier.get();
                                map.put(key, valueContainer);
                            }

                            downstreamAccumulator.accept(valueContainer, valueMapper.apply(next));
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        }

        return completeAndFinishResults(futureList, eHolder, partialMaps -> {
            Map<K, Object> intermediate = null;

            for (final Map<K, Object> partialMap : partialMaps) {
                // review 2026-11-26 nit I4b (as the primitive parallel streams): adopt a partial map in place of an empty
                // result and skip empty partial maps instead of iterating them; the merged entries are the same.
                if (intermediate == null || intermediate.isEmpty()) {
                    intermediate = partialMap;
                } else if (!partialMap.isEmpty()) {
                    K key = null;

                    for (final Map.Entry<K, Object> entry : partialMap.entrySet()) {
                        key = entry.getKey();
                        final Object partialValue = entry.getValue();
                        final Object v = intermediate.get(key);

                        // deep review 2026-11-30 (round 22): a null value is no container, as on the sequential path,
                        // which replaces a key -> null entry of the map from mapFactory by a new container when the key
                        // occurs and keeps it when it does not. Every worker fills its own map from mapFactory, where a
                        // listed key the worker did not meet still maps to null; that null was passed to the combiner
                        // (NullPointerException).
                        if (v == null) {
                            if (partialValue != null || !intermediate.containsKey(key)) {
                                intermediate.put(key, partialValue);
                            }
                        } else if (partialValue != null) {
                            intermediate.put(key, downstreamCombiner.apply(v, partialValue));
                        }
                    }
                }
            }

            if (!isIdentityFinish) {
                final BiFunction<? super K, Object, Object> function = (k, v1) -> downstreamFinisher.apply(v1);

                //noinspection DataFlowIssue
                Collectors.replaceAll(intermediate, function);
            }

            return (M) intermediate;
        }, this, asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Groups the elements of this stream in parallel using a flat key extractor and a downstream
     * {@link Collector}. For each element, {@code flatKeyExtractor} may return multiple keys; the
     * element is accumulated into the group for each key. A {@code null} or empty key collection is
     * treated as containing no keys. When using {@link SplitStrategy#ARRAY}, each
     * thread processes its pre-assigned slice; with {@link SplitStrategy#ITERATOR}, a shared cursor is
     * used. Per-thread partial maps are merged by combining per-key downstream containers. The
     * downstream finisher is applied at the end (it is skipped for an IDENTITY_FINISH collector).
     *
     * <p>With {@link SplitStrategy#ITERATOR} (the default), threads take the elements in small runs of consecutive
     * indices from a shared cursor, so each downstream container receives an interleaved subset of its key's values;
     * an order-sensitive downstream result (for example {@code Collectors.toList()}) may not follow the encounter order.
     * With {@link SplitStrategy#ARRAY} each thread covers one contiguous slice and the partial results are combined in
     * slice order, so such a result follows the encounter order.
     *
     * @param <K> the type of grouping keys
     * @param <V> the type of values fed into the downstream collector
     * @param <D> the type of the downstream collector's result
     * @param <M> the type of the resulting map
     * @param <E> the type of exception that {@code flatKeyExtractor} may throw
     * @param <E2> the type of exception that {@code valueMapper} may throw
     * @param flatKeyExtractor a function extracting a collection of keys from each element; a {@code null} key is
     *        allowed when the map created by {@code mapFactory} permits it
     * @param valueMapper a bi-function mapping a key and an element to the value to accumulate
     * @param downstream a collector describing how per-key values are accumulated and finished
     * @param mapFactory a supplier providing a new empty map into which results are inserted
     * @return a map from keys to finished downstream results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code flatKeyExtractor}, {@code valueMapper}, {@code downstream}, or
     *         {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if the flat key extractor throws an exception
     * @throws E2 if the value mapper throws an exception
     */
    @Override
    public <K, V, D, M extends Map<K, D>, E extends Exception, E2 extends Exception> M flatGroupTo(
            final Throwables.Function<? super T, ? extends Collection<? extends K>, E> flatKeyExtractor,
            final Throwables.BiFunction<? super K, ? super T, ? extends V, E2> valueMapper, final Collector<? super V, ?, D> downstream,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(flatKeyExtractor, cs.flatKeyExtractor);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatGroupTo(flatKeyExtractor, valueMapper, downstream, mapFactory);
        }

        final boolean isIdentityFinish;
        final Supplier<Object> downstreamSupplier;
        final BiConsumer<Object, ? super V> downstreamAccumulator;
        final BinaryOperator<Object> downstreamCombiner;
        final Function<Object, D> downstreamFinisher;

        // Accessor failures happen before workers exist, so close the source here.
        try {
            final Set<Collector.Characteristics> characteristics = downstream.characteristics();
            isIdentityFinish = N.notEmpty(characteristics) && characteristics.contains(Collector.Characteristics.IDENTITY_FINISH);
            downstreamSupplier = (Supplier<Object>) downstream.supplier();
            downstreamAccumulator = (BiConsumer<Object, ? super V>) downstream.accumulator();
            downstreamCombiner = (BinaryOperator<Object>) downstream.combiner();
            downstreamFinisher = isIdentityFinish ? null : (Function<Object, D>) downstream.finisher();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ContinuableFuture<Map<K, Object>>> futureList = new ArrayList<>(threadNum);
        // Nested user iterables must observe peer failures too, so accepted workers can finish before source cleanup.
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Every worker, including one with an empty slice, contributes a container from the factory:
            // starting only the non-empty slices would change the result for a factory returning a non-empty container.

            for (int i = 0; i < threadNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @SuppressWarnings("rawtypes")
                    final Map<K, Object> map = (Map) N.requireNonNull(mapFactory.get(), "mapFactory returned null");

                    Iterator<? extends K> keyIter = null;
                    K key = null;
                    Object valueContainer = null;

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            final Collection<? extends K> kc = flatKeyExtractor.apply(elements[cursor]);

                            if (N.notEmpty(kc)) {
                                keyIter = kc.iterator();

                                while (eHolder.value() == null && keyIter.hasNext()) {
                                    // deep review 2026-11-30 (round 13, F6): a null key is an ordinary key, as in groupTo
                                    // (round 12, D1).
                                    key = keyIter.next();
                                    valueContainer = map.get(key);

                                    if (valueContainer == null) {
                                        valueContainer = downstreamSupplier.get();
                                        map.put(key, valueContainer);
                                    }

                                    downstreamAccumulator.accept(valueContainer, valueMapper.apply(key, elements[cursor]));
                                }
                            }

                            cursor++;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    @SuppressWarnings("rawtypes")
                    final Map<K, Object> map = (Map) N.requireNonNull(mapFactory.get(), "mapFactory returned null");

                    Iterator<? extends K> keyIter = null;
                    K key = null;
                    Object valueContainer = null;
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            final T next = elements[cur++];

                            final Collection<? extends K> kc = flatKeyExtractor.apply(next);

                            if (N.notEmpty(kc)) {
                                keyIter = kc.iterator();

                                while (eHolder.value() == null && keyIter.hasNext()) {
                                    // deep review 2026-11-30 (round 13, F6): a null key is an ordinary key, as in groupTo
                                    // (round 12, D1).
                                    key = keyIter.next();
                                    valueContainer = map.get(key);

                                    if (valueContainer == null) {
                                        valueContainer = downstreamSupplier.get();
                                        map.put(key, valueContainer);
                                    }

                                    downstreamAccumulator.accept(valueContainer, valueMapper.apply(key, next));
                                }
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        }

        return completeAndFinishResults(futureList, eHolder, partialMaps -> {
            Map<K, Object> intermediate = null;

            for (final Map<K, Object> partialMap : partialMaps) {
                // review 2026-11-26 nit I4b (as the primitive parallel streams): adopt a partial map in place of an empty
                // result and skip empty partial maps instead of iterating them; the merged entries are the same.
                if (intermediate == null || intermediate.isEmpty()) {
                    intermediate = partialMap;
                } else if (!partialMap.isEmpty()) {
                    K key = null;

                    for (final Map.Entry<K, Object> entry : partialMap.entrySet()) {
                        key = entry.getKey();
                        final Object partialValue = entry.getValue();
                        final Object v = intermediate.get(key);

                        // deep review 2026-11-30 (round 22): a null value is no container, as on the sequential path,
                        // which replaces a key -> null entry of the map from mapFactory by a new container when the key
                        // occurs and keeps it when it does not. Every worker fills its own map from mapFactory, where a
                        // listed key the worker did not meet still maps to null; that null was passed to the combiner
                        // (NullPointerException).
                        if (v == null) {
                            if (partialValue != null || !intermediate.containsKey(key)) {
                                intermediate.put(key, partialValue);
                            }
                        } else if (partialValue != null) {
                            intermediate.put(key, downstreamCombiner.apply(v, partialValue));
                        }
                    }
                }
            }

            if (!isIdentityFinish) {
                final BiFunction<? super K, Object, Object> function = (k, v1) -> downstreamFinisher.apply(v1);

                //noinspection DataFlowIssue
                Collectors.replaceAll(intermediate, function);
            }

            return (M) intermediate;
        }, this, asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Accumulates the elements of this stream into a {@link Multimap} in parallel. Each element is
     * mapped to a key/value pair. When using {@link SplitStrategy#ARRAY}, each thread builds a partial
     * multimap over its slice; with {@link SplitStrategy#ITERATOR}, a shared lock-free cursor is used.
     * All per-thread partial multimaps are then merged by putting all values from each partial
     * result into the final map.
     *
     * <p>With {@link SplitStrategy#ITERATOR} (the default), threads take the elements in small runs of consecutive
     * indices from a shared cursor, so the values of a key are not added in encounter order: an ordered value
     * collection (for example a {@code List}) may hold them in a different order. With {@link SplitStrategy#ARRAY}
     * each thread covers one contiguous slice and the partial multimaps are combined in slice order, so such a
     * collection follows the encounter order.
     *
     * @param <K> the type of multimap keys
     * @param <V> the type of multimap values
     * @param <C> the type of the collection used to hold values for each key
     * @param <M> the type of the resulting multimap
     * @param <E> the type of exception that {@code keyMapper} may throw
     * @param <E2> the type of exception that {@code valueMapper} may throw
     * @param keyMapper a function to produce multimap keys from elements
     * @param valueMapper a function to produce multimap values from elements
     * @param mapFactory a supplier providing a new empty multimap into which results are inserted
     * @return a multimap containing all accumulated key/value pairs
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, or {@code mapFactory} is
     *         {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if the key mapper throws an exception
     * @throws E2 if the value mapper throws an exception
     */
    @Override
    public <K, V, C extends Collection<V>, M extends Multimap<K, V, C>, E extends Exception, E2 extends Exception> M toMultimap(
            final Throwables.Function<? super T, ? extends K, E> keyMapper, final Throwables.Function<? super T, ? extends V, E2> valueMapper,
            final Supplier<? extends M> mapFactory) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.toMultimap(keyMapper, valueMapper, mapFactory);
        }

        // return collect(Collectors.toMultimap(keyMapper, valueMapper, mapFactory));

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ContinuableFuture<M>> futureList = new ArrayList<>(threadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Every worker, including one with an empty slice, contributes a container from the factory:
            // starting only the non-empty slices would change the result for a factory returning a non-empty container.

            for (int i = 0; i < threadNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    final M map = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            map.put(keyMapper.apply(elements[cursor]), valueMapper.apply(elements[cursor]));
                            cursor++;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    final M map = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            final T next = elements[cur++];
                            map.put(keyMapper.apply(next), valueMapper.apply(next));
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        }

        return completeAndFinishResults(futureList, eHolder, partialMaps -> {
            M res = null;

            for (final M partialMap : partialMaps) {
                if (res == null) {
                    res = partialMap;
                } else {
                    res.putValues(partialMap);
                }
            }

            return res;
        }, this, asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Performs a parallel reduction on the elements of this stream using the provided associative
     * accumulation function. Each thread independently reduces its assigned partition, and the partial
     * results are then combined using the same {@code accumulator}. Because the accumulator is used
     * for both per-thread accumulation and result combination, it must be associative. The
     * {@code accumulator} should also be stateless and non-interfering.
     *
     * <p>With {@link SplitStrategy#ARRAY}, each thread reduces one contiguous slice and the partial
     * results are combined in slice order. With the default {@link SplitStrategy#ITERATOR}, threads
     * take the elements in small runs of consecutive indices from a shared cursor, so each partial result
     * covers an interleaved subset of the elements; the accumulator must then also be commutative, otherwise
     * the result can differ from a sequential reduction and from run to run.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return an {@link Optional} describing the result of the reduction, or an empty Optional if the
     *         stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     * @throws NullPointerException if the result of the reduction is {@code null}
     */
    @Override
    public Optional<T> reduce(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.reduce(accumulator);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<T>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    // Also skip the slice when another worker has already failed (eHolder set): previously the
                    // worker still took its first element and only noticed the failure in the loop below.
                    if (cursor >= to || eHolder.value() != null) {
                        return (T) NONE;
                    }

                    T result = elements[cursor++];

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            result = accumulator.apply(result, elements[cursor++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return result;
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    // Exit early when another worker has already failed (eHolder set) instead of first claiming a run
                    // of elements from the shared cursor; the partial result is discarded anyway once a failure has been recorded.
                    if (eHolder.value() != null) {
                        return (T) NONE;
                    }

                    final long firstBegin = cursor.getAndAdd(chunk);

                    if (firstBegin >= toIndex) {
                        return (T) NONE;
                    }

                    int cur = (int) firstBegin; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = (int) Math.min(firstBegin + chunk, toIndex);
                    T result = elements[cur++];

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            result = accumulator.apply(result, elements[cur++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return result;
                });
            }
        }

        return completeAndFinishResults(futureList, eHolder, partialResults -> {
            T result = (T) NONE;

            for (final T partialResult : partialResults) {
                if (partialResult != NONE) {
                    result = result == NONE ? partialResult : accumulator.apply(result, partialResult);
                }
            }

            return result == NONE ? Optional.empty() : Optional.of(result);
        }, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs a parallel reduction on the elements of this stream using the provided identity value,
     * accumulation function, and combining function. Each thread independently accumulates its partition
     * starting from {@code identity}, and the partial results are then combined with {@code combiner}.
     * The {@code accumulator} and {@code combiner} must be non-interfering and stateless.
     *
     * <p>With {@link SplitStrategy#ARRAY}, each thread accumulates one contiguous slice and the partial
     * results are combined in slice order. With the default {@link SplitStrategy#ITERATOR}, threads
     * take the elements in small runs of consecutive indices from a shared cursor, so each partial result
     * covers an interleaved subset of the elements; the reduction must then also be insensitive to element
     * order, otherwise the result can differ from a sequential reduction and from run to run.
     *
     * <p>A worker that receives no element contributes no partial result: {@code identity} is folded in once per
     * worker that accumulated at least one element (and returned as is for an empty stream). With an identity that
     * is not neutral for the combiner the result therefore depends on how many workers received elements, which
     * under {@link SplitStrategy#ITERATOR} depends on thread scheduling.
     *
     * @param <U> the type of the result
     * @param identity the identity value for the combining function and the default value if there are
     *        no elements
     * @param accumulator a non-interfering, stateless function for incorporating an additional element
     *        into a result
     * @param combiner an associative, non-interfering, stateless function for combining two partial
     *        reduction results
     * @return the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} or {@code combiner} is {@code null}.
     */
    @Override
    public <U> U reduce(final U identity, final BiFunction<? super U, ? super T, U> accumulator, final BinaryOperator<U> combiner)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.reduce(identity, accumulator, combiner);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<U>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    // Also skip the slice when another worker has already failed: its result is discarded anyway.
                    if (cursor >= to || eHolder.value() != null) {
                        return (U) NONE;
                    }

                    U result = identity;
                    boolean hasElement = false;

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            result = accumulator.apply(result, elements[cursor++]);
                            hasElement = true;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return hasElement ? result : (U) NONE;
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    U result = identity;
                    boolean hasElement = false;
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            result = accumulator.apply(result, elements[cur++]);
                            hasElement = true;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return hasElement ? result : (U) NONE;
                });
            }
        }

        return completeAndFinishResults(futureList, eHolder, partialResults -> {
            U result = (U) NONE;

            for (final U partialResult : partialResults) {
                // NONE marks a worker that received no element: skip it so identity is folded in once per active worker.
                if (partialResult != NONE) {
                    result = result == NONE ? partialResult : combiner.apply(result, partialResult);
                }
            }

            return result == NONE ? identity : result;
        }, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs a mutable parallel reduction on the elements of this stream. Each thread creates its
     * own result container via {@code supplier}, accumulates elements into it using {@code accumulator},
     * and the partial containers are combined with {@code combiner}. The {@code accumulator} and
     * {@code combiner} must be non-interfering and stateless.
     *
     * <p>With {@link SplitStrategy#ARRAY}, each container receives one contiguous slice and the
     * containers are merged in slice order, so encounter order is preserved. With the default
     * {@link SplitStrategy#ITERATOR}, threads take the elements in small runs of consecutive indices from a
     * shared cursor, so each container receives an interleaved subset of the elements; an order-sensitive
     * result (for example a {@code List}) may then not follow the encounter order.
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new mutable result container
     * @param accumulator a non-interfering, stateless function that folds an element into a result container
     * @param combiner a non-interfering, stateless function that merges two result containers; the second
     *        container's contents are merged into the first
     * @return the result of the mutable reduction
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

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.collect(supplier, accumulator, combiner);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ContinuableFuture<R>> futureList = new ArrayList<>(threadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Every worker, including one with an empty slice, contributes a container from the factory:
            // starting only the non-empty slices would change the result for a factory returning a non-empty container.

            for (int i = 0; i < threadNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    R container = null;

                    try {
                        // Kept inside the try so that the container is created under the same failure handling as the
                        // accumulation loop; callWithErrorCapture would record a null container in eHolder either way (as it
                        // does for the toMap/groupTo factory checks that sit before their try), stopping the other workers and
                        // rethrowing the NullPointerException itself.
                        container = N.requireNonNull(supplier.get(), "supplier returned null");

                        while (cursor < to && eHolder.value() == null) {
                            accumulator.accept(container, elements[cursor++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return container;
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    R container = null;
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        // See the ARRAY branch: a null container is an ordinary worker failure.
                        container = N.requireNonNull(supplier.get(), "supplier returned null");

                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            accumulator.accept(container, elements[cur++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return container;
                });
            }
        }

        return completeAndCollectResult(futureList, eHolder, supplier, combiner, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs a mutable parallel reduction on the elements of this stream using a {@link Collector}.
     * If the collector has both the {@link java.util.stream.Collector.Characteristics#CONCURRENT CONCURRENT}
     * and {@link java.util.stream.Collector.Characteristics#UNORDERED UNORDERED} characteristics, a single
     * shared container is used for accumulation across all threads. Otherwise,
     * each thread accumulates into its own container and the partial containers are combined using the
     * collector's combiner: with {@link SplitStrategy#ARRAY} each container receives one contiguous
     * slice and the containers are combined in slice order; with the default
     * {@link SplitStrategy#ITERATOR} each container receives an interleaved subset of the elements, so an
     * order-sensitive result (for example a {@code List}) may not follow the encounter order.
     *
     * @param <R> the type of the result
     * @param collector the {@code Collector} describing the reduction
     * @return the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code collector} is {@code null}
     * @see java.util.stream.Collectors
     */
    @Override
    public <R> R collect(final Collector<? super T, ?, R> collector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collector, cs.collector);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.collect(collector);
        }

        //    if (/*collector.characteristics().contains(Collector.Characteristics.CONCURRENT) == false
        //                   || */ collector.characteristics().contains(Collector.Characteristics.UNORDERED) == false) {
        //        return sequential().collect(collector);
        //    }

        final boolean isConcurrentCollector;
        final boolean isIdentityFinish;

        final Supplier<Object> supplier;
        final BiConsumer<Object, ? super T> accumulator;
        final BinaryOperator<Object> combiner;
        final Function<Object, R> finisher;
        final Object singleContainer;

        // Collector accessors and concurrent container creation are user code too; a setup failure must release the source.
        try {
            final Set<Collector.Characteristics> characteristics = collector.characteristics();
            final boolean hasCharacteristics = N.notEmpty(characteristics);
            isConcurrentCollector = hasCharacteristics && characteristics.contains(Collector.Characteristics.CONCURRENT)
                    && characteristics.contains(Collector.Characteristics.UNORDERED);
            isIdentityFinish = hasCharacteristics && characteristics.contains(Collector.Characteristics.IDENTITY_FINISH);
            supplier = (Supplier<Object>) collector.supplier();
            accumulator = (BiConsumer<Object, ? super T>) collector.accumulator();
            combiner = isConcurrentCollector ? null : (BinaryOperator<Object>) collector.combiner();
            finisher = isIdentityFinish ? null : (Function<Object, R>) collector.finisher();
            singleContainer = isConcurrentCollector ? supplier.get() : null;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final List<ContinuableFuture<Object>> futureList = new ArrayList<>(threadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, threadNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Every worker, including one with an empty slice, contributes a container from the factory:
            // starting only the non-empty slices would change the result for a factory returning a non-empty container.

            for (int i = 0; i < threadNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    final Object container = isConcurrentCollector ? singleContainer : supplier.get();

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            accumulator.accept(container, elements[cursor++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return container;
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    final Object container = isConcurrentCollector ? singleContainer : supplier.get();
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            accumulator.accept(container, elements[cur++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return container;
                });
            }
        }

        return completeAndFinishResults(futureList, eHolder, partialResults -> {
            Object container = isConcurrentCollector ? singleContainer : NONE;

            if (!isConcurrentCollector) {
                for (final Object partialResult : partialResults) {
                    container = container == NONE ? partialResult : combiner.apply(container, partialResult);
                }
            }

            final Object finalContainer = container == NONE ? supplier.get() : container;

            return isIdentityFinish ? (R) finalContainer : finisher.apply(finalContainer);
        }, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Returns the minimum element of this stream according to the provided comparator, determined in
     * parallel. If the stream is already sorted with the same comparator, the first element is returned
     * directly without parallel scanning. Otherwise, which of several minimal elements is returned is unspecified.
     *
     * @param comparator a non-interfering, stateless comparator to compare elements
     * @return an {@link Optional} describing the minimum element, or an empty Optional if the stream
     *         is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> min(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        boolean isDone = true;

        try {
            if (fromIndex == toIndex) {
                return Optional.empty();
            } else if (isSorted() && isSameComparator(comparator(), comparator)) {
                return Optional.of(elements[fromIndex]);
            } else {
                isDone = false;
            }
        } catch (final Throwable e) {
            // Anything thrown above (the sorted shortcut's documented NPE from Optional.of) ends the operation before
            // isDone is cleared: it must win over a failing close handler.
            closeAfterFailure(e);
            throw e;
        } finally {
            if (isDone) {
                close();
            }
        }

        // deep review 2026-11-30 G16: the reduction Collectors.min(comparator) performs (the first of two equivalent
        // elements wins), run by reduce(..) directly: no per-worker holder and one call less per element (measured 25-35%
        // faster with SplitStrategy.ARRAY, 2M elements on 8 threads), and no worker for an empty trailing slice.
        return reduce((a, b) -> comparator.compare(a, b) <= 0 ? a : b);
    }

    /**
     * Returns the maximum element of this stream according to the provided comparator, determined in
     * parallel. If the stream is already sorted with the same comparator, the result is found from the end without
     * parallel scanning: the trailing run of elements equivalent to the last one is stepped back over (usually a
     * single comparison) and the first element of that run is returned. Otherwise, which of several maximal
     * elements is returned is unspecified.
     *
     * @param comparator a non-interfering, stateless comparator to compare elements
     * @return an {@link Optional} describing the maximum element, or an empty Optional if the stream
     *         is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> max(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        boolean isDone = true;

        try {
            if (fromIndex == toIndex) {
                return Optional.empty();
            } else if (isSorted() && isSameComparator(comparator(), comparator)) {
                // Ties resolve to the FIRST maximal element (JDK max, Collections.max, Collectors.max, maxBy), so step
                // back over the trailing run of elements equivalent to the last one - usually a single comparison.
                int idx = toIndex - 1;

                while (idx > fromIndex && comparator.compare(elements[idx - 1], elements[toIndex - 1]) == 0) {
                    idx--;
                }

                return Optional.of(elements[idx]);
            } else {
                isDone = false;
            }
        } catch (final Throwable e) {
            // Anything thrown above (a comparator failure in the tie walk, the documented NPE from Optional.of) ends the
            // operation before isDone is cleared: it must win over a failing close handler.
            closeAfterFailure(e);
            throw e;
        } finally {
            if (isDone) {
                close();
            }
        }

        // deep review 2026-11-30 G16: as in min(..): the reduction of Collectors.max(comparator), run by reduce(..) directly.
        return reduce((a, b) -> comparator.compare(a, b) >= 0 ? a : b);
    }

    /**
     * Returns whether any element of this stream matches the provided predicate. Uses short-circuit
     * parallel evaluation: once one thread finds a matching element, all threads are signalled to stop.
     * Returns {@code false} if the stream is empty.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if any element matches the predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.anyMatch(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(false);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && result.isFalse() && eHolder.value() == null) {
                            if (predicate.test(elements[cursor++])) {
                                result.setTrue();
                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (result.isFalse() && eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            if (predicate.test(elements[cur++])) {
                                result.setTrue();
                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return result.value();
    }

    /**
     * Returns whether all elements of this stream match the provided predicate. Uses short-circuit
     * parallel evaluation: once one thread finds a non-matching element, all threads are signalled
     * to stop. Returns {@code true} if the stream is empty.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if all elements match the predicate (or the stream is empty),
     *         {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.allMatch(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && result.isTrue() && eHolder.value() == null) {
                            if (!predicate.test(elements[cursor++])) {
                                result.setFalse();
                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (result.isTrue() && eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            if (!predicate.test(elements[cur++])) {
                                result.setFalse();
                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return result.value();
    }

    /**
     * Returns whether no element of this stream matches the provided predicate. Uses short-circuit
     * parallel evaluation: once one thread finds a matching element, all threads are signalled to stop.
     * Returns {@code true} if the stream is empty.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if no elements match the predicate (or the stream is empty),
     *         {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.noneMatch(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && result.isTrue() && eHolder.value() == null) {
                            if (predicate.test(elements[cursor++])) {
                                result.setFalse();
                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (result.isTrue() && eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            if (predicate.test(elements[cur++])) {
                                result.setFalse();
                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return result.value();
    }

    /**
     * Returns whether the number of elements matching the predicate falls within the inclusive range
     * {@code [atLeast, atMost]}. Evaluation is performed in parallel; threads stop as soon as the
     * count exceeds {@code atMost}. The final answer is determined after all threads have finished.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param atLeast the minimum number of matching elements required (inclusive, non-negative)
     * @param atMost the maximum number of matching elements allowed (inclusive, non-negative,
     *        must be &gt;= {@code atLeast})
     * @param predicate a non-interfering, stateless predicate to test each element
     * @return {@code true} if the match count is in {@code [atLeast, atMost]}, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code atLeast} or {@code atMost} is negative, or if
     *         {@code atLeast > atMost}, or if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean hasMatchCountBetween(final long atLeast, final long atMost, final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        // Owner decision 2026-11-28 (do not change): the same check order as the sequential streams (IteratorStream,
        // ArrayStream, EntryStream), so (0, -1) gives the same message in both modes; checking atMost first was rolled back.
        checkArgNotNegative(atLeast, cs.atLeast);
        checkArgument(atLeast <= atMost, "'atLeast' (%s) must be <= 'atMost' (%s)", atLeast, atMost);
        checkArgNotNegative(atMost, cs.atMost);
        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.hasMatchCountBetween(atLeast, atMost, predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicLong cnt = new AtomicLong(0);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && cnt.get() <= atMost && eHolder.value() == null) {
                            if (predicate.test(elements[cursor++]) && (cnt.incrementAndGet() > atMost)) {
                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (cnt.get() <= atMost && eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            if (predicate.test(elements[cur++]) && (cnt.incrementAndGet() > atMost)) {
                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return cnt.get() >= atLeast && cnt.get() <= atMost;
    }

    /**
     * Returns the element with the lowest index in this stream that matches the predicate, found via
     * parallel search: with {@link SplitStrategy#ARRAY} each thread scans its own contiguous slice, with
     * {@link SplitStrategy#ITERATOR} the threads take the elements in small runs of consecutive indices, in ascending
     * order, from a shared cursor. The result is the matching element at the smallest array index across all threads.
     * Uses short-circuit evaluation: once a candidate is found, threads stop taking elements at higher indices.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element
     * @return an {@link Optional} describing the first (lowest-index) matching element, or an empty
     *         Optional if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public <E extends Exception> Optional<T> findFirst(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E, NullPointerException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.findFirst(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final Holder<Pair<Integer, T>> resultHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    // Primitive locals instead of a reused Pair: setLeft(..) boxed the index of every element scanned.
                    int candidateIndex = 0;
                    T candidate = null;

                    try {
                        while (cursor < to && (resultHolder.value() == null || cursor < resultHolder.value().left()) && eHolder.value() == null) {
                            candidateIndex = cursor;
                            candidate = elements[cursor++];

                            if (predicate.test(candidate)) {
                                synchronized (resultHolder) {
                                    if (resultHolder.value() == null || candidateIndex < resultHolder.value().left()) {
                                        resultHolder.setValue(Pair.of(candidateIndex, candidate));
                                    }
                                }

                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cur = 0; // [cur, end): the indices this worker has claimed and not tested yet
                    int end = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur >= end) {
                                // Every index below a recorded match is already claimed: no new run is needed.
                                if (resultHolder.value() != null) {
                                    break;
                                }

                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            } else if (resultHolder.value() != null && cur >= resultHolder.value().left()) {
                                // The rest of the claimed run lies behind a match; indices below it are still tested.
                                break;
                            }

                            // Primitive locals instead of a reused Pair: setLeft(..) boxed the index of every element scanned.
                            final int candidateIndex = cur++;
                            final T candidate = elements[candidateIndex];

                            if (predicate.test(candidate)) {
                                synchronized (resultHolder) {
                                    if (resultHolder.value() == null || candidateIndex < resultHolder.value().left()) {
                                        resultHolder.setValue(Pair.of(candidateIndex, candidate));
                                    }
                                }

                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        // Construct the Optional before cleanup: its null-result failure must take precedence over close failures.
        return completeAndFinishResult(futureList, eHolder, () -> resultHolder.value() == null ? Optional.empty() : Optional.of(resultHolder.value().right()),
                this, asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Returns any element of this stream that matches the predicate, found via parallel search.
     * Multiple threads search concurrently; the first matching element found by any thread is returned.
     * Unlike {@link #findFirst(Throwables.Predicate)}, no ordering guarantee is provided — the result
     * may differ between runs. Uses short-circuit evaluation: once a match is found, other threads are
     * signalled to stop.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element
     * @return an {@link Optional} describing any matching element, or an empty Optional if no element
     *         matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public <E extends Exception> Optional<T> findAny(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E, NullPointerException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.findAny(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final Holder<T> resultHolder = Holder.of((T) NONE);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    T next = null;

                    try {
                        while (cursor < to && resultHolder.value() == NONE && eHolder.value() == null) {
                            next = elements[cursor++];

                            if (predicate.test(next)) {
                                synchronized (resultHolder) {
                                    if (resultHolder.value() == NONE) {
                                        resultHolder.setValue(next);
                                    }
                                }

                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep incrementing past toIndex.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (resultHolder.value() == NONE && eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            final T next = elements[cur++];

                            if (predicate.test(next)) {
                                synchronized (resultHolder) {
                                    if (resultHolder.value() == NONE) {
                                        resultHolder.setValue(next);
                                    }
                                }

                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        // Construct the Optional before cleanup: its null-result failure must take precedence over close failures.
        return completeAndFinishResult(futureList, eHolder, () -> resultHolder.value() == NONE ? Optional.empty() : Optional.of(resultHolder.value()), this,
                asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Returns the element with the highest index in this stream that matches the predicate, found via
     * parallel reverse search: with {@link SplitStrategy#ARRAY} each thread scans its own contiguous slice from its
     * end, with {@link SplitStrategy#ITERATOR} the threads take the elements in small runs of consecutive indices, in
     * descending order, from a shared cursor. Each thread stops at its first (highest-index) candidate, and threads
     * stop taking elements at lower indices once a candidate is found. The result is the matching element at the
     * largest array index across all threads.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element
     * @return an {@link Optional} describing the last (highest-index) matching element, or an empty
     *         Optional if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public <E extends Exception> Optional<T> findLast(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E, NullPointerException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.findLast(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size and execute only the non-empty ones.
        final int workerNum = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(workerNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final Holder<Pair<Integer, T>> resultHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, workerNum);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < workerNum; i++) {
                // Submit highest-index slices first so a match near the end cancels lower-index slices earlier.
                final int sliceIndex = workerNum - 1 - i;

                asyncExecutorToUse = execute(asyncExecutorToUse, workerNum, i, futureList, eHolder, () -> {
                    final int from = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    // Primitive locals instead of a reused Pair: setLeft(..) boxed the index of every element scanned.
                    int candidateIndex = 0;
                    T candidate = null;

                    try {
                        while (cursor > from && (resultHolder.value() == null || cursor > resultHolder.value().left()) && eHolder.value() == null) {
                            candidateIndex = cursor;
                            candidate = elements[--cursor];

                            if (predicate.test(candidate)) {
                                synchronized (resultHolder) {
                                    if (resultHolder.value() == null || candidateIndex > resultHolder.value().left()) {
                                        resultHolder.setValue(Pair.of(candidateIndex, candidate));
                                    }
                                }

                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        } else {
            // review 2026-11-26 nit I4b: lock-free AtomicLong claiming, as the primitive parallel streams do; the synchronized
            // MutableInt serialized every worker on each element. long, not int: idle workers keep decrementing past fromIndex.
            final AtomicLong cursor = new AtomicLong(toIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cur = 0; // [low, cur): the indices this worker has claimed and not tested yet
                    int low = 0;

                    try {
                        while (eHolder.value() == null) {
                            if (cur <= low) {
                                // Every index above a recorded match is already claimed: no new run is needed.
                                if (resultHolder.value() != null) {
                                    break;
                                }

                                final long top = cursor.getAndAdd(-chunk);

                                if (top <= fromIndex) {
                                    break;
                                }

                                cur = (int) top;
                                low = (int) Math.max(top - chunk, fromIndex);
                            } else if (resultHolder.value() != null && cur <= resultHolder.value().left()) {
                                // The rest of the claimed run lies before a match; indices above it are still tested.
                                break;
                            }

                            // Primitive locals instead of a reused Pair: setLeft(..) boxed the index of every element scanned.
                            // candidateIndex is the index + 1 (the exclusive bound of the run that is left), as in the ARRAY branch.
                            final int candidateIndex = cur;
                            final T candidate = elements[--cur];

                            if (predicate.test(candidate)) {
                                synchronized (resultHolder) {
                                    if (resultHolder.value() == null || candidateIndex > resultHolder.value().left()) {
                                        resultHolder.setValue(Pair.of(candidateIndex, candidate));
                                    }
                                }

                                break;
                            }
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                });
            }
        }

        // Construct the Optional before cleanup: its null-result failure must take precedence over close failures.
        return completeAndFinishResult(futureList, eHolder, () -> resultHolder.value() == null ? Optional.empty() : Optional.of(resultHolder.value().right()),
                this, asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Returns a parallel stream consisting of the elements of this stream whose mapped key is
     * contained in collection {@code c}, considering multiplicity. Each key occurrence is matched
     * and consumed from the collection at most once. The mapper is applied in parallel; access to
     * the shared {@link com.landawn.abacus.util.Multiset} tracking remaining candidates is
     * synchronized. When multiple source elements map to the same key, which occurrences are retained
     * is nondeterministic because workers compete for the available key occurrences.
     *
     * @param <U> the type of the key used for matching
     * @param mapper a function to extract the key from each element
     * @param c the collection of keys; duplicates are treated as separate candidates
     * @return a new parallel stream of elements whose keys are in {@code c}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <U> Stream<T> intersection(final Function<? super T, ? extends U> mapper, final Collection<U> c)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.intersection(mapper, c);
        }

        final boolean isEmpty;
        final Multiset<?> multiset;

        // Close this stream if inspecting or copying c fails so close handlers do not leak.
        try {
            isEmpty = N.isEmpty(c);
            multiset = isEmpty ? null : Multiset.create(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        if (isEmpty || multiset.isEmpty()) {
            return newStream(ObjIteratorEx.empty(), isSorted(), comparator());
        }

        final MutableBoolean empty = MutableBoolean.of(false);

        // This class is always parallel, so the shared multiset access must be synchronized.
        return filter(value -> {
            if (empty.isTrue()) {
                return false;
            }

            final Object key = mapper.apply(value);

            synchronized (multiset) {
                if (multiset.isEmpty()) {
                    empty.setTrue();
                    return false;
                }

                final boolean removed = multiset.remove(key);

                if (removed && multiset.isEmpty()) {
                    empty.setTrue();
                }

                return removed;
            }
        });
    }

    /**
     * Returns a parallel stream consisting of the elements of this stream whose mapped key is
     * <em>not</em> contained in collection {@code c}, considering multiplicity. Each key occurrence
     * is matched and consumed from the collection at most once so that only the "extra" occurrences
     * remain in the output. The mapper is applied in parallel; access to the shared
     * {@link com.landawn.abacus.util.Multiset} is synchronized. When multiple source elements map to
     * the same key, which occurrences are excluded is nondeterministic because workers compete for
     * the available exclusions.
     *
     * @param <U> the type of the key used for matching
     * @param mapper a function to extract the key from each element
     * @param c the collection of keys to exclude; duplicates are treated as separate exclusions
     * @return a new parallel stream of elements whose keys are not in {@code c}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <U> Stream<T> difference(final Function<? super T, ? extends U> mapper, final Collection<U> c)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.difference(mapper, c);
        }

        final boolean isEmpty;
        final Multiset<?> multiset;

        // Close this stream if inspecting or copying c fails so close handlers do not leak.
        try {
            isEmpty = N.isEmpty(c);
            multiset = isEmpty ? null : Multiset.create(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        if (isEmpty || multiset.isEmpty()) {
            return new ParallelArrayStream<>(elements, fromIndex, toIndex, isSorted(), comparator(), maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, closeHandlersForNewStream());
        }

        final MutableBoolean empty = MutableBoolean.of(false);

        // This class is always parallel, so the shared multiset access must be synchronized.
        return filter(value -> {
            if (empty.isTrue()) {
                return true;
            }

            final Object key = mapper.apply(value);

            synchronized (multiset) {
                if (multiset.isEmpty()) {
                    empty.setTrue();
                    return true;
                }

                final boolean removed = multiset.remove(key);

                if (removed && multiset.isEmpty()) {
                    empty.setTrue();
                }

                return !removed;
            }
        });
    }

    /**
     * Returns a parallel stream that is the concatenation of this stream followed by the elements of
     * the given stream. The resulting stream preserves the parallel configuration ({@code maxThreadNum},
     * {@code splitStrategy}, {@code asyncExecutor}, {@code cancelUncompletedThreads}) of this stream. This defines
     * the logical concatenation order; downstream parallel operations may emit elements in a different order.
     *
     * @param stream the stream to append (may be {@code null}, treated as empty); its elements follow the elements of this stream
     * @return a new parallel stream that concatenates this stream with the provided stream
     * @throws IllegalStateException if this stream is already closed (if {@code stream} is already closed,
     *         an {@code IllegalStateException} is thrown lazily when traversal reaches {@code stream})
     */
    @Override
    public Stream<T> append(final Stream<T> stream) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorStream<>(Stream.concat(this, stream), false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                null);
    }

    /**
     * Returns a parallel stream that is the concatenation of the given stream followed by the elements
     * of this stream. The resulting stream preserves the parallel configuration ({@code maxThreadNum},
     * {@code splitStrategy}, {@code asyncExecutor}, {@code cancelUncompletedThreads}) of this stream. This defines
     * the logical concatenation order; downstream parallel operations may emit elements in a different order.
     *
     * @param stream the stream to prepend (may be {@code null}, treated as empty); its elements precede the elements of this stream
     * @return a new parallel stream that concatenates the provided stream with this stream
     * @throws IllegalStateException if this stream is already closed (if {@code stream} is already closed,
     *         an {@code IllegalStateException} is thrown lazily when traversal reaches {@code stream})
     */
    @Override
    public Stream<T> prepend(final Stream<T> stream) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorStream<>(Stream.concat(stream, this), false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                null);
    }

    /**
     * Returns a new parallel stream that is the result of merging this stream with the given
     * collection using a selector function. At each step, {@code nextSelector} is applied to the
     * current head elements of both sequences to decide which one to emit next. The returned stream
     * inherits the parallel configuration of this stream.
     *
     * @param b the collection to merge with this stream (may be {@code null} or empty)
     * @param nextSelector a function that determines which of the two candidate elements to emit;
     *        returns {@link MergeResult#TAKE_FIRST} to take from this stream, or
     *        {@link MergeResult#TAKE_SECOND} to take from {@code b}
     * @return a new parallel stream of merged elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     */
    @Override
    public Stream<T> mergeWith(final Collection<? extends T> b, final BiFunction<? super T, ? super T, MergeResult> nextSelector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(nextSelector, cs.nextSelector);

        final Iterator<? extends T> iterB;

        try {
            iterB = N.iterate(b);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return new ParallelIteratorStream<>(Stream.merge(iteratorEx(), iterB, nextSelector), false, null, maxThreadNum, splitStrategy, asyncExecutor,
                cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a new parallel stream that is the result of merging this stream with the given stream
     * using a selector function. At each step, {@code nextSelector} is applied to the current head
     * elements of both streams to decide which one to emit next. The returned stream inherits the
     * parallel configuration of this stream.
     *
     * @param b the stream to merge with this stream (may be {@code null}, treated as empty)
     * @param nextSelector a function that determines which of the two candidate elements to emit;
     *        returns {@link MergeResult#TAKE_FIRST} to take from this stream, or
     *        {@link MergeResult#TAKE_SECOND} to take from {@code b}
     * @return a new parallel stream of merged elements
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     */
    @Override
    public Stream<T> mergeWith(final Stream<? extends T> b, final BiFunction<? super T, ? super T, MergeResult> nextSelector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(nextSelector, cs.nextSelector);

        return new ParallelIteratorStream<>(Stream.merge(this, b, nextSelector), false, null, maxThreadNum, splitStrategy, asyncExecutor,
                cancelUncompletedThreads, null);
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element pairs from this stream and collection {@code b}. The zip terminates
     * when the shorter of the two sequences is exhausted.
     *
     * @param <T2> the element type of collection {@code b}
     * @param <R> the type of the zipped results
     * @param b the collection to zip with this stream (may be {@code null} or empty)
     * @param zipFunction a function to combine corresponding elements
     * @return a new parallel stream of zipped results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     */
    @Override
    public <T2, R> Stream<R> zipWith(final Collection<T2> b, final BiFunction<? super T, ? super T2, ? extends R> zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(zipFunction, cs.zipFunction);

        final Iterator<T2> iterB;
        final int zipThreadNum;

        try {
            iterB = N.iterate(b);
            zipThreadNum = zipThreadNum(N.min(toIndex - fromIndex, N.size(b)));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        // This stream's cancelUncompletedThreads is forwarded to Stream.parallelZip: it used to be dropped (the shorter
        // overload hard-codes false), so closing the zipped stream early never interrupted its blocked zip workers.
        return new ParallelIteratorStream<>(Stream.parallelZip(iteratorEx(), iterB, zipFunction, zipThreadNum, cancelUncompletedThreads, asyncExecutor), false,
                null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element pairs from this stream and collection {@code b}. If one sequence is
     * shorter, the substitution values {@code valueForNoneA} or {@code valueForNoneB} are used to
     * pad the shorter sequence so that all elements from both are included.
     *
     * @param <T2> the element type of collection {@code b}
     * @param <R> the type of the zipped results
     * @param b the collection to zip with this stream (may be {@code null} or empty)
     * @param valueForNoneA the padding value used when this stream is exhausted
     * @param valueForNoneB the padding value used when {@code b} is exhausted
     * @param zipFunction a function to combine corresponding elements
     * @return a new parallel stream of zipped results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     */
    @Override
    public <T2, R> Stream<R> zipWith(final Collection<T2> b, final T valueForNoneA, final T2 valueForNoneB,
            final BiFunction<? super T, ? super T2, ? extends R> zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(zipFunction, cs.zipFunction);

        final Iterator<T2> iterB;
        final int zipThreadNum;

        try {
            iterB = N.iterate(b);
            zipThreadNum = zipThreadNum(N.max(toIndex - fromIndex, N.size(b)));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        // This stream's cancelUncompletedThreads is forwarded to Stream.parallelZip: it used to be dropped (the shorter
        // overload hard-codes false), so closing the zipped stream early never interrupted its blocked zip workers.
        return new ParallelIteratorStream<>(
                Stream.parallelZip(iteratorEx(), iterB, valueForNoneA, valueForNoneB, zipFunction, zipThreadNum, cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element triples from this stream and collections {@code b} and {@code c}. The
     * zip terminates when the shortest of the three sequences is exhausted.
     *
     * @param <T2> the element type of collection {@code b}
     * @param <T3> the element type of collection {@code c}
     * @param <R> the type of the zipped results
     * @param b the second collection to zip with this stream (may be {@code null} or empty)
     * @param c the third collection to zip with this stream (may be {@code null} or empty)
     * @param zipFunction a function to combine corresponding element triples
     * @return a new parallel stream of zipped results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     */
    @Override
    public <T2, T3, R> Stream<R> zipWith(final Collection<T2> b, final Collection<T3> c,
            final TriFunction<? super T, ? super T2, ? super T3, ? extends R> zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(zipFunction, cs.zipFunction);

        final Iterator<T2> iterB;
        final Iterator<T3> iterC;
        final int zipThreadNum;

        try {
            iterB = N.iterate(b);
            iterC = N.iterate(c);
            zipThreadNum = zipThreadNum(N.min(toIndex - fromIndex, N.size(b), N.size(c)));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        // This stream's cancelUncompletedThreads is forwarded to Stream.parallelZip: it used to be dropped (the shorter
        // overload hard-codes false), so closing the zipped stream early never interrupted its blocked zip workers.
        return new ParallelIteratorStream<>(Stream.parallelZip(iteratorEx(), iterB, iterC, zipFunction, zipThreadNum, cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element triples from this stream and collections {@code b} and {@code c}. If
     * any sequence is shorter, the corresponding substitution value is used to pad it so that all
     * elements from all three sequences are included.
     *
     * @param <T2> the element type of collection {@code b}
     * @param <T3> the element type of collection {@code c}
     * @param <R> the type of the zipped results
     * @param b the second collection to zip with this stream (may be {@code null} or empty)
     * @param c the third collection to zip with this stream (may be {@code null} or empty)
     * @param valueForNoneA the padding value used when this stream is exhausted
     * @param valueForNoneB the padding value used when {@code b} is exhausted
     * @param valueForNoneC the padding value used when {@code c} is exhausted
     * @param zipFunction a function to combine corresponding element triples
     * @return a new parallel stream of zipped results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     */
    @Override
    public <T2, T3, R> Stream<R> zipWith(final Collection<T2> b, final Collection<T3> c, final T valueForNoneA, final T2 valueForNoneB, final T3 valueForNoneC,
            final TriFunction<? super T, ? super T2, ? super T3, ? extends R> zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(zipFunction, cs.zipFunction);

        final Iterator<T2> iterB;
        final Iterator<T3> iterC;
        final int zipThreadNum;

        try {
            iterB = N.iterate(b);
            iterC = N.iterate(c);
            zipThreadNum = zipThreadNum(N.max(toIndex - fromIndex, N.size(b), N.size(c)));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        // This stream's cancelUncompletedThreads is forwarded to Stream.parallelZip: it used to be dropped (the shorter
        // overload hard-codes false), so closing the zipped stream early never interrupted its blocked zip workers.
        return new ParallelIteratorStream<>(Stream.parallelZip(iteratorEx(), iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction,
                zipThreadNum, cancelUncompletedThreads, asyncExecutor), false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element pairs from this stream and stream {@code b}. The zip terminates when
     * the shorter of the two streams is exhausted.
     *
     * @param <T2> the element type of stream {@code b}
     * @param <R> the type of the zipped results
     * @param b the stream to zip with this stream
     * @param zipFunction a function to combine corresponding elements
     * @return a new parallel stream of zipped results
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}.
     */
    @Override
    public <T2, R> Stream<R> zipWith(final Stream<T2> b, final BiFunction<? super T, ? super T2, ? extends R> zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        // This stream's cancelUncompletedThreads is forwarded to Stream.parallelZip: it used to be dropped (the shorter
        // overload hard-codes false), so closing the zipped stream early never interrupted its blocked zip workers.
        final long maxTuples = b instanceof ArrayStream<?> bs ? Math.min(toIndex - fromIndex, bs.toIndex - bs.fromIndex) : toIndex - fromIndex;
        return new ParallelIteratorStream<>(Stream.parallelZip(this, b, zipFunction, zipThreadNum(maxTuples), cancelUncompletedThreads, asyncExecutor), false,
                null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, null);
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element pairs from this stream and stream {@code b}. If one stream is shorter,
     * the substitution values {@code valueForNoneA} or {@code valueForNoneB} are used to pad it so
     * that all elements from both streams are included.
     *
     * @param <T2> the element type of stream {@code b}
     * @param <R> the type of the zipped results
     * @param b the stream to zip with this stream
     * @param valueForNoneA the padding value used when this stream is exhausted
     * @param valueForNoneB the padding value used when {@code b} is exhausted
     * @param zipFunction a function to combine corresponding elements
     * @return a new parallel stream of zipped results
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}.
     */
    @Override
    public <T2, R> Stream<R> zipWith(final Stream<T2> b, final T valueForNoneA, final T2 valueForNoneB,
            final BiFunction<? super T, ? super T2, ? extends R> zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        // This stream's cancelUncompletedThreads is forwarded to Stream.parallelZip: it used to be dropped (the shorter
        // overload hard-codes false), so closing the zipped stream early never interrupted its blocked zip workers.
        final int zipThreads = b instanceof ArrayStream<?> bs ? zipThreadNum(Math.max(toIndex - fromIndex, bs.toIndex - bs.fromIndex)) : maxThreadNum;
        return new ParallelIteratorStream<>(
                Stream.parallelZip(this, b, valueForNoneA, valueForNoneB, zipFunction, zipThreads, cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, null);
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element triples from this stream and streams {@code b} and {@code c}. The zip
     * terminates when the shortest of the three streams is exhausted.
     *
     * @param <T2> the element type of stream {@code b}
     * @param <T3> the element type of stream {@code c}
     * @param <R> the type of the zipped results
     * @param b the second stream to zip with this stream
     * @param c the third stream to zip with this stream
     * @param zipFunction a function to combine corresponding element triples
     * @return a new parallel stream of zipped results
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}.
     */
    @Override
    public <T2, T3, R> Stream<R> zipWith(final Stream<T2> b, final Stream<T3> c, final TriFunction<? super T, ? super T2, ? super T3, ? extends R> zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        // This stream's cancelUncompletedThreads is forwarded to Stream.parallelZip: it used to be dropped (the shorter
        // overload hard-codes false), so closing the zipped stream early never interrupted its blocked zip workers.
        long maxTuples = toIndex - fromIndex;
        if (b instanceof ArrayStream<?> bs) {
            maxTuples = Math.min(maxTuples, bs.toIndex - bs.fromIndex);
        }
        if (c instanceof ArrayStream<?> csStream) {
            maxTuples = Math.min(maxTuples, csStream.toIndex - csStream.fromIndex);
        }
        return new ParallelIteratorStream<>(Stream.parallelZip(this, b, c, zipFunction, zipThreadNum(maxTuples), cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, null);
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element triples from this stream and streams {@code b} and {@code c}. If any
     * stream is shorter, the corresponding substitution value is used to pad it so that all elements
     * from all three streams are included.
     *
     * @param <T2> the element type of stream {@code b}
     * @param <T3> the element type of stream {@code c}
     * @param <R> the type of the zipped results
     * @param b the second stream to zip with this stream
     * @param c the third stream to zip with this stream
     * @param valueForNoneA the padding value used when this stream is exhausted
     * @param valueForNoneB the padding value used when {@code b} is exhausted
     * @param valueForNoneC the padding value used when {@code c} is exhausted
     * @param zipFunction a function to combine corresponding element triples
     * @return a new parallel stream of zipped results
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}.
     */
    @Override
    public <T2, T3, R> Stream<R> zipWith(final Stream<T2> b, final Stream<T3> c, final T valueForNoneA, final T2 valueForNoneB, final T3 valueForNoneC,
            final TriFunction<? super T, ? super T2, ? super T3, ? extends R> zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        // This stream's cancelUncompletedThreads is forwarded to Stream.parallelZip: it used to be dropped (the shorter
        // overload hard-codes false), so closing the zipped stream early never interrupted its blocked zip workers.
        final int zipThreads = b instanceof ArrayStream<?> bs && c instanceof ArrayStream<?> csStream
                ? zipThreadNum(N.max(toIndex - fromIndex, bs.toIndex - bs.fromIndex, csStream.toIndex - csStream.fromIndex))
                : maxThreadNum;
        return new ParallelIteratorStream<>(
                Stream.parallelZip(this, b, c, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction, zipThreads, cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, null);
    }

    /**
     * Returns the number of zip workers for at most {@code maxTuples} zipped tuples: {@code maxThreadNum}, capped at
     * {@code maxTuples} and at least {@code 1} (with one worker, {@code Stream.parallelZip} zips sequentially).
     */
    private int zipThreadNum(final long maxTuples) {
        // deep review 2026-11-27 G15: every worker beyond the number of tuples only started a thread that found the sources
        // exhausted (parallel(16) zipping two elements started 16), unlike every other operation of this class.
        return (int) Math.max(1, Math.min(maxThreadNum, maxTuples));
    }

    /**
     * Returns {@code true}, indicating that this stream performs operations in parallel.
     *
     * @return {@code true}
     */
    @Override
    public boolean isParallel() {
        return true;
    }

    /**
     * Returns a sequential {@link ArrayStream} view of this parallel stream's data. The sequential
     * stream shares the same underlying array segment and close handlers. Before either view is
     * terminated, subsequent calls return the same cached instance.
     *
     * <p>Closing or terminating this parallel stream also closes the returned view, running the close handlers
     * registered on the view itself; using the view afterwards throws {@code IllegalStateException}.
     *
     * @return a sequential stream backed by the same array range as this parallel stream
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Stream<T> sequential() throws IllegalStateException {
        assertNotClosed();

        ArrayStream<T> tmp = sequential;

        if (tmp == null) {
            synchronized (closeRegistrationLock()) {
                assertNotClosed();
                tmp = sequential;
                if (tmp == null) {
                    tmp = new ArrayStream<>(elements, fromIndex, toIndex, isSorted(), comparator(), closeHandlersForNewStream());
                    sequential = tmp;
                }
            }
        }

        return tmp;
    }

    @Override
    protected BaseStream<?, ?, ?, ?, ?, ?, ?, ?> detachSequentialForClose() {
        final ArrayStream<T> seq = sequential;
        sequential = null;
        return seq;
    }

    @Override
    AbstractStream<T> cachedSequentialView() {
        return sequential;
    }

    @Override
    protected int maxThreadNum() {
        // assertNotClosed();

        return maxThreadNum;
    }

    @Override
    protected BaseStream.SplitStrategy splitStrategy() {
        //  assertNotClosed();

        return splitStrategy;
    }

    @Override
    protected AsyncExecutor asyncExecutor() {
        // assertNotClosed();

        return asyncExecutor;
    }

    /**
     * Returns whether unfinished worker threads should be cancelled when a buffered parallel stage stops early or closes.
     *
     * @return {@code true} if unfinished tasks should be cancelled
     */
    @Override
    protected boolean cancelUncompletedThreads() {
        return cancelUncompletedThreads;
    }
}
