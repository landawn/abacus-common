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
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.N;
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
 * consume the underlying iterator. When one worker observes the end of the source, the others finish
 * processing elements already taken without probing that iterator again. A stream cannot be driven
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
    // The submitting thread can stop launching readers as soon as a worker reaches EOF.
    private volatile boolean sourceExhausted;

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
        }).asIntStream();
    }

    // Reading and signalling a failed source share the same lock. User callbacks run outside it.
    private abstract class SourceWorker extends ParallelPrimitiveBuffer.Worker {
        int value;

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
                    value = elements.nextInt();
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
        }).asIntStream();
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
        }).asIntStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                return pull(null) && emit(mapper.applyAsInt(value));
            }
        }).asIntStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                return pull(null) && emit(mapper.applyAsChar(value));
            }
        }).asCharStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                return pull(null) && emit(mapper.applyAsByte(value));
            }
        }).asByteStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                return pull(null) && emit(mapper.applyAsShort(value));
            }
        }).asShortStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                return pull(null) && emit(mapper.applyAsLong(value));
            }
        }).asLongStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                return pull(null) && emit(Float.floatToRawIntBits(mapper.applyAsFloat(value)));
            }
        }).asFloatStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new SourceWorker(stopped) {
            @Override
            boolean read() {
                return pull(null) && emit(Double.doubleToRawLongBits(mapper.applyAsDouble(value)));
            }
        }).asDoubleStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        return Stream.parallelWorkers(this, maxThreadNum, stopped, ignored -> new MappedWorker<>(mapper, stopped));
    }

    // Normal map workers use the iterator interface and preserve null values. Flattening
    // workers use get() to skip nulls (including empty batches normalized by their mapper).
    private final class MappedWorker<T> extends ObjIteratorEx<T> implements Supplier<T> {
        private final IntFunction<? extends T> mapper;
        private final MutableBoolean stopped;
        private int next;
        private boolean ready;

        MappedWorker(final IntFunction<? extends T> mapper, final MutableBoolean stopped) {
            this.mapper = mapper;
            this.stopped = stopped;
        }

        @Override
        public boolean hasNext() {
            if (!ready && stopped.isFalse()) {
                synchronized (elements) {
                    try {
                        if (stopped.isFalse() && hasNextSourceElement() && stopped.isFalse()) {
                            next = elements.nextInt();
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

    private <S extends StreamBase<?, ?, ?, ?, ?, ?, ?, ?>, I extends IteratorEx<?>> S flatMapWorkers(final IntFunction<? extends S> mapper,
            final ParallelPrimitiveBuffer.FlatMapStage<S, I> stage) {
        return stage.fromWorkers(maxThreadNum, ignored -> new ParallelPrimitiveBuffer.FlatMapWorker<>(stage, false) {
            @Override
            S mapNext() {
                final int value;
                synchronized (elements) {
                    if (this.stage.onGoing.isFalse()) {
                        return finish();
                    }

                    try {
                        if (!hasNextSourceElement() || this.stage.onGoing.isFalse()) {
                            return finish();
                        }
                        value = elements.nextInt();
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
     * Returns a parallel {@code IntStream} consisting of the results of replacing each element of this stream with the
     * contents of the {@code IntStream} the mapper returns for it. Uses the sequential implementation, without worker
     * threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Workers close each child after consuming it. Closing
     * the result closes active children. A worker that receives a new child after cancellation closes it itself.
     * Parallel workers may emit results out of order.
     *
     * @param mapper a non-interfering, stateless function that returns an {@code IntStream} for each element
     * @return a new parallel {@code IntStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream, the result, or a view sharing either iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMap(final IntFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMap(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofInt(this));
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        final IntFunction<Collection<Integer>> mapped = v -> ParallelIteratorStream.batchOrNull(mapper.apply(v), stopped);
        return ParallelPrimitiveBuffer.<Integer> collections(this, maxThreadNum, stopped, ignored -> new MappedWorker<>(mapped, stopped), value -> value)
                .asIntStream();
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        final IntFunction<int[]> mapped = v -> ParallelPrimitiveBuffer.batchOrNull(mapper.apply(v));
        return ParallelPrimitiveBuffer
                .<int[]> arrays(this, maxThreadNum, stopped, ignored -> new MappedWorker<>(mapped, stopped), a -> a.length, (a, i) -> a[i])
                .asIntStream();
    }

    /**
     * Returns a parallel {@code CharStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code CharStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Workers close each child after consuming it. Closing
     * the result closes active children. A worker that receives a new child after cancellation closes it itself.
     * Parallel workers may emit results out of order.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code CharStream} for each element
     * @return a new parallel {@code CharStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatMapToChar(final IntFunction<? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToChar(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofChar(this));
    }

    /**
     * Returns a parallel {@code ByteStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code ByteStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Workers close each child after consuming it. Closing
     * the result closes active children. A worker that receives a new child after cancellation closes it itself.
     * Parallel workers may emit results out of order.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code ByteStream} for each element
     * @return a new parallel {@code ByteStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream flatMapToByte(final IntFunction<? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToByte(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofByte(this));
    }

    /**
     * Returns a parallel {@code ShortStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code ShortStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Workers close each child after consuming it. Closing
     * the result closes active children. A worker that receives a new child after cancellation closes it itself.
     * Parallel workers may emit results out of order.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code ShortStream} for each element
     * @return a new parallel {@code ShortStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream flatMapToShort(final IntFunction<? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToShort(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofShort(this));
    }

    /**
     * Returns a parallel {@code LongStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code LongStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Workers close each child after consuming it. Closing
     * the result closes active children. A worker that receives a new child after cancellation closes it itself.
     * Parallel workers may emit results out of order.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code LongStream} for each element
     * @return a new parallel {@code LongStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream flatMapToLong(final IntFunction<? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToLong(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofLong(this));
    }

    /**
     * Returns a parallel {@code FloatStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code FloatStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Workers close each child after consuming it. Closing
     * the result closes active children. A worker that receives a new child after cancellation closes it itself.
     * Parallel workers may emit results out of order.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code FloatStream} for each element
     * @return a new parallel {@code FloatStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream flatMapToFloat(final IntFunction<? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToFloat(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofFloat(this));
    }

    /**
     * Returns a parallel {@code DoubleStream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code DoubleStream} the mapper returns for it. Uses the sequential implementation, without
     * worker threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded
     * primitive buffer without boxing.
     *
     * <p>A {@code null} mapped stream is treated as empty. Workers close each child after consuming it. Closing
     * the result closes active children. A worker that receives a new child after cancellation closes it itself.
     * Parallel workers may emit results out of order.
     *
     * @param mapper a non-interfering, stateless function that returns a {@code DoubleStream} for each element
     * @return a new parallel {@code DoubleStream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream flatMapToDouble(final IntFunction<? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToDouble(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofDouble(this));
    }

    /**
     * Returns a parallel object {@code Stream} consisting of the results of replacing each element of this stream with
     * the contents of the {@code Stream} the mapper returns for it. Uses the sequential implementation, without worker
     * threads, when this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a
     * parallel stream); otherwise worker threads take the elements one at a time from the shared iterator, call the
     * mapper concurrently and pass the elements of the mapped streams to the returned stream through a bounded buffer.
     *
     * <p>A {@code null} mapped stream is treated as empty. Workers close each child after consuming it. Closing
     * the result closes active children. A worker that receives a new child after cancellation closes it itself.
     * Parallel workers may emit results out of order.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that returns a {@code Stream<? extends T>} for each element
     * @return a new parallel object {@code Stream} of the flattened mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <T> Stream<T> flatMapToObj(final IntFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToObj(mapper);
        }

        final ParallelIteratorStream.FlatMapStage<T> result = new ParallelIteratorStream.FlatMapStage<>(this);
        return result.fromWorkers(maxThreadNum, ignored -> new ParallelIteratorStream.FlatMapWorker<>(result, false) {
            @Override
            Stream<? extends T> mapNext() {
                final int value;
                synchronized (elements) {
                    if (stage.stopped.isTrue()) {
                        return finish();
                    }

                    try {
                        if (!hasNextSourceElement() || stage.stopped.isTrue()) {
                            return finish();
                        }
                        value = elements.nextInt();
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
            return super.flatMapArrayToObj(mapper);
        }

        final MutableBoolean stopped = MutableBoolean.of(false);
        final IntFunction<T[]> mapped = v -> ParallelIteratorStream.batchOrNull(mapper.apply(v));
        return Stream.parallelWorkers(this, maxThreadNum, stopped,
                ignored -> new ParallelIteratorStream.ArrayResults<>(new MappedWorker<>(mapped, stopped), stopped));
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

        final MutableBoolean stopped = MutableBoolean.of(false);
        final IntFunction<Collection<? extends T>> mapped = v -> ParallelIteratorStream.batchOrNull(mapper.apply(v), stopped);
        return Stream.parallelWorkers(this, maxThreadNum, stopped,
                ignored -> new ParallelIteratorStream.CollectionResults<T>(new MappedWorker<>(mapped, stopped), stopped));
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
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
            for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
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
                                    if (hasNextSourceElement()) {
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

        return completeAndFinishResult(futureList, eHolder,
                () -> StreamBase.<K, V, M> finishMappedResults(Arrays.asList(partialMaps), mergeFunction, mapFactory), this, asyncExecutor, asyncExecutorToUse,
                (E) null);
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
                        int next = 0;

                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (hasNextSourceElement()) {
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

        return completeAndFinishResult(futureList, eHolder,
                () -> StreamBase.<K, D, M> finishGroupedMaps(Arrays.asList(partialMaps), downstreamCombiner, isIdentityFinish, downstreamFinisher, mapFactory),
                this, asyncExecutor, asyncExecutorToUse, (E) null);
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
            eHolder = new Holder<>();
            partialResults = new int[maxThreadNum];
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
                                    if (hasNextSourceElement()) {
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

            for (int i = 0; i < futureList.size(); i++) {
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
            eHolder = new Holder<>();
            partialResults = new int[maxThreadNum];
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
                    int result = 0;
                    int next = 0;

                    try {
                        while (eHolder.value() == null) {
                            synchronized (elements) {
                                if (eHolder.value() != null) {
                                    break;
                                }

                                try {
                                    if (hasNextSourceElement()) {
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

            for (int i = 0; i < futureList.size(); i++) {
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
            for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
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
                                    if (hasNextSourceElement()) {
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
                int next = 0;

                try {
                    while (result.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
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
                int next = 0;

                try {
                    while (result.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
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
                int next = 0;

                try {
                    while (result.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && matched.isFalse() && eHolder.value() == null; i++) {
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && matched.isFalse() && eHolder.value() == null; i++) {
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
            futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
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
                                if (hasNextSourceElement()) {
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

            for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
                asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, worker);
            }
        } catch (final Throwable e) { // NOSONAR
            setError(eHolder, e);
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return matched[0] ? OptionalInt.of(bestValue[0]) : OptionalInt.empty();
    }

    // An unpadded zip cannot form more tuples than an array partner has elements. Keep the
    // configured parallelism on the result, since subsequent operations may expand each tuple.
    private int zipThreadNum(final IntStream partner) {
        return partner instanceof ArrayIntStream array ? Math.min(maxThreadNum, array.toIndex - array.fromIndex) : maxThreadNum;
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

        final int threadNum = zipThreadNum(b);

        return closingOpenedSources(this, b, this::iteratorForPipeline, b::iteratorForPipeline,
                (iterA, iterB) -> new ParallelIteratorIntStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false, maxThreadNum,
                        splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(newCloseHandler(this, b), (Deque<LocalRunnable>) null)));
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

        final int threadNum = Math.min(zipThreadNum(b), zipThreadNum(c));

        return closingOpenedSources(this, b, c, this::iteratorForPipeline, b::iteratorForPipeline, c::iteratorForPipeline,
                (iterA, iterB, iterC) -> new ParallelIteratorIntStream(
                        ParallelPrimitiveBuffer.parallelZip(iterA, iterB, iterC, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false,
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

        return closingOpenedSources(this, b, this::iteratorForPipeline, b::iteratorForPipeline,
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

        return closingOpenedSources(this, b, c, this::iteratorForPipeline, b::iteratorForPipeline, c::iteratorForPipeline,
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
        return splitStrategy;
    }

    /**
     * Returns the {@link AsyncExecutor} the parallel tasks of this stream are submitted to.
     *
     * @return the async executor of this parallel stream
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
