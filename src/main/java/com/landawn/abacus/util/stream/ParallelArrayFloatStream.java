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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.function.FloatBinaryOperator;
import com.landawn.abacus.util.function.FloatConsumer;
import com.landawn.abacus.util.function.FloatFunction;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatTernaryOperator;
import com.landawn.abacus.util.function.FloatToDoubleFunction;
import com.landawn.abacus.util.function.FloatToIntFunction;
import com.landawn.abacus.util.function.FloatToLongFunction;
import com.landawn.abacus.util.function.FloatUnaryOperator;
import com.landawn.abacus.util.function.ObjFloatConsumer;

/**
 * A parallel implementation of FloatStream backed by an array that enables concurrent processing
 * of float elements across multiple threads. This class extends ArrayFloatStream and overrides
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
 * <p>{@code takeWhile} and {@code dropWhile} use a shared cursor regardless of the split strategy.
 * {@code takeWhile} claims one index at a time from an atomic counter. For {@code dropWhile}, one worker
 * tests the leading run under a private lock, then workers claim the remaining indices concurrently.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a parallel float stream
 * float[] largeFloatArray = { 1.0f, -2.0f, 3.0f };
 * FloatStream stream = FloatStream.of(largeFloatArray).parallel();
 *
 * // Process elements in parallel
 * double sum = stream.filter(f -> f > 0.0f).sum();
 * }</pre>
 *
 * <p><b>Thread Safety:</b> A parallel operation coordinates its own worker threads when they
 * access shared state. The stream instance itself is not intended to be driven concurrently by
 * multiple callers or reused for independent operations.
 *
 * <p><b>Encounter Order:</b> Unless an operation explicitly states otherwise, parallel intermediate
 * operations may emit elements in a different order from the source.
 *
 * <p><b>Read-ahead:</b> The workers of a parallel intermediate operation run ahead of the consumer through a bounded
 * buffer. Its callback (predicate, mapper, {@code onEach} action) can therefore also be invoked for elements that a
 * short-circuiting downstream operation (for example {@code limit}) never consumes.
 * The buffer bounds the results waiting to be consumed, not the elements tested: a selective {@code filter} (or any
 * stage that queues nothing for the elements it rejects) can test the whole input while the caller still holds its
 * first result.
 *
 * <p><b>Failure handling:</b> Terminal operations wait for every submitted worker before closing
 * the stream or a temporary executor. The primary failure is rethrown and additional failures are suppressed.
 *
 * @see ArrayFloatStream
 * @see FloatStream#parallel()
 */
final class ParallelArrayFloatStream extends ArrayFloatStream {
    private final int maxThreadNum;
    private final SplitStrategy splitStrategy;
    private final AsyncExecutor asyncExecutor;
    private final boolean cancelUncompletedThreads;
    private volatile ArrayFloatStream sequential;

