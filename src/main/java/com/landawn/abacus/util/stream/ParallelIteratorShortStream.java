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
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.Holder;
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
 * consume the underlying iterator. When one worker observes the end of the source, the others finish
 * processing elements already taken without probing that iterator again. A stream cannot be driven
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
    // The submitting thread can stop launching readers as soon as a worker reaches EOF.
    private volatile boolean sourceExhausted;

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

    // Called under the elements monitor. Exhaustion belongs to the shared cursor, not to each worker.
    // Keep it separate from cancellation so workers can finish draining their own mapped children.
    private boolean hasNextSourceElement() {
        if (sourceExhausted) {
            return false;
        }

        if (elements.hasNext()) {
            return true;
        }

        sourceExhausted = true;
        return false;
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                while (pull(null)) {
                    if (predicate.test(value)) {
                        return emit(value);
                    }
                }
                return false;
            }
        }).asShortStream();
    }

    // Reading and signalling a failed source share the same lock. User callbacks run outside it.
    private abstract class SourceWorker extends ParallelPrimitiveBuffer.Worker {
        short value;

        SourceWorker(final MutableBoolean stopped) {
            super(stopped);
        }

        final boolean pull(final MutableBoolean hasMore) {
            synchronized (elements) {
                if (stopped.isTrue() || (hasMore != null && hasMore.isFalse())) {
                    return false;
                }
                try {
                    // A probe or a read can close this stage before returning.
                    if (!hasNextSourceElement() || stopped.isTrue()) {
                        return false;
                    }
                    value = elements.nextShort();
                    return stopped.isFalse();
                } catch (final Throwable e) {
                    stopped.setTrue();
                    throw e;
                }
            }
        }
    }

    /**
     * Returns a parallel stream of the elements that match the predicate, taken until a worker observes a non-matching
     * element. Uses the sequential implementation, without worker threads, when this stream is limited to a single
     * thread ({@code maxThreadNum} is 1; the result is still a parallel stream); otherwise worker threads take the
     * elements one at a time from the shared iterator, test them concurrently and pass the retained elements to the
     * returned stream through a bounded primitive buffer without boxing. Workers stop claiming elements when they
     * observe a failed match. A read already in progress may complete.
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        final MutableBoolean hasMore = MutableBoolean.of(true);

        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                // An earlier input may already be in flight when another worker rejects a
                // later value. Finish those predicates while blocking new source reads.
                if (hasMore.isFalse() || !pull(hasMore) || !predicate.test(value)) {
                    hasMore.setFalse();
                    return false;
                }
                return stopped.isFalse() && emit(value);
            }
        }).asShortStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        final MutableBoolean dropped = MutableBoolean.of(false);

        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                if (dropped.isFalse()) {
                    // Only prefix readers need this lock. The predicate never holds the source monitor.
                    synchronized (dropped) {
                        if (dropped.isFalse()) {
                            try {
                                while (pull(null)) {
                                    if (!predicate.test(value)) {
                                        return emit(value);
                                    }
                                }
                                return false;
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            } finally {
                                dropped.setTrue();
                            }
                        }
                    }
                }
                return pull(null) && emit(value);
            }
        }).asShortStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                return pull(null) && emit(mapper.applyAsShort(value));
            }
        }).asShortStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                return pull(null) && emit(mapper.applyAsInt(value));
            }
        }).asIntStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return Stream.parallelWorkers(this, maxThreadNum, stopped, ignored -> new MappedWorker<>(mapper, stopped));
    }

    // Normal map workers use the iterator interface and preserve null values. Flattening
    // workers use get() to skip nulls (including empty batches normalized by their mapper).
    private final class MappedWorker<T> extends ObjIteratorEx<T> implements Supplier<T> {
        private final ShortFunction<? extends T> mapper;
        private final MutableBoolean stopped;
        private short next;
        private boolean ready;

        MappedWorker(final ShortFunction<? extends T> mapper, final MutableBoolean stopped) {
            this.mapper = mapper;
            this.stopped = stopped;
        }

        @Override
        public boolean hasNext() {
            if (!ready && stopped.isFalse()) {
                synchronized (elements) {
                    try {
                        if (stopped.isFalse() && hasNextSourceElement() && stopped.isFalse()) {
                            next = elements.nextShort();
                            ready = stopped.isFalse();
                        }
                    } catch (final Throwable e) {
                        // A sibling waiting on this cursor must see a failed read before it can poll again.
                        stopped.setTrue();
                        throw e;
                    }
                }
            }
            return ready;
        }

        @Override
        public T next() {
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

        @Override
        public T get() {
            while (hasNext()) {
                final T batch = next();
                if (batch != null) {
                    return batch;
                }
            }
            return null;
        }
    }

    private <S extends StreamBase<?, ?, ?, ?, ?, ?, ?, ?>, I extends IteratorEx<?>> S flatMapWorkers(final ShortFunction<? extends S> mapper,
            final ParallelPrimitiveBuffer.FlatMapStage<S, I> stage) {
        return stage.fromWorkers(maxThreadNum, ignored -> new ParallelPrimitiveBuffer.FlatMapWorker<>(stage, false) {
            @Override
            S mapNext() {
                final short value;
                synchronized (elements) {
                    if (this.stage.onGoing.isFalse()) {
                        return finish();
                    }

                    try {
                        if (!hasNextSourceElement() || this.stage.onGoing.isFalse()) {
                            return finish();
                        }
                        value = elements.nextShort();
                    } catch (final Throwable e) {
                        // Signal stop before releasing the elements monitor so waiting siblings cannot poll a failed source.
                        this.stage.onGoing.setFalse();
                        throw e;
                    }
                }

                return this.stage.onGoing.isFalse() ? finish() : mapper.apply(value);
            }
        });
    }

    /**
     * Replaces each element with the contents of the {@code ShortStream} returned by {@code mapper}.
     * A {@code null} child is treated as empty. Each accepted child closes on exhaustion or when
     * the result closes. A worker that receives a child after cancellation closes it immediately.
     *
     * <p>With a single thread, the result consumes each mapped stream directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass unboxed values through a bounded
     * buffer. The order of these values is unspecified.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code ShortStream} for each element
     * @return a new parallel {@code ShortStream} of the flattened mapped streams
     * @throws IllegalStateException if this stream is closed, or during traversal if {@code mapper} returns
     *         this stream, the result, or a view sharing either iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream flatMap(final ShortFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMap(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofShort(this));
    }

    /**
     * Replaces each element with the contents of the collection returned by {@code mapper}.
     * A {@code null} or empty collection contributes no elements. A {@code null} entry contributes {@code 0}.
     *
     * <p>With a single thread, the result consumes each mapped collection directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass unboxed values through a bounded
     * buffer. The order of these values is unspecified.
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        final ShortFunction<Collection<Short>> mapped = v -> ParallelIteratorStream.batchOrNull(mapper.apply(v), stopped);
        return ParallelPrimitiveBuffer.<Short> collections(this, maxThreadNum, stopped, ignored -> new MappedWorker<>(mapped, stopped), value -> value)
                .asShortStream();
    }

    /**
     * Replaces each element with the contents of the array returned by {@code mapper}.
     * A {@code null} or empty array contributes no elements.
     *
     * <p>With a single thread, the result consumes each mapped array directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass unboxed values through a bounded
     * buffer. The order of these values is unspecified.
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        final ShortFunction<short[]> mapped = v -> ParallelPrimitiveBuffer.batchOrNull(mapper.apply(v));
        return ParallelPrimitiveBuffer
                .<short[]> arrays(this, maxThreadNum, stopped, ignored -> new MappedWorker<>(mapped, stopped), a -> a.length, (a, i) -> a[i])
                .asShortStream();
    }

    /**
     * Replaces each element with the contents of the {@code IntStream} returned by {@code mapper}.
     * A {@code null} child is treated as empty. Each accepted child closes on exhaustion or when
     * the result closes. A worker that receives a child after cancellation closes it immediately.
     *
     * <p>With a single thread, the result consumes each mapped stream directly.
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
    public IntStream flatMapToInt(final ShortFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToInt(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofInt(this));
    }

    /**
     * Replaces each element with the contents of the {@code Stream} returned by {@code mapper}.
     * A {@code null} child is treated as empty. Each accepted child closes on exhaustion or when
     * the result closes. A worker that receives a child after cancellation closes it immediately.
     *
     * <p>With a single thread, the result consumes each mapped stream directly.
     * Otherwise, workers can call {@code mapper} concurrently and pass elements through a bounded
     * buffer. The order of these values is unspecified.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that returns a {@code Stream<? extends T>} for each element
     * @return a new parallel object {@code Stream} of the flattened mapped streams
     * @throws IllegalStateException if this stream is closed, or during traversal if {@code mapper} returns
     *         the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final ShortFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToObj(mapper);
        }

        final ParallelIteratorStream.FlatMapStage<T> result = new ParallelIteratorStream.FlatMapStage<>(this);
        return result.fromWorkers(maxThreadNum, ignored -> new ParallelIteratorStream.FlatMapWorker<>(result, false) {
            @Override
            Stream<? extends T> mapNext() {
                final short value;
                synchronized (elements) {
                    if (stage.stopped.isTrue()) {
                        return finish();
                    }

                    try {
                        if (!hasNextSourceElement() || stage.stopped.isTrue()) {
                            return finish();
                        }
                        value = elements.nextShort();
                    } catch (final Throwable e) {
                        // Signal stop before releasing the elements monitor so waiting siblings cannot poll a failed source.
                        stage.stopped.setTrue();
                        throw e;
                    }
                }

                return stage.stopped.isTrue() ? finish() : mapper.apply(value);
            }
        });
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
            return super.flatMapArrayToObj(mapper);
        }

        final MutableBoolean stopped = MutableBoolean.of(false);
        final ShortFunction<T[]> mapped = v -> ParallelIteratorStream.batchOrNull(mapper.apply(v));
        return Stream.parallelWorkers(this, maxThreadNum, stopped,
                ignored -> new ParallelIteratorStream.ArrayResults<>(new MappedWorker<>(mapped, stopped), stopped));
    }

    /**
     * Replaces each element with the contents of the collection returned by {@code mapper}.
     * A {@code null} or empty collection contributes no elements.
     *
     * <p>With a single thread, the result consumes each mapped collection directly.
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
    public <T> Stream<T> flatmapToObj(final ShortFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatmapToObj(mapper);
        }

        final MutableBoolean stopped = MutableBoolean.of(false);
        final ShortFunction<Collection<? extends T>> mapped = v -> ParallelIteratorStream.batchOrNull(mapper.apply(v), stopped);
        return Stream.parallelWorkers(this, maxThreadNum, stopped,
                ignored -> new ParallelIteratorStream.CollectionResults<T>(new MappedWorker<>(mapped, stopped), stopped));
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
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
            for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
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
                                    if (hasNextSourceElement()) {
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

        return completeAndFinishResult(futureList, eHolder,
                () -> StreamBase.<K, V, M> finishMappedResults(Arrays.asList(partialMaps), mergeFunction, mapFactory), this, asyncExecutor, asyncExecutorToUse,
                (E) null);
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
     * @param mapFactory a supplier of a fresh map, either empty or containing only keys mapped to {@code null}.
     *        Each unseen key retains its {@code null} placeholder, which is passed to any non-identity finisher.
     * @return a {@code Map} grouping elements by the classifier with values aggregated by the downstream collector
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream}, or {@code mapFactory} is {@code null},
     *         or if {@code mapFactory} returns a map with a non-null value.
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
            for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
                final int workerIndex = i;
                final Runnable worker = () -> {
                    if (eHolder.value() != null) {
                        return;
                    }

                    try {
                        @SuppressWarnings("rawtypes")
                        final Map<K, Object> map = (Map) Collectors.checkStreamGroupMap(mapFactory.get());
                        K key = null;
                        Object valueContainer = null;
                        short next = 0;

                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (hasNextSourceElement()) {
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

        return completeAndFinishResult(futureList, eHolder,
                () -> StreamBase.<K, D, M> finishGroupedMaps(Arrays.asList(partialMaps), downstreamCombiner, isIdentityFinish, downstreamFinisher, mapFactory),
                this, asyncExecutor, asyncExecutorToUse, (E) null);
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
            eHolder = new Holder<>();
            partialResults = new short[maxThreadNum];
            hasElements = new boolean[maxThreadNum];
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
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
                                    if (hasNextSourceElement()) {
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

            for (int i = 0; i < futureList.size(); i++) {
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
            eHolder = new Holder<>();
            partialResults = new short[maxThreadNum];
            hasValues = new boolean[maxThreadNum];
            asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        try {
            for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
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
                                    if (hasNextSourceElement()) {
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

            for (int i = 0; i < futureList.size(); i++) {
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
            for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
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
                                    if (hasNextSourceElement()) {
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

            for (int i = 0; i < containers.length; i++) {
                final Object c = containers[i];
                containers[i] = null;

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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && result.isFalse() && eHolder.value() == null; i++) {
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && result.isTrue() && eHolder.value() == null; i++) {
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && result.isTrue() && eHolder.value() == null; i++) {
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && matched.isFalse() && eHolder.value() == null; i++) {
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && matched.isFalse() && eHolder.value() == null; i++) {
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return matched[0] ? OptionalShort.of(bestValue[0]) : OptionalShort.empty();
    }

    // An unpadded zip cannot form more tuples than an array partner has elements. Keep the
    // configured parallelism on the result, since subsequent operations may expand each tuple.
    private int zipThreadNum(final ShortStream partner) {
        return partner instanceof ArrayShortStream array ? Math.min(maxThreadNum, array.toIndex - array.fromIndex) : maxThreadNum;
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
     * @param b the second stream to zip with; closed along with this stream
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

        final int threadNum = zipThreadNum(b);

        return closingOpenedSources(this, b, this::iteratorForPipeline, b::iteratorForPipeline,
                (iterA, iterB) -> new ParallelIteratorShortStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                        splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(newCloseHandler(this, b), (Deque<LocalRunnable>) null)));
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
     * @param b the second stream to zip with; closed along with this stream
     * @param c the third stream to zip with; closed along with this stream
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

        final int threadNum = Math.min(zipThreadNum(b), zipThreadNum(c));

        return closingOpenedSources(this, b, c, this::iteratorForPipeline, b::iteratorForPipeline, c::iteratorForPipeline,
                (iterA, iterB, iterC) -> new ParallelIteratorShortStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, iterC, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false,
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
     * @param b the second stream to zip with; closed along with this stream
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

        return closingOpenedSources(this, b, this::iteratorForPipeline, b::iteratorForPipeline,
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
     * @param b the second stream to zip with; closed along with this stream
     * @param c the third stream to zip with; closed along with this stream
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

        return closingOpenedSources(this, b, c, this::iteratorForPipeline, b::iteratorForPipeline, c::iteratorForPipeline,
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
        return splitStrategy;
    }

    /**
     * Returns the {@link AsyncExecutor} used to submit parallel tasks for this stream.
     *
     * @return the async executor for this parallel stream
     */
    @Override
    protected AsyncExecutor asyncExecutor() {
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
