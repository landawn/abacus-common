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
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalShort;
import com.landawn.abacus.util.function.ObjShortConsumer;
import com.landawn.abacus.util.function.ShortBinaryOperator;
import com.landawn.abacus.util.function.ShortConsumer;
import com.landawn.abacus.util.function.ShortFunction;
import com.landawn.abacus.util.function.ShortPredicate;
import com.landawn.abacus.util.function.ShortTernaryOperator;
import com.landawn.abacus.util.function.ShortToIntFunction;
import com.landawn.abacus.util.function.ShortUnaryOperator;

/**
 * A parallel implementation of ShortStream backed by an iterator that enables concurrent processing
 * of short elements across multiple threads. This class extends IteratorShortStream and overrides
 * key operations to execute them in parallel using a configurable thread pool.
 *
 * <p>The parallel execution distributes work using synchronized iterator access to ensure
 * thread-safe element consumption while maintaining high throughput for CPU-intensive operations.
 * An iterator cannot be split, so every parallel operation of this stream has its workers take the
 * elements one at a time from the shared iterator, whatever {@link SplitStrategy} is configured; the
 * strategy has no effect on this stream's own operations and is only carried over to derived streams.
 *
 * <p>Where an operation below says the stream "can be processed sequentially", that means this stream is limited to a
 * single thread ({@code maxThreadNum} is 1); the operation then uses the sequential {@link IteratorShortStream}
 * implementation, without worker threads (an intermediate result is still a parallel stream).
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a parallel short stream from an iterator
 * ShortIterator shortIterator = ShortIterator.of((short) 1, (short) -2, (short) 3);
 * ShortStream stream = ShortStream.of(shortIterator).parallel();
 *
 * // Process elements in parallel
 * int sum = stream.filter(s -> s > 0).sum();
 * }</pre>
 *
 * <p><b>Thread Safety:</b> A parallel operation synchronizes its own worker threads while they
 * consume the underlying iterator. The stream instance itself is not intended to be driven
 * concurrently by multiple callers or reused for independent operations.
 *
 * <p><b>Encounter Order:</b> Unless an operation explicitly states otherwise, parallel intermediate
 * operations may emit elements in a different order from the source.
 *
 * <p><b>Read-ahead:</b> The workers of a parallel intermediate operation run ahead of the consumer through a bounded
 * buffer. Its callback (predicate, mapper, {@code onEach} action) can therefore also be invoked for elements that a
 * short-circuiting downstream operation (for example {@code limit}) never consumes, and those elements have been
 * taken from the underlying iterator.
 * The buffer bounds the results waiting to be consumed, not the elements tested: a selective {@code filter} (or any
 * stage that queues nothing for the elements it rejects) can test the whole input while the caller still holds its
 * first result.
 *
 * <p><b>Failure Handling:</b> Terminal operations wait for every submitted worker before closing
 * the stream or a temporary executor. When all workers succeed, partial results are finished
 * before cleanup; on failure, partial results are discarded, the primary failure is rethrown,
 * and cleanup failures are suppressed; a later failure of another worker may or may not be attached as suppressed.
 *
 * @see IteratorShortStream
 * @see ShortStream#parallel()
 */
final class ParallelIteratorShortStream extends IteratorShortStream {
    private final int maxThreadNum;
    private final SplitStrategy splitStrategy;
    private final AsyncExecutor asyncExecutor;
    private final boolean cancelUncompletedThreads;
    private volatile IteratorShortStream sequential;

    /**
     * Constructs a ParallelIteratorShortStream from a ShortIterator with the specified configuration for parallel processing.
     * This constructor initializes all parameters for controlling parallel execution behavior.
     *
     * @param values the ShortIterator to stream from; must not be {@code null}, and must not be advanced externally
     * @param sorted whether the iterator elements are in sorted order
     * @param maxThreadNum the maximum number of threads to use for parallel operations ({@code 0} uses the default)
     * @param splitStrategy the strategy passed on to derived streams ({@code null} uses the default); the operations of
     *        this stream always share the iterator
     * @param asyncExecutor the executor for running parallel tasks ({@code null} uses the default)
     * @param cancelUncompletedThreads whether to request cancellation of unfinished worker threads when a buffered parallel stage stops early or closes
     * @param closeHandlers handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null} or {@code maxThreadNum} is negative
     */
    ParallelIteratorShortStream(final ShortIterator values, final boolean sorted, final int maxThreadNum, final SplitStrategy splitStrategy,
            final AsyncExecutor asyncExecutor, final boolean cancelUncompletedThreads, final Collection<LocalRunnable> closeHandlers)
            throws IllegalArgumentException {
        super(values, sorted, closeHandlers);

        checkArgNotNegative(maxThreadNum, cs.maxThreadNum);

        this.asyncExecutor = asyncExecutor == null ? DEFAULT_ASYNC_EXECUTOR : asyncExecutor;
        this.maxThreadNum = checkMaxThreadNum(maxThreadNum, this.asyncExecutor);
        this.splitStrategy = splitStrategy == null ? DEFAULT_SPLIT_STRATEGY : splitStrategy;
        this.cancelUncompletedThreads = cancelUncompletedThreads;
    }

    /**
     * Constructs a ParallelIteratorShortStream from a ShortStream with the specified configuration for parallel processing.
     * The source stream's iterator is adopted, and the source stream's own close handlers are merged
     * with the specified ones, so closing this stream also closes the source stream.
     *
     * @param stream the source {@code ShortStream} to iterate over; a {@code null} stream is treated as empty
     * @param sorted whether the stream elements are in sorted order
     * @param maxThreadNum the maximum number of threads to use for parallel operations ({@code 0} uses the default)
     * @param splitStrategy the strategy passed on to derived streams ({@code null} uses the default); the operations of
     *        this stream always share the iterator
     * @param asyncExecutor the executor for running parallel tasks ({@code null} uses the default)
     * @param cancelUncompletedThreads whether to request cancellation of unfinished worker threads when a buffered parallel stage stops early or closes
     * @param closeHandlers additional close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalStateException if {@code stream} is already closed
     * @throws IllegalArgumentException if {@code maxThreadNum} is negative
     */
    ParallelIteratorShortStream(final ShortStream stream, final boolean sorted, final int maxThreadNum, final SplitStrategy splitStrategy,
            final AsyncExecutor asyncExecutor, final boolean cancelUncompletedThreads, final Deque<LocalRunnable> closeHandlers)
            throws IllegalStateException, IllegalArgumentException {
        this(iterateClosingOnFailure(stream, closeHandlers), sorted, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                mergeCloseHandlers(closeHandlers, stream));
    }

    /**
     * Constructs a ParallelIteratorShortStream from a boxed {@code Stream<Short>} with the specified configuration for
     * parallel processing. The source stream's iterator is adopted and unboxed to a {@code ShortIterator}, and the
     * source stream's own close handlers are merged with the specified ones, so closing this stream also closes
     * the source stream. A {@code null} element in the source stream causes a {@code NullPointerException} when
     * that element is unboxed.
     *
     * @param stream the source boxed stream to iterate over; a {@code null} stream is treated as empty
     * @param sorted whether the stream elements are in sorted order
     * @param maxThreadNum the maximum number of threads to use for parallel operations ({@code 0} uses the default)
     * @param splitStrategy the strategy passed on to derived streams ({@code null} uses the default); the operations of
     *        this stream always share the iterator
     * @param asyncExecutor the executor for running parallel tasks ({@code null} uses the default)
     * @param cancelUncompletedThreads whether to request cancellation of unfinished worker threads when a buffered parallel stage stops early or closes
     * @param closeHandlers additional close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalStateException if {@code stream} is already closed
     * @throws IllegalArgumentException if {@code maxThreadNum} is negative
     */
    ParallelIteratorShortStream(final Stream<Short> stream, final boolean sorted, final int maxThreadNum, final SplitStrategy splitStrategy,
            final AsyncExecutor asyncExecutor, final boolean cancelUncompletedThreads, final Deque<LocalRunnable> closeHandlers)
            throws IllegalStateException, IllegalArgumentException {
        this(shortIterator(iterateClosingOnFailure(stream, closeHandlers)), sorted, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                mergeCloseHandlers(closeHandlers, stream));
    }

