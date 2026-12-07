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
import com.landawn.abacus.util.MutableLong;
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
 * A parallel implementation of IntStream backed by an iterator that enables concurrent processing
 * of int elements across multiple threads. This class extends IteratorIntStream and overrides
 * key operations to execute them in parallel using a configurable thread pool.
 *
 * <p>The parallel execution distributes work using synchronized iterator access to ensure
 * thread-safe element consumption while maintaining high throughput for CPU-intensive operations.
 * An iterator cannot be split, so every parallel operation of this stream has its workers take the
 * elements one at a time from that shared cursor, whatever {@link SplitStrategy} is configured; the
 * strategy has no effect on this stream's own operations and is only carried over to derived streams.
 *
 * <p>An intermediate operation only builds the next stage: its worker threads are started when the returned stream
 * is first traversed, pass their results to the consumer through a bounded buffer, and stop taking elements from the
 * iterator as soon as one of them fails or the returned stream is closed. The operations overridden here run without
 * worker threads when this stream is limited to a single thread ({@code maxThreadNum} is 1).
 *
 * <p>Operations that this class does not override (for example {@code sum()}, {@code min()}, {@code max()},
 * {@code count()}, {@code distinct()}, {@code limit(long)} and {@code skip(long)}) are inherited from
 * {@link IteratorIntStream} and read the iterator sequentially, on the thread that traverses the stream; the stream
 * returned by an inherited intermediate operation is still a parallel stream with the same settings.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a parallel int stream from an iterator
 * IntIterator intIterator = IntIterator.of(1, -2, 3);
 * IntStream stream = IntStream.of(intIterator).parallel();
 *
 * // Process elements in parallel
 * int sum = stream.filter(i -> i > 0).sum();
 * }</pre>
 *
 * <p><b>Thread Safety:</b> A parallel operation synchronizes its own worker threads while they
 * consume the underlying iterator. The stream instance itself is not intended to be driven
 * concurrently by multiple callers or reused for independent operations.
 *
 * <p><b>Encounter Order:</b> Unless an operation explicitly states otherwise, parallel intermediate
 * operations may emit elements in a different order from the source.
 *
 * <p><b>Read-ahead:</b> The workers of a parallel intermediate operation run ahead of the consumer by up to a bounded
 * buffer, so its callback (predicate, mapper, {@code onEach} action) can also be invoked for elements that a
 * short-circuiting downstream operation (for example {@code limit}) never consumes; those elements have been taken
 * from the underlying iterator.
 * The buffer bounds the results waiting to be consumed, not the elements tested: a selective {@code filter} (or any
 * stage that queues nothing for the elements it rejects) can test the whole input while the caller still holds its
 * first result.
 *
 * <p><b>Failure Handling:</b> Terminal operations wait for every submitted worker before closing
 * the stream or a temporary executor. When all workers succeed, partial results are finished
 * before cleanup; on failure, partial results are discarded, the primary failure is rethrown,
 * and cleanup failures are suppressed; a later failure of another worker may or may not be attached as suppressed.
 * Because of that wait, a result that is already known (a match found by {@code anyMatch} or {@code findFirst}, for
 * example) or a failure is returned only after a worker that is inside the iterator's {@code hasNext()} or
 * {@code nextInt()} has come back from it: an iterator that blocks until more data arrives delays the return until
 * then, where a sequential stream would return at once.
 *
 * @see IteratorIntStream
 * @see IntStream#parallel()
 */
final class ParallelIteratorIntStream extends IteratorIntStream {
    private final int maxThreadNum;
    private final SplitStrategy splitStrategy;
    private final AsyncExecutor asyncExecutor;
    private final boolean cancelUncompletedThreads;
    private volatile IteratorIntStream sequential;

