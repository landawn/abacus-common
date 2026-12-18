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
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.stream.Collector;

import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Multimap;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.function.ToByteFunction;
import com.landawn.abacus.util.function.ToCharFunction;
import com.landawn.abacus.util.function.ToFloatFunction;
import com.landawn.abacus.util.function.ToShortFunction;
import com.landawn.abacus.util.function.TriFunction;

/**
 * A parallel implementation of Stream backed by an iterator that enables concurrent processing
 * of elements across multiple threads. This class extends IteratorStream and overrides
 * key operations to execute them in parallel using a configurable thread pool.
 *
 * <p>The parallel execution distributes work using synchronized iterator access to ensure
 * thread-safe element consumption while maintaining high throughput for CPU-intensive operations.
 * An iterator cannot be split, so every parallel operation of this stream has its workers take the
 * elements one at a time from that shared cursor, whatever {@link SplitStrategy} is configured; the
 * strategy has no effect on this stream's own operations and is only carried over to derived streams.
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Create a parallel stream from an iterator
 * Iterator<String> iterator = java.util.Arrays.asList("alpha", "parallel").iterator();
 * Stream<String> stream = Stream.of(iterator).parallel();
 *
 * // Process elements in parallel
 * long count = stream.filter(s -> s.length() > 5).count();
 * }</pre>
 *
 * <p><b>Thread Safety:</b> A parallel operation synchronizes its own worker threads while they
 * consume the underlying iterator. When one worker observes the end of the source, the others finish
 * processing elements already taken without probing that iterator again. A stream cannot be driven
 * concurrently by multiple callers or reused for independent operations.
 *
 * <p><b>Encounter Order:</b> Unless an operation explicitly states otherwise, parallel intermediate
 * operations may emit elements in a different order from the source iterator.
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
 * @param <T> the type of elements in the stream
 * @see IteratorStream
 * @see Stream#parallel()
 */
@SuppressFBWarnings("NM_WRONG_PACKAGE")
final class ParallelIteratorStream<T> extends IteratorStream<T> {
    private static final Object NONE = new Object();

    // deep review 2026-11-30 G17: a worker skipping the gap between two windows (slidingMap, forEachPair, forEachTriple
    // with an increment larger than the window) tests its stop flag once per this many skipped elements, so it reads at
    // most this many further source elements once the stream is closed or a sibling worker has failed.
    private static final int SKIP_CHUNK_SIZE = 1024;

    private final int maxThreadNum;
    private final SplitStrategy splitStrategy;
    private final AsyncExecutor asyncExecutor;
    private final boolean cancelUncompletedThreads;
    private volatile IteratorStream<T> sequential;
    // Publish exhaustion to the submitting thread. Only readers under the source lock use lookahead.
    private volatile boolean sourceExhausted;
    private boolean sourceReady;

    /**
     * Constructs a ParallelIteratorStream from an Iterator with the specified configuration for parallel processing.
     * This constructor initializes all parameters for controlling parallel execution behavior.
     *
     * @param values the Iterator to stream from; must not be {@code null}
     * @param sorted whether the iterator elements are in sorted order
     * @param comparator the comparator used to order elements, or {@code null} if using natural ordering
     * @param maxThreadNum the maximum number of threads to use for parallel operations ({@code 0} uses the default)
     * @param splitStrategy the strategy passed on to derived streams ({@code null} uses the default); the operations of
     *        this stream always share the iterator
     * @param asyncExecutor the executor for running parallel tasks ({@code null} uses the default)
     * @param cancelUncompletedThreads whether to request cancellation of unfinished worker threads when a buffered parallel stage stops early or closes
     * @param closeHandlers handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalArgumentException if {@code values} is {@code null} or {@code maxThreadNum} is negative
     */
    ParallelIteratorStream(final Iterator<? extends T> values, final boolean sorted, final Comparator<? super T> comparator, final int maxThreadNum,
            final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor, final boolean cancelUncompletedThreads,
            final Collection<LocalRunnable> closeHandlers) throws IllegalArgumentException {
        super(values, sorted, comparator, closeHandlers);

        checkArgNotNegative(maxThreadNum, cs.maxThreadNum);

        this.asyncExecutor = asyncExecutor == null ? DEFAULT_ASYNC_EXECUTOR : asyncExecutor;
        this.maxThreadNum = checkMaxThreadNum(maxThreadNum, this.asyncExecutor);
        this.splitStrategy = splitStrategy == null ? DEFAULT_SPLIT_STRATEGY : splitStrategy;
        this.cancelUncompletedThreads = cancelUncompletedThreads;
    }

    /**
     * Constructs a ParallelIteratorStream from a Stream with the specified configuration for parallel processing.
     * The source stream's iterator is adopted, and the source stream's own close handlers are merged
     * with the specified ones, so closing this stream also closes the source stream.
     *
     * @param stream the source stream to iterate over; a {@code null} stream is treated as empty
     * @param sorted whether the stream elements are in sorted order
     * @param comparator the comparator used to order elements, or {@code null} if using natural ordering
     * @param maxThreadNum the maximum number of threads to use for parallel operations ({@code 0} uses the default)
     * @param splitStrategy the strategy passed on to derived streams ({@code null} uses the default); the operations of
     *        this stream always share the iterator
     * @param asyncExecutor the executor for running parallel tasks ({@code null} uses the default)
     * @param cancelUncompletedThreads whether to request cancellation of unfinished worker threads when a buffered parallel stage stops early or closes
     * @param closeHandlers additional close handlers to execute when the stream is closed, may be {@code null}
     * @throws IllegalStateException if {@code stream} is already closed
     * @throws IllegalArgumentException if {@code maxThreadNum} is negative
     */
    ParallelIteratorStream(final Stream<T> stream, final boolean sorted, final Comparator<? super T> comparator, final int maxThreadNum,
            final SplitStrategy splitStrategy, final AsyncExecutor asyncExecutor, final boolean cancelUncompletedThreads,
            final Deque<LocalRunnable> closeHandlers) throws IllegalStateException, IllegalArgumentException {
        super(stream, sorted, comparator, closeHandlers);

        checkArgNotNegative(maxThreadNum, cs.maxThreadNum);

        this.asyncExecutor = asyncExecutor == null ? DEFAULT_ASYNC_EXECUTOR : asyncExecutor;
        this.maxThreadNum = checkMaxThreadNum(maxThreadNum, this.asyncExecutor);
        this.splitStrategy = splitStrategy == null ? DEFAULT_SPLIT_STRATEGY : splitStrategy;
        this.cancelUncompletedThreads = cancelUncompletedThreads;
    }

    // A successful lookahead (mapLast or an extremum) can be consumed by another worker.
    // Only those two operations need to consult a saved positive probe.
    private boolean hasNextAfterLookahead() {
        if (sourceReady) {
            sourceReady = false;
            return true;
        }
        return hasNextSourceElement();
    }

    private boolean probeSource() {
        if (!hasNextSourceElement()) {
            return false;
        }
        sourceReady = true;
        return true;
    }

    // Under the source monitor. Exhaustion belongs to the shared cursor, not to each worker.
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

    // Either source method can close a buffered stage from inside the worker. Do not start
    // the next read or invoke another user callback once that close has returned.
    private boolean hasNextSourceElement(final MutableBoolean stopped) {
        return stopped.isFalse() && hasNextSourceElement() && stopped.isFalse();
    }