    /**
     * Constructs a ParallelArrayFloatStream with the specified configuration for parallel processing.
     * This constructor initializes all parameters for controlling parallel execution behavior.
     *
     * @param values the float array to stream; it is used directly, not copied, so callers must not mutate it afterwards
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
    ParallelArrayFloatStream(final float[] values, final int fromIndex, final int toIndex, final boolean sorted, final int maxThreadNum,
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
     * stream can be processed sequentially (a single thread, or at most one element), delegates
     * to the sequential implementation; otherwise evaluates the predicate on worker threads, which
     * pass the retained elements to the returned stream through a bounded primitive buffer without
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
     * @return a new parallel {@code FloatStream} of matching elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public FloatStream filter(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.filter(predicate);
        }

        final int length = toIndex - fromIndex;
        final int threads = Math.min(maxThreadNum, length);
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(length, threads) : 0;
        final int count = sliceSize == 0 ? threads : Math.ceilDiv(length, sliceSize);
        final AtomicLong shared = sliceSize == 0 ? new AtomicLong(fromIndex) : null;
        final int chunk = iteratorSplitChunkSize(length, threads);
        final MutableBoolean stopped = MutableBoolean.of(false);

        return new ParallelPrimitiveBuffer.Workers(this, count, stopped, worker -> new ParallelPrimitiveBuffer.Worker(stopped) {
            private int cursor = shared == null ? arraySliceBoundary(fromIndex, toIndex, worker, sliceSize) : 0;
            private int end = shared == null ? arraySliceBoundary(fromIndex, toIndex, worker + 1, sliceSize) : 0;

            @Override
            boolean read() {
                while (true) {
                    while (cursor < end && stopped.isFalse()) {
                        final float candidate = elements[cursor++];
                        if (predicate.test(candidate)) {
                            return emit(Float.floatToRawIntBits(candidate));
                        }
                    }

                    if (shared == null || stopped.isTrue()) {
                        return false;
                    }

                    // Selective predicates can reject many values between two publications.
                    // Claim a run at once to avoid contending on the shared cursor per rejection.
                    final long start = shared.getAndAdd(chunk);
                    if (start >= toIndex) {
                        return false;
                    }
                    cursor = (int) start;
                    end = (int) Math.min(start + chunk, toIndex);
                }
            }
        }).asFloatStream();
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
     * <p>Every element that precedes the first non-matching element is retained, unless the stream fails or is closed
     * first: the workers claim the elements in encounter order, and an element that has been claimed is still tested
     * and retained after another worker has found a non-matching element.
     *
     * @param predicate a non-interfering, stateless predicate applied to elements
     * @return a new parallel {@code FloatStream} of the elements selected by the parallel {@code takeWhile} operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public FloatStream takeWhile(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.takeWhile(predicate);
        }

        final int count = Math.min(maxThreadNum, toIndex - fromIndex);
        final MutableBoolean stopped = MutableBoolean.of(false);
        final MutableBoolean hasMore = MutableBoolean.of(true);
        final AtomicLong cursor = new AtomicLong(fromIndex);

        return new ParallelPrimitiveBuffer.Workers(this, count, stopped, ignored -> new ParallelPrimitiveBuffer.Worker(stopped) {
            @Override
            boolean read() {
                if (hasMore.isFalse()) {
                    return false;
                }

                // A claimed index can precede a sibling's failed match. Only cancellation or
                // a failure discards that input, even if no new claims are allowed.
                final long index = cursor.getAndIncrement();
                if (index >= toIndex || stopped.isTrue()) {
                    hasMore.setFalse();
                    return false;
                }

                final float candidate = elements[(int) index];
                if (!predicate.test(candidate)) {
                    hasMore.setFalse();
                    return false;
                }
                return stopped.isFalse() && emit(Float.floatToRawIntBits(candidate));
            }
        }).asFloatStream();
    }

    /**
     * Returns a parallel stream after dropping the leading elements that match the predicate.
     * If the stream can be processed sequentially, this method delegates to the sequential implementation.
     * Otherwise, one worker tests the leading elements in encounter order. At the first non-match it
     * publishes the next index and emits that element. Workers then claim the remaining indices without
     * testing the predicate. A bounded primitive buffer passes the results to the stream without boxing.
     *
     * <p>The first non-matching element and all remaining elements are retained, but their output
     * order is not guaranteed to match the source encounter order.
     *
     * @param predicate a non-interfering, stateless predicate applied to the leading elements
     * @return a new parallel {@code FloatStream} of the elements selected by the parallel {@code dropWhile} operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public FloatStream dropWhile(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.dropWhile(predicate);
        }

        final int count = Math.min(maxThreadNum, toIndex - fromIndex);
        final MutableBoolean stopped = MutableBoolean.of(false);
        final AtomicLong cursor = new AtomicLong(-1);

        return new ParallelPrimitiveBuffer.Workers(this, count, stopped, ignored -> new ParallelPrimitiveBuffer.Worker(stopped) {
            @Override
            boolean read() {
                if (cursor.get() < 0) {
                    // Serialize only the leading run. Publish the first unclaimed index once
                    // the boundary is known so later claims can proceed without this lock.
                    synchronized (cursor) {
                        if (cursor.get() < 0) {
                            try {
                                for (int index = fromIndex; index < toIndex && stopped.isFalse(); index++) {
                                    final float candidate = elements[index];
                                    if (!predicate.test(candidate)) {
                                        cursor.set((long) index + 1);
                                        return emit(Float.floatToRawIntBits(candidate));
                                    }
                                }
                            } finally {
                                if (cursor.get() < 0) {
                                    // Exhaustion or a failed predicate must not restart the prefix scan.
                                    cursor.set(toIndex);
                                }
                            }
                            return false;
                        }
                    }
                }

                final long index = cursor.getAndIncrement();
                return index < toIndex && emit(Float.floatToRawIntBits(elements[(int) index]));
            }
        }).asFloatStream();
    }

    /**
     * Returns a parallel stream consisting of results of applying the given mapper to each element.
     * If the stream can be processed sequentially, delegates to the sequential implementation;
     * otherwise applies the mapper on worker threads, which pass the results to the returned stream
     * through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code FloatStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream map(final FloatUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.map(mapper);
        }

        return ParallelPrimitiveBuffer.mapArray(this, fromIndex, toIndex, i -> Float.floatToRawIntBits(mapper.applyAsFloat(elements[i]))).asFloatStream();
    }

    /**
     * Returns a parallel {@code IntStream} consisting of results of applying the given mapper
     * to each element. If the stream can be processed sequentially, delegates to the sequential
     * implementation; otherwise applies the mapper on worker threads, which pass the results to
     * the returned stream through a bounded primitive buffer without boxing.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code IntStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream mapToInt(final FloatToIntFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToInt(mapper);
        }

        return ParallelPrimitiveBuffer.mapArray(this, fromIndex, toIndex, i -> mapper.applyAsInt(elements[i])).asIntStream();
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
    public LongStream mapToLong(final FloatToLongFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToLong(mapper);
        }

        return ParallelPrimitiveBuffer.mapArray(this, fromIndex, toIndex, i -> mapper.applyAsLong(elements[i])).asLongStream();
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
    public DoubleStream mapToDouble(final FloatToDoubleFunction mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToDouble(mapper);
        }

        return ParallelPrimitiveBuffer.mapArray(this, fromIndex, toIndex, i -> Double.doubleToRawLongBits(mapper.applyAsDouble(elements[i]))).asDoubleStream();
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
    public <T> Stream<T> mapToObj(final FloatFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.mapToObj(mapper);
        }

        final var workers = new ParallelArrayStream.MappedIndices<T>(fromIndex, toIndex, maxThreadNum, splitStrategy, i -> mapper.apply(elements[i]));
        return Stream.parallelWorkers(this, workers.count, workers.stopped, workers);
    }

    /**
     * Replaces each element with the contents of the {@code FloatStream} returned by {@code mapper}.
     * A {@code null} child is treated as empty. Each accepted child closes on exhaustion or when
     * the result closes. A worker that receives a child after cancellation closes it immediately.
     *
     * <p>With one thread or at most one input element, the result reads each stream directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass unboxed values through a bounded
     * buffer. The order of these values is unspecified.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code FloatStream} for each element
     * @return a new parallel {@code FloatStream} of the flattened mapped streams
     * @throws IllegalStateException if this stream is closed, or during traversal if {@code mapper} returns
     *         this stream, the result, or a view sharing the result iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream flatMap(final FloatFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMap(mapper);
        }

        return ParallelPrimitiveBuffer.FlatMapStage.ofFloat(this).mapArray(fromIndex, toIndex, i -> mapper.apply(elements[i]));
    }

    /**
     * Replaces each element with the contents of the collection returned by {@code mapper}.
     * A {@code null} or empty collection contributes no elements. A {@code null} entry contributes {@code 0f}.
     *
     * <p>With one thread or at most one input element, the result reads each collection directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass unboxed values through a bounded
     * buffer. The order of these values is unspecified.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code Collection<Float>} for each element
     * @return a new parallel {@code FloatStream} of the flattened collection contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream flatmap(final FloatFunction<? extends Collection<Float>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatmap(mapper);
        }

        final MutableBoolean stopped = MutableBoolean.of(false);
        final var workers = new ParallelArrayStream.MappedIndices<Collection<Float>>(fromIndex, toIndex, maxThreadNum, splitStrategy, stopped,
                i -> ParallelIteratorStream.batchOrNull(mapper.apply(elements[i]), stopped));
        return ParallelPrimitiveBuffer.<Float> collections(this, workers.count, stopped, workers::batches, value -> Float.floatToRawIntBits(value))
                .asFloatStream();
    }

    /**
     * Returns a parallel stream consisting of the results of replacing each element with the contents of the mapped
     * float array. If the stream can be processed sequentially, delegates to the array-backed {@code flatMapArray}
     * (which indexes each mapped array directly and keeps this stream's parallel settings); otherwise flat-maps on
     * worker threads, which pass the flattened elements to the returned stream through a bounded primitive buffer
     * without boxing.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code float[]} for each element
     * @return a new parallel {@code FloatStream} of the flattened array contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream flatMapArray(final FloatFunction<float[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapArray(mapper);
        }

        final var workers = new ParallelArrayStream.MappedIndices<>(fromIndex, toIndex, maxThreadNum, splitStrategy,
                i -> ParallelPrimitiveBuffer.batchOrNull(mapper.apply(elements[i])));
        return ParallelPrimitiveBuffer
                .<float[]> arrays(this, workers.count, workers.stopped, workers::batches, a -> a.length, (a, i) -> Float.floatToRawIntBits(a[i]))
                .asFloatStream();
    }

    /**
     * Replaces each element with the contents of the {@code IntStream} returned by {@code mapper}.
     * A {@code null} child is treated as empty. Each accepted child closes on exhaustion or when
     * the result closes. A worker that receives a child after cancellation closes it immediately.
     *
     * <p>With one thread or at most one input element, the result reads each stream directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass unboxed values through a bounded
     * buffer. The order of these values is unspecified.
     *
     * @param mapper a non-interfering, stateless function that returns an {@code IntStream} for each element
     * @return a new parallel {@code IntStream} of the flattened mapped streams
     * @throws IllegalStateException if this stream is closed, or during traversal if {@code mapper} returns
     *         the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapToInt(final FloatFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToInt(mapper);
        }

        return ParallelPrimitiveBuffer.FlatMapStage.ofInt(this).mapArray(fromIndex, toIndex, i -> mapper.apply(elements[i]));
    }

    /**
     * Replaces each element with the contents of the {@code LongStream} returned by {@code mapper}.
     * A {@code null} child is treated as empty. Each accepted child closes on exhaustion or when
     * the result closes. A worker that receives a child after cancellation closes it immediately.
     *
     * <p>With one thread or at most one input element, the result reads each stream directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass unboxed values through a bounded
     * buffer. The order of these values is unspecified.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code LongStream} for each element
     * @return a new parallel {@code LongStream} of the flattened mapped streams
     * @throws IllegalStateException if this stream is closed, or during traversal if {@code mapper} returns
     *         the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream flatMapToLong(final FloatFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToLong(mapper);
        }

        return ParallelPrimitiveBuffer.FlatMapStage.ofLong(this).mapArray(fromIndex, toIndex, i -> mapper.apply(elements[i]));
    }

    /**
     * Replaces each element with the contents of the {@code DoubleStream} returned by {@code mapper}.
     * A {@code null} child is treated as empty. Each accepted child closes on exhaustion or when
     * the result closes. A worker that receives a child after cancellation closes it immediately.
     *
     * <p>With one thread or at most one input element, the result reads each stream directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass unboxed values through a bounded
     * buffer. The order of these values is unspecified.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code DoubleStream} for each element
     * @return a new parallel {@code DoubleStream} of the flattened mapped streams
     * @throws IllegalStateException if this stream is closed, or during traversal if {@code mapper} returns
     *         the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream flatMapToDouble(final FloatFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToDouble(mapper);
        }

        return ParallelPrimitiveBuffer.FlatMapStage.ofDouble(this).mapArray(fromIndex, toIndex, i -> mapper.apply(elements[i]));
    }

    /**
     * Replaces each element with the contents of the {@code Stream} returned by {@code mapper}.
     * A {@code null} child is treated as empty. Each accepted child closes on exhaustion or when
     * the result closes. A worker that receives a child after cancellation closes it immediately.
     *
     * <p>With one thread or at most one input element, the result reads each stream directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass elements through a bounded
     * buffer. The order of these values is unspecified.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that returns a {@code Stream<T>} for each element
     * @return a new parallel object {@code Stream} of the flattened mapped streams
     * @throws IllegalStateException if this stream is closed, or during traversal if {@code mapper} returns
     *         the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final FloatFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapToObj(mapper);
        }

        return new ParallelIteratorStream.FlatMapStage<T>(this).mapArray(fromIndex, toIndex, i -> mapper.apply(elements[i]));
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
    public <T> Stream<T> flatMapArrayToObj(final FloatFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatMapArrayToObj(mapper);
        }

        final var workers = new ParallelArrayStream.MappedIndices<>(fromIndex, toIndex, maxThreadNum, splitStrategy,
                i -> ParallelIteratorStream.batchOrNull(mapper.apply(elements[i])));
        return Stream.parallelWorkers(this, workers.count, workers.stopped,
                i -> new ParallelIteratorStream.ArrayResults<>(workers.batches(i), workers.stopped));
    }

    /**
     * Replaces each element with the contents of the collection returned by {@code mapper}.
     * A {@code null} or empty collection contributes no elements.
     *
     * <p>With one thread or at most one input element, the result reads each collection directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass elements through a bounded
     * buffer. The order of these values is unspecified.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that returns a {@code Collection<? extends T>} for each element
     * @return a new parallel object {@code Stream} of the flattened collection contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatmapToObj(final FloatFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.flatmapToObj(mapper);
        }

        final MutableBoolean stopped = MutableBoolean.of(false);
        final var workers = new ParallelArrayStream.MappedIndices<Collection<? extends T>>(fromIndex, toIndex, maxThreadNum, splitStrategy, stopped,
                i -> ParallelIteratorStream.batchOrNull(mapper.apply(elements[i]), stopped));
        return Stream.parallelWorkers(this, workers.count, stopped, i -> new ParallelIteratorStream.CollectionResults<>(workers.batches(i), stopped));
    }

    /**
     * Returns a parallel stream that applies the given action to each element.
     * This method is primarily used for debugging.
     *
     * <p>If the stream can be processed sequentially, delegates to the sequential implementation, which applies the
     * action as the returned stream is consumed. Otherwise the action runs on the worker threads, possibly concurrently
     * and in no particular order, when they take an element from the array. The workers run ahead of the consumer of
     * the returned stream, filling a bounded buffer, so with a short-circuiting downstream operation such as
     * {@code limit} the action may also have been applied to elements that are never consumed.
     *
     * @param action a non-interfering action to perform on each element
     * @return a new parallel {@code FloatStream} with the side-effecting action attached
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public FloatStream onEach(final FloatConsumer action) throws IllegalStateException, IllegalArgumentException {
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
    public <E extends Exception> void forEach(final Throwables.FloatConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            super.forEach(action);
            return;
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, sliceSize) : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(taskCount, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount && eHolder.value() == null; i++) {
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

            for (int i = 0; i < threadNum && cursor.get() < toIndex && eHolder.value() == null; i++) {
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
     * @param mergeFunction a function to resolve collisions between values for the same key
     * @param mapFactory a supplier providing a new empty map into which results are inserted
     * @return a {@code Map} whose keys and values are produced by applying the mapper functions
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
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.FloatFunction<? extends K, E> keyMapper,
            final Throwables.FloatFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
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
            final int sliceSize = Math.ceilDiv(toIndex - fromIndex, threadNum);
            // Every worker, including one with an empty slice, contributes a container from the factory:
            // starting only the non-empty slices would change the result for a factory returning a non-empty container.

            for (int i = 0; i < threadNum && eHolder.value() == null; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    final M map = N.requireNonNull(mapFactory.get(), "mapFactory returned null");

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            final float val = elements[cursor++];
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

            for (int i = 0; i < threadNum && eHolder.value() == null; i++) {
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

                            final float next = elements[cur++];
                            Collectors.merge(map, keyMapper.apply(next), valueMapper.apply(next), mergeFunction);
                        }
                    } catch (final Throwable e) { // NOSONAR
                        setError(eHolder, e);
                    }

                    return map;
                });
            }
        }

        return completeAndFinishResults(futureList, eHolder, partialMaps -> StreamBase.<K, V, M> finishMappedResults(partialMaps, mergeFunction, mapFactory),
                this, asyncExecutor, asyncExecutorToUse, (E) null);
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
     * @param <K> the type of map keys (group classifiers)
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting map
     * @param <E> the type of exception thrown by the key mapper
     * @param keyMapper a non-interfering, stateless classifier function mapping elements to keys; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream a {@code Collector} implementing the downstream reduction for each group
     * @param mapFactory a supplier of a fresh map, either empty or containing only keys mapped to {@code null}.
     *        Each unseen key retains its {@code null} placeholder, which is passed to any non-identity finisher.
     * @return a {@code Map} from keys to downstream reduction results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream}, or {@code mapFactory} is {@code null},
     *         or if {@code mapFactory} returns a map with a non-null value.
     * @throws NullPointerException if {@code mapFactory} returns {@code null}.
     * @throws E if the key mapper throws an exception
     */
    @Override
    public <K, D, M extends Map<K, D>, E extends Exception> M groupTo(final Throwables.FloatFunction<? extends K, E> keyMapper,
            final Collector<? super Float, ?, D> downstream, final Supplier<? extends M> mapFactory)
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
        final BiConsumer<Object, ? super Float> downstreamAccumulator;
        final BinaryOperator<Object> downstreamCombiner;
        final Function<Object, D> downstreamFinisher;