    /**
     * Returns a parallel stream consisting of elements that match the given predicate. If the stream can be
     * processed sequentially (i.e., {@code maxThreadNum} is no more than 1), delegates to the sequential
     * implementation; otherwise evaluates the predicate on worker threads, which pass the retained elements to
     * the returned stream through a bounded primitive buffer without boxing.
     *
     * <p>The encounter order of elements in the resulting stream is not guaranteed when
     * executing in parallel.
     *
     * @param predicate a non-interfering, stateless predicate to apply to each element
     * @return a new parallel {@code ShortStream} of matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public ShortStream filter(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.filter(predicate);
        }

        final ShortIterator source = iteratorEx();
        final List<ShortIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIterator() {
                private short next;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext) {
                        try {
                            while (stopped.isFalse()) {
                                synchronized (source) {
                                    if (stopped.isFalse() && source.hasNext()) {
                                        next = source.nextShort();
                                    } else {
                                        break;
                                    }
                                }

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
                public short nextShort() throws NoSuchElementException {
                    if (!hasNext && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    return next;
                }
            });
        }

        return new ParallelIteratorShortStream(ParallelPrimitiveBuffer.concatShort(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel stream of the elements that match the predicate, taken until a worker observes a non-matching
     * element. Uses the sequential implementation, without worker threads, when this stream is limited to a single
     * thread ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads take the
     * elements one at a time from the shared iterator, test them concurrently and pass the retained elements to the
     * returned stream through a bounded primitive buffer without boxing. No further element is taken from the iterator
     * once an element fails the predicate.
     *
     * <p><b>&#9888;&#65039; Parallel streams:</b> this operation does not guarantee encounter-order prefix semantics:
     * an element that follows the first non-matching one is still returned if a worker had already taken it and it
     * matches the predicate. Every element that precedes the first non-matching element is retained, unless the stream
     * fails or is closed first. The order of elements in the resulting stream is not guaranteed.
     *
     * @param predicate a non-interfering, stateless predicate applied to elements
     * @return a new parallel {@code ShortStream} of the elements selected by the parallel {@code takeWhile} operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public ShortStream takeWhile(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.takeWhile(predicate);
        }

        final ShortIterator source = iteratorEx();
        final List<ShortIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean hasMore = MutableBoolean.of(true);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIterator() {
                private short next;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext && hasMore.isTrue() && stopped.isFalse()) {
                        final short candidate;

                        synchronized (source) {
                            if (hasMore.isFalse() || stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (source.hasNext()) {
                                    candidate = source.nextShort();
                                } else {
                                    hasMore.setFalse();
                                    return false;
                                }
                            } catch (final Throwable e) {
                                hasMore.setFalse();
                                stopped.setTrue();
                                throw e;
                            }
                        }

                        try {
                            if (predicate.test(candidate)) {
                                if (stopped.isFalse()) {
                                    next = candidate;
                                    hasNext = true;
                                }
                            } else {
                                hasMore.setFalse();
                            }
                        } catch (final Throwable e) {
                            hasMore.setFalse();
                            stopped.setTrue();
                            throw e;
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
            });
        }

        final Runnable stopWorkers = () -> {
            stopped.setTrue();
            hasMore.setFalse();
        };

        return new ParallelIteratorShortStream(ParallelPrimitiveBuffer.concatShort(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopWorkers, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel stream after dropping the leading elements that match the predicate.
     * If the stream can be processed sequentially, delegates to the sequential implementation;
     * otherwise the leading run is dropped by one worker thread at a time, which holds a lock of its
     * own while it takes the elements from the iterator and tests them (the predicate calls are
     * serialized, so exactly the leading run is dropped, as in a sequential stream). From the first
     * non-matching element on, the workers take the remaining elements from the iterator without
     * testing them and pass them to the returned stream through a bounded primitive buffer without boxing.
     *
     * <p>The first non-matching element and all remaining elements are retained, but their output
     * order is not guaranteed to match the source encounter order.
     *
     * @param predicate a non-interfering, stateless predicate applied to the leading elements
     * @return a new parallel {@code ShortStream} of the elements selected by the parallel {@code dropWhile} operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public ShortStream dropWhile(final ShortPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.dropWhile(predicate);
        }

        final ShortIterator source = iteratorEx();
        final List<ShortIterator> iters = new ArrayList<>(maxThreadNum);
        final Object dropLock = new Object();
        final AtomicBoolean dropped = new AtomicBoolean(false);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIterator() {
                private short next;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext && stopped.isFalse()) {
                        if (!dropped.get()) {
                            // Serialize prefix dropping on dropLock while releasing the source monitor before calling user predicate.
                            synchronized (dropLock) {
                                try {
                                    while (!dropped.get()) {
                                        if (stopped.isTrue()) {
                                            return false;
                                        }

                                        final boolean pulled;

                                        synchronized (source) {
                                            if (stopped.isFalse() && source.hasNext()) {
                                                next = source.nextShort();
                                                pulled = true;
                                            } else {
                                                pulled = false;
                                            }
                                        }

                                        if (!pulled) {
                                            return false;
                                        }

                                        if (!predicate.test(next)) {
                                            hasNext = true;
                                            dropped.set(true);
                                            return true;
                                        }
                                    }
                                } catch (final Throwable e) {
                                    stopped.setTrue();
                                    throw e;
                                }
                            }
                        }

                        if (stopped.isFalse()) {
                            synchronized (source) {
                                if (stopped.isTrue()) {
                                    return false;
                                }

                                try {
                                    if (source.hasNext()) {
                                        next = source.nextShort();
                                        hasNext = true;
                                    }
                                } catch (final Throwable e) {
                                    stopped.setTrue();
                                    throw e;
                                }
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
            });
        }

        return new ParallelIteratorShortStream(ParallelPrimitiveBuffer.concatShort(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code ShortStream} consisting of the results of applying the given
     * function to each element. If the stream can be processed sequentially, delegates to the
     * sequential implementation; otherwise applies the mapper on worker threads, which pass
     * the results to the returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code ShortStream} of mapped elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream map(final ShortUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.map(mapper);
        }

        final ShortIterator source = iteratorEx();
        final List<ShortIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIterator() {
                private short next;
                private boolean hasNext;

                @Override
                public boolean hasNext() {
                    if (!hasNext && stopped.isFalse()) {
                        synchronized (source) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (source.hasNext()) {
                                    next = source.nextShort();
                                    hasNext = true;
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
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

        return new ParallelIteratorShortStream(ParallelPrimitiveBuffer.concatShort(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code IntStream} consisting of the results of applying the given function
     * to each element. If the stream can be processed sequentially, delegates to the sequential
     * implementation; otherwise applies the mapper on worker threads, which pass the results to the
     * returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function mapping {@code short} to {@code int}
     * @return a new parallel {@code IntStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream mapToInt(final ShortToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToInt(mapper);
        }

        final ShortIterator source = iteratorEx();
        final List<IntIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIterator() {
                private short next;
                private boolean hasNext;

                @Override
                public boolean hasNext() {
                    if (!hasNext && stopped.isFalse()) {
                        synchronized (source) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (source.hasNext()) {
                                    next = source.nextShort();
                                    hasNext = true;
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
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

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel object {@code Stream} consisting of the results of applying the given
     * function to each element. If the stream can be processed sequentially, delegates to the
     * sequential implementation; otherwise applies the mapper to the primitive elements on worker
     * threads, which pass the mapped objects to the returned stream through a bounded buffer.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel object {@code Stream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> mapToObj(final ShortFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToObj(mapper);
        }

        final ShortIterator source = iteratorEx();
        final List<Iterator<T>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private short next;
                private boolean ready;

                @Override
                public boolean hasNext() {
                    if (!ready && stopped.isFalse()) {
                        synchronized (source) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (source.hasNext()) {
                                    next = source.nextShort();
                                    ready = true;
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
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

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code ShortStream} consisting of the results of replacing each element
     * with the contents of the mapped {@code ShortStream}. If the stream can be processed
     * sequentially, delegates to the sequential {@code flatMap} wrapped in a parallel iterator
     * stream; otherwise flat-maps on worker threads, which pass the flattened elements to the
     * returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code ShortStream} for each element
     * @return a new parallel {@code ShortStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream flatMap(final ShortFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMap(mapper);
        }

        final ShortIterator source = iteratorEx();
        final List<ShortIteratorEx> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the stream this method returns, for the workers' "flatMap into itself"
        // check. That stream is built on the workers, so it does not exist yet while they are created: the holder is set right after the
        // stream is created, before it is returned. No worker runs before that (the workers start on the first hasNext() of the returned
        // stream), and starting them publishes the value to them.
        final Holder<ShortIteratorEx> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIteratorEx() {
                private short next;
                private boolean exhausted;
                private boolean hasNext;
                private ShortIterator cur = null;
                private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                // "resource": the mapped stream assigned in the loop below is either adopted by mappedStream (closed with
                // this iterator) or closed here on failure. On the method because it is assigned after its declaration.
                @SuppressWarnings("resource")
                @Override
                public boolean hasNext() {
                    if (hasNext) {
                        return true;
                    }

                    while (!exhausted && stopped.isFalse()) {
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

                            try {
                                closeMappedStream();
                            } catch (final Throwable e) {
                                // A failing close of an exhausted mapped stream must stop the sibling workers too, as
                                // every other failure here does; otherwise they keep pulling from an infinite source.
                                stopped.setTrue();
                                throw e;
                            }
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped); on an infinite
                        // source the sibling workers would otherwise keep running forever.
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        try {
                            synchronized (source) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && source.hasNext()) {
                                    next = source.nextShort();
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        final ShortStream mapped;

                        try {
                            mapped = mapper.apply(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        // deep review 2026-11-30 (round 8, F-2): as the sequential flatMap. The upstream itself was read by this worker
                        // past the source lock and then closed by this stage (elements were lost), and the returned stream itself made this
                        // worker wait for the buffer it feeds (a hang). Checked before the mapped stream is opened or adopted, so this
                        // stage neither reads nor closes it; the failure stops the sibling workers and reaches the consumer as any worker
                        // failure does.
                        if (mapped == ParallelIteratorShortStream.this
                                || (mapped instanceof final IteratorShortStream stream && stream.elements == resultIterator.value())) {
                            stopped.setTrue();
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        try {
                            // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                            // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                            cur = mapped == null ? null : mapped.iteratorEx();
                        } catch (final Throwable e) {
                            stopped.setTrue();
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

                    if (cur != null) {
                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }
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

                private void closeMappedStream(final boolean noMoreAdoptions) {
                    if (!noMoreAdoptions) {
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
                }

                // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                // stream is closed; a failure of that close is attached to the iteration failure.
                private void closeMappedStreamOnFailure(final Throwable e) {
                    try {
                        closeMappedStream();
                    } catch (final Throwable ce) {
                        addSuppressedIfDistinct(e, ce);
                    }
                }
            });
        }

        // Review 2026-11-26 (B4): set stopped BEFORE the upstream close handlers run; the workers used to keep pulling
        // from the source and calling the mapper during the whole upstream teardown.
        // Child first (review 2026-11-26): stop the workers, then close the open mapped streams, then run the upstream onClose handlers.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final ShortStream result = new ParallelIteratorShortStream(ParallelPrimitiveBuffer.concatShort(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel {@code ShortStream} consisting of the results of replacing each element
     * with the contents of the mapped collection. If the stream can be processed sequentially,
     * delegates to the sequential {@code flatmap} wrapped in a parallel iterator stream; otherwise
     * flat-maps on worker threads, which unbox each collection element (treating {@code null} elements
     * as {@code (short) 0}) into a bounded primitive buffer that feeds the returned stream.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code Collection<Short>} for each element
     * @return a new parallel {@code ShortStream} of the flattened collection contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream flatmap(final ShortFunction<? extends Collection<Short>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatmap(mapper);
        }

        final ShortIterator source = iteratorEx();
        final List<ShortIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIterator() {
                private short next;
                private boolean exhausted;
                private boolean hasNext;
                private Iterator<? extends Short> cur = null;

                @Override
                public boolean hasNext() {
                    if (hasNext) {
                        return true;
                    }

                    try {
                        while (!exhausted && stopped.isFalse()) {
                            if (cur != null) {
                                if (cur.hasNext()) {
                                    hasNext = true;
                                    return true;
                                }

                                // An exhausted iterator can retain the entire mapped collection.
                                cur = null;
                            }

                            synchronized (source) {
                                if (stopped.isFalse() && source.hasNext()) {
                                    next = source.nextShort();
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }
                            }

                            final Collection<? extends Short> c = mapper.apply(next);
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
                public short nextShort() throws NoSuchElementException {
                    if (!hasNext && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    final Short value;

                    try {
                        value = cur.next();
                    } catch (final Throwable e) {
                        // A failing collection iterator stops the sibling workers, as a failure in hasNext() does.
                        stopped.setTrue();
                        cur = null;
                        throw e;
                    }
                    return value == null ? (short) 0 : value;
                }
            });
        }

        return new ParallelIteratorShortStream(ParallelPrimitiveBuffer.concatShort(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code ShortStream} consisting of the results of replacing each element
     * with the contents of the mapped {@code short[]} array. If the stream can be processed
     * sequentially, delegates to the sequential {@code flatMapArray} wrapped in a parallel iterator
     * stream; otherwise flat-maps on worker threads, which pass the flattened elements to the
     * returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code short[]} for each element
     * @return a new parallel {@code ShortStream} of the flattened array contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream flatMapArray(final ShortFunction<short[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapArray(mapper);
        }

        final ShortIterator source = iteratorEx();
        // Worker state (cur/idx/len/exhausted) is exclusively worker-owned; PrimitiveRing drops worker references on close without cross-thread mutation.
        final List<ShortIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIterator() {
                private short next;
                private boolean exhausted;
                private short[] cur = null;
                private int len = 0;
                private int idx = 0;

                @Override
                public boolean hasNext() {
                    try {
                        while (idx >= len && !exhausted && stopped.isFalse()) {
                            cur = null;

                            synchronized (source) {
                                if (stopped.isFalse() && source.hasNext()) {
                                    next = source.nextShort();
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }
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

                    return idx < len;
                }

                @Override
                public short nextShort() throws NoSuchElementException {
                    if (idx >= len && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final short val = cur[idx++];

                    if (idx >= len) {
                        cur = null;
                    }

                    return val;
                }
            });
        }

        return new ParallelIteratorShortStream(ParallelPrimitiveBuffer.concatShort(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code IntStream} consisting of the results of replacing each element with
     * the contents of the mapped {@code IntStream}. If the stream can be processed sequentially,
     * delegates to the sequential {@code flatMapToInt} wrapped in a parallel iterator stream;
     * otherwise flat-maps on worker threads, which pass the flattened elements to the returned
     * stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns an {@code IntStream} for each element
     * @return a new parallel {@code IntStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapToInt(final ShortFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToInt(mapper);
        }

        final ShortIterator source = iteratorEx();
        final List<IntIteratorEx> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<IntIteratorEx> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIteratorEx() {
                private short next;
                private boolean exhausted;
                private boolean hasNext;
                private IntIterator cur = null;
                private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                // "resource": the mapped stream assigned in the loop below is either adopted by mappedStream (closed with
                // this iterator) or closed here on failure. On the method because it is assigned after its declaration.
                @SuppressWarnings("resource")
                @Override
                public boolean hasNext() {
                    if (hasNext) {
                        return true;
                    }

                    while (!exhausted && stopped.isFalse()) {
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

                            try {
                                closeMappedStream();
                            } catch (final Throwable e) {
                                // A failing close of an exhausted mapped stream must stop the sibling workers too, as
                                // every other failure here does; otherwise they keep pulling from an infinite source.
                                stopped.setTrue();
                                throw e;
                            }
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped); on an infinite
                        // source the sibling workers would otherwise keep running forever.
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        try {
                            synchronized (source) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && source.hasNext()) {
                                    next = source.nextShort();
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        final IntStream mapped;

                        try {
                            mapped = mapper.apply(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before), checked as
                        // in flatMap above; a mapped stream of another type cannot be the upstream.
                        if (mapped instanceof final IteratorIntStream stream && stream.elements == resultIterator.value()) {
                            stopped.setTrue();
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        try {
                            // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                            // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                            cur = mapped == null ? null : mapped.iteratorEx();
                        } catch (final Throwable e) {
                            stopped.setTrue();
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

                    if (cur != null) {
                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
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

                private void closeMappedStream(final boolean noMoreAdoptions) {
                    if (!noMoreAdoptions) {
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
                }

                // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                // stream is closed; a failure of that close is attached to the iteration failure.
                private void closeMappedStreamOnFailure(final Throwable e) {
                    try {
                        closeMappedStream();
                    } catch (final Throwable ce) {
                        addSuppressedIfDistinct(e, ce);
                    }
                }
            });
        }

        // Review 2026-11-26 (B4): set stopped BEFORE the upstream close handlers run; the workers used to keep pulling
        // from the source and calling the mapper during the whole upstream teardown.
        // Child first (review 2026-11-26): stop the workers, then close the open mapped streams, then run the upstream onClose handlers.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final IntStream result = new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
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
     * @param mapper a non-interfering, stateless function that returns a {@code Stream<? extends T>} for each element
     * @return a new parallel object {@code Stream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final ShortFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToObj(mapper);
        }

        final ShortIterator source = iteratorEx();
        final List<ObjIteratorEx<T>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<ObjIteratorEx<T>> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private short next;
                private boolean exhausted;
                private boolean hasNext;
                private Iterator<? extends T> cur = null;
                private final MappedStreamHolder mappedStream = new MappedStreamHolder();

                // "resource": the mapped stream assigned in the loop below is either adopted by mappedStream (closed with
                // this iterator) or closed here on failure. On the method because it is assigned after its declaration.
                @SuppressWarnings("resource")
                @Override
                public boolean hasNext() {
                    if (hasNext) {
                        return true;
                    }

                    while (!exhausted && stopped.isFalse()) {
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

                            try {
                                closeMappedStream();
                            } catch (final Throwable e) {
                                // A failing close of an exhausted mapped stream must stop the sibling workers too, as
                                // every other failure here does; otherwise they keep pulling from an infinite source.
                                stopped.setTrue();
                                throw e;
                            }
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped); on an infinite
                        // source the sibling workers would otherwise keep running forever.
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        try {
                            synchronized (source) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && source.hasNext()) {
                                    next = source.nextShort();
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }
                            }
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        final Stream<? extends T> mapped;

                        try {
                            mapped = mapper.apply(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before), checked as
                        // in flatMap above; a mapped stream of another type cannot be the upstream.
                        if (mapped instanceof final IteratorStream<?> stream && stream.elements == resultIterator.value()) {
                            stopped.setTrue();
                            throw new IllegalStateException("Cannot flatMap a stream into itself");
                        }

                        try {
                            // Obtain the iterator before publishing mapped to mappedStream so a concurrent closeResource()
                            // cannot close mapped in between and make iteratorEx() throw IllegalStateException.
                            cur = mapped == null ? null : mapped.iteratorEx();
                        } catch (final Throwable e) {
                            stopped.setTrue();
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

                    if (cur != null) {
                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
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

                private void closeMappedStream(final boolean noMoreAdoptions) {
                    if (!noMoreAdoptions) {
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
                }

                // Close the mapped stream as soon as its iteration fails instead of leaving it open until the outer
                // stream is closed; a failure of that close is attached to the iteration failure.
                private void closeMappedStreamOnFailure(final Throwable e) {
                    try {
                        closeMappedStream();
                    } catch (final Throwable ce) {
                        addSuppressedIfDistinct(e, ce);
                    }
                }
            });
        }

        // Review 2026-11-26 (B4): set stopped BEFORE the upstream close handlers run; the workers used to keep pulling
        // from the source and calling the mapper during the whole upstream teardown.
        // Child first (review 2026-11-26): stop the workers, then close the open mapped streams, then run the upstream onClose handlers.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final Stream<T> result = new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel object {@code Stream} consisting of the elements of the arrays that the mapper returns for the
     * elements of this stream. If the stream can be processed sequentially (one thread), the sequential view reads
     * each mapped array in place, as {@code flatMapArray} does; otherwise worker threads index the mapped arrays
     * directly and pass their elements to the returned stream through a bounded buffer.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that returns an array for each element
     * @return a new parallel object {@code Stream} of the flattened array contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapArrayToObj(final ShortFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            // Review 2026-11-27: as flatMapArray, the sequential view reads each mapped array in place (and stops after
            // close()); the inherited path went through flatMapToObj(t -> Stream.of(mapper.apply(t))), one stream per element.
            //noinspection resource
            return new ParallelIteratorStream<>(sequential().flatMapArrayToObj(mapper), false, null, maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, null);
        }

        final ShortIterator source = iteratorEx();
        final List<ObjIteratorEx<T>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private short next;
                private boolean exhausted;
                private T[] cur = null;
                private int len = 0;
                private int idx = 0;

                @Override
                public boolean hasNext() {
                    try {
                        while (idx >= len && !exhausted && stopped.isFalse()) {
                            cur = null;

                            synchronized (source) {
                                if (stopped.isFalse() && source.hasNext()) {
                                    next = source.nextShort();
                                } else {
                                    exhausted = true;
                                    break;
                                }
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

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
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
    public <T> Stream<T> flatmapToObj(final ShortFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatmapToObj(mapper);
        }

        final ShortIterator source = iteratorEx();
        final List<ObjIteratorEx<T>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private short next;
                private boolean exhausted;
                private boolean hasNext;
                private Iterator<? extends T> cur = null;

                @Override
                public boolean hasNext() {
                    if (hasNext) {
                        return true;
                    }

                    try {
                        while (!exhausted && stopped.isFalse()) {
                            if (cur != null) {
                                if (cur.hasNext()) {
                                    hasNext = true;
                                    return true;
                                }

                                // An exhausted iterator can retain the entire mapped collection.
                                cur = null;
                            }

                            synchronized (source) {
                                if (stopped.isFalse() && source.hasNext()) {
                                    next = source.nextShort();
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }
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
                        // A failing collection iterator stops the sibling workers, as a failure in hasNext() does.
                        stopped.setTrue();
                        cur = null;
                        throw e;
                    }
                }
            });
        }

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel stream that applies the given action to each element. The action is invoked
     * on the worker threads, possibly concurrently, when a worker takes an element from the iterator.
     * The workers run ahead of the downstream consumer by up to the bounded buffer between them, so
     * a short-circuiting downstream operation (for example {@code limit(1)}) does not restrict the
     * action to the elements it consumes. This method is primarily used for debugging.
     *
     * <p>If the stream can be processed sequentially, delegates to the sequential implementation,
     * which applies the action only to the elements the downstream operation pulls.
     *
     * @param action a non-interfering action to perform on each element
     * @return a new parallel {@code ShortStream} with the side-effecting action attached
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public ShortStream onEach(final ShortConsumer action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (canBeSequential(maxThreadNum)) {
            return super.onEach(action);
        }

        return map(value -> {
            action.accept(value);
            return value;
        });
    }

    /**
     * Performs the given action on each element of this stream in parallel. Multiple threads
     * consume elements concurrently via a shared synchronized iterator, each thread pulling
     * the next available element and applying the action.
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
    public <E extends Exception> void forEach(final Throwables.ShortConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (canBeSequential(maxThreadNum)) {
            super.forEach(action);
            return;
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Runnable worker = () -> {
                short next = 0;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.nextShort();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) {
                                setError(eHolder, e);
                                break;
                            }
                        }

                        action.accept(next);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            };

            for (int i = 0; i < maxThreadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Collects elements of this stream into a {@link Map} in parallel by applying the given key and value
     * mappers to each element. If the stream can be processed sequentially, delegates to the sequential
     * implementation; otherwise consumes primitive elements directly across worker threads without boxing,
     * building per-thread partial maps that are merged afterwards.
     *
     * <p>If multiple elements map to the same key, the {@code mergeFunction} is used to resolve collisions.
     *
     * <p>In this parallel stream, threads take elements one at a time from the shared iterator into separate
     * partial maps, which are merged afterwards, so colliding values reach {@code mergeFunction} in no
     * particular order. The merge function must therefore be commutative as well as associative; for example
     * {@code (a, b) -> a} does not reliably keep the value of the first element in encounter order.
     *
     * @param <K> the type of map keys
     * @param <V> the type of map values
     * @param <M> the type of the resulting map
     * @param <E> the type of exception the key mapper may throw
     * @param <E2> the type of exception the value mapper may throw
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
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.ShortFunction<? extends K, E> keyMapper,
            final Throwables.ShortFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        if (canBeSequential(maxThreadNum)) {
            return super.toMap(keyMapper, valueMapper, mergeFunction, mapFactory);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final M[] partialMaps;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            @SuppressWarnings("unchecked")
            final M[] maps = (M[]) new Map<?, ?>[maxThreadNum];
            partialMaps = maps;
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            for (int i = 0; i < maxThreadNum; i++) {
                final int workerIndex = i;
                final Runnable worker = () -> {
                    if (eHolder.value() != null) {
                        return;
                    }

                    try {
                        final M map = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
                        short next = 0;

                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (elements.hasNext()) {
                                        next = elements.nextShort();
                                    } else {
                                        break;
                                    }
                                } catch (final Throwable e) {
                                    setError(eHolder, e);
                                    break;
                                }
                            }

                            Collectors.merge(map, keyMapper.apply(next), valueMapper.apply(next), mergeFunction);
                        }

                        partialMaps[workerIndex] = map;
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                };

                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        return completeAndFinishResult(futureList, eHolder, () -> {
            M res = null;

            for (final M partialMap : partialMaps) {
                if (partialMap != null) {
                    if (res == null || res.isEmpty()) {
                        res = partialMap;
                    } else if (!partialMap.isEmpty()) {
                        for (final Map.Entry<K, V> entry : partialMap.entrySet()) {
                            Collectors.merge(res, entry.getKey(), entry.getValue(), mergeFunction);
                        }
                    }
                }
            }

            return res != null ? res : N.requireNonNull(mapFactory.get(), "mapFactory returned null");
        }, this, asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Groups elements of this stream into a {@link Map} in parallel by applying the given classifier
     * and collecting values with the downstream {@link Collector}. If the stream can be processed
     * sequentially, delegates to the sequential implementation; otherwise consumes primitive elements
     * directly across worker threads, boxing each element only when feeding the downstream accumulator.
     *
     * <p>In this parallel stream, threads take elements one at a time from the shared iterator, so each
     * downstream container receives an interleaved subset of its group's elements; an order-sensitive
     * downstream result (for example {@code Collectors.toList()}) may not follow the encounter order.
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
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.ShortFunction<? extends K, E> keyMapper,
            final Collector<? super Short, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);
        checkArgNotNull(mapFactory, cs.mapFactory);

        if (canBeSequential(maxThreadNum)) {
            return super.groupTo(keyMapper, downstream, mapFactory);
        }

        final boolean isIdentityFinish;
        final Supplier<Object> downstreamSupplier;
        final BiConsumer<Object, ? super Short> downstreamAccumulator;
        final BinaryOperator<Object> downstreamCombiner;
        final Function<Object, D> downstreamFinisher;
        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final Map<K, Object>[] partialMaps;
        AsyncExecutor asyncExecutorToUse = null;

        // Accessor and setup failures happen before workers exist, so close the source here.
        try {
            final Set<Collector.Characteristics> characteristics = downstream.characteristics();
            isIdentityFinish = N.notEmpty(characteristics) && characteristics.contains(Collector.Characteristics.IDENTITY_FINISH);
            downstreamSupplier = (Supplier<Object>) downstream.supplier();
            downstreamAccumulator = (BiConsumer<Object, ? super Short>) downstream.accumulator();
            downstreamCombiner = (BinaryOperator<Object>) downstream.combiner();
            downstreamFinisher = isIdentityFinish ? null : (Function<Object, D>) downstream.finisher();
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            @SuppressWarnings("unchecked")
            final Map<K, Object>[] maps = new Map[maxThreadNum];
            partialMaps = maps;
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            for (int i = 0; i < maxThreadNum; i++) {
                final int workerIndex = i;
                final Runnable worker = () -> {
                    if (eHolder.value() != null) {
                        return;
                    }

                    try {
                        @SuppressWarnings("rawtypes")
                        final Map<K, Object> map = (Map) N.requireNonNull(mapFactory.get(), "mapFactory returned null");
                        K key = null;
                        Object valueContainer = null;
                        short next = 0;

                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (elements.hasNext()) {
                                        next = elements.nextShort();
                                    } else {
                                        break;
                                    }
                                } catch (final Throwable e) {
                                    setError(eHolder, e);
                                    break;
                                }
                            }

                            // deep review 2026-11-30 (round 12, D1): a null key is an ordinary key, as in Seq.groupTo.
                            key = keyMapper.apply(next);
                            valueContainer = map.get(key);

                            if (valueContainer == null) {
                                valueContainer = downstreamSupplier.get();
                                map.put(key, valueContainer);
                            }

                            downstreamAccumulator.accept(valueContainer, next);
                        }

                        partialMaps[workerIndex] = map;
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                };

                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        return completeAndFinishResult(futureList, eHolder, () -> {
            Map<K, Object> intermediate = null;

            for (final Map<K, Object> partialMap : partialMaps) {
                if (partialMap != null) {
                    if (intermediate == null || intermediate.isEmpty()) {
                        intermediate = partialMap;
                    } else if (!partialMap.isEmpty()) {
                        for (final Map.Entry<K, Object> entry : partialMap.entrySet()) {
                            final K key = entry.getKey();
                            final Object partialValue = entry.getValue();
                            final Object v = intermediate.get(key);

                            // deep review 2026-11-30 (round 22): a null value is no container, as on the sequential
                            // path, which replaces a key -> null entry of the map from mapFactory by a new container
                            // when the key occurs and keeps it when it does not. Every worker fills its own map from
                            // mapFactory, where a listed key the worker did not meet still maps to null; that null was
                            // passed to the combiner (NullPointerException).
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
            }

            if (intermediate == null) {
                @SuppressWarnings("rawtypes")
                final Map<K, Object> emptyMap = (Map) N.requireNonNull(mapFactory.get(), "mapFactory returned null");
                intermediate = emptyMap;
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
     * and associative accumulation function. Multiple threads consume elements concurrently via a
     * shared synchronized iterator, each thread computing a partial result, which are then combined
     * using the same accumulator.
     *
     * <p>The accumulator function must be associative to produce correct results when run in
     * parallel across multiple threads. Because threads take elements one at a time from the shared
     * iterator (regardless of the split strategy), each partial result covers an interleaved subset
     * of the elements; the accumulator must therefore also be commutative, otherwise the result can
     * differ from a sequential reduction and from run to run.
     *
     * <p>A worker that receives no element contributes no partial result: {@code identity} is folded in once per
     * worker that accumulated at least one element (and returned as is for an empty stream). With an identity that
     * is not neutral for the accumulator the result therefore depends on how many workers received elements, which
     * depends on thread scheduling (regardless of the split strategy).
     *
     * @param identity the identity value for the accumulation function (also the result for empty streams)
     * @param accumulator an associative and commutative, non-interfering, stateless function for combining two values
     * @return the result of the parallel reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public short reduce(final short identity, final ShortBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (canBeSequential(maxThreadNum)) {
            return super.reduce(identity, accumulator);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final short[] partialResults;
        final boolean[] hasElements;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            partialResults = new short[maxThreadNum];
            hasElements = new boolean[maxThreadNum];
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            for (int i = 0; i < maxThreadNum; i++) {
                final int workerIndex = i;
                final Runnable worker = () -> {
                    short result = identity;
                    boolean hasElement = false;
                    short next = 0;

                    try {
                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (elements.hasNext()) {
                                        next = elements.nextShort();
                                    } else {
                                        break;
                                    }
                                } catch (final Throwable e) {
                                    setError(eHolder, e);
                                    break;
                                }
                            }

                            result = accumulator.applyAsShort(result, next);
                            hasElement = true;
                        }

                        // An idle worker contributes no partial result, so identity is folded in once per active worker.
                        if (hasElement && eHolder.value() == null) {
                            partialResults[workerIndex] = result;
                            hasElements[workerIndex] = true;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                };

                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        return completeAndFinishResult(futureList, eHolder, () -> {
            boolean hasAny = false;
            short result = identity;

            for (int i = 0; i < maxThreadNum; i++) {
                if (hasElements[i]) {
                    result = !hasAny ? partialResults[i] : accumulator.applyAsShort(result, partialResults[i]);
                    hasAny = true;
                }
            }

            return hasAny ? result : identity;
        }, this, asyncExecutor, asyncExecutorToUse, (RuntimeException) null);
    }

    /**
     * Performs a parallel reduction on elements of this stream using the provided associative
     * accumulation function, with no identity value. Multiple threads consume elements concurrently
     * via a shared synchronized iterator, each thread computing a partial result, which are then
     * combined. Returns an empty {@code OptionalShort} if the stream is empty.
     *
     * <p>The accumulator function must be associative to produce correct results when run in
     * parallel across multiple threads. Because threads take elements one at a time from the shared
     * iterator (regardless of the split strategy), each partial result covers an interleaved subset
     * of the elements; the accumulator must therefore also be commutative, otherwise the result can
     * differ from a sequential reduction and from run to run.
     *
     * @param accumulator an associative and commutative, non-interfering, stateless function for combining two values
     * @return an {@code OptionalShort} with the result, or empty if the stream contains no elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public OptionalShort reduce(final ShortBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (canBeSequential(maxThreadNum)) {
            return super.reduce(accumulator);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final short[] partialResults;
        final boolean[] hasValues;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            partialResults = new short[maxThreadNum];
            hasValues = new boolean[maxThreadNum];
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            for (int i = 0; i < maxThreadNum; i++) {
                final int workerIndex = i;
                final Runnable worker = () -> {
                    boolean hasValue = false;
                    short result = 0;
                    short next = 0;

                    try {
                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (elements.hasNext()) {
                                        next = elements.nextShort();
                                    } else {
                                        break;
                                    }
                                } catch (final Throwable e) {
                                    setError(eHolder, e);
                                    break;
                                }
                            }

                            if (!hasValue) {
                                result = next;
                                hasValue = true;
                            } else {
                                result = accumulator.applyAsShort(result, next);
                            }
                        }

                        if (hasValue && eHolder.value() == null) {
                            partialResults[workerIndex] = result;
                            hasValues[workerIndex] = true;
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                };

                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        return completeAndFinishResult(futureList, eHolder, () -> {
            boolean hasValue = false;
            short result = 0;

            for (int i = 0; i < maxThreadNum; i++) {
                if (hasValues[i]) {
                    if (!hasValue) {
                        result = partialResults[i];
                        hasValue = true;
                    } else {
                        result = accumulator.applyAsShort(result, partialResults[i]);
                    }
                }
            }

            return hasValue ? OptionalShort.of(result) : OptionalShort.empty();
        }, this, asyncExecutor, asyncExecutorToUse, (RuntimeException) null);
    }

    /**
     * Performs a mutable parallel reduction on elements of this stream. Each thread accumulates
     * elements into its own container created by the {@code supplier}, consuming elements via a
     * shared synchronized iterator. Once every worker has finished, the per-thread containers are merged in worker order using the
     * {@code combiner} (and discarded if any worker fails).
     *
     * <p>Because threads take elements one at a time from the shared iterator, each container receives
     * an interleaved subset of the elements; an order-sensitive result (for example a {@code List})
     * may not follow the encounter order.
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
    public <R> R collect(final Supplier<R> supplier, final ObjShortConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);
        checkArgNotNull(combiner, cs.combiner);

        if (canBeSequential(maxThreadNum)) {
            return super.collect(supplier, accumulator, combiner);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final Object[] containers;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            containers = new Object[maxThreadNum];
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            for (int i = 0; i < maxThreadNum; i++) {
                final int workerIndex = i;
                final Runnable worker = () -> {
                    if (eHolder.value() != null) {
                        return;
                    }

                    try {
                        final R container = N.requireNonNull(supplier.get(), "supplier returned null");
                        short next = 0;

                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (elements.hasNext()) {
                                        next = elements.nextShort();
                                    } else {
                                        break;
                                    }
                                } catch (final Throwable e) {
                                    setError(eHolder, e);
                                    break;
                                }
                            }

                            accumulator.accept(container, next);
                        }

                        containers[workerIndex] = container;
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }
                };

                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        return completeAndFinishResult(futureList, eHolder, () -> {
            R container = null;

            for (final Object c : containers) {
                if (c != null) {
                    @SuppressWarnings("unchecked")
                    final R partial = (R) c;

                    if (container == null) {
                        container = partial;
                    } else {
                        combiner.accept(container, partial);
                    }
                }
            }

            return container != null ? container : N.requireNonNull(supplier.get(), "supplier returned null");
        }, this, asyncExecutor, asyncExecutorToUse, (RuntimeException) null);
    }

    /**
     * Returns {@code true} if any element of this stream matches the given predicate, evaluated
     * in parallel. Multiple threads consume elements via a shared synchronized iterator; threads
     * stop as soon as a matching element is found. Returns {@code false} if the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if any element matches the predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.ShortPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.anyMatch(predicate);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final MutableBoolean result;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            result = MutableBoolean.of(false);
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Runnable worker = () -> {
                short next = 0;

                try {
                    while (result.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.nextShort();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) {
                                setError(eHolder, e);
                                break;
                            }
                        }

                        if (predicate.test(next)) {
                            result.setTrue();
                            break;
                        }
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            };

            for (int i = 0; i < maxThreadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return result.value();
    }

    /**
     * Returns {@code true} if all elements of this stream match the given predicate, evaluated
     * in parallel. Multiple threads consume elements via a shared synchronized iterator; threads
     * stop as soon as a non-matching element is found. Returns {@code true} if the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if all elements match the predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.ShortPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.allMatch(predicate);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final MutableBoolean result;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            result = MutableBoolean.of(true);
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Runnable worker = () -> {
                short next = 0;

                try {
                    while (result.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.nextShort();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) {
                                setError(eHolder, e);
                                break;
                            }
                        }

                        if (!predicate.test(next)) {
                            result.setFalse();
                            break;
                        }
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            };

            for (int i = 0; i < maxThreadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return result.value();
    }

    /**
     * Returns {@code true} if no elements of this stream match the given predicate, evaluated
     * in parallel. Multiple threads consume elements via a shared synchronized iterator; threads
     * stop as soon as a matching element is found. Returns {@code true} if the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if no elements match the predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.ShortPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.noneMatch(predicate);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final MutableBoolean result;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            result = MutableBoolean.of(true);
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Runnable worker = () -> {
                short next = 0;

                try {
                    while (result.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.nextShort();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) {
                                setError(eHolder, e);
                                break;
                            }
                        }

                        if (predicate.test(next)) {
                            result.setFalse();
                            break;
                        }
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            };

            for (int i = 0; i < maxThreadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return result.value();
    }

    /**
     * Returns an {@code OptionalShort} with the first element (in encounter order) matching the
     * predicate, evaluated in parallel. Multiple threads consume elements via a shared synchronized
     * iterator; each match is recorded with its sequential index and the element with the lowest
     * index is returned.
     *
     * <p>Returns an empty {@code OptionalShort} if no element matches.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalShort} with the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalShort findFirst(final Throwables.ShortPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.findFirst(predicate);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final MutableBoolean matched;
        final long[] bestIndex;
        final short[] bestValue;
        final MutableLong index;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            matched = MutableBoolean.of(false);
            bestIndex = new long[] { Long.MAX_VALUE };
            bestValue = new short[1];
            index = MutableLong.of(0);
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Runnable worker = () -> {
                long nextIndex = 0;
                short next = 0;

                try {
                    while (matched.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (matched.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    nextIndex = index.getAndIncrement();
                                    next = elements.nextShort();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) {
                                setError(eHolder, e);
                                break;
                            }
                        }

                        if (predicate.test(next)) {
                            synchronized (matched) {
                                if (matched.isFalse() || nextIndex < bestIndex[0]) {
                                    bestIndex[0] = nextIndex;
                                    bestValue[0] = next;
                                    matched.setTrue();
                                }
                            }

                            break;
                        }
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            };

            for (int i = 0; i < maxThreadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return matched.isTrue() ? OptionalShort.of(bestValue[0]) : OptionalShort.empty();
    }

    /**
     * Returns an {@code OptionalShort} with any element matching the predicate, evaluated in
     * parallel. Multiple threads consume elements via a shared synchronized iterator; the first
     * match found by any thread is returned with no guarantee of encounter order.
     *
     * <p>Returns an empty {@code OptionalShort} if no element matches.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalShort} with any matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalShort findAny(final Throwables.ShortPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.findAny(predicate);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final MutableBoolean matched;
        final short[] matchedValue;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            matched = MutableBoolean.of(false);
            matchedValue = new short[1];
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Runnable worker = () -> {
                short next = 0;

                try {
                    while (matched.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (matched.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.nextShort();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) {
                                setError(eHolder, e);
                                break;
                            }
                        }

                        if (predicate.test(next)) {
                            synchronized (matched) {
                                if (matched.isFalse()) {
                                    matchedValue[0] = next;
                                    matched.setTrue();
                                }
                            }

                            break;
                        }
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            };

            for (int i = 0; i < maxThreadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return matched.isTrue() ? OptionalShort.of(matchedValue[0]) : OptionalShort.empty();
    }

    /**
     * Returns an {@code OptionalShort} with the last element (in encounter order) matching the
     * predicate, evaluated in parallel. Multiple threads consume all elements via a shared
     * synchronized iterator, tracking sequential indices; the element with the highest index
     * among all matches is returned.
     *
     * <p>Returns an empty {@code OptionalShort} if no element matches.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalShort} with the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalShort findLast(final Throwables.ShortPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.findLast(predicate);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final Object resultLock;
        final boolean[] matched;
        final long[] bestIndex;
        final short[] bestValue;
        final MutableLong index;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            resultLock = new Object();
            matched = new boolean[1];
            bestIndex = new long[] { Long.MIN_VALUE };
            bestValue = new short[1];
            index = MutableLong.of(0);
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Runnable worker = () -> {
                long nextIndex = 0;
                short next = 0;
                boolean found = false;
                long lastMatchIndex = 0;
                short lastMatch = 0;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    nextIndex = index.getAndIncrement();
                                    next = elements.nextShort();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) {
                                setError(eHolder, e);
                                break;
                            }
                        }

                        if (predicate.test(next)) {
                            found = true;
                            lastMatchIndex = nextIndex;
                            lastMatch = next;
                        }
                    }

                    if (found && eHolder.value() == null) {
                        synchronized (resultLock) {
                            if (!matched[0] || lastMatchIndex > bestIndex[0]) {
                                matched[0] = true;
                                bestIndex[0] = lastMatchIndex;
                                bestValue[0] = lastMatch;
                            }
                        }
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            };

            for (int i = 0; i < maxThreadNum; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return matched[0] ? OptionalShort.of(bestValue[0]) : OptionalShort.empty();
    }

    /**
     * Returns a parallel {@code ShortStream} formed by zipping this stream with stream {@code b},
     * applying the given function to corresponding element pairs. If the stream can be processed
     * sequentially, uses {@code ShortStream.zip}; otherwise uses primitive worker threads with a bounded primitive buffer for
     * concurrent element-pair processing. The zipped stream length equals the shorter input stream.
     *
     * <p>The output order is not guaranteed when the zip runs on worker threads: the pairs are taken from the two
     * streams in encounter order, but the workers apply {@code zipFunction} and publish the results concurrently.</p>
     *
     * @param b the second stream to zip with
     * @param zipFunction a function applied to corresponding elements of the two streams
     * @return a new parallel {@code ShortStream} of zipped results
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @Override
    public ShortStream zipWith(final ShortStream b, final ShortBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum)) {
            return new ParallelIteratorShortStream(ShortStream.zip(this, b, zipFunction), false, maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, null);
        }

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, this::iteratorEx, b::iteratorEx,
                (iterA, iterB) -> new ParallelIteratorShortStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor), false,
                        maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(this, b), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns a parallel {@code ShortStream} formed by zipping this stream with streams {@code b}
     * and {@code c}, applying the given function to corresponding element triples. If the stream
     * can be processed sequentially, uses {@code ShortStream.zip}; otherwise uses
     * primitive worker threads with a bounded primitive buffer for concurrent element-triple processing. The zipped stream
     * length equals the shortest input stream.
     *
     * <p>The output order is not guaranteed when the zip runs on worker threads: the triples are taken from the three
     * streams in encounter order, but the workers apply {@code zipFunction} and publish the results concurrently.</p>
     *
     * @param b the second stream to zip with
     * @param c the third stream to zip with
     * @param zipFunction a function applied to corresponding elements of the three streams
     * @return a new parallel {@code ShortStream} of zipped results
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @Override
    public ShortStream zipWith(final ShortStream b, final ShortStream c, final ShortTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum)) {
            return new ParallelIteratorShortStream(ShortStream.zip(this, b, c, zipFunction), false, maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, null);
        }

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, c, this::iteratorEx, b::iteratorEx, c::iteratorEx,
                (iterA, iterB, iterC) -> new ParallelIteratorShortStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, iterC, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor), false,
                        maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(List.of(this, b, c)), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns a parallel {@code ShortStream} formed by zipping this stream with stream {@code b}
     * using padding values when one stream is shorter than the other. If the stream can be
     * processed sequentially, uses {@code ShortStream.zip}; otherwise uses primitive worker threads with a bounded primitive buffer.
     * The zipped stream length equals the longer input stream.
     *
     * <p>The output order is not guaranteed when the zip runs on worker threads: the pairs are taken from the two
     * streams in encounter order, but the workers apply {@code zipFunction} and publish the results concurrently.</p>
     *
     * @param b the second stream to zip with
     * @param valueForNoneA the padding value used when this stream is exhausted before {@code b}
     * @param valueForNoneB the padding value used when {@code b} is exhausted before this stream
     * @param zipFunction a function applied to corresponding elements (with padding as needed)
     * @return a new parallel {@code ShortStream} of zipped results
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @Override
    public ShortStream zipWith(final ShortStream b, final short valueForNoneA, final short valueForNoneB, final ShortBinaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum)) {
            return new ParallelIteratorShortStream(ShortStream.zip(this, b, valueForNoneA, valueForNoneB, zipFunction), false, maxThreadNum, splitStrategy,
                    asyncExecutor, cancelUncompletedThreads, null);
        }

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, this::iteratorEx, b::iteratorEx,
                (iterA, iterB) -> new ParallelIteratorShortStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, valueForNoneA, valueForNoneB, zipFunction, maxThreadNum, cancelUncompletedThreads,
                                asyncExecutor),
                        false, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(this, b), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns a parallel {@code ShortStream} formed by zipping this stream with streams {@code b}
     * and {@code c} using padding values when streams have unequal lengths. If the stream can be
     * processed sequentially, uses {@code ShortStream.zip}; otherwise uses primitive worker threads with a bounded primitive buffer.
     * The zipped stream length equals the longest input stream.
     *
     * <p>The output order is not guaranteed when the zip runs on worker threads: the triples are taken from the three
     * streams in encounter order, but the workers apply {@code zipFunction} and publish the results concurrently.</p>
     *
     * @param b the second stream to zip with
     * @param c the third stream to zip with
     * @param valueForNoneA the padding value used when this stream is exhausted
     * @param valueForNoneB the padding value used when {@code b} is exhausted
     * @param valueForNoneC the padding value used when {@code c} is exhausted
     * @param zipFunction a function applied to corresponding elements (with padding as needed)
     * @return a new parallel {@code ShortStream} of zipped results
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @Override
    public ShortStream zipWith(final ShortStream b, final ShortStream c, final short valueForNoneA, final short valueForNoneB, final short valueForNoneC,
            final ShortTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum)) {
            return new ParallelIteratorShortStream(ShortStream.zip(this, b, c, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction), false, maxThreadNum,
                    splitStrategy, asyncExecutor, cancelUncompletedThreads, null);
        }

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, c, this::iteratorEx, b::iteratorEx, c::iteratorEx,
                (iterA, iterB, iterC) -> new ParallelIteratorShortStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction, maxThreadNum,
                                cancelUncompletedThreads, asyncExecutor),
                        false, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(List.of(this, b, c)), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns {@code true} since this stream executes operations in parallel.
     *
     * @return {@code true}
     */
    @Override
    public boolean isParallel() {
        return true;
    }