    /**
     * Constructs a ParallelIteratorIntStream from an IntIterator with the specified configuration for parallel processing.
     * This constructor initializes all parameters for controlling parallel execution behavior.
     *
     * @param values the IntIterator to stream from; must not be {@code null}, and must not be advanced externally
     * @param sorted whether the iterator elements are in sorted order
     * @param maxThreadNum the maximum number of threads to use for parallel operations ({@code 0} uses the default)
     * @param splitStrategy the strategy passed on to derived streams ({@code null} uses the default); the operations of
     *        this stream always share the iterator
     * @param asyncExecutor the executor for running parallel tasks ({@code null} uses the default)
     * @param cancelUncompletedThreads whether to request cancellation of unfinished worker threads when a buffered parallel stage stops early or closes
     * @param closeHandlers handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null} or {@code maxThreadNum} is negative
     */
    ParallelIteratorIntStream(final IntIterator values, final boolean sorted, final int maxThreadNum, final SplitStrategy splitStrategy,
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
     * Constructs a ParallelIteratorIntStream from an IntStream with the specified configuration for parallel processing.
     * The source stream's iterator is adopted, and the source stream's own close handlers are merged
     * with the specified ones, so closing this stream also closes the source stream.
     *
     * @param stream the source {@code IntStream} to iterate over; a {@code null} stream is treated as empty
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
    ParallelIteratorIntStream(final IntStream stream, final boolean sorted, final int maxThreadNum, final SplitStrategy splitStrategy,
            final AsyncExecutor asyncExecutor, final boolean cancelUncompletedThreads, final Deque<LocalRunnable> closeHandlers)
            throws IllegalStateException, IllegalArgumentException {
        this(iterateClosingOnFailure(stream, closeHandlers), sorted, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                mergeCloseHandlers(closeHandlers, stream));
    }

    /**
     * Constructs a ParallelIteratorIntStream from a boxed {@code Stream<Integer>} with the specified configuration for
     * parallel processing. The source stream's iterator is adopted and unboxed to an {@code IntIterator}, and the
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
    ParallelIteratorIntStream(final Stream<Integer> stream, final boolean sorted, final int maxThreadNum, final SplitStrategy splitStrategy,
            final AsyncExecutor asyncExecutor, final boolean cancelUncompletedThreads, final Deque<LocalRunnable> closeHandlers)
            throws IllegalStateException, IllegalArgumentException {
        this(intIterator(iterateClosingOnFailure(stream, closeHandlers)), sorted, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                mergeCloseHandlers(closeHandlers, stream));
    }

    /**
     * Returns a parallel stream consisting of the elements of this stream that match the given predicate. Uses the
     * sequential implementation, without worker threads, when this stream is limited to a single thread
     * ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads take the elements one
     * at a time from the shared iterator, test them concurrently and pass the matching elements to the returned stream
     * through a bounded primitive buffer without boxing.
     *
     * <p>The order of elements in the resulting stream is not guaranteed when worker threads are used.
     *
     * @param predicate a non-interfering, stateless predicate to apply to each element
     * @return a new parallel {@code IntStream} of the matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public IntStream filter(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.filter(predicate);
        }

        final IntIterator source = iteratorEx();
        final List<IntIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIterator() {
                private int next;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext) {
                        try {
                            while (stopped.isFalse()) {
                                synchronized (source) {
                                    if (stopped.isFalse() && source.hasNext()) {
                                        next = source.nextInt();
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
                public int nextInt() throws NoSuchElementException {
                    if (!hasNext && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    return next;
                }
            });
        }

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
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
     * fails or is closed first: the workers take the elements from the iterator in encounter order, and an element that
     * has been taken is still tested, and retained, after another worker has found a non-matching element. The order of
     * elements in the resulting stream is not guaranteed.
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

        if (canBeSequential(maxThreadNum)) {
            return super.takeWhile(predicate);
        }

        final IntIterator source = iteratorEx();
        final List<IntIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean hasMore = MutableBoolean.of(true);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIterator() {
                private int next;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext && hasMore.isTrue() && stopped.isFalse()) {
                        final int candidate;

                        synchronized (source) {
                            if (hasMore.isFalse() || stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (source.hasNext()) {
                                    candidate = source.nextInt();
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
            hasMore.setFalse();
        };

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopWorkers, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel stream after dropping the leading elements that match the predicate. Uses the sequential
     * implementation, without worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is
     * 1; the result is still a parallel stream); otherwise the leading run is dropped by one worker at a time (the
     * predicate calls are serialized, so exactly the leading run is dropped, as in a sequential stream), and from the
     * first non-matching element on the workers take the remaining elements from the shared iterator without testing
     * them and pass them to the returned stream through a bounded primitive buffer without boxing.
     *
     * <p>The first non-matching element and all remaining elements are retained, but their output order is not
     * guaranteed to match the source encounter order.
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

        if (canBeSequential(maxThreadNum)) {
            return super.dropWhile(predicate);
        }

        final IntIterator source = iteratorEx();
        final List<IntIterator> iters = new ArrayList<>(maxThreadNum);
        final Object dropLock = new Object();
        final AtomicBoolean dropped = new AtomicBoolean(false);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIterator() {
                private int next;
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
                                                next = source.nextInt();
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
                                        next = source.nextInt();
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
                public int nextInt() throws NoSuchElementException {
                    if (!hasNext && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    return next;
                }
            });
        }

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code IntStream} consisting of the results of applying the given function to the elements of
     * this stream. Uses the sequential implementation, without worker threads, when this stream is limited to a single
     * thread ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads take the
     * elements one at a time from the shared iterator, apply the mapper concurrently and pass the results to the
     * returned stream through a bounded primitive buffer without boxing.
     *
     * <p>The order of elements in the resulting stream is not guaranteed when worker threads are used.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code IntStream} of the mapped elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream map(final IntUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.map(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<IntIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIterator() {
                private int next;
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
                                    next = source.nextInt();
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
     * Returns a parallel {@code CharStream} consisting of the results of applying the given function to the elements
     * of this stream. Uses the sequential implementation, without worker threads, when this stream is limited to a
     * single thread ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads take
     * the elements one at a time from the shared iterator, apply the mapper concurrently and pass the results to the
     * returned stream through a bounded primitive buffer without boxing.
     *
     * <p>The order of elements in the resulting stream is not guaranteed when worker threads are used.
     *
     * @param mapper a non-interfering, stateless function mapping {@code int} to {@code char}
     * @return a new parallel {@code CharStream} of the mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream mapToChar(final IntToCharFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToChar(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<CharIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new CharIterator() {
                private int next;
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
                                    next = source.nextInt();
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

        return new ParallelIteratorCharStream(ParallelPrimitiveBuffer.concatChar(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code ByteStream} consisting of the results of applying the given function to the elements
     * of this stream. Uses the sequential implementation, without worker threads, when this stream is limited to a
     * single thread ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads take
     * the elements one at a time from the shared iterator, apply the mapper concurrently and pass the results to the
     * returned stream through a bounded primitive buffer without boxing.
     *
     * <p>The order of elements in the resulting stream is not guaranteed when worker threads are used.
     *
     * @param mapper a non-interfering, stateless function mapping {@code int} to {@code byte}
     * @return a new parallel {@code ByteStream} of the mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream mapToByte(final IntToByteFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToByte(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<ByteIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ByteIterator() {
                private int next;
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
                                    next = source.nextInt();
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

        return new ParallelIteratorByteStream(ParallelPrimitiveBuffer.concatByte(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code ShortStream} consisting of the results of applying the given function to the elements
     * of this stream. Uses the sequential implementation, without worker threads, when this stream is limited to a
     * single thread ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads take
     * the elements one at a time from the shared iterator, apply the mapper concurrently and pass the results to the
     * returned stream through a bounded primitive buffer without boxing.
     *
     * <p>The order of elements in the resulting stream is not guaranteed when worker threads are used.
     *
     * @param mapper a non-interfering, stateless function mapping {@code int} to {@code short}
     * @return a new parallel {@code ShortStream} of the mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream mapToShort(final IntToShortFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToShort(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<ShortIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIterator() {
                private int next;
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
                                    next = source.nextInt();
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
     * Returns a parallel {@code LongStream} consisting of the results of applying the given function to the elements
     * of this stream. Uses the sequential implementation, without worker threads, when this stream is limited to a
     * single thread ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads take
     * the elements one at a time from the shared iterator, apply the mapper concurrently and pass the results to the
     * returned stream through a bounded primitive buffer without boxing.
     *
     * <p>The order of elements in the resulting stream is not guaranteed when worker threads are used.
     *
     * @param mapper a non-interfering, stateless function mapping {@code int} to {@code long}
     * @return a new parallel {@code LongStream} of the mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream mapToLong(final IntToLongFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToLong(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<LongIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new LongIterator() {
                private int next;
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
                                    next = source.nextInt();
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

        return new ParallelIteratorLongStream(ParallelPrimitiveBuffer.concatLong(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code FloatStream} consisting of the results of applying the given function to the elements
     * of this stream. Uses the sequential implementation, without worker threads, when this stream is limited to a
     * single thread ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads take
     * the elements one at a time from the shared iterator, apply the mapper concurrently and pass the results to the
     * returned stream through a bounded primitive buffer without boxing.
     *
     * <p>The order of elements in the resulting stream is not guaranteed when worker threads are used.
     *
     * @param mapper a non-interfering, stateless function mapping {@code int} to {@code float}
     * @return a new parallel {@code FloatStream} of the mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream mapToFloat(final IntToFloatFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToFloat(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<FloatIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new FloatIterator() {
                private int next;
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
                                    next = source.nextInt();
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

        return new ParallelIteratorFloatStream(ParallelPrimitiveBuffer.concatFloat(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code DoubleStream} consisting of the results of applying the given function to the elements
     * of this stream. Uses the sequential implementation, without worker threads, when this stream is limited to a
     * single thread ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads take
     * the elements one at a time from the shared iterator, apply the mapper concurrently and pass the results to the
     * returned stream through a bounded primitive buffer without boxing.
     *
     * <p>The order of elements in the resulting stream is not guaranteed when worker threads are used.
     *
     * @param mapper a non-interfering, stateless function mapping {@code int} to {@code double}
     * @return a new parallel {@code DoubleStream} of the mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream mapToDouble(final IntToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToDouble(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<DoubleIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new DoubleIterator() {
                private int next;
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
                                    next = source.nextInt();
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

        return new ParallelIteratorDoubleStream(ParallelPrimitiveBuffer.concatDouble(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel object {@code Stream} consisting of the results of applying the given function to the
     * elements of this stream. Uses the sequential implementation, without worker threads, when this stream is limited
     * to a single thread ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads
     * take the elements one at a time from the shared iterator, apply the mapper concurrently and pass the mapped
     * objects to the returned stream through a bounded buffer.
     *
     * <p>The order of elements in the resulting stream is not guaranteed when worker threads are used.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel object {@code Stream} of the mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> mapToObj(final IntFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToObj(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<Iterator<T>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private int next;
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
                                    next = source.nextInt();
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
     * Returns a parallel {@code IntStream} consisting of the results of replacing each element of this stream with the
     * contents of the {@code IntStream} the mapper returns for it. Uses the sequential implementation, without worker
     * threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Each mapped stream is closed once its elements have been
     * consumed, and at the latest when the returned stream is closed. The order of elements in the resulting stream is
     * not guaranteed when worker threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            return super.flatMap(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<IntIteratorEx> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the stream this method returns, for the workers' "flatMap into itself"
        // check. That stream is built on the workers, so it does not exist yet while they are created: the holder is set right after the
        // stream is created, before it is returned. No worker runs before that (the workers start on the first hasNext() of the returned
        // stream), and starting them publishes the value to them.
        final Holder<IntIteratorEx> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIteratorEx() {
                private int next;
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
                                    next = source.nextInt();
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

                        // deep review 2026-11-30 (round 8, F-2): as the sequential flatMap. The upstream itself was read by this worker
                        // past the source lock and then closed by this stage (elements were lost), and the returned stream itself made this
                        // worker wait for the buffer it feeds (a hang). Checked before the mapped stream is opened or adopted, so this
                        // stage neither reads nor closes it; the failure stops the sibling workers and reaches the consumer as any worker
                        // failure does.
                        if (mapped == ParallelIteratorIntStream.this
                                || (mapped instanceof final IteratorIntStream stream && stream.elements == resultIterator.value())) {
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
     * Returns a parallel {@code IntStream} consisting of the results of replacing each element of this stream with the
     * contents of the collection the mapper returns for it. Uses the sequential implementation, without worker
     * threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and unbox the elements of the mapped collections into a bounded primitive buffer that feeds
     * the returned stream.
     *
     * <p>A {@code null} or empty mapped collection contributes no elements, and a {@code null} element of a mapped
     * collection is treated as {@code 0}. The order of elements in the resulting stream is not guaranteed when worker
     * threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            return super.flatmap(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<IntIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIterator() {
                private int next;
                private boolean exhausted;
                private boolean hasNext;
                private Iterator<? extends Integer> cur = null;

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
                                    next = source.nextInt();
                                } else {
                                    exhausted = true;
                                    cur = null;
                                    break;
                                }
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
                        // A failing collection iterator stops the sibling workers, as a failure in hasNext() does.
                        stopped.setTrue();
                        cur = null;
                        throw e;
                    }
                    return value == null ? 0 : value;
                }
            });
        }

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code IntStream} consisting of the results of replacing each element of this stream with the
     * contents of the {@code int[]} the mapper returns for it. Uses the sequential implementation, without worker
     * threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently, read the mapped arrays in place and pass their elements to the returned stream through a
     * bounded primitive buffer without boxing.
     *
     * <p>A {@code null} or empty mapped array contributes no elements. The order of elements in the resulting stream is
     * not guaranteed when worker threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapArray(mapper);
        }

        final IntIterator source = iteratorEx();
        // Worker state (cur/idx/len/exhausted) is exclusively worker-owned; PrimitiveRing drops worker references on close without cross-thread mutation.
        final List<IntIterator> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIterator() {
                private int next;
                private boolean exhausted;
                private int[] cur = null;
                private int len = 0;
                private int idx = 0;

                @Override
                public boolean hasNext() {
                    try {
                        while (idx >= len && !exhausted && stopped.isFalse()) {
                            cur = null;

                            synchronized (source) {
                                if (stopped.isFalse() && source.hasNext()) {
                                    next = source.nextInt();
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
                public int nextInt() throws NoSuchElementException {
                    if (idx >= len && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final int val = cur[idx++];

                    if (idx >= len) {
                        cur = null;
                    }

                    return val;
                }
            });
        }

        return new ParallelIteratorIntStream(ParallelPrimitiveBuffer.concatInt(iters, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@code CharStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code CharStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Each mapped stream is closed once its elements have been
     * consumed, and at the latest when the returned stream is closed. The order of elements in the resulting stream is
     * not guaranteed when worker threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToChar(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<CharIteratorEx> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<CharIteratorEx> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new CharIteratorEx() {
                private int next;
                private boolean exhausted;
                private boolean hasNext;
                private CharIterator cur = null;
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
                                    next = source.nextInt();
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

                        final CharStream mapped;

                        try {
                            mapped = mapper.apply(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before), checked as
                        // in flatMap above; a mapped stream of another type cannot be the upstream.
                        if (mapped instanceof final IteratorCharStream stream && stream.elements == resultIterator.value()) {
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

        final CharStream result = new ParallelIteratorCharStream(ParallelPrimitiveBuffer.concatChar(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel {@code ByteStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code ByteStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Each mapped stream is closed once its elements have been
     * consumed, and at the latest when the returned stream is closed. The order of elements in the resulting stream is
     * not guaranteed when worker threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToByte(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<ByteIteratorEx> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<ByteIteratorEx> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ByteIteratorEx() {
                private int next;
                private boolean exhausted;
                private boolean hasNext;
                private ByteIterator cur = null;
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
                                    next = source.nextInt();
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

                        final ByteStream mapped;

                        try {
                            mapped = mapper.apply(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before), checked as
                        // in flatMap above; a mapped stream of another type cannot be the upstream.
                        if (mapped instanceof final IteratorByteStream stream && stream.elements == resultIterator.value()) {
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

        final ByteStream result = new ParallelIteratorByteStream(ParallelPrimitiveBuffer.concatByte(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel {@code ShortStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code ShortStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Each mapped stream is closed once its elements have been
     * consumed, and at the latest when the returned stream is closed. The order of elements in the resulting stream is
     * not guaranteed when worker threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToShort(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<ShortIteratorEx> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<ShortIteratorEx> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIteratorEx() {
                private int next;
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
                                    next = source.nextInt();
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

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before), checked as
                        // in flatMap above; a mapped stream of another type cannot be the upstream.
                        if (mapped instanceof final IteratorShortStream stream && stream.elements == resultIterator.value()) {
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
     * Returns a parallel {@code LongStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code LongStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Each mapped stream is closed once its elements have been
     * consumed, and at the latest when the returned stream is closed. The order of elements in the resulting stream is
     * not guaranteed when worker threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToLong(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<LongIteratorEx> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<LongIteratorEx> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new LongIteratorEx() {
                private int next;
                private boolean exhausted;
                private boolean hasNext;
                private LongIterator cur = null;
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
                                    next = source.nextInt();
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

                        final LongStream mapped;

                        try {
                            mapped = mapper.apply(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before), checked as
                        // in flatMap above; a mapped stream of another type cannot be the upstream.
                        if (mapped instanceof final IteratorLongStream stream && stream.elements == resultIterator.value()) {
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

        final LongStream result = new ParallelIteratorLongStream(ParallelPrimitiveBuffer.concatLong(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel {@code FloatStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code FloatStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Each mapped stream is closed once its elements have been
     * consumed, and at the latest when the returned stream is closed. The order of elements in the resulting stream is
     * not guaranteed when worker threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToFloat(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<FloatIteratorEx> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<FloatIteratorEx> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new FloatIteratorEx() {
                private int next;
                private boolean exhausted;
                private boolean hasNext;
                private FloatIterator cur = null;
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
                                    next = source.nextInt();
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

                        final FloatStream mapped;

                        try {
                            mapped = mapper.apply(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before), checked as
                        // in flatMap above; a mapped stream of another type cannot be the upstream.
                        if (mapped instanceof final IteratorFloatStream stream && stream.elements == resultIterator.value()) {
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

        final FloatStream result = new ParallelIteratorFloatStream(ParallelPrimitiveBuffer.concatFloat(iters, cancelUncompletedThreads, asyncExecutor), false,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel {@code DoubleStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code DoubleStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Each mapped stream is closed once its elements have been
     * consumed, and at the latest when the returned stream is closed. The order of elements in the resulting stream is
     * not guaranteed when worker threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToDouble(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<DoubleIteratorEx> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<DoubleIteratorEx> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new DoubleIteratorEx() {
                private int next;
                private boolean exhausted;
                private boolean hasNext;
                private DoubleIterator cur = null;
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
                                    next = source.nextInt();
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

                        final DoubleStream mapped;

                        try {
                            mapped = mapper.apply(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        // deep review 2026-11-30 (round 8, F-2): the returned stream itself (a hang or a wrong result before), checked as
                        // in flatMap above; a mapped stream of another type cannot be the upstream.
                        if (mapped instanceof final IteratorDoubleStream stream && stream.elements == resultIterator.value()) {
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

        final DoubleStream result = new ParallelIteratorDoubleStream(ParallelPrimitiveBuffer.concatDouble(iters, cancelUncompletedThreads, asyncExecutor),
                false, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);
        resultIterator.setValue(result.iteratorEx()); // set before the stream is returned, so before any worker can start: see resultIterator above

        return result;
    }

    /**
     * Returns a parallel object {@code Stream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code Stream} the mapper returns for it. Uses the sequential implementation, without worker
     * threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded buffer.
     *
     * <p>A {@code null} mapped stream is treated as empty. Each mapped stream is closed once its elements have been
     * consumed, and at the latest when the returned stream is closed. The order of elements in the resulting stream is
     * not guaranteed when worker threads are used.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that returns a {@code Stream<? extends T>} for each element
     * @return a new parallel object {@code Stream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final IntFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToObj(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<ObjIteratorEx<T>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);
        // deep review 2026-11-30 (round 8, F-2): the iterator of the returned stream, for the workers' check; as in flatMap above.
        final Holder<ObjIteratorEx<T>> resultIterator = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private int next;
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
                                    next = source.nextInt();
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
     * elements of this stream. When this stream is limited to a single thread ({@code maxThreadNum} is 1) the elements
     * are mapped without worker threads and each mapped array is read in place, as {@code flatMapArray} does (the
     * result is still a parallel stream); otherwise worker threads take the elements one at a time from the shared
     * iterator, call the mapper concurrently, index the mapped arrays directly and pass their elements to the returned
     * stream through a bounded buffer.
     *
     * <p>A {@code null} or empty mapped array contributes no elements. The order of elements in the resulting stream is
     * not guaranteed when worker threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            // Review 2026-11-27: as flatMapArray, the sequential view reads each mapped array in place (and stops after
            // close()); the inherited path went through flatMapToObj(t -> Stream.of(mapper.apply(t))), one stream per element.
            //noinspection resource
            return new ParallelIteratorStream<>(sequential().flatMapArrayToObj(mapper), false, null, maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, null);
        }

        final IntIterator source = iteratorEx();
        final List<ObjIteratorEx<T>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private int next;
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
                                    next = source.nextInt();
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
     * Returns a parallel object {@code Stream} consisting of the results of replacing each element of this stream with
     * the contents of the collection the mapper returns for it. Uses the sequential implementation, without worker
     * threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped collections to the returned stream through a bounded
     * buffer.
     *
     * <p>A {@code null} or empty mapped collection contributes no elements. The order of elements in the resulting
     * stream is not guaranteed when worker threads are used.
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

        if (canBeSequential(maxThreadNum)) {
            return super.flatmapToObj(mapper);
        }

        final IntIterator source = iteratorEx();
        final List<ObjIteratorEx<T>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private int next;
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
                                    next = source.nextInt();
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
     * Returns a parallel stream that performs the given action on each element before passing it downstream. Uses the
     * sequential implementation, without worker threads, when this stream is limited to a single thread
     * ({@code maxThreadNum} is 1; the result is still a parallel stream), applying the action as the elements are
     * consumed and keeping the encounter order; otherwise the action is invoked concurrently on worker threads, as the
     * mapper of {@link #map(IntUnaryOperator)} is: the workers run ahead of the consumer, so with a short-circuiting
     * downstream operation (for example {@code limit}) the action can also be applied to elements that are never
     * consumed, and the order of elements in the resulting stream is not guaranteed.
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

        if (canBeSequential(maxThreadNum)) {
            return super.onEach(action);
        }

        return map(value -> {
            action.accept(value);
            return value;
        });
    }

    /**
     * Performs the given action on each element of this stream in parallel. Runs sequentially on the calling thread
     * when this stream is limited to a single thread ({@code maxThreadNum} is 1); otherwise worker threads take the
     * elements one at a time from the shared iterator and apply the action concurrently.
     *
     * <p>The order of the action invocations is not guaranteed. Once the action throws, the workers stop taking
     * further elements, so some elements may never be processed; after all workers have finished, the first exception
     * is rethrown and any later ones are added to it as suppressed exceptions.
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
                int next = 0;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.nextInt();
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
     * {@inheritDoc}
     *
     * <p>In this parallel stream, threads take elements one at a time from a shared cursor into separate
     * partial maps, which are merged afterwards, so colliding values reach {@code mergeFunction} in no
     * particular order. The merge function must therefore be commutative as well as associative; for example
     * {@code (a, b) -> a} does not reliably keep the value of the first element in encounter order.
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
                        int next = 0;

                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (elements.hasNext()) {
                                        next = elements.nextInt();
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
     * {@inheritDoc}
     *
     * <p>In this parallel stream, threads take elements one at a time from a shared cursor, so each
     * downstream container receives an interleaved subset of its group's elements; an order-sensitive
     * downstream result (for example {@code Collectors.toList()}) may not follow the encounter order.
     */
    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.IntFunction<? extends K, E> keyMapper,
            final Collector<? super Integer, ?, D> downstream, final Supplier<? extends M> mapFactory)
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
        final BiConsumer<Object, ? super Integer> downstreamAccumulator;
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
            downstreamAccumulator = (BiConsumer<Object, ? super Integer>) downstream.accumulator();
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
                        int next = 0;

                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (elements.hasNext()) {
                                        next = elements.nextInt();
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
     * {@inheritDoc}
     *
     * <p>In this parallel stream, threads take elements one at a time from a shared cursor, so each
     * partial result covers an interleaved subset of the elements. The accumulator must therefore be
     * commutative as well as associative; otherwise the result can differ from a sequential reduction
     * and from run to run.
     *
     * <p>A worker that receives no element contributes no partial result: {@code identity} is folded in once per
     * worker that accumulated at least one element (and returned as is for an empty stream). With an identity that
     * is not neutral for the accumulator the result therefore depends on how many workers received elements, which
     * depends on thread scheduling (regardless of the split strategy).
     */
    @Override
    public int reduce(final int identity, final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (canBeSequential(maxThreadNum)) {
            return super.reduce(identity, accumulator);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final int[] partialResults;
        final boolean[] hasElements;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            partialResults = new int[maxThreadNum];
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
                    int result = identity;
                    boolean hasElement = false;
                    int next = 0;

                    try {
                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (elements.hasNext()) {
                                        next = elements.nextInt();
                                    } else {
                                        break;
                                    }
                                } catch (final Throwable e) {
                                    setError(eHolder, e);
                                    break;
                                }
                            }

                            result = accumulator.applyAsInt(result, next);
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
            int result = identity;

            for (int i = 0; i < maxThreadNum; i++) {
                if (hasElements[i]) {
                    result = !hasAny ? partialResults[i] : accumulator.applyAsInt(result, partialResults[i]);
                    hasAny = true;
                }
            }

            return hasAny ? result : identity;
        }, this, asyncExecutor, asyncExecutorToUse, (RuntimeException) null);
    }

    /**
     * {@inheritDoc}
     *
     * <p>In this parallel stream, threads take elements one at a time from a shared cursor, so each
     * partial result covers an interleaved subset of the elements. The accumulator must therefore be
     * commutative as well as associative; otherwise the result can differ from a sequential reduction
     * and from run to run.
     */
    @Override
    public OptionalInt reduce(final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (canBeSequential(maxThreadNum)) {
            return super.reduce(accumulator);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final int[] partialResults;
        final boolean[] hasValues;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            partialResults = new int[maxThreadNum];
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
                    int result = 0;
                    int next = 0;

                    try {
                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (elements.hasNext()) {
                                        next = elements.nextInt();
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
                                result = accumulator.applyAsInt(result, next);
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
            int result = 0;

            for (int i = 0; i < maxThreadNum; i++) {
                if (hasValues[i]) {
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
     * {@inheritDoc}
     *
     * <p>In this parallel stream, threads take elements one at a time from a shared cursor, so each
     * container receives an interleaved subset of the elements; an order-sensitive result (for example
     * an {@code IntList}) may not follow the encounter order.
     */
    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjIntConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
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
                        int next = 0;

                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (elements.hasNext()) {
                                        next = elements.nextInt();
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
     * Returns {@code true} if any element of this stream matches the given predicate, evaluated in parallel. Runs
     * sequentially on the calling thread when this stream is limited to a single thread ({@code maxThreadNum} is 1);
     * otherwise worker threads take the elements one at a time from the shared iterator and test them concurrently,
     * and stop taking elements as soon as a matching element is found. Returns {@code false} if the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if any element of this stream matches the given predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
                int next = 0;

                try {
                    while (result.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.nextInt();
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
     * Returns {@code true} if all elements of this stream match the given predicate, evaluated in parallel. Runs
     * sequentially on the calling thread when this stream is limited to a single thread ({@code maxThreadNum} is 1);
     * otherwise worker threads take the elements one at a time from the shared iterator and test them concurrently,
     * and stop taking elements as soon as a non-matching element is found. Returns {@code true} if the stream is
     * empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if all elements of this stream match the given predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
                int next = 0;

                try {
                    while (result.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.nextInt();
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
     * Returns {@code true} if no element of this stream matches the given predicate, evaluated in parallel. Runs
     * sequentially on the calling thread when this stream is limited to a single thread ({@code maxThreadNum} is 1);
     * otherwise worker threads take the elements one at a time from the shared iterator and test them concurrently,
     * and stop taking elements as soon as a matching element is found. Returns {@code true} if the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if no element of this stream matches the given predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
                int next = 0;

                try {
                    while (result.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.nextInt();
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
     * Returns the first element, in encounter order, that matches the given predicate, evaluated in parallel. Runs
     * sequentially on the calling thread when this stream is limited to a single thread ({@code maxThreadNum} is 1);
     * otherwise worker threads take the elements one at a time from the shared iterator, together with their position
     * in it, and test them concurrently. The workers stop taking elements once a match is found; the elements taken
     * before that are still tested, and the match with the lowest position is returned.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalInt} with the first matching element, or empty if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalInt findFirst(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.findFirst(predicate);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final MutableBoolean matched;
        final long[] bestIndex;
        final int[] bestValue;
        final MutableLong index;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            matched = MutableBoolean.of(false);
            bestIndex = new long[] { Long.MAX_VALUE };
            bestValue = new int[1];
            index = MutableLong.of(0);
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Runnable worker = () -> {
                long nextIndex = 0;
                int next = 0;

                try {
                    while (matched.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (matched.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    nextIndex = index.getAndIncrement();
                                    next = elements.nextInt();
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

        return matched.isTrue() ? OptionalInt.of(bestValue[0]) : OptionalInt.empty();
    }

    /**
     * Returns an element that matches the given predicate, evaluated in parallel. Runs sequentially on the calling
     * thread, returning the first match, when this stream is limited to a single thread ({@code maxThreadNum} is 1);
     * otherwise worker threads take the elements one at a time from the shared iterator and test them concurrently,
     * and the first match found by any worker is returned, which is not necessarily the first one in encounter order.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalInt} with a matching element, or empty if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalInt findAny(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.findAny(predicate);
        }

        final List<ContinuableFuture<Void>> futureList;
        final Holder<Throwable> eHolder;
        final MutableBoolean matched;
        final int[] matchedValue;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            matched = MutableBoolean.of(false);
            matchedValue = new int[1];
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Runnable worker = () -> {
                int next = 0;

                try {
                    while (matched.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (matched.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.nextInt();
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

        return matched.isTrue() ? OptionalInt.of(matchedValue[0]) : OptionalInt.empty();
    }

    /**
     * Returns the last element, in encounter order, that matches the given predicate, evaluated in parallel. Runs
     * sequentially on the calling thread when this stream is limited to a single thread ({@code maxThreadNum} is 1);
     * otherwise worker threads take the elements one at a time from the shared iterator, together with their position
     * in it, and test them concurrently. Every element of the stream is tested, and the match with the highest
     * position is returned.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalInt} with the last matching element, or empty if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalInt findLast(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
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
        final int[] bestValue;
        final MutableLong index;
        AsyncExecutor asyncExecutorToUse = null;

        try {
            futureList = new ArrayList<>(maxThreadNum);
            eHolder = new Holder<>();
            resultLock = new Object();
            matched = new boolean[1];
            bestIndex = new long[] { Long.MIN_VALUE };
            bestValue = new int[1];
            index = MutableLong.of(0);
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            final Runnable worker = () -> {
                long nextIndex = 0;
                int next = 0;
                boolean found = false;
                long lastMatchIndex = 0;
                int lastMatch = 0;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    nextIndex = index.getAndIncrement();
                                    next = elements.nextInt();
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

        return matched[0] ? OptionalInt.of(bestValue[0]) : OptionalInt.empty();
    }

    /**
     * {@inheritDoc}
     *
     * <p>In this parallel stream the pairs are taken from the two sources in order, one pair at a time, but the zip
     * function is applied by worker threads, so the order of the results is not guaranteed. When this stream is
     * limited to a single thread ({@code maxThreadNum} is 1) the streams are zipped sequentially, in order; the
     * result is still a parallel stream.
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @Override
    public IntStream zipWith(final IntStream b, final IntBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum)) {
            return new ParallelIteratorIntStream(IntStream.zip(this, b, zipFunction), false, maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, null);
        }

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, this::iteratorEx, b::iteratorEx,
                (iterA, iterB) -> new ParallelIteratorIntStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor), false,
                        maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(this, b), (Deque<LocalRunnable>) null)));
    }

    /**
     * {@inheritDoc}
     *
     * <p>In this parallel stream the triples are taken from the three sources in order, one triple at a time, but the
     * zip function is applied by worker threads, so the order of the results is not guaranteed. When this stream is
     * limited to a single thread ({@code maxThreadNum} is 1) the streams are zipped sequentially, in order; the
     * result is still a parallel stream.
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

        if (canBeSequential(maxThreadNum)) {
            return new ParallelIteratorIntStream(IntStream.zip(this, b, c, zipFunction), false, maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, null);
        }

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, c, this::iteratorEx, b::iteratorEx, c::iteratorEx,
                (iterA, iterB, iterC) -> new ParallelIteratorIntStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, iterC, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor), false,
                        maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(List.of(this, b, c)), (Deque<LocalRunnable>) null)));
    }

    /**
     * {@inheritDoc}
     *
     * <p>In this parallel stream the pairs are taken from the two sources in order, one pair at a time, but the zip
     * function is applied by worker threads, so the order of the results is not guaranteed. When this stream is
     * limited to a single thread ({@code maxThreadNum} is 1) the streams are zipped sequentially, in order; the
     * result is still a parallel stream.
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
        return closingOpenedSources(this, b, this::iteratorEx, b::iteratorEx,
                (iterA, iterB) -> new ParallelIteratorIntStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, valueForNoneA, valueForNoneB, zipFunction, maxThreadNum, cancelUncompletedThreads,
                                asyncExecutor),
                        false, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(this, b), (Deque<LocalRunnable>) null)));
    }

    /**
     * {@inheritDoc}
     *
     * <p>In this parallel stream the triples are taken from the three sources in order, one triple at a time, but the
     * zip function is applied by worker threads, so the order of the results is not guaranteed. When this stream is
     * limited to a single thread ({@code maxThreadNum} is 1) the streams are zipped sequentially, in order; the
     * result is still a parallel stream.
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
                (iterA, iterB, iterC) -> new ParallelIteratorIntStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction, maxThreadNum,
                                cancelUncompletedThreads, asyncExecutor),
                        false, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(List.of(this, b, c)), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns {@code true}: this is a parallel stream, also when it is limited to a single thread.
     *
     * @return {@code true}
     */
    @Override
    public boolean isParallel() {
        return true;
    }

    /**
     * Returns a sequential {@code IntStream} view backed by the same underlying iterator and close handlers as this
     * stream. Before either view is terminated, subsequent calls return the same lazily created instance.
     *
     * <p>Closing or terminating this parallel stream also closes the returned view, running the close handlers
     * registered on the view itself; using the view afterwards throws {@code IllegalStateException}.
     *
     * @return a sequential stream over the same elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public IntStream sequential() throws IllegalStateException {
        assertNotClosed();

        IteratorIntStream tmp = sequential;

        if (tmp == null) {
            synchronized (closeRegistrationLock()) {
                assertNotClosed();
                tmp = sequential;

                if (tmp == null) {
                    tmp = new IteratorIntStream(elements, isSorted(), closeHandlersForNewStream());
                    sequential = tmp;
                }
            }
        }

        return tmp;
    }

    @Override
    protected BaseStream<?, ?, ?, ?, ?, ?, ?, ?> detachSequentialForClose() {
        final IteratorIntStream seq = sequential;
        sequential = null;
        return seq;
    }

    /**
     * Returns the maximum number of threads used for a parallel operation of this stream.
     *
     * @return the maximum thread count configured for this parallel stream
     */
    @Override
    protected int maxThreadNum() {
        //    assertNotClosed();

        return maxThreadNum;
    }

    /**
     * Returns the {@link BaseStream.SplitStrategy} configured for this stream. Since this stream is iterator-backed,
     * its workers always take the elements one at a time from the shared iterator, whatever the split strategy; the
     * strategy is only passed on to the streams this stream creates.
     *
     * @return the split strategy configured for this parallel stream
     */
    @Override
    protected BaseStream.SplitStrategy splitStrategy() {
        //   assertNotClosed();

        return splitStrategy;
    }

    /**
     * Returns the {@link AsyncExecutor} the parallel tasks of this stream are submitted to.
     *
     * @return the async executor of this parallel stream
     */
    @Override
    protected AsyncExecutor asyncExecutor() {
        //  assertNotClosed();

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