        // Accessor failures happen before workers exist, so close the source here.
        try {
            final Set<Collector.Characteristics> characteristics = downstream.characteristics();
            isIdentityFinish = N.notEmpty(characteristics) && characteristics.contains(Collector.Characteristics.IDENTITY_FINISH);
            downstreamSupplier = (Supplier<Object>) downstream.supplier();
            downstreamAccumulator = (BiConsumer<Object, ? super Float>) downstream.accumulator();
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
            final int sliceSize = Math.ceilDiv(toIndex - fromIndex, threadNum);
            // Every worker, including one with an empty slice, contributes a container from the factory:
            // starting only the non-empty slices would change the result for a factory returning a non-empty container.

            for (int i = 0; i < threadNum && eHolder.value() == null; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    @SuppressWarnings("rawtypes")
                    final Map<K, Object> map = (Map) Collectors.checkStreamGroupMap(mapFactory.get());
                    K key = null;
                    Object valueContainer = null;

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            final float val = elements[cursor++];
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

            for (int i = 0; i < threadNum && eHolder.value() == null; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    @SuppressWarnings("rawtypes")
                    final Map<K, Object> map = (Map) Collectors.checkStreamGroupMap(mapFactory.get());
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

                            final float next = elements[cur++];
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

        return completeAndFinishResults(futureList, eHolder,
                partialMaps -> StreamBase.<K, D, M> finishGroupedMaps(partialMaps, downstreamCombiner, isIdentityFinish, downstreamFinisher, mapFactory), this,
                asyncExecutor, asyncExecutorToUse, (E) null);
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
    public float reduce(final float identity, final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.reduce(identity, accumulator);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, sliceSize) : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(taskCount, 64));
        final float[] partialResults = new float[taskCount];
        final boolean[] hasElements = new boolean[taskCount];
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount && eHolder.value() == null; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
                    float result = identity;
                    boolean hasElement = false;
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            result = accumulator.applyAsFloat(result, elements[cursor++]);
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

            for (int i = 0; i < threadNum && cursor.get() < toIndex && eHolder.value() == null; i++) {
                final int workerIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, threadNum, i, futureList, eHolder, () -> {
                    float result = identity;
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

                            result = accumulator.applyAsFloat(result, elements[cur++]);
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
            float result = identity;

            for (int i = 0; i < futureList.size(); i++) {
                if (hasElements[i]) {
                    if (!hasValue) {
                        result = partialResults[i];
                        hasValue = true;
                    } else {
                        result = accumulator.applyAsFloat(result, partialResults[i]);
                    }
                }
            }

            return result;
        }, this, asyncExecutor, asyncExecutorToUse, (RuntimeException) null);
    }

    /**
     * Performs a parallel reduction on elements of this stream using an associative accumulation
     * function, returning an {@code OptionalFloat} with the result, or an empty optional if the
     * stream is empty. The array is partitioned across threads, each thread computes a partial
     * result, and partial results are combined using the same accumulator.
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
     * @return an {@code OptionalFloat} with the reduction result, or empty if the stream has no elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     */
    @Override
    public OptionalFloat reduce(final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.reduce(accumulator);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, sliceSize) : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(taskCount, 64));
        final float[] partialResults = new float[taskCount];
        final boolean[] hasElements = new boolean[taskCount];
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount && eHolder.value() == null; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    // Also skip the slice when another worker has already failed (eHolder set): previously the
                    // worker still took its first element and only noticed the failure in the loop below.
                    if (cursor >= to || eHolder.value() != null) {
                        return;
                    }