    /**
     * Returns an equivalent sequential {@link ShortStream} backed by the same underlying iterator.
     * The sequential stream is created lazily and cached for reuse on subsequent calls.
     *
     * <p>Closing or terminating this parallel stream also closes the returned view, running the close handlers
     * registered on the view itself; using the view afterwards throws {@code IllegalStateException}.
     *
     * @return a sequential ShortStream over the same elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public ShortStream sequential() throws IllegalStateException {
        assertNotClosed();

        IteratorShortStream tmp = sequential;

        if (tmp == null) {
            synchronized (closeRegistrationLock()) {
                assertNotClosed();
                tmp = sequential;

                if (tmp == null) {
                    tmp = new IteratorShortStream(elements, isSorted(), closeHandlersForNewStream());
                    sequential = tmp;
                }
            }
        }

        return tmp;
    }

    @Override
    protected BaseStream<?, ?, ?, ?, ?, ?, ?, ?> detachSequentialForClose() {
        final IteratorShortStream seq = sequential;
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
        //  assertNotClosed();

        return maxThreadNum;
    }

    /**
     * Returns the {@link BaseStream.SplitStrategy} configured for this stream. Since this
     * stream is iterator-backed, elements are always consumed via a shared synchronized iterator
     * regardless of the split strategy; it is passed on to the streams this stream creates.
     *
     * @return the split strategy for this parallel stream
     */
    @Override
    protected BaseStream.SplitStrategy splitStrategy() {
        //  assertNotClosed();

        return splitStrategy;
    }

    /**
     * Returns the {@link AsyncExecutor} used to submit parallel tasks for this stream.
     *
     * @return the async executor for this parallel stream
     */
    @Override
    protected AsyncExecutor asyncExecutor() {
        //   assertNotClosed();

        return asyncExecutor;
    }

    /**
     * Returns whether unfinished worker threads should be cancelled when a buffered parallel stage stops early or closes.
     *
     * @return {@code true} if unfinished worker threads should be cancelled
     */
    @Override
    protected boolean cancelUncompletedThreads() {
        return cancelUncompletedThreads;
    }
}
