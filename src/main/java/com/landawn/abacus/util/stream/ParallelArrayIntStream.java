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
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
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

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.MutableInt;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.function.IntTernaryOperator;
import com.landawn.abacus.util.function.IntToByteFunction;
import com.landawn.abacus.util.function.IntToCharFunction;
import com.landawn.abacus.util.function.IntToFloatFunction;
import com.landawn.abacus.util.function.IntToShortFunction;

/**
 * A parallel implementation of IntStream backed by an array that enables concurrent processing
 * of int elements across multiple threads. This class extends ArrayIntStream and overrides
 * key operations to execute them in parallel using a configurable thread pool.
 *
 * <p>The parallel execution model distributes work across multiple threads according to the configured
 * {@link BaseStream.SplitStrategy}:
 * <ul>
 * <li>{@link BaseStream.SplitStrategy#ARRAY} - divides the array into fixed-size slices, one per thread</li>
 * <li>{@link BaseStream.SplitStrategy#ITERATOR} - uses a shared lock-free cursor (an atomic counter) for load balancing:
 * the terminal operations and {@code filter} claim small runs of consecutive indices, the other intermediate operations
 * one index at a time</li>
 * </ul>
 *
 * <p>{@code takeWhile} and {@code dropWhile} never slice the array: whatever the split strategy, the workers of each take
 * the elements one at a time, in encounter order, from a cursor of its own. {@code takeWhile} claims each index from a
 * lock-free atomic counter; {@code dropWhile} shares a {@code MutableInt} cursor and takes its lock for every element,
 * holding it across the whole run of leading elements it drops.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a parallel int stream
 * int[] largeIntArray = { 1, -2, 3 };
 * IntStream stream = IntStream.of(largeIntArray).parallel();
 *
 * // Process elements in parallel
 * int sum = stream.filter(i -> i > 0).sum();
 * }</pre>
 *
 * <p><b>Thread Safety:</b> A parallel operation coordinates its own worker threads when they
 * access shared state. The stream instance itself is not intended to be driven concurrently by
 * multiple callers or reused for independent operations.
 *
 * <p><b>Encounter Order:</b> Unless an operation explicitly states otherwise, parallel intermediate
 * operations may emit elements in a different order from the source.
 *
 * <p><b>Read-ahead:</b> The workers of a parallel intermediate operation run ahead of the consumer by up to a bounded
 * buffer, so its callback (predicate, mapper, {@code onEach} action) can also be invoked for elements that a
 * short-circuiting downstream operation (for example {@code limit}) never consumes.
 * The buffer bounds the results waiting to be consumed, not the elements tested: a selective {@code filter} (or any
 * stage that queues nothing for the elements it rejects) can test the whole input while the caller still holds its
 * first result.
 *
 * <p><b>Failure handling:</b> Terminal operations wait for every submitted worker before closing
 * the stream or a temporary executor. The primary failure is rethrown and additional failures are suppressed.
 *
 * @see ArrayIntStream
 * @see IntStream#parallel()
 */
final class ParallelArrayIntStream extends ArrayIntStream {
    private final int maxThreadNum;
    private final SplitStrategy splitStrategy;
    private final AsyncExecutor asyncExecutor;
    private final boolean cancelUncompletedThreads;
    private volatile ArrayIntStream sequential;

    /**
     * Constructs a ParallelArrayIntStream with the specified configuration for parallel processing.
     * This constructor initializes all parameters for controlling parallel execution behavior.
     *
     * @param values the int array to stream; it is used directly, not copied, so callers must not mutate it afterwards
     * @param fromIndex the start index (inclusive) of the range to process
     * @param toIndex the end index (exclusive) of the range to process
     * @param sorted whether the array elements in the range are in sorted order
     * @param maxThreadNum the maximum number of threads to use for parallel operations ({@code 0} uses the default)
     * @param splitStrategy the strategy for dividing work among threads ({@code null} uses the default)
     * @param asyncExecutor the executor for running parallel tasks ({@code null} uses the default)
     * @param cancelUncompletedThreads whether to request cancellation of unfinished worker threads when a buffered parallel stage stops early or closes
     * @param closeHandlers handlers to execute when the stream is closed, may be {@code null}
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex > values.length},
     *         or {@code fromIndex > toIndex}; a {@code null} array is treated as having length zero
     * @throws IllegalArgumentException if {@code maxThreadNum} is negative
     */
    ParallelArrayIntStream(final int[] values, final int fromIndex, final int toIndex, final boolean sorted, final int maxThreadNum,
            final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor, final boolean cancelUncompletedThreads,
            final Collection<LocalRunnable> closeHandlers) throws IndexOutOfBoundsException, IllegalArgumentException {
        super(values, fromIndex, toIndex, sorted, closeHandlers);

        // Same contract as the ParallelIterator* constructors: a negative thread count is rejected (it used to run
        // every operation sequentially through canBeSequential), and the stream is closed so its handlers still run
        // (the instance checkArgNotNegative closes it; the try/catch that closed it a second time was redundant).
        checkArgNotNegative(maxThreadNum, cs.maxThreadNum);

        this.asyncExecutor = asyncExecutor == null ? DEFAULT_ASYNC_EXECUTOR : asyncExecutor;
        this.maxThreadNum = checkMaxThreadNum(maxThreadNum, this.asyncExecutor);
        this.splitStrategy = splitStrategy == null ? DEFAULT_SPLIT_STRATEGY : splitStrategy;
        this.cancelUncompletedThreads = cancelUncompletedThreads;
    }