    /**
     * Returns a parallel stream consisting of the elements of this stream that match the given predicate.
     * Elements are consumed from the underlying iterator via a shared synchronized cursor and tested
     * concurrently across multiple threads. The output order is not guaranteed to match the input order.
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

        if (canBeSequential(maxThreadNum)) {
            return super.filter(predicate);
        }

        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source with no matching element they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        return Stream.parallelWorkers(this, maxThreadNum, stopped, ignored -> new ObjIteratorEx<T>() {
            private T next = null;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (!hasNext) {
                    try {
                        while (stopped.isFalse()) {
                            // deep review 2026-11-27 G16: test a local and keep only an accepted element in the field (cleared
                            // again by next()), as takeWhile/dropWhile do; the field used to retain the element last handed out
                            // or rejected.
                            final T candidate;

                            synchronized (elements) {
                                try {
                                    if (hasNextSourceElement(stopped)) {
                                        candidate = elements.next();
                                    } else {
                                        break;
                                    }
                                } catch (final Throwable e) {
                                    // Signal stop before releasing the elements monitor so waiting siblings cannot poll a failed source.
                                    stopped.setTrue();
                                    throw e;
                                }
                            }

                            if (stopped.isFalse() && predicate.test(candidate)) {
                                next = candidate;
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
            public T next() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                final T result = next;
                next = null; // do not retain the element after handing it out
                return result;
            }
        });
    }

    /**
     * Returns a parallel stream consisting of the elements of this stream that are taken while the
     * given predicate holds. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor and tested concurrently. Once any thread encounters an element that does
     * not match the predicate, a shared stop flag signals all threads to stop producing
     * further elements. The output order is not guaranteed to match the input order.
     *
     * <p><b>&#9888;&#65039; Parallel streams:</b> this operation does not guarantee encounter-order prefix
     * semantics; later matching elements may be returned.
     *
     * @param predicate a non-interfering, stateless predicate applied to elements; the stream
     *        stops when the predicate returns {@code false}
     * @return a new parallel stream of matching elements selected by the parallel operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> takeWhile(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.takeWhile(predicate);
        }

        final MutableBoolean hasMore = MutableBoolean.of(true);
        final MutableBoolean stopped = MutableBoolean.of(false);

        return Stream.parallelWorkers(this, maxThreadNum, stopped, ignored -> new ObjIteratorEx<T>() {
            private T next = null;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (!hasNext && hasMore.isTrue() && stopped.isFalse()) {
                    final T candidate;

                    synchronized (elements) {
                        if (hasMore.isFalse()) {
                            return false;
                        }

                        try {
                            if (hasNextSourceElement(stopped)) {
                                candidate = elements.next();
                            } else {
                                hasMore.setFalse();
                                return false;
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            hasMore.setFalse();
                            stopped.setTrue();
                            throw e;
                        }
                    }

                    try {
                        if (stopped.isFalse() && predicate.test(candidate)) {
                            if (stopped.isFalse()) {
                                next = candidate;
                                hasNext = true;
                            }
                        } else {
                            hasMore.setFalse();
                        }
                    } catch (final Throwable e) { // NOSONAR: precise rethrow
                        // Stop sibling workers before rethrowing so none can enqueue a later match that a
                        // short-circuiting terminal would consume ahead of this failure.
                        hasMore.setFalse();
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

    /**
     * Returns a parallel stream after dropping the leading elements that match the predicate.
     * One worker tests the prefix under a private lock, releasing the iterator monitor before
     * each predicate call. The first non-matching element and all remaining elements are retained.
     *
     * <p>The retained elements are consumed concurrently, so their output order is not guaranteed
     * to match the source encounter order.
     *
     * @param predicate a non-interfering, stateless predicate; elements are dropped while it returns
     *        {@code true}
     * @return a new parallel stream of elements selected by the parallel drop operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    @Override
    public Stream<T> dropWhile(final Predicate<? super T> predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.dropWhile(predicate);
        }

        // Serialize the prefix on a private lock. Only source reads take the elements monitor,
        // so the user predicate cannot block an unrelated operation on the source.
        final AtomicBoolean dropped = new AtomicBoolean();
        final MutableBoolean stopped = MutableBoolean.of(false);

        return Stream.parallelWorkers(this, maxThreadNum, stopped, ignored -> new ObjIteratorEx<T>() {
            private T next = null;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (!hasNext && stopped.isFalse()) {
                    if (!dropped.get()) {
                        synchronized (dropped) {
                            // The catch covers the source's hasNext()/next() as well as the predicate.
                            try {
                                while (!dropped.get()) {
                                    final T candidate;

                                    synchronized (elements) {
                                        if (!hasNextSourceElement(stopped)) {
                                            return false;
                                        }

                                        candidate = elements.next();
                                    }

                                    if (stopped.isTrue()) {
                                        return false;
                                    }
                                    if (!predicate.test(candidate)) {
                                        next = candidate;
                                        hasNext = true;
                                        dropped.set(true);
                                        return true;
                                    }
                                }
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    // Once the boundary element has been found ('dropped' is set), all threads switch to pass-through mode
                    // and consume the remaining elements via the shared cursor.
                    synchronized (elements) {
                        // A failing source hasNext()/next() signals the stop, still under the lock, so no sibling worker
                        // pulls (and emits) a later element after the failure.
                        try {
                            if (hasNextSourceElement(stopped)) {
                                next = elements.next();
                                hasNext = true;
                            }
                        } catch (final Throwable e) { // NOSONAR: precise rethrow
                            stopped.setTrue();
                            throw e;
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
                final T result = next;
                next = null; // do not retain the element after handing it out
                return result;
            }
        });
    }

    /**
     * Returns a parallel stream consisting of the results of applying the given mapper function to
     * the elements of this stream. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor, and the mapper is applied concurrently across multiple threads. The output
     * order is not guaranteed to match the input order.
     *
     * @param <R> the type of the elements in the returned stream
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel stream of mapped results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> map(final Function<? super T, ? extends R> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.map(mapper);
        }

        return mapElements(mapper, mapper, false);
    }

    private <R> Stream<R> mapElements(final Function<? super T, ? extends R> special, final Function<? super T, ? extends R> ordinary, final boolean last) {
        final MappedWorkers<R> workers = new MappedWorkers<>(special, ordinary, last);
        return Stream.parallelWorkers(this, maxThreadNum, workers.stopped, workers);
    }

    private final class MappedWorkers<R> implements IntFunction<ObjIteratorEx<R>> {
        private final Function<? super T, ? extends R> special;
        private final Function<? super T, ? extends R> ordinary;
        private final boolean last;
        private final MutableBoolean stopped = MutableBoolean.of(false);
        private boolean started;

        MappedWorkers(final Function<? super T, ? extends R> special, final Function<? super T, ? extends R> ordinary, final boolean last) {
            this.special = special;
            this.ordinary = ordinary;
            this.last = last;
        }

        @Override
        public ObjIteratorEx<R> apply(final int worker) {
            return new ObjIteratorEx<>() {
                private T next;
                private Function<? super T, ? extends R> mapper;

                @Override
                public boolean hasNext() {
                    if (mapper == null && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (hasNextAfterLookahead() && stopped.isFalse()) {
                                    final T candidate = elements.next();
                                    if (stopped.isTrue()) {
                                        return false;
                                    }
                                    final boolean boundary = last ? !probeSource() : !started;
                                    if (stopped.isFalse()) {
                                        started = true;
                                        next = candidate;
                                        mapper = boundary ? special : ordinary;
                                    }
                                }
                            } catch (final Throwable e) {
                                // Stop waiting workers before releasing a failed source.
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return mapper != null;
                }

                @Override
                public R next() {
                    if (mapper == null && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T value = next;
                    final Function<? super T, ? extends R> mapping = mapper;
                    next = null;
                    mapper = null;
                    try {
                        return mapping.apply(value);
                    } catch (final Throwable e) {
                        stopped.setTrue();
                        throw e;
                    }
                }
            };
        }
    }

    /**
     * Returns a parallel stream produced by applying a {@link BiFunction} mapper over a sliding
     * window of size 2 across the elements of this stream. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor. The {@code increment} parameter controls how many
     * positions the window advances between successive invocations. If {@code ignoreNotPaired} is
     * {@code true}, an incomplete final window (where the second element is absent) is silently
     * dropped; otherwise missing positions are passed as {@code null}. A partial pair is emitted only
     * when it is the initial window or introduces a source element not present in the preceding window.
     * A pair that could not be filled is the last one: no worker asks the source for more after it, nor
     * after the source has reported its end between two windows.
     *
     * @param <R> the type of the elements in the returned stream
     * @param increment the number of positions to advance the window between applications; must be
     *        positive
     * @param ignoreNotPaired if {@code true}, skip the final window when fewer than 2 elements remain
     * @param mapper a non-interfering, stateless function applied to each pair of elements
     * @return a new parallel stream of mapped pair results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code increment} is not positive, or if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> slidingMap(final int increment, final boolean ignoreNotPaired, final BiFunction<? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.slidingMap(increment, ignoreNotPaired, mapper);
        }

        return mapWindows(2, increment, ignoreNotPaired, (first, second, ignored) -> mapper.apply(first, second));
    }

    /**
     * Returns a parallel stream produced by applying a {@link TriFunction} mapper over a sliding
     * window of size 3 across the elements of this stream. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor. The {@code increment} parameter controls how many
     * positions the window advances between successive invocations. If {@code ignoreNotPaired} is
     * {@code true}, an incomplete final window (where the third element is absent) is silently
     * dropped; otherwise missing trailing elements are passed as {@code null} to the mapper. A partial
     * triple is emitted only when it is the initial window or introduces a source element not present
     * in the preceding window. A triple that could not be filled is the last one: no worker asks the
     * source for more after it, nor after the source has reported its end between two windows.
     *
     * @param <R> the type of the elements in the returned stream
     * @param increment the number of positions to advance the window between applications; must be
     *        positive
     * @param ignoreNotPaired if {@code true}, skip the final window when fewer than 3 elements remain
     * @param mapper a non-interfering, stateless function applied to each triple of elements
     * @return a new parallel stream of mapped triple results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code increment} is not positive, or if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> slidingMap(final int increment, final boolean ignoreNotPaired, final TriFunction<? super T, ? super T, ? super T, ? extends R> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgPositive(increment, cs.increment);
        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.slidingMap(increment, ignoreNotPaired, mapper);
        }

        return mapWindows(3, increment, ignoreNotPaired, mapper);
    }

    private <R> Stream<R> mapWindows(final int width, final int increment, final boolean ignorePartial,
            final TriFunction<? super T, ? super T, ? super T, ? extends R> mapper) {
        final SlidingWindows windows = new SlidingWindows(width, increment, ignorePartial, null);
        return Stream.parallelWorkers(this, maxThreadNum, windows.stopped, ignored -> new ObjIteratorEx<R>() {
            private final Window<T> row = new Window<>();
            private boolean ready;

            @Override
            public boolean hasNext() {
                if (!ready) {
                    ready = windows.read(row);
                }
                return ready;
            }

            @Override
            public R next() {
                if (!ready && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                ready = false;
                try {
                    return mapper.apply(row.first, row.second, row.third);
                } catch (final Throwable e) {
                    windows.stopped.setTrue();
                    throw e;
                } finally {
                    row.clear();
                }
            }
        });
    }

    // One reusable row per worker. User callbacks run outside the source lock.
    private static final class Window<E> {
        private E first;
        private E second;
        private E third;

        void clear() {
            first = second = third = null;
        }
    }

    private final class SlidingWindows {
        private final int width;
        private final int increment;
        private final boolean ignorePartial;
        private final Holder<Throwable> terminalFailure;
        private final boolean walkGap;
        private final MutableBoolean stopped = MutableBoolean.of(false);
        private boolean initial = true;
        private T penultimate;
        private T last;

        SlidingWindows(final int width, final int increment, final boolean ignorePartial, final Holder<Throwable> terminalFailure) {
            this.width = width;
            this.increment = increment;
            this.ignorePartial = ignorePartial;
            this.terminalFailure = terminalFailure;
            walkGap = terminalFailure != null && increment > width && ObjIteratorEx.skipKind(elements) == ObjIteratorEx.SKIP_BY_NEXT;
        }

        private boolean cancelled() {
            // Interrupted callers and failed terminal submissions record a failure without interrupting a source read.
            return stopped.isTrue() || (terminalFailure != null && terminalFailure.value() != null);
        }

        // A source callback can close the result. Check on both sides of a probe before
        // committing to another read, including within a partial row or a skipped gap.
        private boolean available() {
            return !cancelled() && hasNextSourceElement() && !cancelled();
        }

        boolean read(final Window<T> row) {
            synchronized (elements) {
                try {
                    // Every emitted row must introduce at least one new element. Negative overlap
                    // represents the gap to skip after the preceding complete row.
                    final int overlap = initial ? 0 : width - increment;
                    if (!available() || (overlap < 0 && !skipGap(-overlap))) {
                        stopped.setTrue();
                        return false;
                    }

                    final boolean complete;
                    if (overlap == 2) {
                        row.first = penultimate;
                        row.second = last;
                        row.third = elements.next();
                        complete = true;
                    } else {
                        row.first = overlap == 1 ? last : elements.next();
                        final boolean hasSecond = overlap == 1 || available();
                        row.second = hasSecond ? elements.next() : null;
                        if (width == 3) {
                            complete = hasSecond && available();
                            row.third = complete ? elements.next() : null;
                        } else {
                            complete = hasSecond;
                        }
                    }

                    if (cancelled()) {
                        return false;
                    }

                    // Latch the end before another worker can ask for a row. A real null element
                    // still counts as a filled slot.
                    if (!complete) {
                        stopped.setTrue();
                        return !ignorePartial;
                    }

                    initial = false;
                    if (increment < width) {
                        last = width == 2 ? row.second : row.third;
                        if (width == 3 && increment == 1) {
                            penultimate = row.second;
                        }
                    }
                    return true;
                } catch (final Throwable e) {
                    stopped.setTrue();
                    throw e;
                }
            }
        }

        private boolean skipGap(int remaining) {
            if (cancelled()) {
                return false;
            }
            if (remaining > SKIP_CHUNK_SIZE && seekWindowGap(remaining)) {
                return available();
            }

            // Intermediate stages can be closed from inside either iterator method. Terminal
            // traversal bounds the work after a sibling failure by advancing in chunks.
            while (remaining > 0 && !cancelled()) {
                final int chunk = Math.min(remaining, SKIP_CHUNK_SIZE);
                remaining -= chunk;
                if (terminalFailure == null) {
                    for (int i = 0; i < chunk; i++) {
                        elements.next();
                        if (!available()) {
                            return false;
                        }
                    }
                } else if ((walkGap ? elements.walkReportingEnd(chunk) : elements.advanceReportingEnd(chunk)) || !available()) {
                    return false;
                }
            }
            return !cancelled();
        }
    }

    /**
     * Returns a parallel stream in which the first element is mapped with {@code mapperForFirst} and
     * all remaining elements are mapped with {@code mapperForElse}. Elements are consumed lazily from
     * the underlying iterator via a shared synchronized cursor; the first claimed element is mapped
     * with {@code mapperForFirst} and all subsequent elements are mapped with {@code mapperForElse}.
     * The output order is not guaranteed to match the input order.
     *
     * @param <R> the type of the elements in the returned stream
     * @param mapperForFirst a non-interfering, stateless function applied to the first element
     * @param mapperForElse a non-interfering, stateless function applied to all elements after the
     *        first
     * @return a new parallel stream with the split mapping applied
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapperForFirst} or {@code mapperForElse} is {@code null}.
     */
    @Override
    public <R> Stream<R> mapFirstOrElse(final Function<? super T, ? extends R> mapperForFirst, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForFirst, cs.mapperForFirst);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        if (canBeSequential(maxThreadNum)) {
            return super.mapFirstOrElse(mapperForFirst, mapperForElse);
        }