                    float result = elements[cursor++];

                    try {
                        while (cursor < to && eHolder.value() == null) {
                            result = accumulator.applyAsFloat(result, elements[cursor++]);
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

            for (int i = 0; i < threadNum && cursor.get() < toIndex && eHolder.value() == null; i++) {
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
                    float result = elements[cur++];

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

                            result = accumulator.applyAsFloat(result, elements[cur++]);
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
            float result = 0;

            for (int i = 0; i < futureList.size(); i++) {
                if (hasElements[i]) {
                    if (!hasValue) {
                        result = partialResults[i];
                        hasValue = true;
                    } else {
                        result = accumulator.applyAsFloat(result, partialResults[i]);
                    }
                }
            }

            return hasValue ? OptionalFloat.of(result) : OptionalFloat.empty();
        }, this, asyncExecutor, asyncExecutorToUse, (RuntimeException) null);
    }

    /**
     * Performs a mutable parallel reduction on elements of this stream. Each thread creates its
     * own result container using the supplier, accumulates elements into it, and then the
     * per-thread containers are combined using the combiner function.
     *
     * <p>The combiner must be compatible with the accumulator: combining two containers must
     * produce the same result as accumulating all elements into one container.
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
     * @param accumulator a function that folds an element into a result container
     * @param combiner a function that combines two result containers into one
     * @return the result of the parallel mutable reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code supplier}, {@code accumulator}, or {@code combiner} is {@code null}
     * @throws NullPointerException if {@code supplier} returns {@code null} (checked for every container it creates,
     *         also on an empty stream; the stream is closed)
     */
    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjFloatConsumer<? super R> accumulator, final BiConsumer<R, R> combiner)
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
            final int sliceSize = Math.ceilDiv(toIndex - fromIndex, threadNum);
            // Every worker, including one with an empty slice, contributes a container from the factory:
            // starting only the non-empty slices would change the result for a factory returning a non-empty container.

            for (int i = 0; i < threadNum && eHolder.value() == null; i++) {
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

            for (int i = 0; i < threadNum && eHolder.value() == null; i++) {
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
     * Returns whether any element of this stream matches the provided predicate, evaluated in
     * parallel. As soon as one thread finds a matching element, the other threads stop processing.
     * Returns {@code false} if the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if any element matches the predicate, {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.anyMatch(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, sliceSize) : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(taskCount, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(false);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount && result.isFalse() && eHolder.value() == null; i++) {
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

            for (int i = 0; i < threadNum && cursor.get() < toIndex && result.isFalse() && eHolder.value() == null; i++) {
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
     * Returns whether all elements of this stream match the provided predicate, evaluated in
     * parallel. As soon as one thread finds a non-matching element, the other threads stop
     * processing. Returns {@code true} if the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if all elements match the predicate (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.allMatch(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, sliceSize) : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(taskCount, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount && result.isTrue() && eHolder.value() == null; i++) {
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

            for (int i = 0; i < threadNum && cursor.get() < toIndex && result.isTrue() && eHolder.value() == null; i++) {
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
     * Returns whether no elements of this stream match the provided predicate, evaluated in
     * parallel. As soon as one thread finds a matching element, the other threads stop processing.
     * Returns {@code true} if the stream is empty.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if no elements match the predicate (or the stream is empty), {@code false} otherwise
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.noneMatch(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, sliceSize) : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(taskCount, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount && result.isTrue() && eHolder.value() == null; i++) {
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

            for (int i = 0; i < threadNum && cursor.get() < toIndex && result.isTrue() && eHolder.value() == null; i++) {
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
     * Returns an {@code OptionalFloat} with the first element (in encounter order) matching the
     * predicate, evaluated in parallel. Multiple threads search concurrently; the element with
     * the lowest array index among all matches found by any thread is returned.
     *
     * <p>Returns an empty {@code OptionalFloat} if no element matches.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalFloat} with the first matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalFloat findFirst(final Throwables.FloatPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.findFirst(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, sliceSize) : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(taskCount, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicInteger matchedIndex = new AtomicInteger(toIndex);
        final float[] matchedValue = new float[1];
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount && matchedIndex.get() == toIndex && eHolder.value() == null; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && cursor < matchedIndex.get() && eHolder.value() == null) {
                            final int index = cursor++;
                            final float next = elements[index];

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

            for (int i = 0; i < threadNum && cursor.get() < toIndex && matchedIndex.get() == toIndex && eHolder.value() == null; i++) {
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
                            final float next = elements[index];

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

        return matchedIndex.get() == toIndex ? OptionalFloat.empty() : OptionalFloat.of(matchedValue[0]);
    }

    /**
     * Returns an {@code OptionalFloat} with any element matching the predicate, evaluated in
     * parallel. Unlike {@code findFirst}, this method returns whichever matching element is
     * found first by any thread, without regard for encounter order, potentially offering
     * better performance than {@code findFirst} in parallel execution.
     *
     * <p>Returns an empty {@code OptionalFloat} if no element matches.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalFloat} with any matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalFloat findAny(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.findAny(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, sliceSize) : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(taskCount, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicBoolean found = new AtomicBoolean(false);
        final float[] matchedValue = new float[1];
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount && !found.get() && eHolder.value() == null; i++) {
                final int sliceIndex = i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    final int to = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor < to && !found.get() && eHolder.value() == null) {
                            final float next = elements[cursor++];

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

            for (int i = 0; i < threadNum && cursor.get() < toIndex && !found.get() && eHolder.value() == null; i++) {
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

                            final float next = elements[cur++];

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

        return found.get() ? OptionalFloat.of(matchedValue[0]) : OptionalFloat.empty();
    }

    /**
     * Returns an {@code OptionalFloat} with the last element (in encounter order) matching the
     * predicate, evaluated in parallel. Multiple threads search the array from the end concurrently;
     * the element with the highest array index among all matches found by any thread is returned.
     *
     * <p>Returns an empty {@code OptionalFloat} if no element matches.
     *
     * @param <E> the type of exception the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return an {@code OptionalFloat} with the last matching element, or empty if none match
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> OptionalFloat findLast(final Throwables.FloatPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return super.findLast(predicate);
        }

        final int threadNum = N.min(maxThreadNum, (toIndex - fromIndex));
        final int sliceSize = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
        // Rounding sliceSize up can leave trailing slices empty; size pools and submit only for non-empty slices.
        final int taskCount = splitStrategy == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, sliceSize) : threadNum;
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(taskCount, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicInteger matchedIndex = new AtomicInteger(fromIndex - 1);
        final float[] matchedValue = new float[1];
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, taskCount);

        if (splitStrategy == SplitStrategy.ARRAY) {
            for (int i = 0; i < taskCount && matchedIndex.get() < fromIndex && eHolder.value() == null; i++) {
                // Submit the highest slice first: later slices hold the findLast candidates, and lower slices skip their
                // scan once a match at a higher index is known.
                final int sliceIndex = taskCount - 1 - i;

                asyncExecutorToUse = execute(asyncExecutorToUse, taskCount, i, futureList, eHolder, () -> {
                    final int from = arraySliceBoundary(fromIndex, toIndex, sliceIndex, sliceSize);
                    int cursor = arraySliceBoundary(fromIndex, toIndex, sliceIndex + 1, sliceSize);

                    try {
                        while (cursor > from && cursor - 1 > matchedIndex.get() && eHolder.value() == null) {
                            final int index = --cursor;
                            final float next = elements[index];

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

            for (int i = 0; i < threadNum && cursor.get() > fromIndex && matchedIndex.get() < fromIndex && eHolder.value() == null; i++) {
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
                            final float next = elements[index];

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

        return matchedIndex.get() < fromIndex ? OptionalFloat.empty() : OptionalFloat.of(matchedValue[0]);
    }

    /**
     * Returns a parallel stream formed by zipping this stream with stream {@code b}, applying
     * the zip function to corresponding elements. If the stream can be processed sequentially,
     * uses sequential zip; otherwise uses primitive worker threads with a bounded primitive buffer for concurrent element pairing.
     *
     * <p>The resulting stream has length equal to the shorter of the two input streams.
     *
     * <p>The output order is not guaranteed when the zip runs on worker threads: the pairs are taken from the two
     * streams in encounter order, but the workers apply {@code zipFunction} and publish the results concurrently.</p>
     *
     * @param b the second stream to zip with; closed along with this stream
     * @param zipFunction a function applied to corresponding elements of both streams
     * @return a new parallel {@code FloatStream} of zipped results
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @Override
    public FloatStream zipWith(final FloatStream b, final FloatBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return new ParallelIteratorFloatStream(FloatStream.zip(this, b, zipFunction), false, maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, null);
        }

        final int maxPairs = b instanceof ArrayFloatStream bs ? Math.min(toIndex - fromIndex, bs.toIndex - bs.fromIndex) : toIndex - fromIndex;
        final int threadNum = N.min(maxThreadNum, maxPairs);

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, this::iteratorForPipeline, b::iteratorForPipeline,
                (iterA, iterB) -> new ParallelIteratorFloatStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                        splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(newCloseHandler(this, b), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns a parallel stream formed by zipping this stream with streams {@code b} and {@code c},
     * applying the ternary zip function to corresponding elements. If the stream can be processed
     * sequentially, uses sequential zip; otherwise uses primitive worker threads with a bounded primitive buffer for concurrent
     * element pairing.
     *
     * <p>The resulting stream has length equal to the shortest of the three input streams.
     *
     * <p>The output order is not guaranteed when the zip runs on worker threads: the triples are taken from the three
     * streams in encounter order, but the workers apply {@code zipFunction} and publish the results concurrently.</p>
     *
     * @param b the second stream to zip with; closed along with this stream
     * @param c the third stream to zip with; closed along with this stream
     * @param zipFunction a function applied to corresponding elements of all three streams
     * @return a new parallel {@code FloatStream} of zipped results
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @Override
    public FloatStream zipWith(final FloatStream b, final FloatStream c, final FloatTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum, fromIndex, toIndex)) {
            return new ParallelIteratorFloatStream(FloatStream.zip(this, b, c, zipFunction), false, maxThreadNum, splitStrategy, asyncExecutor,
                    cancelUncompletedThreads, null);
        }

        int maxTriples = toIndex - fromIndex;
        if (b instanceof ArrayFloatStream bs) {
            maxTriples = Math.min(maxTriples, bs.toIndex - bs.fromIndex);
        }
        if (c instanceof ArrayFloatStream csStream) {
            maxTriples = Math.min(maxTriples, csStream.toIndex - csStream.fromIndex);
        }
        final int threadNum = N.min(maxThreadNum, maxTriples);

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, c, this::iteratorForPipeline, b::iteratorForPipeline, c::iteratorForPipeline,
                (iterA, iterB, iterC) -> new ParallelIteratorFloatStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, iterC, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false,
                        maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(List.of(this, b, c)), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns a parallel stream formed by zipping this stream with stream {@code b} using padding
     * values for the shorter stream. The zip function is applied to corresponding elements, with
     * {@code valueForNoneA} used when this stream is exhausted and {@code valueForNoneB} used when
     * stream {@code b} is exhausted. If the stream can be processed sequentially, uses sequential
     * zip; otherwise uses primitive worker threads with a bounded primitive buffer for concurrent element pairing.
     *
     * <p>The output order is not guaranteed: unless {@code maxThreadNum} is 1, the zip runs on worker threads even
     * when this stream has 0 or 1 elements, because the zipped length is that of the longest input.</p>
     *
     * @param b the second stream to zip with; closed along with this stream
     * @param valueForNoneA the padding value used when this stream has fewer elements than {@code b}
     * @param valueForNoneB the padding value used when {@code b} has fewer elements than this stream
     * @param zipFunction a function applied to corresponding (possibly padded) elements
     * @return a new parallel {@code FloatStream} of zipped results, with length equal to the longer stream
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @Override
    public FloatStream zipWith(final FloatStream b, final float valueForNoneA, final float valueForNoneB, final FloatBinaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum)) {
            return new ParallelIteratorFloatStream(FloatStream.zip(this, b, valueForNoneA, valueForNoneB, zipFunction), false, maxThreadNum, splitStrategy,
                    asyncExecutor, cancelUncompletedThreads, null);
        }

        // The zipped length is that of the longer input, which is known only when b is array-backed too.
        final int threadNum = b instanceof ArrayFloatStream bs ? N.min(maxThreadNum, Math.max(toIndex - fromIndex, bs.toIndex - bs.fromIndex)) : maxThreadNum;

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, this::iteratorForPipeline, b::iteratorForPipeline,
                (iterA, iterB) -> new ParallelIteratorFloatStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, valueForNoneA, valueForNoneB, zipFunction, threadNum, cancelUncompletedThreads,
                                asyncExecutor),
                        false, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                        mergeCloseHandlers(newCloseHandler(this, b), (Deque<LocalRunnable>) null)));
    }

    /**
     * Returns a parallel stream formed by zipping this stream with streams {@code b} and {@code c}
     * using padding values for shorter streams. The ternary zip function is applied to corresponding
     * elements, with padding values used when any stream is exhausted. If the stream can be processed
     * sequentially, uses sequential zip; otherwise uses primitive worker threads with a bounded primitive buffer for concurrent
     * element pairing.
     *
     * <p>The output order is not guaranteed: unless {@code maxThreadNum} is 1, the zip runs on worker threads even
     * when this stream has 0 or 1 elements, because the zipped length is that of the longest input.</p>
     *
     * @param b the second stream to zip with; closed along with this stream
     * @param c the third stream to zip with; closed along with this stream
     * @param valueForNoneA the padding value used when this stream is exhausted
     * @param valueForNoneB the padding value used when {@code b} is exhausted
     * @param valueForNoneC the padding value used when {@code c} is exhausted
     * @param zipFunction a function applied to corresponding (possibly padded) elements
     * @return a new parallel {@code FloatStream} of zipped results, with length equal to the longest stream
     *
     * @throws IllegalStateException if this stream or a source stream is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @Override
    public FloatStream zipWith(final FloatStream b, final FloatStream c, final float valueForNoneA, final float valueForNoneB, final float valueForNoneC,
            final FloatTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        if (canBeSequential(maxThreadNum)) {
            return new ParallelIteratorFloatStream(FloatStream.zip(this, b, c, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction), false, maxThreadNum,
                    splitStrategy, asyncExecutor, cancelUncompletedThreads, null);
        }

        // The zipped length is that of the longest input, which is known only when b and c are array-backed too.
        final int threadNum = b instanceof ArrayFloatStream bs && c instanceof ArrayFloatStream csStream
                ? N.min(maxThreadNum, N.max(toIndex - fromIndex, bs.toIndex - bs.fromIndex, csStream.toIndex - csStream.fromIndex))
                : maxThreadNum;

        // ParallelPrimitiveBuffer instead of the boxed Stream.parallelZip, which would box every element. (r148's
        // Stream.parallelZip also deadlocked on an inline or CallerRuns executor - the consumer thread ran the producer and
        // blocked on the full buffer; it no longer does, so avoiding the boxing is the reason now.)
        return closingOpenedSources(this, b, c, this::iteratorForPipeline, b::iteratorForPipeline, c::iteratorForPipeline,
                (iterA, iterB, iterC) -> new ParallelIteratorFloatStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction, threadNum,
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
     * Returns a sequential {@code FloatStream} view of this parallel stream backed by the same
     * underlying array. The returned stream shares the same close handlers as this stream. Before
     * either view is terminated, subsequent calls return the same lazily created instance.
     *
     * <p>Closing or terminating this parallel stream also closes the returned view, running the close handlers
     * registered on the view itself; using the view afterwards throws {@code IllegalStateException}.
     *
     * @return a sequential {@code FloatStream} over the same elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public FloatStream sequential() throws IllegalStateException {
        assertNotClosed();

        ArrayFloatStream tmp = sequential;

        if (tmp == null) {
            synchronized (closeRegistrationLock()) {
                assertNotClosed();
                tmp = sequential;
                if (tmp == null) {
                    tmp = new ArrayFloatStream(elements, fromIndex, toIndex, isSorted(), closeHandlersForNewStream());
                    sequential = tmp;
                }
            }
        }

        return tmp;
    }

    @Override
    protected BaseStream<?, ?, ?, ?, ?, ?, ?, ?> detachSequentialForClose() {
        final ArrayFloatStream seq = sequential;
        sequential = null;
        return seq;
    }

    /**
     * Returns the maximum number of threads configured for parallel operations on this stream.
     *
     * @return the maximum thread count
     */
    @Override
    protected int maxThreadNum() {
        return maxThreadNum;
    }

    /**
     * Returns the {@link BaseStream.SplitStrategy} used to divide work among threads.
     * {@code ARRAY} divides the backing array into fixed slices; {@code ITERATOR} uses a shared
     * lock-free cursor for dynamic load balancing.
     *
     * @return the split strategy used to divide work among threads
     */
    @Override
    protected BaseStream.SplitStrategy splitStrategy() {
        return splitStrategy;
    }

    /**
     * Returns the {@link AsyncExecutor} used to run parallel tasks for this stream.
     *
     * @return the async executor
     */
    @Override
    protected AsyncExecutor asyncExecutor() {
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