    /**
     * Returns a parallel stream consisting of elements that match the given predicate. If the
     * stream can be processed sequentially (one thread or at most one element), delegates to the sequential
     * implementation; otherwise evaluates the predicate on worker threads, which pass the
     * retained elements to the returned stream through a bounded primitive buffer without
     * boxing.
     *
     * <p>With {@code ARRAY} splitStrategy each worker tests one slice of the array; with {@code ITERATOR}
     * splitStrategy the workers claim small runs of consecutive indices from a shared lock-free cursor (the
     * other intermediate operations claim one index at a time).
     *
     * <p>The encounter order of elements in the resulting stream is not guaranteed when
     * executing in parallel.
     *
     * @param predicate a non-interfering, stateless predicate to apply to each element
     * @return a new parallel {@code IntStream} of matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public IntStream filter(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.filter(predicate);
        }

        // Each worker needs a source element; excess workers only allocate buffers and submit idle tasks.
        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<IntIterator> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22: stop flag, as in map() and ParallelIteratorIntStream.filter(): set by a failing predicate
        // and by close(). Without it a worker kept testing its remaining elements until its next match - with a selective
        // predicate the rest of its slice - after a sibling's failure or after the stream was closed.
        final MutableBoolean stopped = MutableBoolean.of(false);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new IntIterator() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private int next;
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
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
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
                });
            }
        } else {
            // long, not int: idle workers keep incrementing past toIndex, so an int cursor could wrap back into range.
            // Lock-free on purpose: a synchronized cursor would serialize every worker on each element.
            final AtomicLong cursor = new AtomicLong(fromIndex);
            // deep review 2026-12-04 G24: a worker claims a run of `chunk` consecutive indices per step (see
            // iteratorSplitChunkSize), as the terminal operations do. One contended update per element was most of the cost
            // of a selective filter, whose rejected elements never reach the buffer (about 4-5x slower).
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new IntIterator() {
                    private int cur = 0; // [cur, end): the indices this worker has claimed and not tested yet
                    private int end = 0;
                    private int next;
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
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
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
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel stream of elements that match the predicate until a worker observes a
     * non-matching element. If the stream can be processed sequentially, delegates to the
     * sequential implementation; otherwise evaluates the predicate on worker threads, which
     * pass the retained elements to the returned stream through a bounded primitive buffer
     * without boxing.
     *
     * <p><b>&#9888;&#65039; Parallel streams:</b> this operation does not guarantee encounter-order prefix
     * semantics; later matching elements may be returned.
     *
     * <p>Every element that precedes the first non-matching element is retained (unless the stream fails or is closed
     * first): the workers claim the indexes in encounter order, and an index that has been claimed is still tested, and
     * its element retained, after another worker has found a non-matching element.
     *
     * @param predicate a non-interfering, stateless predicate applied to elements
     * @return a new parallel {@code IntStream} of the elements selected by the parallel {@code takeWhile} operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public IntStream takeWhile(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.takeWhile(predicate);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<IntIterator> iters = new ArrayList<>(threadNum);
        final AtomicBoolean hasMore = new AtomicBoolean(true);
        final MutableBoolean stopped = MutableBoolean.of(false);
        final AtomicLong cursor = new AtomicLong(fromIndex);

        for (int i = 0; i < threadNum; i++) {
            iters.add(new IntIterator() {
                private int next;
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

                        final int candidate = elements[(int) idx];

                        try {
                            if (predicate.test(candidate)) {
                                if (stopped.isFalse()) {
                                    next = candidate;
                                    hasNext = true;
                                }
                            } else {
                                hasMore.set(false);
                            }
                        } catch (final Throwable e) {
                            hasMore.set(false);
                            stopped.setTrue();
                            throw e;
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
            });
        }

        final Runnable stopWorkers = () -> {
            stopped.setTrue();
            hasMore.set(false);
            cursor.set(toIndex);
        };
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopWorkers, closeHandlersForNewStream(closeHandlers()), true);

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel stream after dropping the leading elements that match the predicate.
     * If the stream can be processed sequentially, delegates to the sequential implementation;
     * otherwise the leading run is dropped by one worker thread at a time, which holds the lock of the
     * shared cursor while it tests the elements (the predicate calls are serialized, so exactly the
     * leading run is dropped, as in a sequential stream). From the first non-matching element on, the
     * workers take the remaining elements without testing them and pass them to the returned stream
     * through a bounded primitive buffer without boxing.
     *
     * <p>The first non-matching element and all remaining elements are retained, but their output
     * order is not guaranteed to match the source encounter order.
     *
     * @param predicate a non-interfering, stateless predicate applied to the leading elements
     * @return a new parallel {@code IntStream} of the elements selected by the parallel {@code dropWhile} operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public IntStream dropWhile(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.dropWhile(predicate);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<IntIterator> iters = new ArrayList<>(threadNum);
        final boolean[] dropped = { false };
        final MutableInt cursor = MutableInt.of(fromIndex);
        // deep review 2026-11-27 G22: set by close(), as in ParallelIteratorIntStream.dropWhile(): a worker dropping a long
        // matching prefix kept calling the predicate (holding the cursor monitor) after the stream was closed.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < threadNum; i++) {
            iters.add(new IntIterator() {
                private int next;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext && stopped.isFalse()) {
                        // Hold the cursor monitor across the entire sequential prefix-drop so waiting workers neither
                        // contend per dropped element nor advance past a failing prefix element if predicate throws.
                        synchronized (cursor) {
                            if (dropped[0]) {
                                if (cursor.value() < toIndex) {
                                    next = elements[cursor.getAndIncrement()];
                                    hasNext = true;
                                }
                            } else {
                                while (cursor.value() < toIndex && stopped.isFalse()) {
                                    next = elements[cursor.getAndIncrement()];

                                    try {
                                        if (!predicate.test(next)) {
                                            hasNext = true;
                                            dropped[0] = true;
                                            break;
                                        }
                                    } catch (final Throwable e) {
                                        cursor.setValue(toIndex);
                                        throw e;
                                    }
                                }
                            }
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
            });
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel stream consisting of results of applying the given mapper to each element.
     * If the stream can be processed sequentially, delegates to the sequential implementation;
     * otherwise applies the mapper on worker threads, which pass the results to the returned stream
     * through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code IntStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream map(final IntUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.map(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<IntIterator> iters = new ArrayList<>(threadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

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
                        return stopped.isFalse() && cursor < to;
                    }

                    @Override
                    public int nextInt() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        try {
                            return mapper.applyAsInt(elements[cursor++]);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new IntIterator() {
                    private int next;
                    private boolean hasNext;

                    @Override
                    public boolean hasNext() {
                        if (!hasNext && stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                                hasNext = true;
                            }
                        }

                        return hasNext;
                    }

                    @Override
                    public int nextInt() {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return mapper.applyAsInt(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel {@code CharStream} consisting of results of applying the given mapper
     * to each element. If the stream can be processed sequentially, delegates to the sequential
     * implementation; otherwise applies the mapper on worker threads, which pass the results to
     * the returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code CharStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream mapToChar(final IntToCharFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToChar(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<CharIterator> iters = new ArrayList<>(threadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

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
                        return stopped.isFalse() && cursor < to;
                    }

                    @Override
                    public char nextChar() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        try {
                            return mapper.applyAsChar(elements[cursor++]);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new CharIterator() {
                    private int next;
                    private boolean hasNext;

                    @Override
                    public boolean hasNext() {
                        if (!hasNext && stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                                hasNext = true;
                            }
                        }

                        return hasNext;
                    }

                    @Override
                    public char nextChar() {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return mapper.applyAsChar(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorCharStream(ParallelPrimitiveBuffer.concatChar(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel {@code ByteStream} consisting of results of applying the given mapper
     * to each element. If the stream can be processed sequentially, delegates to the sequential
     * implementation; otherwise applies the mapper on worker threads, which pass the results to
     * the returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code ByteStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream mapToByte(final IntToByteFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToByte(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<ByteIterator> iters = new ArrayList<>(threadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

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
                        return stopped.isFalse() && cursor < to;
                    }

                    @Override
                    public byte nextByte() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        try {
                            return mapper.applyAsByte(elements[cursor++]);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ByteIterator() {
                    private int next;
                    private boolean hasNext;

                    @Override
                    public boolean hasNext() {
                        if (!hasNext && stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                                hasNext = true;
                            }
                        }

                        return hasNext;
                    }

                    @Override
                    public byte nextByte() {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return mapper.applyAsByte(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorByteStream(ParallelPrimitiveBuffer.concatByte(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel {@code ShortStream} consisting of results of applying the given mapper
     * to each element. If the stream can be processed sequentially, delegates to the sequential
     * implementation; otherwise applies the mapper on worker threads, which pass the results to
     * the returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code ShortStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream mapToShort(final IntToShortFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToShort(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<ShortIterator> iters = new ArrayList<>(threadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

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
                        return stopped.isFalse() && cursor < to;
                    }

                    @Override
                    public short nextShort() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        try {
                            return mapper.applyAsShort(elements[cursor++]);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ShortIterator() {
                    private int next;
                    private boolean hasNext;

                    @Override
                    public boolean hasNext() {
                        if (!hasNext && stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                                hasNext = true;
                            }
                        }

                        return hasNext;
                    }

                    @Override
                    public short nextShort() {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return mapper.applyAsShort(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorShortStream(ParallelPrimitiveBuffer.concatShort(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel {@code LongStream} consisting of results of applying the given mapper
     * to each element. If the stream can be processed sequentially, delegates to the sequential
     * implementation; otherwise applies the mapper on worker threads, which pass the results to
     * the returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code LongStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream mapToLong(final IntToLongFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToLong(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<LongIterator> iters = new ArrayList<>(threadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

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
                        return stopped.isFalse() && cursor < to;
                    }

                    @Override
                    public long nextLong() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        try {
                            return mapper.applyAsLong(elements[cursor++]);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new LongIterator() {
                    private int next;
                    private boolean hasNext;

                    @Override
                    public boolean hasNext() {
                        if (!hasNext && stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                                hasNext = true;
                            }
                        }

                        return hasNext;
                    }

                    @Override
                    public long nextLong() {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return mapper.applyAsLong(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorLongStream(ParallelPrimitiveBuffer.concatLong(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel {@code FloatStream} consisting of results of applying the given mapper
     * to each element. If the stream can be processed sequentially, delegates to the sequential
     * implementation; otherwise applies the mapper on worker threads, which pass the results to
     * the returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code FloatStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream mapToFloat(final IntToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToFloat(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<FloatIterator> iters = new ArrayList<>(threadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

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
                        return stopped.isFalse() && cursor < to;
                    }

                    @Override
                    public float nextFloat() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        try {
                            return mapper.applyAsFloat(elements[cursor++]);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new FloatIterator() {
                    private int next;
                    private boolean hasNext;

                    @Override
                    public boolean hasNext() {
                        if (!hasNext && stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                                hasNext = true;
                            }
                        }

                        return hasNext;
                    }

                    @Override
                    public float nextFloat() {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return mapper.applyAsFloat(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorFloatStream(ParallelPrimitiveBuffer.concatFloat(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel {@code DoubleStream} consisting of results of applying the given mapper
     * to each element. If the stream can be processed sequentially, delegates to the sequential
     * implementation; otherwise applies the mapper on worker threads, which pass the results to
     * the returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code DoubleStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream mapToDouble(final IntToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToDouble(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<DoubleIterator> iters = new ArrayList<>(threadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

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
                        return stopped.isFalse() && cursor < to;
                    }

                    @Override
                    public double nextDouble() throws NoSuchElementException {
                        if (cursor >= to) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        try {
                            return mapper.applyAsDouble(elements[cursor++]);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new DoubleIterator() {
                    private int next;
                    private boolean hasNext;

                    @Override
                    public boolean hasNext() {
                        if (!hasNext && stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                                hasNext = true;
                            }
                        }

                        return hasNext;
                    }

                    @Override
                    public double nextDouble() {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return mapper.applyAsDouble(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorDoubleStream(ParallelPrimitiveBuffer.concatDouble(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel object {@code Stream} consisting of results of applying the given mapper
     * to each element. If the stream can be processed sequentially, delegates to the sequential
     * implementation; otherwise applies the mapper to the primitive elements on worker threads,
     * which pass the mapped objects to the returned stream through a bounded buffer.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code Stream} of mapped objects
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> mapToObj(final IntFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToObj(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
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

                        try {
                            return mapper.apply(elements[cursor++]);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {
                    private int next;
                    private boolean ready;

                    @Override
                    public boolean hasNext() {
                        if (!ready && stopped.isFalse()) {
                            final long idx = cursor.getAndIncrement();

                            if (idx < toIndex) {
                                next = elements[(int) idx];
                                ready = true;
                            }
                        }

                        return ready;
                    }

                    @Override
                    public T next() throws NoSuchElementException {
                        if (!ready && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        ready = false;

                        try {
                            return mapper.apply(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel stream consisting of the results of replacing each element with the
     * contents of the mapped stream. If the stream can be processed sequentially, delegates to
     * the sequential {@code flatMap} wrapped in a parallel iterator stream; otherwise
     * flat-maps on worker threads, which pass the flattened elements to the returned stream
     * through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns an {@code IntStream} for each element
     * @return a new parallel {@code IntStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMap(final IntFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMap(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<IntIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22 (as G25 for the long streams): stop flag, as in ParallelIteratorIntStream.flatMap(): set by
        // any failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers
        // (closeResource() marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its
        // remaining elements until one of them produced a value: with mappers returning empty streams, the rest of its slice
        // (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the stream this method returns, for the workers' "flatMap into itself"
        // check. That stream is built on the workers, so it does not exist yet while they are created: the holder is set right after the
        // stream is created, before it is returned. No worker runs before that (the workers start on the first hasNext() of the returned
        // stream), and starting them publishes the value to them.
        final Holder<IntIteratorEx> resultIterator = new Holder<>();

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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final IntStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-2): as the sequential flatMap. This stream itself was closed by
                                    // this stage after the first mapped round ("already terminated" for the next element), and the returned
                                    // stream itself made this worker wait for the buffer it feeds (a hang). Checked before the mapped
                                    // stream is opened or adopted, so this stage neither reads nor closes it; the failure stops the sibling
                                    // workers and reaches the consumer as any worker failure does.
                                    if (mapped == ParallelArrayIntStream.this
                                            || (mapped instanceof final IteratorIntStream stream && stream.elements == resultIterator.value())) {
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

                                    if (!mappedStream.adopt(mapped)) {
                                        // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;

                                        if (mapped != null) {
                                            mapped.close();
                                        }

                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final int next;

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

                                // deep review 2026-11-30 (round 8, F-2): as in the ARRAY branch above.
                                if (mapped == ParallelArrayIntStream.this
                                        || (mapped instanceof final IteratorIntStream stream && stream.elements == resultIterator.value())) {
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

                                if (!mappedStream.adopt(mapped)) {
                                    // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;

                                    if (mapped != null) {
                                        mapped.close();
                                    }

                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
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
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel stream consisting of the results of replacing each element with the
     * elements from the mapped collection. If the stream can be processed sequentially, delegates
     * to the sequential {@code flatmap} wrapped in a parallel iterator stream; otherwise
     * flat-maps on worker threads, which unbox each collection element into a bounded primitive
     * buffer that feeds the returned stream. {@code null} or empty collections are treated as empty,
     * and {@code null} elements inside a returned collection are emitted as {@code 0}.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code Collection<Integer>} for each element
     * @return a new parallel {@code IntStream} of the flattened collection contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatmap(final IntFunction<? extends Collection<Integer>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatmap(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<IntIterator> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22: stop flag, as in ParallelIteratorIntStream.flatmap(): set by a failing mapper or collection
        // iterator and by close(). Without it a worker kept mapping its remaining elements to empty collections after a
        // sibling's failure or after the stream was closed.
        final MutableBoolean stopped = MutableBoolean.of(false);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new IntIterator() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private boolean hasNext = false;
                    private Iterator<? extends Integer> cur = null;

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (stopped.isFalse()) {
                                if (cur != null && cur.hasNext()) {
                                    hasNext = true;
                                    return true;
                                }

                                // An exhausted iterator can retain the entire mapped collection.
                                cur = null;

                                if (cursor >= to) {
                                    return false;
                                }

                                final Collection<? extends Integer> c = mapper.apply(elements[cursor++]);
                                cur = N.isEmpty(c) ? null : c.iterator();
                            }
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            cur = null;
                            throw e;
                        }

                        cur = null;
                        return false;
                    }

                    @Override
                    public int nextInt() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;
                        final Integer value;

                        try {
                            value = cur.next();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            cur = null;
                            throw e;
                        }

                        return value == null ? 0 : value;
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new IntIterator() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private Iterator<? extends Integer> cur = null;

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted && stopped.isFalse()) {
                                if (cur != null && cur.hasNext()) {
                                    hasNext = true;
                                    return true;
                                }

                                // An exhausted iterator can retain the entire mapped collection.
                                cur = null;

                                final int next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    break;
                                }

                                final Collection<? extends Integer> c = mapper.apply(next);
                                cur = N.isEmpty(c) ? null : c.iterator();
                            }
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            cur = null;
                            throw e;
                        }

                        cur = null;
                        return false;
                    }

                    @Override
                    public int nextInt() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;
                        final Integer value;

                        try {
                            value = cur.next();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            cur = null;
                            throw e;
                        }

                        return value == null ? 0 : value;
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel stream consisting of the results of replacing each element with the contents of the mapped
     * int array. If the stream can be processed sequentially, delegates to the array-backed {@code flatMapArray}
     * (which indexes each mapped array directly and keeps this stream's parallel settings); otherwise flat-maps on
     * worker threads, which pass the flattened elements to the returned stream through a bounded primitive buffer
     * without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns an {@code int[]} for each element
     * @return a new parallel {@code IntStream} of the flattened array contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapArray(final IntFunction<int[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapArray(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<IntIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22: stop flag, as in ParallelIteratorIntStream.flatMapArray(): set by a failing mapper and by
        // close(), and read only when a worker needs its next array (no per-element cost). Without it a worker kept mapping
        // its remaining elements to empty arrays after a sibling's failure or after the stream was closed.
        final MutableBoolean stopped = MutableBoolean.of(false);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            // Rounding sliceSize up can leave trailing slices empty; start only the non-empty ones (the range is non-empty here).
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new IntIteratorEx() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private int[] cur = null;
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
                        } catch (final Throwable e) {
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
                    public int nextInt() throws NoSuchElementException {
                        if (idx >= len && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final int ret = cur[idx++];

                        if (idx >= len) {
                            cur = null;
                        }

                        return ret;
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new IntIteratorEx() {
                    private boolean exhausted = false;
                    // Index the mapped array directly (as the sequential flatMapArray does) instead of wrapping each
                    // one in an IntIterator: that wrapper was the only per-source-element allocation of this worker.
                    private int[] cur = null;
                    private int len = 0;
                    private int idx = 0;

                    @Override
                    public boolean hasNext() {
                        try {
                            while (idx >= len && !exhausted && stopped.isFalse()) {
                                cur = null;
                                final int next;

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
                        } catch (final Throwable e) {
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
                    public int nextInt() throws NoSuchElementException {
                        if (idx >= len && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final int ret = cur[idx++];

                        if (idx >= len) {
                            cur = null;
                        }

                        return ret;
                    }
                });
            }
        }

        // Mapped arrays hold no closeable resources, so there is no closeResource(): close() only sets the shared stop flag and
        // never writes the worker-owned fields (cur/len/idx) from the closing thread.
        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel {@code CharStream} consisting of the results of replacing each element with
     * the contents of the mapped {@code CharStream}. If the stream can be processed sequentially,
     * delegates to the sequential {@code flatMapToChar} wrapped in a parallel iterator stream;
     * otherwise flat-maps on worker threads, which pass the flattened elements to the returned
     * stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code CharStream} for each element
     * @return a new parallel {@code CharStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatMapToChar(final IntFunction<? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToChar(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<CharIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22 (as G25 for the long streams): stop flag, as in ParallelIteratorIntStream.flatMap(): set by
        // any failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers
        // (closeResource() marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its
        // remaining elements until one of them produced a value: with mappers returning empty streams, the rest of its slice
        // (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<CharIteratorEx> resultIterator = new Holder<>();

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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final CharStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before),
                                    // checked as in flatMap above; a mapped stream of another type cannot be the upstream.
                                    if (mapped instanceof final IteratorCharStream stream && stream.elements == resultIterator.value()) {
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

                                    if (!mappedStream.adopt(mapped)) {
                                        // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;

                                        if (mapped != null) {
                                            mapped.close();
                                        }

                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final int next;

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

                                // deep review 2026-11-30 (round 8, F-2): as in the ARRAY branch above.
                                if (mapped instanceof final IteratorCharStream stream && stream.elements == resultIterator.value()) {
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

                                if (!mappedStream.adopt(mapped)) {
                                    // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;

                                    if (mapped != null) {
                                        mapped.close();
                                    }

                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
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
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel {@code ByteStream} consisting of the results of replacing each element with
     * the contents of the mapped {@code ByteStream}. If the stream can be processed sequentially,
     * delegates to the sequential {@code flatMapToByte} wrapped in a parallel iterator stream;
     * otherwise flat-maps on worker threads, which pass the flattened elements to the returned
     * stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code ByteStream} for each element
     * @return a new parallel {@code ByteStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream flatMapToByte(final IntFunction<? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToByte(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<ByteIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22 (as G25 for the long streams): stop flag, as in ParallelIteratorIntStream.flatMap(): set by
        // any failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers
        // (closeResource() marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its
        // remaining elements until one of them produced a value: with mappers returning empty streams, the rest of its slice
        // (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<ByteIteratorEx> resultIterator = new Holder<>();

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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final ByteStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before),
                                    // checked as in flatMap above; a mapped stream of another type cannot be the upstream.
                                    if (mapped instanceof final IteratorByteStream stream && stream.elements == resultIterator.value()) {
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

                                    if (!mappedStream.adopt(mapped)) {
                                        // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;

                                        if (mapped != null) {
                                            mapped.close();
                                        }

                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final int next;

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

                                // deep review 2026-11-30 (round 8, F-2): as in the ARRAY branch above.
                                if (mapped instanceof final IteratorByteStream stream && stream.elements == resultIterator.value()) {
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

                                if (!mappedStream.adopt(mapped)) {
                                    // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;

                                    if (mapped != null) {
                                        mapped.close();
                                    }

                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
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
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel {@code ShortStream} consisting of the results of replacing each element with
     * the contents of the mapped {@code ShortStream}. If the stream can be processed sequentially,
     * delegates to the sequential {@code flatMapToShort} wrapped in a parallel iterator stream;
     * otherwise flat-maps on worker threads, which pass the flattened elements to the returned stream
     * through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code ShortStream} for each element
     * @return a new parallel {@code ShortStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream flatMapToShort(final IntFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToShort(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<ShortIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22 (as G25 for the long streams): stop flag, as in ParallelIteratorIntStream.flatMap(): set by
        // any failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers
        // (closeResource() marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its
        // remaining elements until one of them produced a value: with mappers returning empty streams, the rest of its slice
        // (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<ShortIteratorEx> resultIterator = new Holder<>();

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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final ShortStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before),
                                    // checked as in flatMap above; a mapped stream of another type cannot be the upstream.
                                    if (mapped instanceof final IteratorShortStream stream && stream.elements == resultIterator.value()) {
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

                                    if (!mappedStream.adopt(mapped)) {
                                        // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;

                                        if (mapped != null) {
                                            mapped.close();
                                        }

                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final int next;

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

                                // deep review 2026-11-30 (round 8, F-2): as in the ARRAY branch above.
                                if (mapped instanceof final IteratorShortStream stream && stream.elements == resultIterator.value()) {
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

                                if (!mappedStream.adopt(mapped)) {
                                    // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;

                                    if (mapped != null) {
                                        mapped.close();
                                    }

                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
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
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel {@code LongStream} consisting of the results of replacing each element with
     * the contents of the mapped {@code LongStream}. If the stream can be processed sequentially,
     * delegates to the sequential {@code flatMapToLong} wrapped in a parallel iterator stream;
     * otherwise flat-maps on worker threads, which pass the flattened elements to the returned
     * stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code LongStream} for each element
     * @return a new parallel {@code LongStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream flatMapToLong(final IntFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToLong(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<LongIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22 (as G25 for the long streams): stop flag, as in ParallelIteratorIntStream.flatMap(): set by
        // any failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers
        // (closeResource() marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its
        // remaining elements until one of them produced a value: with mappers returning empty streams, the rest of its slice
        // (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<LongIteratorEx> resultIterator = new Holder<>();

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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final LongStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before),
                                    // checked as in flatMap above; a mapped stream of another type cannot be the upstream.
                                    if (mapped instanceof final IteratorLongStream stream && stream.elements == resultIterator.value()) {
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

                                    if (!mappedStream.adopt(mapped)) {
                                        // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;

                                        if (mapped != null) {
                                            mapped.close();
                                        }

                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final int next;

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

                                // deep review 2026-11-30 (round 8, F-2): as in the ARRAY branch above.
                                if (mapped instanceof final IteratorLongStream stream && stream.elements == resultIterator.value()) {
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

                                if (!mappedStream.adopt(mapped)) {
                                    // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;

                                    if (mapped != null) {
                                        mapped.close();
                                    }

                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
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
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel {@code FloatStream} consisting of the results of replacing each element with
     * the contents of the mapped {@code FloatStream}. If the stream can be processed sequentially,
     * delegates to the sequential {@code flatMapToFloat} wrapped in a parallel iterator stream;
     * otherwise flat-maps on worker threads, which pass the flattened elements to the returned stream
     * through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code FloatStream} for each element
     * @return a new parallel {@code FloatStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream flatMapToFloat(final IntFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToFloat(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<FloatIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22 (as G25 for the long streams): stop flag, as in ParallelIteratorIntStream.flatMap(): set by
        // any failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers
        // (closeResource() marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its
        // remaining elements until one of them produced a value: with mappers returning empty streams, the rest of its slice
        // (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<FloatIteratorEx> resultIterator = new Holder<>();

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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final FloatStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before),
                                    // checked as in flatMap above; a mapped stream of another type cannot be the upstream.
                                    if (mapped instanceof final IteratorFloatStream stream && stream.elements == resultIterator.value()) {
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

                                    if (!mappedStream.adopt(mapped)) {
                                        // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;

                                        if (mapped != null) {
                                            mapped.close();
                                        }

                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final int next;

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

                                // deep review 2026-11-30 (round 8, F-2): as in the ARRAY branch above.
                                if (mapped instanceof final IteratorFloatStream stream && stream.elements == resultIterator.value()) {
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

                                if (!mappedStream.adopt(mapped)) {
                                    // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;

                                    if (mapped != null) {
                                        mapped.close();
                                    }

                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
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
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel {@code DoubleStream} consisting of the results of replacing each element with
     * the contents of the mapped {@code DoubleStream}. If the stream can be processed sequentially,
     * delegates to the sequential {@code flatMapToDouble} wrapped in a parallel iterator stream;
     * otherwise flat-maps on worker threads, which pass the flattened elements to the returned stream
     * through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code DoubleStream} for each element
     * @return a new parallel {@code DoubleStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream flatMapToDouble(final IntFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToDouble(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<DoubleIteratorEx> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22 (as G25 for the long streams): stop flag, as in ParallelIteratorIntStream.flatMap(): set by
        // any failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers
        // (closeResource() marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its
        // remaining elements until one of them produced a value: with mappers returning empty streams, the rest of its slice
        // (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<DoubleIteratorEx> resultIterator = new Holder<>();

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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final DoubleStream mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before),
                                    // checked as in flatMap above; a mapped stream of another type cannot be the upstream.
                                    if (mapped instanceof final IteratorDoubleStream stream && stream.elements == resultIterator.value()) {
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

                                    if (!mappedStream.adopt(mapped)) {
                                        // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;

                                        if (mapped != null) {
                                            mapped.close();
                                        }

                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final int next;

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

                                // deep review 2026-11-30 (round 8, F-2): as in the ARRAY branch above.
                                if (mapped instanceof final IteratorDoubleStream stream && stream.elements == resultIterator.value()) {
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

                                if (!mappedStream.adopt(mapped)) {
                                    // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;

                                    if (mapped != null) {
                                        mapped.close();
                                    }

                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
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
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel object {@code Stream} consisting of the results of replacing each element
     * with the contents of the mapped {@code Stream}. If the stream can be processed sequentially,
     * delegates to the sequential {@code flatMapToObj} wrapped in a parallel iterator stream;
     * otherwise flat-maps the primitive elements on worker threads, which pass the elements of the
     * mapped streams to the returned stream through a bounded buffer.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that returns a {@code Stream<T>} for each element
     * @return a new parallel object {@code Stream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final IntFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToObj(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<ObjIteratorEx<T>> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22 (as G25 for the long streams): stop flag, as in ParallelIteratorIntStream.flatMap(): set by
        // any failure of a worker (mapper, mapped stream, its iterator or its close). close() already stopped the workers
        // (closeResource() marks their MappedStreamHolder closed), but after a sibling's failure a worker kept mapping its
        // remaining elements until one of them produced a value: with mappers returning empty streams, the rest of its slice
        // (ARRAY) or of the array (ITERATOR).
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<ObjIteratorEx<T>> resultIterator = new Holder<>();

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
                    private Iterator<? extends T> cur = null;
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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    cursor = to;
                                    cur = null;
                                    break;
                                }

                                if (cursor < to) {
                                    @SuppressWarnings("resource")
                                    final Stream<? extends T> mapped = mapper.apply(elements[cursor++]);

                                    // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before),
                                    // checked as in flatMap above; a mapped stream of another type cannot be the upstream.
                                    if (mapped instanceof final IteratorStream<?> stream && stream.elements == resultIterator.value()) {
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

                                    if (!mappedStream.adopt(mapped)) {
                                        // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                        cursor = to;
                                        cur = null;

                                        if (mapped != null) {
                                            mapped.close();
                                        }

                                        break;
                                    }
                                } else {
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public T next() throws NoSuchElementException {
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
                            hasNext = false;
                            cur = null;
                        }

                        mappedStream.close(noMoreAdoptions);
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private Iterator<? extends T> cur = null;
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

                                    closeMappedStream();
                                }

                                // Stop calling the mapper once this stream is closed or a sibling worker failed (stopped); otherwise the
                                // worker keeps mapping its remaining elements.
                                if (stopped.isTrue() || mappedStream.isClosed()) {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                final int next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }

                                @SuppressWarnings("resource")
                                final Stream<? extends T> mapped = mapper.apply(next);

                                // deep review 2026-11-30 (round 8, F-2): as in the ARRAY branch above.
                                if (mapped instanceof final IteratorStream<?> stream && stream.elements == resultIterator.value()) {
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

                                if (!mappedStream.adopt(mapped)) {
                                    // Clear worker state before close() so a throwing close handler never leaves cur dangling.
                                    exhausted = true;
                                    cur = null;

                                    if (mapped != null) {
                                        mapped.close();
                                    }

                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            // Any failure of this worker stops its siblings (the ring reports the first failure).
                            stopped.setTrue();
                            throw e;
                        }

                        return false;
                    }

                    @Override
                    public T next() throws NoSuchElementException {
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
                        closeMappedStream(false);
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
                            // Only the owning worker may clear worker-owned cursor state; closeResource() runs on the closing thread.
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

        final Stream<T> result = new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel object {@code Stream} consisting of the elements of the arrays that the mapper returns for the
     * elements of this stream. If the stream can be processed sequentially (one thread or at most one element), each
     * mapped array is read in place without worker threads; otherwise worker threads index the mapped arrays directly and
     * pass their elements to the returned stream through a bounded buffer.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that returns an array for each element
     * @return a new parallel object {@code Stream} of the flattened array contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapArrayToObj(final IntFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            final ObjIteratorEx<T> iter = new ObjIteratorEx<>() {
                private int cursor = fromIndex;
                private T[] cur = null;
                private int len = 0;
                private int idx = 0;
                // Deliberately a plain field (no per-element volatile read), as in the sequential flatMapArray/flatMapArrayToObj.
                private boolean closed = false;

                @Override
                public boolean hasNext() {
                    while (idx >= len && !closed) {
                        cur = null;

                        if (cursor < toIndex) {
                            cur = mapper.apply(elements[cursor++]);
                            len = N.len(cur);
                            idx = 0;
                        } else {
                            break;
                        }
                    }

                    if (closed) {
                        cur = null;
                        idx = 0;
                        len = 0;
                        return false;
                    }

                    return idx < len;
                }

                @Override
                public T next() throws NoSuchElementException {
                    if (closed || (idx >= len && !hasNext())) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T[] a = cur;

                    if (a == null) { // cleared by a close() from another thread
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T ret = a[idx++];

                    if (idx >= len) {
                        cur = null;
                    }

                    return ret;
                }

                @Override
                public void closeResource() {
                    closed = true;
                    // Review 2026-11-28: release the mapped array too, so an iterator kept after close() retains nothing.
                    cur = null;
                    // idx is left as is: a close() racing with next() must not reset it and make next() re-emit element 0.
                    len = 0;
                }
            };

            return newStream(iter, false, null, mergeCloseHandlers(iter::closeResource, closeHandlers(), true));
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<ObjIteratorEx<T>> iters = new ArrayList<>(threadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        if (splitStrategy == SplitStrategy.ARRAY) {
            final int sliceSize = (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1);
            final int sliceCount = (toIndex - fromIndex - 1) / sliceSize + 1;

            for (int i = 0; i < sliceCount; i++) {
                final int sliceIndex = i;
                iters.add(new ObjIteratorEx<>() {
                    private int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    private final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);
                    private T[] cur = null;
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
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            cur = null;
                            len = 0;
                            idx = 0;
                            throw e;
                        }

                        if (idx < len) {
                            return true;
                        }

                        cur = null;
                        return false;
                    }

                    @Override
                    public T next() throws NoSuchElementException {
                        if (idx >= len && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T ret = cur[idx++];

                        if (idx >= len) {
                            cur = null;
                        }

                        return ret;
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {
                    private boolean exhausted = false;
                    private T[] cur = null;
                    private int len = 0;
                    private int idx = 0;

                    @Override
                    public boolean hasNext() {
                        try {
                            while (idx >= len && !exhausted && stopped.isFalse()) {
                                cur = null;
                                final int next;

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
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            cur = null;
                            len = 0;
                            idx = 0;
                            throw e;
                        }

                        if (idx < len) {
                            return true;
                        }

                        cur = null;
                        return false;
                    }

                    @Override
                    public T next() throws NoSuchElementException {
                        if (idx >= len && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        final T ret = cur[idx++];

                        if (idx >= len) {
                            cur = null;
                        }

                        return ret;
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel object {@code Stream} consisting of the results of replacing each element
     * with the contents of the mapped collection. If the stream can be processed sequentially,
     * delegates to the sequential {@code flatmapToObj} wrapped in a parallel iterator stream;
     * otherwise flat-maps the primitive elements on worker threads, which pass the elements of the
     * mapped collections to the returned stream through a bounded buffer.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that returns a {@code Collection<? extends T>} for each element
     * @return a new parallel object {@code Stream} of the flattened collection contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatmapToObj(final IntFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatmapToObj(mapper);
        }

        final int threadNum = N.min(maxThreadNum, toIndex - fromIndex);
        final List<ObjIteratorEx<T>> iters = new ArrayList<>(threadNum);
        // deep review 2026-11-27 G22: stop flag, as in flatmap() and ParallelIteratorIntStream.flatmapToObj().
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
                    private Iterator<? extends T> cur = null;

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (stopped.isFalse()) {
                                if (cur != null && cur.hasNext()) {
                                    hasNext = true;
                                    return true;
                                }

                                // An exhausted iterator can retain the entire mapped collection.
                                cur = null;

                                if (cursor >= to) {
                                    return false;
                                }

                                final Collection<? extends T> c = mapper.apply(elements[cursor++]);
                                cur = N.isEmpty(c) ? null : c.iterator();
                            }
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            cur = null;
                            throw e;
                        }

                        cur = null;
                        return false;
                    }

                    @Override
                    public T next() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.next();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            cur = null;
                            throw e;
                        }
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);

            for (int i = 0; i < threadNum; i++) {
                iters.add(new ObjIteratorEx<>() {
                    private boolean exhausted = false;
                    private boolean hasNext = false;
                    private Iterator<? extends T> cur = null;

                    @Override
                    public boolean hasNext() {
                        if (hasNext) {
                            return true;
                        }

                        try {
                            while (!exhausted && stopped.isFalse()) {
                                if (cur != null && cur.hasNext()) {
                                    hasNext = true;
                                    return true;
                                }

                                // An exhausted iterator can retain the entire mapped collection.
                                cur = null;

                                final int next;

                                final long idx = cursor.getAndIncrement();

                                if (idx < toIndex) {
                                    next = elements[(int) idx];
                                } else {
                                    exhausted = true;
                                    break;
                                }

                                final Collection<? extends T> c = mapper.apply(next);
                                cur = N.isEmpty(c) ? null : c.iterator();
                            }
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            cur = null;
                            throw e;
                        }

                        cur = null;
                        return false;
                    }

                    @Override
                    public T next() throws NoSuchElementException {
                        if (!hasNext && !hasNext()) {
                            throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                        }

                        hasNext = false;

                        try {
                            return cur.next();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            cur = null;
                            throw e;
                        }
                    }
                });
            }
        }

        final Deque<LocalRunnable> newCloseHandlers = closeHandlersForNewStream(mergeCloseHandlers(stopped::setTrue, closeHandlers(), true));

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
    }

    /**
     * Returns a parallel stream that applies the given action to each element. The action is invoked
     * on the worker threads, possibly concurrently, when a worker takes an element from the array.
     * The workers run ahead of the downstream consumer by up to the bounded buffer between them, so
     * a short-circuiting downstream operation (for example {@code limit(1)}) does not restrict the
     * action to the elements it consumes. This method is primarily used for debugging.
     *
     * <p>If the stream can be processed sequentially, delegates to the sequential implementation,
     * which applies the action only to the elements the downstream operation pulls.
     *
     * @param action a non-interfering action to perform on each element
     * @return a new parallel {@code IntStream} with the side-effecting action attached
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public IntStream onEach(final IntConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.onEach(action);
        }

        return map(value -> {
            action.accept(value);
            return value;
        });
    }

    /**
     * Performs the given action on each element of this stream in parallel. The array is
     * divided into slices (when using {@code ARRAY} splitStrategy) or the threads take the elements
     * in small runs of consecutive indices from a shared lock-free cursor (when using {@code ITERATOR}
     * splitStrategy), with each thread processing its assigned elements concurrently.
     *
     * <p>The encounter order of action invocations is not guaranteed. Once the action throws,
     * the workers stop taking further elements, so some elements may never be processed; after
     * all workers have finished, the first exception is rethrown and any later ones are added to
     * it as suppressed exceptions.
     *
     * @param <E> the type of exception the action may throw
     * @param action a non-interfering action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws E if the action throws an exception
     */
    @Override
    public <E extends Exception> void forEach(final Throwables.IntConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            super.forEach(action);
            return;
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(taskCount);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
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

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Collects elements of this stream into a {@code Map} in parallel by applying the given
     * key and value mapper functions. If the stream can be processed sequentially, delegates
     * to the sequential implementation; otherwise partitions work directly over the primitive
     * backing array without boxing source elements.
     *
     * <p>With {@link BaseStream.SplitStrategy#ARRAY}, each thread populates a partial map from its
     * contiguous slice and partial maps are merged in slice order, so encounter order is preserved
     * for {@code mergeFunction}. With the default {@link BaseStream.SplitStrategy#ITERATOR}, threads
     * take the elements in small runs of consecutive indices from a shared cursor, so colliding values
     * may reach {@code mergeFunction} in any order and {@code mergeFunction} should be commutative as
     * well as associative.
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @param <M> the type of the resulting map
     * @param <E> the type of exception thrown by the key mapper
     * @param <E2> the type of exception thrown by the value mapper
     * @param keyMapper a non-interfering, stateless function to produce map keys
     * @param valueMapper a non-interfering, stateless function to produce map values
     * @param mergeFunction a merge function used to resolve key collisions
     * @param mapFactory a supplier providing a new empty map into which results are inserted
     * @return a {@code Map} whose keys and values are derived from this stream's elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, or
     *         {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}, if {@code keyMapper} returns
     *         {@code null} and the map does not permit {@code null} keys, or if {@code valueMapper} returns
     *         {@code null} and the map does not permit {@code null} values.
     * @throws E if the key mapper throws an exception
     * @throws E2 if the value mapper throws an exception
     */
    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.IntFunction<? extends K, E> keyMapper,
            final Throwables.IntFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.toMap(keyMapper, valueMapper, mergeFunction, mapFactory);
        }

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
                            final int val = elements[cursor++];
                            Collectors.merge(map, keyMapper.apply(val), valueMapper.apply(val), mergeFunction);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        } else {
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

                            final int next = elements[cur++];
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
     * Groups elements of this stream into a {@code Map} in parallel, using the key mapper to
     * classify elements and the downstream collector to reduce grouped elements. If the stream
     * can be processed sequentially, delegates to the sequential implementation; otherwise
     * partitions work directly over the primitive backing array, boxing each element only when
     * feeding the downstream accumulator.
     *
     * <p>With {@link BaseStream.SplitStrategy#ARRAY}, each thread groups its contiguous slice and
     * partial maps are combined in slice order, so encounter order is preserved. With the default
     * {@link BaseStream.SplitStrategy#ITERATOR}, threads take the elements in small runs of
     * consecutive indices from a shared cursor, so an order-sensitive downstream result (for example
     * {@code Collectors.toList()}) may not follow the encounter order.
     *
     * @param <K> the type of the keys in the resulting map
     * @param <D> the type of the downstream reduction result
     * @param <M> the type of the resulting map
     * @param <E> the type of exception the key mapper may throw
     * @param keyMapper a non-interfering, stateless function to classify elements into groups; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream a {@code Collector} used to collect elements in each group
     * @param mapFactory a supplier providing a new empty map into which results are inserted
     * @return a {@code Map} grouping elements by the classifier with values aggregated by the downstream collector
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream}, or {@code mapFactory} is {@code null}.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if the key mapper throws an exception
     */
    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.IntFunction<? extends K, E> keyMapper,
            final Collector<? super Integer, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.groupTo(keyMapper, downstream, mapFactory);
        }

        final boolean isIdentityFinish;
        final Supplier<Object> downstreamSupplier;
        final BiConsumer<Object, ? super Integer> downstreamAccumulator;
        final BinaryOperator<Object> downstreamCombiner;
        final Function<Object, D> downstreamFinisher;

        // Accessor failures happen before workers exist, so close the source here.
        try {
            final Set<Collector.Characteristics> characteristics = downstream.characteristics();
            isIdentityFinish = N.notEmpty(characteristics) && characteristics.contains(Collector.Characteristics.IDENTITY_FINISH);
            downstreamSupplier = (Supplier<Object>) downstream.supplier();
            downstreamAccumulator = (BiConsumer<Object, ? super Integer>) downstream.accumulator();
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
                            final int val = elements[cursor++];
                            // deep review 2026-11-30 (round 12, D1): a null key is an ordinary key, as in Seq.groupTo.
                            key = keyMapper.apply(val);
                            valueContainer = map.get(key);

                            if (valueContainer == null) {
                                valueContainer = downstreamSupplier.get();
                                map.put(key, valueContainer);
                            }

                            downstreamAccumulator.accept(valueContainer, val);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        } else {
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

                            final int next = elements[cur++];
                            // deep review 2026-11-30 (round 12, D1): a null key is an ordinary key, as in Seq.groupTo.
                            key = keyMapper.apply(next);
                            valueContainer = map.get(key);

                            if (valueContainer == null) {
                                valueContainer = downstreamSupplier.get();
                                map.put(key, valueContainer);
                            }

                            downstreamAccumulator.accept(valueContainer, next);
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
                if (intermediate == null || intermediate.isEmpty()) {
                    intermediate = partialMap;
                } else if (!partialMap.isEmpty()) {
                    for (final Map.Entry<K, Object> entry : partialMap.entrySet()) {
                        final K key = entry.getKey();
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
     * Performs a parallel reduction on elements of this stream using the provided identity value
     * and associative accumulation function. The array is partitioned across threads, each thread
     * computes a partial result, and the partial results are combined using the same accumulator.
     *
     * <p>The accumulator function must be associative to produce correct results when run in
     * parallel across multiple threads. With {@link BaseStream.SplitStrategy#ARRAY}, each thread
     * reduces one contiguous slice and the partial results are combined in slice order. With the
     * default {@link BaseStream.SplitStrategy#ITERATOR}, threads take the elements in small runs of
     * consecutive indices from a shared cursor, so each partial result covers an interleaved subset of
     * the elements; the accumulator must then also be commutative, otherwise the result can differ
     * from a sequential reduction and from run to run.
     *
     * <p>A worker that receives no element contributes no partial result: {@code identity} is folded in once per
     * worker that accumulated at least one element (and returned as is for an empty stream). With an identity that
     * is not neutral for the accumulator the result therefore depends on how many workers received elements, which
     * under {@link BaseStream.SplitStrategy#ITERATOR} depends on thread scheduling.
     *
     * @param identity the identity value for the accumulation function (also the result for empty streams)
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return the result of the parallel reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public int reduce(final int identity, final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.reduce(identity, accumulator);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(taskCount);
        final int[] partialResults = new int[taskCount];
        final boolean[] hasElements = new boolean[taskCount];
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
                    int result = identity;
                    boolean hasElement = false;
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            result = accumulator.applyAsInt(result, elements[cursor++]);
                            hasElement = true;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                        return;
                    }

                    // A worker that received no element records no partial result, so identity is folded in once per active worker.
                    if (hasElement) {
                        partialResults[sliceIndex] = result;
                        hasElements[sliceIndex] = true;
                    }
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                final int workerIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int result = identity;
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

                            result = accumulator.applyAsInt(result, elements[cur++]);
                            hasElement = true;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                        return;
                    }

                    // A worker that received no element records no partial result, so identity is folded in once per active worker.
                    if (hasElement) {
                        partialResults[workerIndex] = result;
                        hasElements[workerIndex] = true;
                    }
                });
            }
        }

        return completeAndFinishResult(futureList, eHolder, () -> {
            boolean hasValue = false;
            int result = identity;

            for (int i = 0; i < taskCount; i++) {
                if (hasElements[i]) {
                    if (!hasValue) {
                        result = partialResults[i];
                        hasValue = true;
                    } else {
                        result = accumulator.applyAsInt(result, partialResults[i]);
                    }
                }
            }

            return result;
        }, this, asyncExecutor, asyncExecutorToUse, (RuntimeException) null);
    }

    /**
     * Performs a parallel reduction on elements of this stream using the provided associative
     * accumulation function, with no identity value. The array is partitioned across threads,
     * each thread computes a partial result, and the partial results are combined using the same
     * accumulator. Returns an empty {@code OptionalInt} if the stream is empty.
     *
     * <p>The accumulator function must be associative to produce correct results when run in
     * parallel across multiple threads. With {@link BaseStream.SplitStrategy#ARRAY}, each thread
     * reduces one contiguous slice and the partial results are combined in slice order. With the
     * default {@link BaseStream.SplitStrategy#ITERATOR}, threads take the elements in small runs of
     * consecutive indices from a shared cursor, so each partial result covers an interleaved subset of
     * the elements; the accumulator must then also be commutative, otherwise the result can differ
     * from a sequential reduction and from run to run.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return an {@code OptionalInt} with the result, or empty if the stream contains no elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public OptionalInt reduce(final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.reduce(accumulator);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(taskCount);
        final int[] partialResults = new int[taskCount];
        final boolean[] hasElements = new boolean[taskCount];
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    // Also skip the slice when another worker has already failed (eHolder set): previously the
                    // worker still took its first element and only noticed the failure in the loop below.
                    if (cursor >= to || eHolder.value() != null) {
                        return;
                    }

                    int result = elements[cursor++];

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            result = accumulator.applyAsInt(result, elements[cursor++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                        return;
                    }

                    partialResults[sliceIndex] = result;
                    hasElements[sliceIndex] = true;
                });
            }
        } else {
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                final int workerIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    // Exit early when another worker has already failed (eHolder set) instead of first claiming a run
                    // of elements from the shared cursor; the partial result is discarded anyway once a failure has been recorded.
                    if (eHolder.value() != null) {
                        return;
                    }

                    final long firstBegin = cursor.getAndAdd(chunk);

                    if (firstBegin >= toIndex) {
                        return;
                    }

                    int cur = (int) firstBegin; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = (int) Math.min(firstBegin + chunk, toIndex);
                    int result = elements[cur++];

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

                            result = accumulator.applyAsInt(result, elements[cur++]);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                        return;
                    }

                    partialResults[workerIndex] = result;
                    hasElements[workerIndex] = true;
                });
            }
        }

        return completeAndFinishResult(futureList, eHolder, () -> {
            boolean hasValue = false;
            int result = 0;

            for (int i = 0; i < taskCount; i++) {
                if (hasElements[i]) {
                    if (!hasValue) {
                        result = partialResults[i];
                        hasValue = true;
                    } else {
                        result = accumulator.applyAsInt(result, partialResults[i]);
                    }
                }
            }

            return hasValue ? OptionalInt.of(result) : OptionalInt.empty();
        }, this, asyncExecutor, asyncExecutorToUse, (RuntimeException) null);
    }

    /**
     * Performs a mutable parallel reduction on elements of this stream. Each thread accumulates
     * elements into its own container created by the {@code supplier}, and the per-thread containers
     * are merged using the {@code combiner} after all threads complete.
     *
     * <p>With {@link BaseStream.SplitStrategy#ARRAY}, each container receives one contiguous slice and
     * the containers are merged in slice order, so encounter order is preserved. With the default
     * {@link BaseStream.SplitStrategy#ITERATOR}, threads take the elements in small runs of
     * consecutive indices from a shared cursor, so each container receives an interleaved subset of
     * the elements; an order-sensitive result (for example a {@code List}) may then not follow the
     * encounter order.
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new mutable result container
     * @param accumulator a non-interfering, stateless function that folds an element into a container
     * @param combiner a non-interfering, stateless function that merges two containers (used in parallel execution)
     * @return the result of the parallel mutable reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is {@code null}
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked for every container it creates,
     *         also on an empty stream; the stream is closed)
     */
    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjIntConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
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

                    // A null container is recorded like any other worker failure: execute(..) runs this worker under
                    // callWithErrorCapture, so it stops the other workers and is rethrown as the NullPointerException
                    // itself (the object streams make the same check inside their try block).
                    final R container = N.requireNonNull(supplier.get(), "supplier returned null");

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
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    // A null container is recorded like any other worker failure: execute(..) runs this worker under
                    // callWithErrorCapture, so it stops the other workers and is rethrown as the NullPointerException
                    // itself (the object streams make the same check inside their try block).
                    final R container = N.requireNonNull(supplier.get(), "supplier returned null");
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

        return completeAndCollectResult(futureList, eHolder, supplier, combiner, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Returns {@code true} if any element of this stream matches the given predicate, evaluated
     * in parallel. Threads stop as soon as a matching element is found. Returns {@code false} if
     * the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if any element matches the predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.anyMatch(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(taskCount);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(false);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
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
     * Returns {@code true} if all elements of this stream match the given predicate, evaluated
     * in parallel. Threads stop as soon as a non-matching element is found. Returns {@code true}
     * if the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if all elements match the predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.allMatch(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(taskCount);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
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
     * Returns {@code true} if no elements of this stream match the given predicate, evaluated
     * in parallel. Threads stop as soon as a matching element is found. Returns {@code true}
     * if the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if no elements match the predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.noneMatch(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(taskCount);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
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
     * Returns an {@code OptionalInt} with the first element (in encounter order) matching the
     * predicate, evaluated in parallel. Multiple threads search concurrently; the element with
     * the lowest array index among all matches found by any thread is returned.
     *
     * <p>Returns an empty {@code OptionalInt} if no element matches.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalInt} with the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalInt findFirst(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.findFirst(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(taskCount);
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicInteger matchedIndex = new AtomicInteger(toIndex);
        final int[] matchedValue = new int[1];
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && cursor < matchedIndex.get() && eHolder.value() == null) {
                            final int index = cursor++;
                            final int next = elements[index];

                            if (predicate.test(next)) {
                                synchronized (matchedValue) {
                                    if (index < matchedIndex.get()) {
                                        matchedValue[0] = next;
                                        matchedIndex.set(index);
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
                                if (matchedIndex.get() != toIndex) {
                                    break;
                                }

                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            } else if (cur >= matchedIndex.get()) {
                                // The rest of the claimed run lies behind a match; indices below it are still tested.
                                break;
                            }

                            final int index = cur++;
                            final int next = elements[index];

                            if (predicate.test(next)) {
                                synchronized (matchedValue) {
                                    if (index < matchedIndex.get()) {
                                        matchedValue[0] = next;
                                        matchedIndex.set(index);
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

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return matchedIndex.get() == toIndex ? OptionalInt.empty() : OptionalInt.of(matchedValue[0]);
    }

    /**
     * Returns an {@code OptionalInt} with any element matching the predicate, evaluated in
     * parallel. The first match found by any thread is returned with no guarantee of encounter
     * order. Threads stop as soon as a match is recorded.
     *
     * <p>Returns an empty {@code OptionalInt} if no element matches.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalInt} with any matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalInt findAny(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.findAny(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(taskCount);
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicBoolean found = new AtomicBoolean(false);
        final int[] matchedValue = new int[1];
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && !found.get() && eHolder.value() == null) {
                            final int next = elements[cursor++];

                            if (predicate.test(next)) {
                                if (found.compareAndSet(false, true)) {
                                    matchedValue[0] = next;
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
            final AtomicLong cursor = new AtomicLong(fromIndex);
            final int chunk = iteratorSplitChunkSize(toIndex - fromIndex, threadNum);

            for (int i = 0; i < threadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cur = 0; // [cur, end): the indices this worker has claimed and not processed yet
                    int end = 0;

                    try {
                        while (!found.get() && eHolder.value() == null) {
                            if (cur >= end) {
                                final long begin = cursor.getAndAdd(chunk);

                                if (begin >= toIndex) {
                                    break;
                                }

                                cur = (int) begin;
                                end = (int) Math.min(begin + chunk, toIndex);
                            }

                            final int next = elements[cur++];

                            if (predicate.test(next)) {
                                if (found.compareAndSet(false, true)) {
                                    matchedValue[0] = next;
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

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return found.get() ? OptionalInt.of(matchedValue[0]) : OptionalInt.empty();
    }

    /**
     * Returns an {@code OptionalInt} with the last element (in encounter order) matching the
     * predicate, evaluated in parallel. Multiple threads search from the end of the array
     * concurrently; the element with the highest array index among all matches is returned.
     *
     * <p>Returns an empty {@code OptionalInt} if no element matches.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalInt} with the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalInt findLast(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.findLast(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex) / threadNum + ((toIndex - fromIndex) % threadNum == 0 ? 0 : 1) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? (toIndex - fromIndex - 1) / sliceSize + 1 : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(taskCount);
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicInteger matchedIndex = new AtomicInteger(fromIndex - 1);
        final int[] matchedValue = new int[1];
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount; i++) {
                // Submit the highest slice first: later slices hold the findLast candidates, and lower slices skip their
                // scan once a match at a higher index is known.
                final int sliceIndex = taskCount - 1 - i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
                    final int from = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor > from && cursor - 1 > matchedIndex.get() && eHolder.value() == null) {
                            final int index = --cursor;
                            final int next = elements[index];

                            if (predicate.test(next)) {
                                synchronized (matchedValue) {
                                    if (index > matchedIndex.get()) {
                                        matchedValue[0] = next;
                                        matchedIndex.set(index);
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
                                if (matchedIndex.get() >= fromIndex) {
                                    break;
                                }

                                final long top = cursor.getAndAdd(-chunk);

                                if (top <= fromIndex) {
                                    break;
                                }

                                cur = (int) top;
                                low = (int) Math.max(top - chunk, fromIndex);
                            } else if (cur - 1 <= matchedIndex.get()) {
                                // The rest of the claimed run lies before a match; indices above it are still tested.
                                break;
                            }

                            final int index = --cur;
                            final int next = elements[index];

                            if (predicate.test(next)) {
                                synchronized (matchedValue) {
                                    if (index > matchedIndex.get()) {
                                        matchedValue[0] = next;
                                        matchedIndex.set(index);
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

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return matchedIndex.get() < fromIndex ? OptionalInt.empty() : OptionalInt.of(matchedValue[0]);
    }

    /**
     * Returns a parallel {@code IntStream} formed by zipping this stream with stream {@code b},
     * applying the given function to corresponding element pairs. If the stream can be processed
     * sequentially, uses {@code IntStream.zip}; otherwise uses primitive worker threads with a bounded primitive buffer for
     * concurrent element-pair processing. The zipped stream length equals the shorter input stream.
     *
     * <p>The output order is not guaranteed when the zip runs on worker threads: the pairs are taken from the two
     * streams in encounter order, but the workers apply {@code zipFunction} and publish the results concurrently.</p>
     *
     * @param b the second stream to zip with
     * @param zipFunction a function applied to corresponding elements of the two streams
     * @return a new parallel {@code IntStream} of zipped results
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @Override
    public IntStream zipWith(final IntStream b, final IntBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return new ParallelIteratorIntStream(IntStream.zip(this, b, zipFunction), false, maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, null);
        }

        final int maxPairs = b instanceof ArrayIntStream bs ? Math.min(toIndex - fromIndex, bs.toIndex - bs.fromIndex) : toIndex - fromIndex;
        final int threadNum = N.min(maxThreadNum, maxPairs);

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, this::iteratorEx, b::iteratorEx,
                (iterA, iterB) -> new ParallelIteratorIntStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                        splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(newCloseHandler(this, b), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns a parallel {@code IntStream} formed by zipping this stream with streams {@code b}
     * and {@code c}, applying the given function to corresponding element triples. If the stream
     * can be processed sequentially, uses {@code IntStream.zip}; otherwise uses
     * primitive worker threads with a bounded primitive buffer for concurrent element-triple processing. The zipped stream
     * length equals the shortest input stream.
     *
     * <p>The output order is not guaranteed when the zip runs on worker threads: the triples are taken from the three
     * streams in encounter order, but the workers apply {@code zipFunction} and publish the results concurrently.</p>
     *
     * @param b the second stream to zip with
     * @param c the third stream to zip with
     * @param zipFunction a function applied to corresponding elements of the three streams
     * @return a new parallel {@code IntStream} of zipped results
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @Override
    public IntStream zipWith(final IntStream b, final IntStream c, final IntTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return new ParallelIteratorIntStream(IntStream.zip(this, b, c, zipFunction), false, maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, null);
        }

        int maxTriples = toIndex - fromIndex;
        if (b instanceof ArrayIntStream bs) {
            maxTriples = Math.min(maxTriples, bs.toIndex - bs.fromIndex);
        }
        if (c instanceof ArrayIntStream csStream) {
            maxTriples = Math.min(maxTriples, csStream.toIndex - csStream.fromIndex);
        }
        final int threadNum = N.min(maxThreadNum, maxTriples);

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, c, this::iteratorEx, b::iteratorEx, c::iteratorEx,
                (iterA, iterB, iterC) -> new ParallelIteratorIntStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, iterC, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false,
                        maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(List.of(this, b, c)), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns a parallel {@code IntStream} formed by zipping this stream with stream {@code b}
     * using padding values when one stream is shorter than the other. If the stream can be
     * processed sequentially, uses {@code IntStream.zip}; otherwise uses primitive worker threads with a bounded primitive buffer.
     * The zipped stream length equals the longer input stream.
     *
     * <p>The output order is not guaranteed: unless {@code maxThreadNum} is 1, the zip runs on worker threads even
     * when this stream has 0 or 1 elements, because the zipped length is that of the longest input.</p>
     *
     * @param b the second stream to zip with
     * @param valueForNoneA the padding value used when this stream is exhausted before {@code b}
     * @param valueForNoneB the padding value used when {@code b} is exhausted before this stream
     * @param zipFunction a function applied to corresponding elements (with padding as needed)
     * @return a new parallel {@code IntStream} of zipped results
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @Override
    public IntStream zipWith(final IntStream b, final int valueForNoneA, final int valueForNoneB, final IntBinaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum)) {
            return new ParallelIteratorIntStream(IntStream.zip(this, b, valueForNoneA, valueForNoneB, zipFunction), false, maxThreadNum, splitStrategy,
                    asyncExecutor, cancelUncompletedThreads, null);
        }

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(
                this, b, this::iteratorEx, b::iteratorEx, (iterA,
                        iterB) -> new ParallelIteratorIntStream(
                                ParallelPrimitiveBuffer.parallelZip(iterA, iterB, valueForNoneA, valueForNoneB, zipFunction,
                                        b instanceof ArrayIntStream bs ? N.min(maxThreadNum, Math.max(toIndex - fromIndex, bs.toIndex - bs.fromIndex))
                                                : maxThreadNum,
                                        cancelUncompletedThreads, asyncExecutor),
                                false, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                                mergeCloseHandlers(newCloseHandler(this, b), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns a parallel {@code IntStream} formed by zipping this stream with streams {@code b}
     * and {@code c} using padding values when streams have unequal lengths. If the stream can be
     * processed sequentially, uses {@code IntStream.zip}; otherwise uses primitive worker threads with a bounded primitive buffer.
     * The zipped stream length equals the longest input stream.
     *
     * <p>The output order is not guaranteed: unless {@code maxThreadNum} is 1, the zip runs on worker threads even
     * when this stream has 0 or 1 elements, because the zipped length is that of the longest input.</p>
     *
     * @param b the second stream to zip with
     * @param c the third stream to zip with
     * @param valueForNoneA the padding value used when this stream is exhausted
     * @param valueForNoneB the padding value used when {@code b} is exhausted
     * @param valueForNoneC the padding value used when {@code c} is exhausted
     * @param zipFunction a function applied to corresponding elements (with padding as needed)
     * @return a new parallel {@code IntStream} of zipped results
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @Override
    public IntStream zipWith(final IntStream b, final IntStream c, final int valueForNoneA, final int valueForNoneB, final int valueForNoneC,
            final IntTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum)) {
            return new ParallelIteratorIntStream(IntStream.zip(this, b, c, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction), false, maxThreadNum,
                    splitStrategy, asyncExecutor, cancelUncompletedThreads, null);
        }

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, c, this::iteratorEx, b::iteratorEx, c::iteratorEx,
                (iterA, iterB,
                        iterC) -> new ParallelIteratorIntStream(
                                ParallelPrimitiveBuffer.parallelZip(iterA, iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction,
                                        b instanceof ArrayIntStream bs && c instanceof ArrayIntStream csStream
                                                ? N.min(maxThreadNum,
                                                        N.max(toIndex - fromIndex, bs.toIndex - bs.fromIndex, csStream.toIndex - csStream.fromIndex))
                                                : maxThreadNum,
                                        cancelUncompletedThreads, asyncExecutor),
                                false, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                                mergeCloseHandlers(newCloseHandler(List.of(this, b, c)), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns {@code true}, indicating this is a parallel stream.
     *
     * @return {@code true} always
     */
    @Override
    public boolean isParallel() {
        return true;
    }

    /**
     * Returns a sequential {@code IntStream} view of this parallel stream backed by the same
     * underlying array. The returned stream shares the same close handlers as this stream. Before
     * either view is terminated, subsequent calls return the same lazily created instance.
     *
     * <p>Closing or terminating this parallel stream also closes the returned view, running the close handlers
     * registered on the view itself; using the view afterwards throws {@code IllegalStateException}.
     *
     * @return a sequential {@code IntStream} over the same elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public IntStream sequential() throws IllegalStateException {
        assertNotClosed();

        ArrayIntStream tmp = sequential;

        if (tmp == null) {
            synchronized (closeRegistrationLock()) {
                assertNotClosed();
                tmp = sequential;
                if (tmp == null) {
                    tmp = new ArrayIntStream(elements, fromIndex, toIndex, isSorted(), closeHandlersForNewStream());
                    sequential = tmp;
                }
            }
        }

        return tmp;
    }

    @Override
    protected BaseStream<?, ?, ?, ?, ?, ?, ?, ?> detachSequentialForClose() {
        final ArrayIntStream seq = sequential;
        sequential = null;
        return seq;
    }

    /**
     * Returns the maximum number of threads used for parallel execution of this stream.
     *
     * @return the maximum thread count configured for this parallel stream
     */
    @Override
    protected int maxThreadNum() {
        // assertNotClosed();

        return maxThreadNum;
    }

    /**
     * Returns the {@link BaseStream.SplitStrategy} used to partition elements across threads.
     * {@code ARRAY} divides the backing array into fixed slices; {@code ITERATOR} uses a shared
     * lock-free cursor for dynamic load balancing.
     *
     * @return the split strategy for this parallel stream
     */
    @Override
    protected BaseStream.SplitStrategy splitStrategy() {
        // assertNotClosed();

        return splitStrategy;
    }

    /**
     * Returns the {@link AsyncExecutor} used to submit parallel tasks for this stream.
     *
     * @return the async executor for this parallel stream
     */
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