        return mapElements(mapperForFirst, mapperForElse, false);
    }

    /**
     * Returns a parallel stream in which the last element is mapped with {@code mapperForLast} and
     * all other elements are mapped with {@code mapperForElse}. Elements are consumed from the
     * underlying iterator via a shared synchronized cursor; each thread checks whether the iterator
     * is exhausted after consuming an element to identify the last one. The output order is not
     * guaranteed to match the input order.
     *
     * @param <R> the type of the elements in the returned stream
     * @param mapperForLast a non-interfering, stateless function applied to the last element
     * @param mapperForElse a non-interfering, stateless function applied to all elements before the
     *        last
     * @return a new parallel stream with the split mapping applied
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapperForLast} or {@code mapperForElse} is {@code null}.
     */
    @Override
    public <R> Stream<R> mapLastOrElse(final Function<? super T, ? extends R> mapperForLast, final Function<? super T, ? extends R> mapperForElse)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapperForLast, cs.mapperForLast);
        checkArgNotNull(mapperForElse, cs.mapperForElse);

        if (canBeSequential(maxThreadNum)) {
            return super.mapLastOrElse(mapperForLast, mapperForElse);
        }

        return mapElements(mapperForLast, mapperForElse, true);
    }

    private ParallelPrimitiveBuffer.Workers mapToPrimitive(final ToLongFunction<? super T> mapper) {
        final MutableBoolean stopped = MutableBoolean.of(false);

        return new ParallelPrimitiveBuffer.Workers(this, maxThreadNum, stopped, ignored -> new ParallelPrimitiveBuffer.Worker(stopped) {
            @Override
            boolean read() {
                final T value;
                synchronized (elements) {
                    try {
                        if (!hasNextSourceElement(stopped)) {
                            return false;
                        }
                        value = elements.next();
                    } catch (final Throwable e) {
                        stopped.setTrue();
                        throw e;
                    }
                }

                // Keep the mapper outside the source lock, even when executed inline.
                return stopped.isFalse() && emit(mapper.applyAsLong(value));
            }
        });
    }

    /**
     * Returns a parallel {@link CharStream} consisting of the results of applying the given mapper
     * to the elements of this stream. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor and mapped concurrently across multiple threads. The output order is not
     * guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code CharStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream mapToChar(final ToCharFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToChar(mapper);
        }

        return mapToPrimitive(mapper::applyAsChar).asCharStream();
    }

    /**
     * Returns a parallel {@link ByteStream} consisting of the results of applying the given mapper
     * to the elements of this stream. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor and mapped concurrently across multiple threads. The output order is not
     * guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code ByteStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream mapToByte(final ToByteFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToByte(mapper);
        }

        return mapToPrimitive(mapper::applyAsByte).asByteStream();
    }

    /**
     * Returns a parallel {@link ShortStream} consisting of the results of applying the given mapper
     * to the elements of this stream. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor and mapped concurrently across multiple threads. The output order is not
     * guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code ShortStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream mapToShort(final ToShortFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToShort(mapper);
        }

        return mapToPrimitive(mapper::applyAsShort).asShortStream();
    }

    /**
     * Returns a parallel {@link IntStream} consisting of the results of applying the given mapper
     * to the elements of this stream. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor and mapped concurrently across multiple threads. The output order is not
     * guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code IntStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream mapToInt(final ToIntFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToInt(mapper);
        }

        return mapToPrimitive(mapper::applyAsInt).asIntStream();
    }

    /**
     * Returns a parallel {@link LongStream} consisting of the results of applying the given mapper
     * to the elements of this stream. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor and mapped concurrently across multiple threads. The output order is not
     * guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code LongStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream mapToLong(final ToLongFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToLong(mapper);
        }

        return mapToPrimitive(mapper).asLongStream();
    }

    /**
     * Returns a parallel {@link FloatStream} consisting of the results of applying the given mapper
     * to the elements of this stream. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor and mapped concurrently across multiple threads. The output order is not
     * guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code FloatStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream mapToFloat(final ToFloatFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToFloat(mapper);
        }

        return mapToPrimitive(value -> Float.floatToRawIntBits(mapper.applyAsFloat(value))).asFloatStream();
    }

    /**
     * Returns a parallel {@link DoubleStream} consisting of the results of applying the given mapper
     * to the elements of this stream. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor and mapped concurrently across multiple threads. The output order is not
     * guaranteed to match the input order.
     *
     * @param mapper a non-interfering, stateless function to apply to each element
     * @return a new parallel {@code DoubleStream} of mapped values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream mapToDouble(final ToDoubleFunction<? super T> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.mapToDouble(mapper);
        }

        return mapToPrimitive(value -> Double.doubleToRawLongBits(mapper.applyAsDouble(value))).asDoubleStream();
    }

    // One per parallel object-output flatMap, with one worker per slice or shared-cursor reader.
    static final class FlatMapStage<R> {
        final MutableBoolean stopped = MutableBoolean.of(false);
        private final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source;
        private final ObjIteratorEx<?> sourceIterator;
        private volatile ObjIteratorEx<R> resultIterator;

        FlatMapStage(final StreamBase<?, ?, ?, ?, ?, ?, ?, ?> source) {
            this.source = source;
            sourceIterator = source instanceof final IteratorStream<?> input ? input.elements : null;
        }

        // Reading a source view would bypass its cursor lock. Reading a result view would
        // block this worker waiting for the very buffer it is filling.
        private boolean isAlias(final Stream<?> mapped) {
            return mapped == source || (mapped instanceof final IteratorStream<?> view && (view.elements == sourceIterator || view.elements == resultIterator));
        }

        Stream<R> mapArray(final int fromIndex, final int toIndex, final IntFunction<? extends Stream<? extends R>> mapAt) {
            final int threadNum = Math.min(source.maxThreadNum(), toIndex - fromIndex);
            // The caller handles empty ranges. Rounding up slice size can leave trailing slices empty.
            final int sliceSize = source.splitStrategy() == SplitStrategy.ARRAY ? Math.ceilDiv(toIndex - fromIndex, threadNum) : 0;
            final int workerNum = sliceSize == 0 ? threadNum : Math.ceilDiv(toIndex - fromIndex, sliceSize);
            final AtomicLong shared = sliceSize == 0 ? new AtomicLong(fromIndex) : null;

            return fromWorkers(workerNum, i -> {
                final int from = shared == null ? arraySliceBoundary(fromIndex, toIndex, i, sliceSize) : 0;
                final int to = shared == null ? arraySliceBoundary(fromIndex, toIndex, i + 1, sliceSize) : toIndex;
                return new ArrayWorker<>(this, mapAt, shared, from, to);
            });
        }

        Stream<R> fromWorkers(final int count, final IntFunction<? extends ObjIteratorEx<R>> factory) {
            final WorkerGroup children = new WorkerGroup(count);
            final Stream<R> result = Stream.parallelWorkers(source, count, stopped, i -> children.register(factory.apply(i)), children);
            // Workers start lazily. Publish the result cursor before any of them can acquire a child.
            resultIterator = result.iteratorEx();
            return result;
        }
    }

    private static final class ArrayWorker<R> extends FlatMapWorker<R> {
        private final IntFunction<? extends Stream<? extends R>> mapAt;
        private final AtomicLong shared;
        private int cursor;
        private final int to;

        ArrayWorker(final FlatMapStage<R> stage, final IntFunction<? extends Stream<? extends R>> mapAt, final AtomicLong shared, final int from,
                final int to) {
            super(stage, true);
            this.mapAt = mapAt;
            this.shared = shared;
            cursor = from;
            this.to = to;
        }

        @Override
        Stream<? extends R> mapNext() {
            // Concurrent claims can overshoot even when the valid indices all fit in an int.
            final long index = shared == null ? cursor++ : shared.getAndIncrement();
            return index < to ? mapAt.apply((int) index) : finish();
        }
    }

    // Each worker publishes its own children in order. Only pipeline close competes for them.
    static abstract class FlatMapWorker<R> extends SequentialFlatMapObjIterator<R> {
        final FlatMapStage<R> stage;
        private final boolean arraySource;
        private ObjIteratorEx<? extends R> input;
        private boolean ready;
        private boolean done;

        FlatMapWorker(final FlatMapStage<R> stage, final boolean arraySource) {
            this.stage = stage;
            this.arraySource = arraySource;
        }

        // A null mapping means an empty child. Signal end of input separately.
        abstract Stream<? extends R> mapNext();

        final Stream<? extends R> finish() {
            done = true;
            return null;
        }

        @Override
        public final boolean hasNext() {
            if (ready) {
                return true;
            }

            try {
                // A shared-input worker also checks before probing an open child. Both kinds
                // check again after a probe, which can itself close the stage.
                ready = hasCurrent() || advanceChild();
                return ready;
            } catch (final Throwable failure) {
                abort(failure);
                throw failure;
            }
        }

        private boolean hasCurrent() {
            // The child probe can close its owner. Do not read from the child it just closed.
            return input != null && (arraySource || stage.stopped.isFalse()) && input.hasNext() && stage.stopped.isFalse();
        }

        private boolean advanceChild() {
            closeCurrent();

            while (!done && stage.stopped.isFalse() && !isClosed()) {
                final Stream<? extends R> mapped = mapNext();

                if (mapped != null) {
                    openChild(mapped);
                    // Even for array sources, re-check stage.stopped before entering a brand-new child:
                    // a sibling failure or racing close may have set stopped while mapNext() or openChild()
                    // ran, before isClosed() flips.
                    if (stage.stopped.isFalse() && hasCurrent()) {
                        return true;
                    }
                    closeCurrent();
                }
            }

            return false;
        }

        private void openChild(final Stream<? extends R> mapped) {
            // No ownership transfer for an alias. Closing it here could close the pipeline from a worker.
            if (stage.isAlias(mapped)) {
                throw new IllegalStateException("Cannot flatMap a stream into itself");
            }

            // Close late children directly without requesting their iterator if the stage already stopped or closed.
            if (stage.stopped.isTrue() || isClosed()) {
                done = true;
                mapped.close();
                return;
            }

            final ObjIteratorEx<? extends R> iterator;
            try {
                // Open before publishing ownership. A racing close either finds this child or
                // prevents adoption and leaves this worker responsible for closing it.
                iterator = mapped.iteratorEx();
            } catch (final Throwable failure) {
                // Stop siblings before potentially blocking cleanup.
                stage.stopped.setTrue();
                try {
                    mapped.close();
                } catch (final Throwable cleanup) {
                    addSuppressedIfDistinct(failure, cleanup);
                }
                throw failure;
            }

            if (iterator == null) {
                mapped.close();
                return;
            }

            if (adoptOrClose(mapped)) {
                input = iterator;
            } else {
                done = true;
            }
        }

        @Override
        public final R next() {
            if (!ready && !hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            ready = false;
            try {
                return input.next();
            } catch (final Throwable failure) {
                abort(failure);
                throw failure;
            }
        }

        private void abort(final Throwable failure) {
            stage.stopped.setTrue();
            try {
                closeCurrent();
            } catch (final Throwable cleanup) {
                addSuppressedIfDistinct(failure, cleanup);
            }
        }

        private void closeCurrent() {
            if (input != null) {
                input = null;
                release();
            }
        }
    }

    /**
     * Returns a parallel stream produced by replacing each element of this stream with the contents
     * of a mapped sub-stream. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor, and each thread independently expands its elements. If the mapper returns
     * {@code null} for an element, it is treated as an empty stream. Each mapped sub-stream is closed
     * when it is exhausted or when the returned stream is closed.
     *
     * @param <R> the type of the elements in the returned stream
     * @param mapper a non-interfering, stateless function that maps each element to a sub-stream;
     *        may return {@code null}
     * @return a new parallel stream of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream, the result, or a view sharing either iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> flatMap(final Function<? super T, ? extends Stream<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMap(mapper);
        }

        final FlatMapStage<R> result = new FlatMapStage<>(this);
        return result.fromWorkers(maxThreadNum, ignored -> new FlatMapWorker<>(result, false) {
            @Override
            Stream<? extends R> mapNext() {
                final T value;
                synchronized (elements) {
                    try {
                        if (!hasNextSourceElement(stage.stopped)) {
                            return finish();
                        }
                        value = elements.next();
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
     * Returns a parallel stream produced by replacing each element of this stream with the contents
     * of a mapped {@link Collection}. Elements are consumed from the underlying iterator via a shared
     * synchronized cursor, and each thread independently expands its elements. If the mapper returns
     * {@code null} or an empty collection for an element, that element contributes nothing to the
     * output.
     *
     * @param <R> the type of the elements in the returned stream
     * @param mapper a non-interfering, stateless function that maps each element to a collection;
     *        may return {@code null} or an empty collection
     * @return a new parallel stream of the concatenated collection contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> flatmap(final Function<? super T, ? extends Collection<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatmap(mapper);
        }

        final MutableBoolean stopped = MutableBoolean.of(false);
        final Function<T, Collection<? extends R>> mapped = v -> batchOrNull(mapper.apply(v), stopped);
        return Stream.parallelWorkers(this, maxThreadNum, stopped, ignored -> new CollectionResults<R>(batches(mapped, stopped), stopped));
    }

    // A mapper can close the stage before returning. Avoid probing its collection in that case.
    static <C extends Collection<?>> C batchOrNull(final C batch, final MutableBoolean stopped) {
        return stopped.isFalse() && N.notEmpty(batch) ? batch : null;
    }

    static <E> E[] batchOrNull(final E[] batch) {
        return N.notEmpty(batch) ? batch : null;
    }

    // Skip null and empty batches in the same loop that advances the shared source.
    private <B> Supplier<B> batches(final Function<? super T, ? extends B> mapper, final MutableBoolean stopped) {
        return () -> {
            while (stopped.isFalse()) {
                final T value;
                synchronized (elements) {
                    try {
                        if (!hasNextSourceElement(stopped)) {
                            return null;
                        }
                        value = elements.next();
                    } catch (final Throwable e) {
                        stopped.setTrue();
                        throw e;
                    }
                }

                if (stopped.isTrue()) {
                    return null;
                }
                final B batch = mapper.apply(value);
                if (batch != null) {
                    return batch;
                }
            }

            return null;
        };
    }

    // Each supplier returns the next nonempty batch or null on exhaustion. The caller still
    // checks cancellation after user code (a collection's isEmpty or iterator, for example).
    static final class CollectionResults<R> extends ObjIteratorEx<R> {
        private final Supplier<? extends Collection<? extends R>> mapped;
        private final MutableBoolean stopped;
        private Iterator<? extends R> current;
        private boolean ready;

        CollectionResults(final Supplier<? extends Collection<? extends R>> mapped, final MutableBoolean stopped) {
            this.mapped = mapped;
            this.stopped = stopped;
        }

        @Override
        public boolean hasNext() {
            if (ready) {
                return true;
            }

            try {
                while (stopped.isFalse()) {
                    if (current != null && current.hasNext()) {
                        if (stopped.isTrue()) {
                            break;
                        }
                        ready = true;
                        return true;
                    }

                    current = null;
                    final Collection<? extends R> batch = mapped.get();
                    if (batch == null || stopped.isTrue()) {
                        break;
                    }
                    current = batch.iterator();
                }
            } catch (final Throwable e) {
                stopped.setTrue();
                current = null;
                throw e;
            }

            current = null;
            return false;
        }

        @Override
        public R next() {
            if (!ready && !hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            ready = false;
            try {
                return current.next();
            } catch (final Throwable e) {
                stopped.setTrue();
                current = null;
                throw e;
            }
        }
    }

    /**
     * Returns a parallel stream produced by replacing each element of this stream with the contents
     * of a mapped array, like {@link #flatmap(Function)} with each array viewed as a {@link java.util.List}:
     * a {@code null} or empty array contributes nothing, and the elements of a mapped array are read from
     * the array itself (it is not copied). Elements are processed concurrently via a shared synchronized
     * cursor.
     *
     * @param <R> the type of elements in the mapped arrays and the returned stream
     * @param mapper a non-interfering, stateless function that maps each element to an array
     * @return a new parallel stream of the concatenated array contents
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public <R> Stream<R> flatMapArray(final Function<? super T, R[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            // Delegate to the sequential implementation, which iterates each mapped array by index (a null array is
            // empty) instead of wrapping it in a List first.
            return super.flatMapArray(mapper);
        }

        final MutableBoolean stopped = MutableBoolean.of(false);
        final Function<T, R[]> mapped = v -> batchOrNull(mapper.apply(v));
        return Stream.parallelWorkers(this, maxThreadNum, stopped, ignored -> new ArrayResults<>(batches(mapped, stopped), stopped));
    }

    // Index each array directly. No list view or iterator is allocated per mapped array.
    static final class ArrayResults<R> extends ObjIteratorEx<R> {
        private final Supplier<? extends R[]> mapped;
        private final MutableBoolean stopped;
        private R[] current;
        private int index;

        ArrayResults(final Supplier<? extends R[]> mapped, final MutableBoolean stopped) {
            this.mapped = mapped;
            this.stopped = stopped;
        }

        @Override
        public boolean hasNext() {
            if (current == null && stopped.isFalse()) {
                try {
                    current = mapped.get();
                    index = 0;
                } catch (final Throwable e) {
                    stopped.setTrue();
                    throw e;
                }
            }

            if (stopped.isTrue()) {
                current = null;
            }
            return current != null;
        }

        @Override
        public R next() {
            if (current == null && !hasNext()) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final R value = current[index++];
            if (index == current.length) {
                current = null;
            }
            return value;
        }
    }

    private <S extends StreamBase<?, ?, ?, ?, ?, ?, ?, ?>, I extends IteratorEx<?>> S flatMapWorkers(final Function<? super T, ? extends S> mapper,
            final ParallelPrimitiveBuffer.FlatMapStage<S, I> stage) {
        return stage.fromWorkers(maxThreadNum, ignored -> new ParallelPrimitiveBuffer.FlatMapWorker<>(stage, false) {
            @Override
            S mapNext() {
                final T value;
                synchronized (elements) {
                    if (this.stage.onGoing.isFalse()) {
                        return finish();
                    }

                    try {
                        if (!hasNextSourceElement() || this.stage.onGoing.isFalse()) {
                            return finish();
                        }
                        value = elements.next();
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
     * Returns a parallel {@link CharStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code CharStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after consumption or when the result closes. A worker that receives a
     * child after cancellation closes it itself.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code CharStream}; may return {@code null}
     * @return a new parallel {@code CharStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public CharStream flatMapToChar(final Function<? super T, ? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToChar(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofChar(this));
    }

    /**
     * Returns a parallel {@link ByteStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code ByteStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after consumption or when the result closes. A worker that receives a
     * child after cancellation closes it itself.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code ByteStream}; may return {@code null}
     * @return a new parallel {@code ByteStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ByteStream flatMapToByte(final Function<? super T, ? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToByte(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofByte(this));
    }

    /**
     * Returns a parallel {@link ShortStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code ShortStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after consumption or when the result closes. A worker that receives a
     * child after cancellation closes it itself.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code ShortStream}; may return {@code null}
     * @return a new parallel {@code ShortStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public ShortStream flatMapToShort(final Function<? super T, ? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToShort(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofShort(this));
    }

    /**
     * Returns a parallel {@link IntStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code IntStream}. Elements are consumed from the underlying iterator
     * via a shared synchronized cursor, and each thread independently expands its elements. If the
     * mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after consumption or when the result closes. A worker that receives a
     * child after cancellation closes it itself.
     *
     * @param mapper a non-interfering, stateless function that maps each element to an
     *        {@code IntStream}; may return {@code null}
     * @return a new parallel {@code IntStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public IntStream flatMapToInt(final Function<? super T, ? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToInt(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofInt(this));
    }

    /**
     * Returns a parallel {@link LongStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code LongStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after consumption or when the result closes. A worker that receives a
     * child after cancellation closes it itself.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code LongStream}; may return {@code null}
     * @return a new parallel {@code LongStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public LongStream flatMapToLong(final Function<? super T, ? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToLong(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofLong(this));
    }

    /**
     * Returns a parallel {@link FloatStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code FloatStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after consumption or when the result closes. A worker that receives a
     * child after cancellation closes it itself.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code FloatStream}; may return {@code null}
     * @return a new parallel {@code FloatStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public FloatStream flatMapToFloat(final Function<? super T, ? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToFloat(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofFloat(this));
    }

    /**
     * Returns a parallel {@link DoubleStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code DoubleStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after consumption or when the result closes. A worker that receives a
     * child after cancellation closes it itself.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code DoubleStream}; may return {@code null}
     * @return a new parallel {@code DoubleStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the result or a view sharing its iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public DoubleStream flatMapToDouble(final Function<? super T, ? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToDouble(mapper);
        }

        return flatMapWorkers(mapper, ParallelPrimitiveBuffer.FlatMapStage.ofDouble(this));
    }

    /**
     * Returns a parallel stream that applies the given action to each element. This is a lazy intermediate operation.
     * When this stream is limited to a single thread ({@code maxThreadNum} is 1; the result is still a parallel stream),
     * the sequential implementation is used, without worker threads: the action runs on the consuming thread, in
     * encounter order, and only for the elements that are pulled.
     * Otherwise the action is applied when a worker takes the element from the iterator, concurrently by multiple threads.
     * The workers run ahead of the downstream consumer by up to the bounded buffer between them, so a
     * short-circuiting downstream operation (for example {@code limit(1)}) does not restrict the action to the
     * elements it consumes. No ordering guarantee is provided regarding when or by which thread the action is applied.
     *
     * @param action a non-interfering action to perform on each element
     * @return a new parallel stream with the side-effect action wired in
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     */
    @Override
    public Stream<T> onEach(final Consumer<? super T> action) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (canBeSequential(maxThreadNum)) {
            return super.onEach(action);
        }

        final Function<T, T> observe = value -> {
            action.accept(value);
            return value;
        };
        return mapElements(observe, observe, false);
    }

    /**
     * Performs the given action for each element of this stream in parallel, then invokes
     * {@code onComplete} exactly once after all threads have finished processing successfully. If
     * an action invocation fails, {@code onComplete} is not invoked. Elements are
     * consumed from the underlying iterator via a shared synchronized cursor; the action is called
     * concurrently across multiple threads with no ordering guarantee. {@code onComplete} is called
     * on the calling thread after all worker threads complete.
     *
     * @param <E> the type of exception that {@code action} may throw
     * @param <E2> the type of exception that {@code onComplete} may throw
     * @param action a non-interfering action to perform on each element
     * @param onComplete a runnable invoked once after all elements have been processed successfully
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} or {@code onComplete} is {@code null}.
     * @throws E if the action throws an exception
     * @throws E2 if the {@code onComplete} runnable throws an exception
     */
    @Override
    public <E extends Exception, E2 extends Exception> void forEach(final Throwables.Consumer<? super T, E> action, final Throwables.Runnable<E2> onComplete)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(action, cs.action);
        checkArgNotNull(onComplete, cs.onComplete);

        if (canBeSequential(maxThreadNum)) {
            super.forEach(action, onComplete);
            return;
        }

        // A custom executor can reject its first submission even with a huge requested thread count.
        // Grow the list with accepted tasks and stop submitting after the first recorded failure.
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

                        action.accept(next);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            });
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
            } else {
                addSuppressedIfDistinct(failure, e);
            }
        }

        try {
            close();
        } catch (final Throwable e) { // NOSONAR
            if (failure == null) {
                failure = e;
            } else {
                addSuppressedIfDistinct(failure, e);
            }
        }

        if (failure != null) {
            throwException(Holder.of(failure), (E) null);
        }
    }

    /**
     * Performs the given action for each element of this stream in parallel until {@code flagToBreak} is set to
     * {@code true}. Elements are consumed from the underlying iterator via a shared synchronized cursor; every
     * worker checks the flag under that lock before it takes the next element, so no element is taken from the
     * iterator once the flag is seen as {@code true}. Elements other workers have already taken are still passed
     * to the action. If the flag is already {@code true} when this method is called, no element is taken and the
     * stream is closed.
     *
     * @param <E> the type of exception that {@code action} may throw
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

        if (canBeSequential(maxThreadNum)) {
            forEachUntilSequentially(flagToBreak, action);
            return;
        }

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean onGoing = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && onGoing.isTrue() && flagToBreak.isFalse() && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (onGoing.isTrue() && flagToBreak.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (onGoing.isFalse() || flagToBreak.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    onGoing.setFalse();
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e, onGoing);
                                break;
                            }
                        }

                        action.accept(next);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e, onGoing);
                }
            });
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * For each element of this stream, applies {@code flatMapper} to produce an {@link Iterable} of
     * secondary values, then invokes {@code action} for each (element, secondary) pair. Processing is
     * done concurrently across multiple threads via a shared synchronized cursor. If {@code flatMapper}
     * returns {@code null} for an element, that element contributes no pairs.
     *
     * @param <U> the type of secondary values produced by the flat mapper
     * @param <E> the type of exception that {@code flatMapper} may throw
     * @param <E2> the type of exception that {@code action} may throw
     * @param flatMapper a non-interfering function mapping each element to an iterable of secondary
     *        values; may return {@code null}
     * @param action a non-interfering bi-consumer invoked for each (element, secondary) pair
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code flatMapper} or {@code action} is {@code null}.
     * @throws E if the flat mapper throws an exception
     * @throws E2 if the action throws an exception
     */
    @Override
    public <U, E extends Exception, E2 extends Exception> void forEach(final Throwables.Function<? super T, ? extends Iterable<? extends U>, E> flatMapper,
            final Throwables.BiConsumer<? super T, ? super U, E2> action) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(flatMapper, cs.flatMapper);
        checkArgNotNull(action, cs.action);

        if (canBeSequential(maxThreadNum)) {
            super.forEach(flatMapper, action);
            return;
        }

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        // Nested user iterables must observe peer failures too, so accepted workers can finish before source cleanup.
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                Iterable<? extends U> c = null;
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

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

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs a two-level flat-then-join iteration in parallel. For each element {@code t}, applies
     * {@code flatMapper} to get an iterable of {@code T2} values; for each {@code T2} value, applies
     * {@code flatMapper2} to get an iterable of {@code T3} values; then invokes {@code action} for
     * each {@code (t, t2, t3)} triple. Processing is concurrent via a shared synchronized cursor.
     * If either flat mapper returns {@code null} for an element, that element contributes no triples
     * at that level.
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

        if (canBeSequential(maxThreadNum)) {
            super.forEach(flatMapper, flatMapper2, action);
            return;
        }

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        // Nested user iterables must observe peer failures too, so accepted workers can finish before source cleanup.
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                Iterable<T2> c2 = null;
                Iterable<T3> c3 = null;
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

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

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs the given action for each overlapping or sliding pair of consecutive elements, in
     * parallel. The window size is 2 and the window advances by {@code increment} positions between
     * invocations. Elements are consumed from the underlying iterator via a shared synchronized
     * cursor. Missing positions are passed as {@code null}; a partial pair is emitted only when it is
     * the initial window or introduces a source element not present in the preceding window. A pair
     * that could not be filled is the last one: no worker asks the source for more after it, nor after
     * the source has reported its end in the gap skipped between two pairs ({@code increment > 2}), also
     * through an upstream stage that passes that skip on, such as {@code mapFirst}, {@code limit} or
     * {@code skip}. (An upstream stage whose own skip cannot tell where the source ended may still ask it
     * once more.)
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

        if (canBeSequential(maxThreadNum)) {
            super.forEachPair(increment, action);
            return;
        }

        forEachWindow(2, increment, (first, second, ignored) -> action.accept(first, second));
    }

    /**
     * Performs the given action for each overlapping or sliding triple of consecutive elements, in
     * parallel. The window size is 3 and the window advances by {@code increment} positions between
     * invocations. Elements are consumed from the underlying iterator via a shared synchronized
     * cursor. Missing positions are passed as {@code null}; a partial triple is emitted only when it
     * is the initial window or introduces a source element not present in the preceding window. A
     * triple that could not be filled is the last one: no worker asks the source for more after it,
     * nor after the source has reported its end in the gap skipped between two triples
     * ({@code increment > 3}), also through an upstream stage that passes that skip on, such as
     * {@code mapFirst}, {@code limit} or {@code skip}. (An upstream stage whose own skip cannot tell
     * where the source ended may still ask it once more.)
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

        if (canBeSequential(maxThreadNum)) {
            super.forEachTriple(increment, action);
            return;
        }

        forEachWindow(3, increment, action);
    }

    private <E extends Exception> void forEachWindow(final int width, final int increment,
            final Throwables.TriConsumer<? super T, ? super T, ? super T, E> action) throws E {
        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final SlidingWindows windows = new SlidingWindows(width, increment, false, eHolder);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && windows.stopped.isFalse() && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                final Window<T> row = new Window<>();
                try {
                    while (windows.read(row)) {
                        action.accept(row.first, row.second, row.third);
                        row.clear();
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            });
        }

        StreamBase.<E> completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Accumulates the elements of this stream into a map in parallel. Each element is mapped to a
     * key/value pair using the provided functions. Elements are consumed from the underlying iterator
     * via a shared synchronized cursor; each thread builds its own partial map, which are then merged
     * using {@code mergeFunction} to resolve key collisions.
     *
     * <p>Because each thread takes an interleaved subset of the elements, {@code mergeFunction} does not
     * see the values of a key in encounter order; an order-sensitive merge function (for example one
     * that keeps the first value) can give a result that differs from a sequential run and from run to run.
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
     * @throws NullPointerException if {@code mapFactory} returns {@code null}, if {@code keyMapper} returns
     *         {@code null} and the map does not permit {@code null} keys, or if {@code valueMapper} returns
     *         {@code null} and the map does not permit {@code null} values.
     * @throws E if the key mapper throws an exception
     * @throws E2 if the value mapper throws an exception
     */
    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.Function<? super T, ? extends K, E> keyMapper,
            final Throwables.Function<? super T, ? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);
        checkArgNotNull(mapFactory, cs.mapFactory);

        if (canBeSequential(maxThreadNum)) {
            return super.toMap(keyMapper, valueMapper, mergeFunction, mapFactory);
        }

        final List<ContinuableFuture<M>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                final M map = N.requireNonNull(mapFactory.get(), "mapFactory returned null");
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

                        Collectors.merge(map, keyMapper.apply(next), valueMapper.apply(next), mergeFunction);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }

                return map;
            });
        }

        return completeAndFinishResults(futureList, eHolder, partialMaps -> StreamBase.<K, V, M> finishMappedResults(partialMaps, mergeFunction, mapFactory),
                this, asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Groups the elements of this stream in parallel using the given key and value mappers and a
     * downstream {@link Collector}. Each thread builds its own partial grouping map; the partial maps
     * are then merged by combining per-key downstream containers using the downstream collector's
     * combiner. The downstream finisher is applied to each grouped container at the end (it is skipped for an
     * IDENTITY_FINISH collector).
     *
     * <p>Because each thread takes an interleaved subset of the elements, the downstream collector does
     * not receive the values of a key in encounter order: an order-sensitive downstream (for example
     * {@code toList()}) yields an unspecified permutation.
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
     * @param downstream a collector describing how the per-key values are accumulated and finished
     * @param mapFactory a supplier of a fresh map, either empty or containing only keys mapped to {@code null}.
     *        Each unseen key retains its {@code null} placeholder, which is passed to any non-identity finisher.
     * @return a map from keys to finished downstream results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code downstream}, or
     *         {@code mapFactory} is {@code null},
     *         or if {@code mapFactory} returns a map with a non-null value.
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

        if (canBeSequential(maxThreadNum)) {
            return super.groupTo(keyMapper, valueMapper, downstream, mapFactory);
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

        final List<ContinuableFuture<Map<K, Object>>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                @SuppressWarnings("rawtypes")
                final Map<K, Object> map = (Map) Collectors.checkStreamGroupMap(mapFactory.get());
                K key = null;
                Object valueContainer = null;
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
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

                        downstreamAccumulator.accept(valueContainer, valueMapper.apply(next));
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }

                return map;
            });
        }

        return completeAndFinishResults(futureList, eHolder,
                partialMaps -> StreamBase.<K, D, M> finishGroupedMaps(partialMaps, downstreamCombiner, isIdentityFinish, downstreamFinisher, mapFactory), this,
                asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Groups the elements of this stream in parallel using a flat key extractor and a downstream
     * {@link Collector}. For each element, {@code flatKeyExtractor} may return multiple keys; the
     * element is accumulated into the group for each key. A {@code null} or empty key collection is
     * treated as containing no keys. Each thread builds its own partial grouping
     * map, and the partial maps are merged by combining per-key downstream containers. The downstream
     * finisher is applied at the end (it is skipped for an IDENTITY_FINISH collector).
     *
     * <p>Because each thread takes an interleaved subset of the elements, the downstream collector does
     * not receive the values of a key in encounter order: an order-sensitive downstream (for example
     * {@code toList()}) yields an unspecified permutation.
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
     * @param downstream a collector describing how the per-key values are accumulated and finished
     * @param mapFactory a supplier of a fresh map, either empty or containing only keys mapped to {@code null}.
     *        Each unseen key retains its {@code null} placeholder, which is passed to any non-identity finisher.
     * @return a map from keys to finished downstream results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code flatKeyExtractor}, {@code valueMapper}, {@code downstream}, or
     *         {@code mapFactory} is {@code null},
     *         or if {@code mapFactory} returns a map with a non-null value.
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

        if (canBeSequential(maxThreadNum)) {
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

        final List<ContinuableFuture<Map<K, Object>>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        // Nested user iterables must observe peer failures too, so accepted workers can finish before source cleanup.
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                @SuppressWarnings("rawtypes")
                final Map<K, Object> map = (Map) Collectors.checkStreamGroupMap(mapFactory.get());
                Iterator<? extends K> keyIter = null;
                K key = null;
                Object valueContainer = null;
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

                        final Collection<? extends K> kc = flatKeyExtractor.apply(next);

                        if (N.notEmpty(kc)) {
                            keyIter = kc.iterator();

                            while (eHolder.value() == null && keyIter.hasNext()) {
                                // deep review 2026-11-30 (round 13, F6): a null key is an ordinary key, as in groupTo (round 12, D1).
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

        return completeAndFinishResults(futureList, eHolder,
                partialMaps -> StreamBase.<K, D, M> finishGroupedMaps(partialMaps, downstreamCombiner, isIdentityFinish, downstreamFinisher, mapFactory), this,
                asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Accumulates the elements of this stream into a {@link Multimap} in parallel. Each element is
     * mapped to a key/value pair using the provided functions. Elements are consumed from the
     * underlying iterator via a shared synchronized cursor; each thread builds its own partial
     * multimap, which are then merged by putting all values from each partial result into the final
     * map.
     *
     * <p>Because each thread takes an interleaved subset of the elements, the values of a key are not
     * added in encounter order: an ordered value collection (for example a {@code List}) holds an
     * unspecified permutation.
     *
     * @param <K> the type of multimap keys
     * @param <V> the type of multimap values
     * @param <C> the type of the collection used to hold values for each key
     * @param <M> the type of the resulting multimap
     * @param <E> the type of exception that {@code keyMapper} may throw
     * @param <E2> the type of exception that {@code valueMapper} may throw
     * @param keyMapper a function to produce multimap keys from elements
     * @param valueMapper a function to produce multimap values from elements
     * @param mapFactory a supplier of a new, empty, mutable multimap on each call.
     *         Parallel workers may call this supplier concurrently.
     * @return a multimap containing all accumulated key/value pairs
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if an argument is {@code null} or {@code mapFactory} returns a multimap that already contains keys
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

        if (canBeSequential(maxThreadNum)) {
            return super.toMultimap(keyMapper, valueMapper, mapFactory);
        }

        final List<ContinuableFuture<M>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                final M map = InternalUtil.checkMultimapDestination(mapFactory.get());
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

                        map.put(keyMapper.apply(next), valueMapper.apply(next));
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }

                return map;
            });
        }

        return completeAndFinishResults(futureList, eHolder, partialMaps -> {
            M res = null;

            for (int i = 0; i < partialMaps.size(); i++) {
                final M partialMap = partialMaps.set(i, null);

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
     * Performs a parallel reduction on the elements of this stream using the given associative
     * accumulator. Each thread independently reduces its share of elements into a partial result;
     * the partial results are then combined using the same accumulator. Because the accumulator
     * serves as both the per-thread reduction function and the cross-thread combiner, it must be
     * associative. Threads take elements one at a time from a shared cursor, so each share is an
     * interleaved subset of the elements; the accumulator must therefore also be commutative,
     * otherwise the result can differ from a sequential reduction and from run to run.
     *
     * @param accumulator an associative and commutative, non-interfering, stateless function for combining two
     *        values; used both within a thread and to merge partial results across threads
     * @return an {@link Optional} describing the result, or an empty Optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}.
     * @throws NullPointerException if the result of the reduction is {@code null}
     */
    @Override
    public Optional<T> reduce(final BinaryOperator<T> accumulator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (canBeSequential(maxThreadNum) || hasSplitParts(elements)) {
            return super.reduce(accumulator);
        }

        final List<ContinuableFuture<T>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T result = (T) NONE;
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextAfterLookahead()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

                        result = result == NONE ? next : accumulator.apply(result, next);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }

                return result;
            });
        }

        return completeAndFinishResults(futureList, eHolder, partialResults -> {
            T result = (T) NONE;

            for (int i = 0; i < partialResults.size(); i++) {
                final T partialResult = partialResults.set(i, null);

                if (partialResult != NONE) {
                    result = result == NONE ? partialResult : accumulator.apply(result, partialResult);
                }
            }

            return result == NONE ? Optional.empty() : Optional.of(result);
        }, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs a parallel reduction on the elements of this stream using an identity value,
     * an accumulator function, and a combiner. Each thread starts with {@code identity} and
     * accumulates its share of elements; the per-thread results are then combined pairwise using
     * {@code combiner} to produce the final result. Threads take elements one at a time from a shared
     * cursor, so each share is an interleaved subset of the elements; the result must therefore not
     * depend on the order in which elements are accumulated, otherwise it can differ from a
     * sequential reduction and from run to run.
     *
     * <p>A worker that receives no element contributes no partial result: {@code identity} is folded in once per
     * worker that accumulated at least one element (and returned as is for an empty stream). With an identity that
     * is not neutral for the combiner the result therefore depends on how many workers received elements, which
     * depends on thread scheduling (the workers share the iterator whatever {@link SplitStrategy} is configured).
     *
     * @param <U> the type of the result
     * @param identity the identity value for the combiner; also used as the initial value for each
     *        per-thread accumulation
     * @param accumulator a non-interfering, stateless function to fold elements into a partial result
     * @param combiner a non-interfering, stateless, associative function to combine two partial
     *        results produced by different threads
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

        if (canBeSequential(maxThreadNum)) {
            return super.reduce(identity, accumulator, combiner);
        }

        final List<ContinuableFuture<U>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                U result = identity;
                boolean hasElement = false;
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

                        result = accumulator.apply(result, next);
                        hasElement = true;
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }

                // Like ParallelArrayStream: a worker that received no element contributes nothing to the combination.
                return hasElement ? result : (U) NONE;
            });
        }

        return completeAndFinishResults(futureList, eHolder, partialResults -> {
            U result = (U) NONE;

            for (int i = 0; i < partialResults.size(); i++) {
                final U partialResult = partialResults.set(i, null);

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
     * own result container using {@code supplier}, accumulates its share of elements using
     * {@code accumulator}, and then all per-thread containers are merged into a single container
     * using {@code combiner}.
     *
     * <p>Threads take elements one at a time from a shared cursor, so each container receives an
     * interleaved subset of the elements; an order-sensitive result (for example a {@code List}) may
     * not follow the encounter order.
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new mutable result container for each thread
     * @param accumulator a non-interfering, stateless function to fold an element into a container
     * @param combiner a function that merges two containers; the second container's contents are
     *        folded into the first
     * @return the final merged result container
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

        if (canBeSequential(maxThreadNum)) {
            return super.collect(supplier, accumulator, combiner);
        }

        final List<ContinuableFuture<R>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                R container = null;
                T next = null;

                try {
                    // Inside the try: a null container is recorded like any other worker failure, so it stops the
                    // other workers and is rethrown as the NullPointerException itself.
                    container = N.requireNonNull(supplier.get(), "supplier returned null");

                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

                        accumulator.accept(container, next);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }

                return container;
            });
        }

        return completeAndCollectResult(futureList, eHolder, supplier, combiner, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Performs a mutable parallel reduction on the elements of this stream using a {@link Collector}.
     * If the collector has both the {@link java.util.stream.Collector.Characteristics#CONCURRENT CONCURRENT}
     * and {@link java.util.stream.Collector.Characteristics#UNORDERED UNORDERED} characteristics,
     * a single shared container is created and all threads accumulate into it
     * directly. Otherwise, each thread accumulates into its own container and the per-thread
     * containers are combined using the collector's combiner. Either way, threads take elements one
     * at a time from a shared cursor, so an order-sensitive result (for example a {@code List}) may
     * not follow the encounter order.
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

        if (canBeSequential(maxThreadNum)) {
            // deep review 2026-11-27 G16: super.collect, as every other operation here and ParallelArrayStream.collect do; going
            // through sequential() built and cached a view stream only to run the same sequential collect (same result).
            return super.collect(collector);
        }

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

        final List<ContinuableFuture<Object>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                final Object container = isConcurrentCollector ? singleContainer : supplier.get();
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

                        accumulator.accept(container, next);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }

                return container;
            });
        }

        return completeAndFinishResults(futureList, eHolder, partialResults -> {
            Object container = isConcurrentCollector ? singleContainer : NONE;

            if (!isConcurrentCollector) {
                for (int i = 0; i < partialResults.size(); i++) {
                    final Object partialResult = partialResults.set(i, null);

                    container = container == NONE ? partialResult : combiner.apply(container, partialResult);
                }
            }

            final Object finalContainer = container == NONE ? supplier.get() : container;

            return isIdentityFinish ? (R) finalContainer : finisher.apply(finalContainer);
        }, this, asyncExecutor, asyncExecutorToUse);
    }

    /**
     * Returns the minimum element of this stream according to the given comparator. If the stream
     * is already sorted with a compatible comparator, the first element is returned immediately
     * without a full parallel scan. A boxed range or repetition under natural or reverse order can
     * also select the minimum directly. Otherwise a parallel reduction may return any tied minimum.
     *
     * @param comparator a comparator to compare elements
     * @return an {@link Optional} describing the minimum element, or an empty Optional if the stream
     *         is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> min(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        return extreme(comparator, false);
    }

    /**
     * Returns the maximum according to the given comparator. A boxed range or repetition under
     * natural or reverse order can select the maximum directly. Otherwise a parallel reduction
     * may return any tied maximum.
     *
     * @param comparator a comparator to compare elements
     * @return an {@link Optional} describing the maximum element, or an empty Optional if the stream
     *         is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     * @throws NullPointerException if the selected element is {@code null}
     */
    @Override
    public Optional<T> max(Comparator<? super T> comparator) throws IllegalStateException, IllegalArgumentException, NullPointerException {
        return extreme(comparator, true);
    }

    private Optional<T> extreme(final Comparator<? super T> comparator, final boolean maximum) {
        if (canBeSequential(maxThreadNum) || hasSplitParts(elements)) {
            return maximum ? super.max(comparator) : super.min(comparator);
        }
        assertNotClosed();
        checkArgNotNull(comparator, cs.comparator);

        boolean reducing = false;
        try {
            if (!probeSource()) {
                return Optional.empty();
            }
            if ((!maximum && isSorted() && isSameComparator(comparator, comparator())) || selectDirectRank(1, comparator, maximum)) {
                return Optional.of(elements.next());
            }
            reducing = true;
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            if (!reducing) {
                close();
            }
        }

        return reduceExtremum(comparator, maximum);
    }

    /**
     * Returns {@code true} if any element of this stream matches the given predicate. Elements are
     * tested concurrently across multiple threads via a shared synchronized cursor. Once any thread
     * finds a matching element, all threads stop via short-circuit evaluation.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if at least one element matches the predicate; {@code false} if no
     *         element matches or the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean anyMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        // Keep separate matcher loops so the JVM can inline each predicate independently.
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.anyMatch(predicate);
        }

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(false);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && result.isFalse() && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (result.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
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
            });
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return result.value();
    }

    /**
     * Returns {@code true} if all elements of this stream match the given predicate, or if the
     * stream is empty. Elements are tested concurrently across multiple threads via a shared
     * synchronized cursor. Once any thread encounters an element that does not match, all threads
     * stop via short-circuit evaluation.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if every element matches the predicate or the stream is empty;
     *         {@code false} if any element fails the predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean allMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.allMatch(predicate);
        }

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && result.isTrue() && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (result.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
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
            });
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return result.value();
    }

    /**
     * Returns {@code true} if no elements of this stream match the given predicate, or if the
     * stream is empty. Elements are tested concurrently across multiple threads via a shared
     * synchronized cursor. Once any thread encounters a matching element, all threads stop via
     * short-circuit evaluation.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to apply to elements
     * @return {@code true} if no element matches the predicate or the stream is empty;
     *         {@code false} if any element matches the predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @throws E if the predicate throws an exception
     */
    @Override
    public <E extends Exception> boolean noneMatch(final Throwables.Predicate<? super T, E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.noneMatch(predicate);
        }

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && result.isTrue() && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (result.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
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
            });
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return result.value();
    }

    /**
     * Returns {@code true} if the number of elements matching the predicate falls within the
     * inclusive range {@code [atLeast, atMost]}. Elements are tested concurrently across multiple
     * threads via a shared synchronized cursor. Once the match count exceeds {@code atMost}, all
     * threads stop via short-circuit evaluation.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param atLeast the minimum number of matches required (inclusive, non-negative)
     * @param atMost the maximum number of matches allowed (inclusive, non-negative, &gt;= atLeast)
     * @param predicate a non-interfering, stateless predicate to test each element
     * @return {@code true} if the match count is &gt;= {@code atLeast} and &lt;= {@code atMost}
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

        if (canBeSequential(maxThreadNum)) {
            return super.hasMatchCountBetween(atLeast, atMost, predicate);
        }

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicLong cnt = new AtomicLong(0);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && cnt.get() <= atMost && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (cnt.get() <= atMost && eHolder.value() == null) {
                        synchronized (elements) {
                            if (cnt.get() > atMost || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

                        if (predicate.test(next) && (cnt.incrementAndGet() > atMost)) {
                            break;
                        }
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e);
                }
            });
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);

        return cnt.get() >= atLeast && cnt.get() <= atMost;
    }

    /**
     * Returns the element encountered first (by iterator position) among those that match the
     * predicate, found via parallel search. Each element is tagged with a monotonically increasing
     * index as it is consumed from the shared synchronized cursor. When a thread finds a match, it
     * records the (index, element) pair; once a match is recorded, the other threads stop pulling
     * new elements, but elements already in flight are still tested and replace the recorded
     * result if they carry a smaller index. The result is the matching element with the smallest
     * index seen across all threads.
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

        if (canBeSequential(maxThreadNum)) {
            return super.findFirst(predicate);
        }

        final List<ContinuableFuture<Void>> futures = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> failure = new Holder<>();
        final MutableBoolean scanning = MutableBoolean.of(true);
        final OrderedMatch<T> result = new OrderedMatch<>(true);
        AsyncExecutor executor = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && scanning.isTrue() && failure.value() == null; i++) {
            executor = execute(executor, maxThreadNum, i, futures, failure, () -> {
                try {
                    while (scanning.isTrue() && failure.value() == null) {
                        final T element;
                        final long position;
                        synchronized (elements) {
                            if (scanning.isFalse() || failure.value() != null) {
                                break;
                            }
                            try {
                                if (!hasNextSourceElement()) {
                                    scanning.setFalse();
                                    break;
                                }
                                element = elements.next();
                                position = result.nextPosition++;
                            } catch (final Throwable e) {
                                setError(failure, e, scanning);
                                break;
                            }
                        }

                        if (predicate.test(element)) {
                            // Stop new reads, but allow an earlier in-flight result to replace this one.
                            scanning.setFalse();
                            result.offer(position, element);
                            break;
                        }
                    }
                } catch (final Throwable e) {
                    setError(failure, e, scanning);
                }
            });
        }

        return completeAndFinishResult(futures, failure, result::result, this, asyncExecutor, executor, (E) null);
    }

    /**
     * Returns any element that matches the predicate, found via parallel search with no ordering
     * guarantee. Elements are tested concurrently across multiple threads via a shared synchronized
     * cursor. The first thread to find a matching element records it and all threads stop via
     * short-circuit evaluation. The result may be any matching element — not necessarily the one
     * with the smallest position in the stream.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element
     * @return an {@link Optional} describing some matching element, or an empty Optional if no
     *         element matches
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

        if (canBeSequential(maxThreadNum)) {
            return super.findAny(predicate);
        }

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final Holder<T> resultHolder = Holder.of((T) NONE);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !sourceExhausted && resultHolder.value() == NONE && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (resultHolder.value() == NONE && eHolder.value() == null) {
                        synchronized (elements) {
                            if (resultHolder.value() != NONE || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (hasNextSourceElement()) {
                                    next = elements.next();
                                } else {
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e);
                                break;
                            }
                        }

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

        // Construct the Optional before cleanup: its null-result failure must take precedence over close failures.
        return completeAndFinishResult(futureList, eHolder, () -> resultHolder.value() == NONE ? Optional.empty() : Optional.of(resultHolder.value()), this,
                asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Returns the element encountered last (by iterator position) among those that match the
     * predicate, found via parallel scan. Each element is tagged with a monotonically increasing
     * index as it is consumed from the shared synchronized cursor; all elements are examined because
     * short-circuit evaluation is not possible without knowing what comes later. The result is the
     * matching element with the largest index seen across all threads.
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

        if (canBeSequential(maxThreadNum)) {
            return super.findLast(predicate);
        }

        final List<ContinuableFuture<Void>> futures = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> failure = new Holder<>();
        final MutableBoolean scanning = MutableBoolean.of(true);
        final OrderedMatch<T> result = new OrderedMatch<>(false);
        AsyncExecutor executor = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && scanning.isTrue() && failure.value() == null; i++) {
            executor = execute(executor, maxThreadNum, i, futures, failure, () -> {
                boolean found = false;
                long lastPosition = 0;
                T lastValue = null;
                try {
                    while (scanning.isTrue() && failure.value() == null) {
                        final T element;
                        final long position;
                        synchronized (elements) {
                            if (scanning.isFalse() || failure.value() != null) {
                                break;
                            }
                            try {
                                if (!hasNextSourceElement()) {
                                    scanning.setFalse();
                                    break;
                                }
                                element = elements.next();
                                position = result.nextPosition++;
                            } catch (final Throwable e) {
                                setError(failure, e, scanning);
                                break;
                            }
                        }

                        if (predicate.test(element)) {
                            found = true;
                            lastPosition = position;
                            lastValue = element;
                        }
                    }

                    // Each worker publishes only its last match, regardless of how many it found.
                    if (found && failure.value() == null) {
                        result.offer(lastPosition, lastValue);
                    }
                } catch (final Throwable e) {
                    setError(failure, e, scanning);
                }
            });
        }

        return completeAndFinishResult(futures, failure, result::result, this, asyncExecutor, executor, (E) null);
    }

    /**
     * Returns a parallel stream consisting of the elements of this stream whose mapped key is
     * contained in collection {@code c}, considering multiplicity. Each key occurrence is matched
     * and consumed from the collection at most once. The mapper is applied in parallel; access to
     * the shared {@link com.landawn.abacus.util.Multiset} tracking remaining candidates is synchronized. When multiple source
     * elements map to the same key, which occurrences are retained is nondeterministic because workers
     * compete for the available key occurrences.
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

        if (canBeSequential(maxThreadNum)) {
            return super.intersection(mapper, c);
        }

        final Predicate<T> keep = parallelOccurrenceFilter(mapper, c, true);
        // An empty collection still drains the source and observes its callbacks and failures.
        return keep == null ? super.filter(value -> false) : filter(keep);
    }

    /**
     * Returns a parallel stream consisting of the elements of this stream whose mapped key is
     * <em>not</em> contained in collection {@code c}, considering multiplicity. Each key occurrence
     * is matched and consumed from the collection at most once so that only the "extra" occurrences
     * remain in the output. The mapper is applied in parallel; access to the shared {@link com.landawn.abacus.util.Multiset}
     * is synchronized. When multiple source elements map to the same key, which occurrences are
     * excluded is nondeterministic because workers compete for the available exclusions.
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

        if (canBeSequential(maxThreadNum)) {
            return super.difference(mapper, c);
        }

        final Predicate<T> keep = parallelOccurrenceFilter(mapper, c, false);
        return keep == null ? newStream(elements, isSorted(), comparator()) : filter(keep);
    }

    /**
     * Returns a new parallel stream that consists of the elements of this stream followed by the
     * elements of the given stream. The resulting stream preserves the parallel configuration
     * ({@code maxThreadNum}, {@code splitStrategy}, {@code asyncExecutor}, {@code cancelUncompletedThreads})
     * of this stream. This defines the logical concatenation order; downstream parallel operations
     * may emit elements in a different order.
     *
     * @param stream the stream to append after this stream (may be {@code null}, treated as empty)
     * @return a new parallel stream representing this stream followed by the provided stream
     * @throws IllegalStateException if this stream is already closed (or lazily upon traversal if {@code stream} is already closed)
     */
    @Override
    public Stream<T> append(final Stream<T> stream) throws IllegalStateException {
        assertNotClosed();

        return new ParallelIteratorStream<>(Stream.concat(this, stream), false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                null);
    }

    /**
     * Returns a new parallel stream that consists of the elements of the given stream followed by
     * the elements of this stream. The resulting stream preserves the parallel configuration
     * ({@code maxThreadNum}, {@code splitStrategy}, {@code asyncExecutor}, {@code cancelUncompletedThreads})
     * of this stream. This defines the logical concatenation order; downstream parallel operations
     * may emit elements in a different order.
     *
     * @param stream the stream to prepend before this stream (may be {@code null}, treated as empty)
     * @return a new parallel stream representing the provided stream followed by this stream
     * @throws IllegalStateException if this stream is already closed (or lazily upon traversal if {@code stream} is already closed)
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

        return new ParallelIteratorStream<>(Stream.merge(iteratorForPipeline(), iterB, nextSelector), false, null, maxThreadNum, splitStrategy, asyncExecutor,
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

    // An unpadded zip cannot form more tuples than an array or collection partner has elements. Keep the
    // configured parallelism on the result, since subsequent operations may expand each tuple.
    private int zipThreadNum(final int knownSize) {
        return Math.max(1, Math.min(maxThreadNum, knownSize));
    }

    private int zipThreadNum(final Stream<?> partner) {
        return partner instanceof ArrayStream<?> array ? zipThreadNum(array.toIndex - array.fromIndex) : maxThreadNum;
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element pairs from this stream and collection {@code b}. The zip terminates
     * when the shorter of the two sequences is exhausted. Pairs are taken in encounter order. Workers may publish the results in any order.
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
        final int threadNum;

        try {
            iterB = N.iterate(b);
            threadNum = zipThreadNum(N.size(b));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return new ParallelIteratorStream<>(Stream.parallelZip(iteratorForPipeline(), iterB, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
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

        try {
            iterB = N.iterate(b);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return new ParallelIteratorStream<>(Stream.parallelZip(iteratorForPipeline(), iterB, valueForNoneA, valueForNoneB, zipFunction, maxThreadNum,
                cancelUncompletedThreads, asyncExecutor), false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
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
        final int threadNum;

        try {
            iterB = N.iterate(b);
            iterC = N.iterate(c);
            threadNum = zipThreadNum(Math.min(N.size(b), N.size(c)));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return new ParallelIteratorStream<>(
                Stream.parallelZip(iteratorForPipeline(), iterB, iterC, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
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

        try {
            iterB = N.iterate(b);
            iterC = N.iterate(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        return new ParallelIteratorStream<>(
                Stream.parallelZip(iteratorForPipeline(), iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction, maxThreadNum,
                        cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, closeHandlersForNewStream());
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element pairs from this stream and stream {@code b}. The zip terminates when
     * the shorter of the two streams is exhausted. Pairs are taken in encounter order. Workers may publish the results in any order.
     *
     * @param <T2> the element type of stream {@code b}
     * @param <R> the type of the zipped results
     * @param b the stream to zip with this stream; closed along with this stream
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

        final int threadNum = zipThreadNum(b);

        return new ParallelIteratorStream<>(Stream.parallelZip(this, b, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, null);
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element pairs from this stream and stream {@code b}. If one stream is shorter,
     * the substitution values {@code valueForNoneA} or {@code valueForNoneB} are used to pad it so
     * that all elements from both streams are included.
     *
     * @param <T2> the element type of stream {@code b}
     * @param <R> the type of the zipped results
     * @param b the stream to zip with this stream; closed along with this stream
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

        return new ParallelIteratorStream<>(
                Stream.parallelZip(this, b, valueForNoneA, valueForNoneB, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor), false, null,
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
     * @param b the second stream to zip with this stream; closed along with this stream
     * @param c the third stream to zip with this stream; closed along with this stream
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

        final int threadNum = Math.min(zipThreadNum(b), zipThreadNum(c));

        return new ParallelIteratorStream<>(Stream.parallelZip(this, b, c, zipFunction, threadNum, cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, null);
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
     * @param b the second stream to zip with this stream; closed along with this stream
     * @param c the third stream to zip with this stream; closed along with this stream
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

        return new ParallelIteratorStream<>(
                Stream.parallelZip(this, b, c, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, null);
    }

    /**
     * Always returns {@code true}, as this is a parallel stream implementation.
     *
     * @return {@code true}
     */
    @Override
    public boolean isParallel() {
        return true;
    }

    /**
     * Returns a sequential {@link IteratorStream} view backed by the same underlying iterator and
     * close handlers as this stream. Before either view is terminated, subsequent calls return the
     * same lazily created instance.
     *
     * <p>Closing or terminating this parallel stream also closes the returned view, running the close handlers
     * registered on the view itself; using the view afterwards throws {@code IllegalStateException}.
     *
     * @return a sequential stream over the same elements
     * @throws IllegalStateException if the stream is already closed
     */
    @Override
    public Stream<T> sequential() throws IllegalStateException {
        assertNotClosed();

        IteratorStream<T> tmp = sequential;

        if (tmp == null) {
            synchronized (closeRegistrationLock()) {
                assertNotClosed();
                tmp = sequential;
                if (tmp == null) {
                    tmp = new IteratorStream<>(elements, isSorted(), comparator(), closeHandlersForNewStream());
                    sequential = tmp;
                }
            }
        }

        return tmp;
    }

    @Override
    protected BaseStream<?, ?, ?, ?, ?, ?, ?, ?> detachSequentialForClose() {
        final IteratorStream<T> seq = sequential;
        sequential = null;
        return seq;
    }

    @Override
    AbstractStream<T> cachedSequentialView() {
        return sequential;
    }

    @Override
    protected int maxThreadNum() {
        return maxThreadNum;
    }

    @Override
    protected BaseStream.SplitStrategy splitStrategy() {
        return splitStrategy;
    }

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
