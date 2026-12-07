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
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.N;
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
 * consume the underlying iterator. The stream instance itself is not intended to be driven
 * concurrently by multiple callers or reused for independent operations.
 *
 * <p><b>Encounter Order:</b> Unless an operation explicitly states otherwise, parallel intermediate
 * operations may emit elements in a different order from the source iterator.
 *
 * <p><b>Failure Handling:</b> Terminal operations wait for every submitted worker before closing
 * the stream or a temporary executor. Partial results are finished before cleanup; the primary
 * failure is rethrown and additional failures are suppressed.
 *
 * @param <T> the type of elements in the stream
 * @see IteratorStream
 * @see Stream#parallel()
 */
@SuppressFBWarnings("NM_WRONG_PACKAGE")
final class ParallelIteratorStream<T> extends IteratorStream<T> {
    // deep review 2026-11-30 G17: a worker skipping the gap between two windows (slidingMap, forEachPair, forEachTriple
    // with an increment larger than the window) tests its stop flag once per this many skipped elements, so it reads at
    // most this many further source elements once the stream is closed or a sibling worker has failed.
    private static final int SKIP_CHUNK_SIZE = 1024;

    private final int maxThreadNum;
    private final SplitStrategy splitStrategy;
    private final AsyncExecutor asyncExecutor;
    private final boolean cancelUncompletedThreads;
    private volatile IteratorStream<T> sequential;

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

        final List<Iterator<T>> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source with no matching element they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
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
                                    if (stopped.isFalse() && elements.hasNext()) {
                                        candidate = elements.next();
                                    } else {
                                        break;
                                    }
                                }

                                if (predicate.test(candidate)) {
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

        // stopped::setTrue runs first on close, so the workers stop before the upstream handlers run.
        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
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

        final List<Iterator<T>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean hasMore = MutableBoolean.of(true);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private T next = null;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext && hasMore.isTrue() && stopped.isFalse()) {
                        final T candidate;

                        synchronized (elements) {
                            if (hasMore.isFalse() || stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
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
                            if (predicate.test(candidate)) {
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

        final Runnable stopWorkers = () -> {
            stopped.setTrue();
            hasMore.setFalse();
        };

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopWorkers, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel stream after dropping the leading elements that match the predicate.
     * Elements are pulled from the underlying iterator and tested under the same lock until the
     * first non-matching element is found. That element and all remaining elements are retained.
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

        final List<Iterator<T>> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as ParallelIterator*Stream.dropWhile): the leading prefix is dropped one element at a time under
        // dropLock, and the source's monitor is held only while an element is taken - never while the user predicate runs.
        final Object dropLock = new Object();
        final AtomicBoolean dropped = new AtomicBoolean(false);
        // Set when the predicate throws on a prefix element: no sibling worker may then take the next element, find it
        // non-matching and emit it (a short-circuiting terminal such as first() would return normally and swallow the failure).
        final AtomicBoolean failed = new AtomicBoolean(false);
        // Set on close: stops the worker that holds the lock in the drop loop and keeps the sibling workers from pulling
        // (on an infinite source whose elements all match the predicate the drop loop would otherwise never return).
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private T next = null;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext && stopped.isFalse()) {
                        if (!dropped.get()) {
                            synchronized (dropLock) {
                                // The catch covers the source's hasNext()/next() as well as the predicate.
                                try {
                                    while (!dropped.get()) {
                                        final T candidate;

                                        synchronized (elements) {
                                            // stopped: the stream was closed while this worker was still dropping.
                                            if (failed.get() || stopped.isTrue() || !elements.hasNext()) {
                                                return false;
                                            }

                                            candidate = elements.next();
                                        }

                                        if (!predicate.test(candidate)) {
                                            next = candidate;
                                            hasNext = true;
                                            dropped.set(true);
                                            return true;
                                        }
                                    }
                                } catch (final Throwable e) { // NOSONAR: precise rethrow
                                    failed.set(true);
                                    throw e;
                                }
                            }
                        }

                        // Once the boundary element has been found ('dropped' is set), all threads switch to pass-through mode
                        // and consume the remaining elements via the shared cursor.
                        synchronized (elements) {
                            // A failing source hasNext()/next() also sets 'failed', still under the lock, so no sibling worker
                            // pulls (and emits) a later element after the failure.
                            try {
                                if (!failed.get() && stopped.isFalse() && elements.hasNext()) {
                                    next = elements.next();
                                    hasNext = true;
                                }
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                failed.set(true);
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

        // stopped::setTrue runs first on close, so the workers stop before the upstream handlers run.
        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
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

        final List<Iterator<R>> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as the primitive ParallelIterator*Stream): stops the sibling workers after a source or
        // callback failure, and on close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private Object next = NONE;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public R next() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T element = (T) next;
                    next = NONE;

                    try {
                        return mapper.apply(element);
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

        final int windowSize = 2;

        final List<Iterator<R>> iters = new ArrayList<>(maxThreadNum);

        final MutableBoolean isFirst = MutableBoolean.of(true);
        final Holder<T> prev = new Holder<>();
        // Set on close, on any worker failure and (round 13, F5) when the source has reported its end.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                @SuppressWarnings("unchecked")
                private final T NONE = (T) StreamBase.NONE; //NOSONAR

                private T first = NONE;
                private T second = NONE;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            final T f;
                            final T s;

                            try {
                                if (!elements.hasNext()) {
                                    // deep review 2026-11-30 (round 13, F5): the end is latched (as the exhausted flag of
                                    // Seq.slidingMap): no worker asks the source again after it has reported its end.
                                    stopped.setTrue();
                                    return false;
                                }

                                if (isFirst.isTrue()) {
                                    f = elements.next();
                                    s = elements.hasNext() ? elements.next() : NONE;
                                } else if (increment == 1) {
                                    f = prev.value();
                                    s = elements.next();
                                } else {
                                    int skipNum = increment - windowSize;

                                    // deep review 2026-11-30 G17: the gap can be as long as increment allows. Without the
                                    // stopped check the worker kept reading the source, under the lock, for the rest of the
                                    // gap after the stream was closed or a sibling worker had failed. Tested once per chunk:
                                    // a volatile read per skipped element made a long gap over a cheap source 4 times slower.
                                    while (skipNum > 0) {
                                        if (stopped.isTrue()) {
                                            return false;
                                        }

                                        final int chunk = Math.min(skipNum, SKIP_CHUNK_SIZE);
                                        skipNum -= chunk;

                                        for (int k = 0; k < chunk; k++) {
                                            elements.next();

                                            if (!elements.hasNext()) {
                                                isFirst.setFalse();
                                                stopped.setTrue(); // the end is latched (round 13, F5)
                                                return false;
                                            }
                                        }
                                    }

                                    f = elements.next();
                                    s = elements.hasNext() ? elements.next() : NONE;
                                }
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                stopped.setTrue();
                                throw e;
                            }

                            // Commit shared window state only after all source reads for this window succeed.
                            if (increment == 1) {
                                prev.setValue(s);
                            }

                            isFirst.setFalse();

                            // deep review 2026-11-30 (round 13, F5): a window that could not be filled is the last one, as in
                            // forEachPair (round 8, P-1) and Seq.slidingMap. The workers went on, so a source that reports
                            // its end once and then delivers more made the next window of increment 1 start with the
                            // missing element: the internal NONE marker reached the mapper (a ClassCastException for a
                            // typed mapper), and other increments emitted windows that are not windows of the source.
                            // The window is still emitted; the flag is set under the lock, where the others test it.
                            if (s == NONE) {
                                stopped.setTrue();
                            }

                            if (!ignoreNotPaired || s != NONE) {
                                first = f;
                                second = s;
                                hasNext = true;
                            }
                        }
                    }

                    return hasNext;
                }

                @Override
                public R next() throws NoSuchElementException {
                    if (!hasNext && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T f = first;
                    final T s = second;
                    first = NONE;
                    second = NONE;
                    hasNext = false;

                    try {
                        return mapper.apply(f, s == NONE ? null : s);
                    } catch (final Throwable e) { // NOSONAR: precise rethrow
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

        final int windowSize = 3;

        final List<Iterator<R>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean isFirst = MutableBoolean.of(true);
        final Holder<T> prev = new Holder<>();
        final Holder<T> prev2 = new Holder<>();
        // Set on close, on any worker failure and (round 13, F5) when the source has reported its end.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                @SuppressWarnings("unchecked")
                private final T NONE = (T) StreamBase.NONE; //NOSONAR

                private T first = NONE;
                private T second = NONE;
                private T third = NONE;
                private boolean hasNext = false;

                @Override
                public boolean hasNext() {
                    if (!hasNext && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            final T f;
                            final T s;
                            final T t;

                            try {
                                if (!elements.hasNext()) {
                                    stopped.setTrue(); // the end is latched (round 13, F5): see the pair form
                                    return false;
                                }

                                if (isFirst.isTrue()) {
                                    f = elements.next();
                                    s = elements.hasNext() ? elements.next() : NONE;
                                    t = s != NONE && elements.hasNext() ? elements.next() : NONE;
                                } else if (increment == 1) {
                                    f = prev2.value();
                                    s = prev.value();
                                    t = elements.next();
                                } else if (increment == 2) {
                                    f = prev.value();
                                    s = elements.next();
                                    t = elements.hasNext() ? elements.next() : NONE;
                                } else {
                                    int skipNum = increment - windowSize;

                                    // deep review 2026-11-30 G17: the gap can be as long as increment allows. Without the
                                    // stopped check the worker kept reading the source, under the lock, for the rest of the
                                    // gap after the stream was closed or a sibling worker had failed. Tested once per chunk:
                                    // a volatile read per skipped element made a long gap over a cheap source 4 times slower.
                                    while (skipNum > 0) {
                                        if (stopped.isTrue()) {
                                            return false;
                                        }

                                        final int chunk = Math.min(skipNum, SKIP_CHUNK_SIZE);
                                        skipNum -= chunk;

                                        for (int k = 0; k < chunk; k++) {
                                            elements.next();

                                            if (!elements.hasNext()) {
                                                isFirst.setFalse();
                                                stopped.setTrue(); // the end is latched (round 13, F5)
                                                return false;
                                            }
                                        }
                                    }

                                    f = elements.next();
                                    s = elements.hasNext() ? elements.next() : NONE;
                                    t = s != NONE && elements.hasNext() ? elements.next() : NONE;
                                }
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                stopped.setTrue();
                                throw e;
                            }

                            // Commit shared window state only after all source reads for this window succeed.
                            if (increment == 1) {
                                prev2.setValue(s);
                                prev.setValue(t);
                            } else if (increment == 2) {
                                prev.setValue(t);
                            }

                            isFirst.setFalse();

                            // deep review 2026-11-30 (round 13, F5): a window that could not be filled is the last one (a
                            // missing second element is never followed by a read for the third), as in the pair form: the
                            // NONE marker of a missing element no longer reaches the mapper as the first or second
                            // element of the next window (increment 1 or 2) of a source that reports its end once.
                            if (t == NONE) {
                                stopped.setTrue();
                            }

                            if (!ignoreNotPaired || t != NONE) {
                                first = f;
                                second = s;
                                third = t;
                                hasNext = true;
                            }
                        }
                    }

                    return hasNext;
                }

                @Override
                public R next() throws NoSuchElementException {
                    if (!hasNext && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T f = first;
                    final T s = second;
                    final T t = third;
                    first = NONE;
                    second = NONE;
                    third = NONE;
                    hasNext = false;

                    try {
                        return mapper.apply(f, s == NONE ? null : s, t == NONE ? null : t);
                    } catch (final Throwable e) { // NOSONAR: precise rethrow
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

        final List<Iterator<R>> iters = new ArrayList<>(maxThreadNum);
        final MutableBoolean firstClaimed = MutableBoolean.of(false);
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private Object next = NONE;
                private boolean isFirst = false;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();
                                    if (firstClaimed.isFalse()) {
                                        firstClaimed.setTrue();
                                        isFirst = true;
                                    } else {
                                        isFirst = false;
                                    }
                                }
                            } catch (final Throwable e) { // NOSONAR: precise rethrow
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public R next() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T elem = (T) next;
                    final boolean first = isFirst;
                    next = NONE;
                    isFirst = false;

                    try {
                        return first ? mapperForFirst.apply(elem) : mapperForElse.apply(elem);
                    } catch (final Throwable e) { // NOSONAR: precise rethrow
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

        final List<Iterator<R>> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as the primitive ParallelIterator*Stream): stops the sibling workers after a source or
        // callback failure, and on close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private Object next = NONE;
                private boolean isLast = false;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();

                                    if (!elements.hasNext()) {
                                        isLast = true;
                                    }
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public R next() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T element = (T) next;
                    next = NONE;
                    final boolean last = isLast;
                    isLast = false;

                    try {
                        return last ? mapperForLast.apply(element) : mapperForElse.apply(element);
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

        final List<CharIterator> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as the primitive ParallelIterator*Stream): stops the sibling workers after a source or
        // callback failure, and on close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new CharIterator() {
                private Object next = NONE;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public char nextChar() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T element = (T) next;
                    next = NONE;

                    try {
                        return mapper.applyAsChar(element);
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

        final List<ByteIterator> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as the primitive ParallelIterator*Stream): stops the sibling workers after a source or
        // callback failure, and on close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ByteIterator() {
                private Object next = NONE;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public byte nextByte() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T element = (T) next;
                    next = NONE;

                    try {
                        return mapper.applyAsByte(element);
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

        final List<ShortIterator> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as the primitive ParallelIterator*Stream): stops the sibling workers after a source or
        // callback failure, and on close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIterator() {
                private Object next = NONE;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public short nextShort() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T element = (T) next;
                    next = NONE;

                    try {
                        return mapper.applyAsShort(element);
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

        final List<IntIterator> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as the primitive ParallelIterator*Stream): stops the sibling workers after a source or
        // callback failure, and on close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIterator() {
                private Object next = NONE;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public int nextInt() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T element = (T) next;
                    next = NONE;

                    try {
                        return mapper.applyAsInt(element);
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

        final List<LongIterator> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as the primitive ParallelIterator*Stream): stops the sibling workers after a source or
        // callback failure, and on close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new LongIterator() {
                private Object next = NONE;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public long nextLong() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T element = (T) next;
                    next = NONE;

                    try {
                        return mapper.applyAsLong(element);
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

        final List<FloatIterator> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as the primitive ParallelIterator*Stream): stops the sibling workers after a source or
        // callback failure, and on close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new FloatIterator() {
                private Object next = NONE;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public float nextFloat() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T element = (T) next;
                    next = NONE;

                    try {
                        return mapper.applyAsFloat(element);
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

        final List<DoubleIterator> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as the primitive ParallelIterator*Stream): stops the sibling workers after a source or
        // callback failure, and on close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new DoubleIterator() {
                private Object next = NONE;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public double nextDouble() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final T element = (T) next;
                    next = NONE;

                    try {
                        return mapper.applyAsDouble(element);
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
     *         returned stream, when {@code mapper} returns this stream or the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @Override
    public <R> Stream<R> flatMap(final Function<? super T, ? extends Stream<? extends R>> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMap(mapper);
        }

        final List<ObjIteratorEx<R>> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<Stream<R>> returned = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private boolean exhausted = false;
                private boolean hasNext = false;
                private Iterator<? extends R> cur = null;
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
                        }

                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            // A failing close of an exhausted mapped stream must stop the sibling workers too, as every other failure
                            // here does; otherwise they keep pulling from an infinite source.
                            stopped.setTrue();
                            throw e;
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped).
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        final T next;

                        try {
                            synchronized (elements) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && elements.hasNext()) {
                                    next = elements.next();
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

                        final Stream<? extends R> mapped;

                        try {
                            mapped = mapper.apply(next);
                        } catch (final Throwable e) {
                            stopped.setTrue();
                            throw e;
                        }

                        // deep review 2026-11-30 (round 8, F-1): as IteratorStream.flatMap (round 5, S-1) and Seq.flatMap, checked before
                        // the mapped stream is read. This stream itself would be read by this worker outside the source lock (racing with
                        // the other workers) and then closed by its own stage, losing elements; the returned stream itself would make this
                        // worker read the buffer that only the workers fill (a hang or a lost result). Thrown as any worker failure: the
                        // sibling workers stop (stopped) and the consumer rethrows it.
                        if (mapped != null && (mapped == ParallelIteratorStream.this || mapped == returned.value())) {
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
                            // Mark this worker finished: previously it only broke out of the loop, so a later hasNext()
                            // pulled (and mapped) further source elements although the stream had already been closed.
                            exhausted = true;
                            cur = null;
                            mapped.close();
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
                    // Closing the returned stream also stops the sibling workers.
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
                    // Worker-owned fields (hasNext, cur) must only be mutated by the worker thread (!noMoreAdoptions),
                    // never concurrently from closeResource() on the closing thread.
                    if (!noMoreAdoptions) {
                        hasNext = false;
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
                }
            });
        }

        // Review 2026-11-26 (B4): set stopped BEFORE the upstream close handlers run; the workers used to keep pulling
        // from the source and calling the mapper during the whole upstream teardown.
        // Child first (review 2026-11-26): stop the workers, then close the open mapped streams, then run the upstream onClose handlers.
        final Deque<LocalRunnable> newCloseHandlers = mergeCloseHandlers(stopped::setTrue,
                closeHandlersForNewStream(mergeCloseHandlers(() -> closeIterators(iters), closeHandlers(), true)), true);

        final Stream<R> result = new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor),
                false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, newCloseHandlers);

        returned.setValue(result);

        return result;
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

        final List<ObjIteratorEx<R>> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source mapped to empty collections they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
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
                        while (!exhausted && stopped.isFalse()) {
                            if (cur != null && cur.hasNext()) {
                                hasNext = true;
                                return true;
                            }

                            // An exhausted iterator can retain the entire mapped collection.
                            cur = null;

                            final T next;

                            synchronized (elements) {
                                if (stopped.isFalse() && elements.hasNext()) {
                                    next = elements.next();
                                } else {
                                    exhausted = true;
                                    break;
                                }
                            }

                            final Collection<? extends R> c = mapper.apply(next);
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
                public R next() throws NoSuchElementException {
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

        // stopped::setTrue runs first on close, so the workers stop before the upstream handlers run.
        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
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

        final List<ObjIteratorEx<R>> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source mapped to empty arrays they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private boolean exhausted;
                // Index the mapped array directly (as the sequential flatMapArray does) instead of going through
                // flatmap(Array.asList(..)): the list view and its iterator were two allocations per source element.
                private R[] cur = null;
                private int len = 0;
                private int idx = 0;

                @Override
                public boolean hasNext() {
                    try {
                        while (idx >= len && !exhausted && stopped.isFalse()) {
                            cur = null;
                            final T next;

                            synchronized (elements) {
                                if (stopped.isFalse() && elements.hasNext()) {
                                    next = elements.next();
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

        // stopped::setTrue runs first on close, so the workers stop before the upstream handlers run.
        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
    }

    /**
     * Returns a parallel {@link CharStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code CharStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after its contents are consumed or when the resulting stream is closed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code CharStream}; may return {@code null}
     * @return a new parallel {@code CharStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public CharStream flatMapToChar(final Function<? super T, ? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToChar(mapper);
        }

        final List<CharIteratorEx> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<CharStream> returned = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new CharIteratorEx() {
                private boolean exhausted = false;
                private boolean hasNext = false;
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
                        }

                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            // A failing close of an exhausted mapped stream must stop the sibling workers too, as every other failure
                            // here does; otherwise they keep pulling from an infinite source.
                            stopped.setTrue();
                            throw e;
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped).
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        final T next;

                        try {
                            synchronized (elements) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && elements.hasNext()) {
                                    next = elements.next();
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

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read: the
                        // returned stream itself would make this worker read the buffer that only the workers fill, waiting for its own
                        // output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop (stopped) and the
                        // consumer rethrows it. (The upstream itself is no CharStream, so it cannot be returned.)
                        if (mapped != null && mapped == returned.value()) {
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
                            // Mark this worker finished: previously it only broke out of the loop, so a later hasNext()
                            // pulled (and mapped) further source elements although the stream had already been closed.
                            exhausted = true;
                            cur = null;
                            mapped.close();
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
                    // Closing the returned stream also stops the sibling workers.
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
                    // Worker-owned fields (hasNext, cur) must only be mutated by the worker thread (!noMoreAdoptions),
                    // never concurrently from closeResource() on the closing thread.
                    if (!noMoreAdoptions) {
                        hasNext = false;
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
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

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link ByteStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code ByteStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after its contents are consumed or when the resulting stream is closed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code ByteStream}; may return {@code null}
     * @return a new parallel {@code ByteStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public ByteStream flatMapToByte(final Function<? super T, ? extends ByteStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToByte(mapper);
        }

        final List<ByteIteratorEx> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<ByteStream> returned = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ByteIteratorEx() {
                private boolean exhausted = false;
                private boolean hasNext = false;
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
                        }

                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            // A failing close of an exhausted mapped stream must stop the sibling workers too, as every other failure
                            // here does; otherwise they keep pulling from an infinite source.
                            stopped.setTrue();
                            throw e;
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped).
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        final T next;

                        try {
                            synchronized (elements) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && elements.hasNext()) {
                                    next = elements.next();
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

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read: the
                        // returned stream itself would make this worker read the buffer that only the workers fill, waiting for its own
                        // output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop (stopped) and the
                        // consumer rethrows it. (The upstream itself is no ByteStream, so it cannot be returned.)
                        if (mapped != null && mapped == returned.value()) {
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
                            // Mark this worker finished: previously it only broke out of the loop, so a later hasNext()
                            // pulled (and mapped) further source elements although the stream had already been closed.
                            exhausted = true;
                            cur = null;
                            mapped.close();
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
                    // Closing the returned stream also stops the sibling workers.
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
                    // Worker-owned fields (hasNext, cur) must only be mutated by the worker thread (!noMoreAdoptions),
                    // never concurrently from closeResource() on the closing thread.
                    if (!noMoreAdoptions) {
                        hasNext = false;
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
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

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link ShortStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code ShortStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after its contents are consumed or when the resulting stream is closed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code ShortStream}; may return {@code null}
     * @return a new parallel {@code ShortStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public ShortStream flatMapToShort(final Function<? super T, ? extends ShortStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToShort(mapper);
        }

        final List<ShortIteratorEx> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<ShortStream> returned = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ShortIteratorEx() {
                private boolean exhausted = false;
                private boolean hasNext = false;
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
                        }

                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            // A failing close of an exhausted mapped stream must stop the sibling workers too, as every other failure
                            // here does; otherwise they keep pulling from an infinite source.
                            stopped.setTrue();
                            throw e;
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped).
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        final T next;

                        try {
                            synchronized (elements) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && elements.hasNext()) {
                                    next = elements.next();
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

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read: the
                        // returned stream itself would make this worker read the buffer that only the workers fill, waiting for its own
                        // output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop (stopped) and the
                        // consumer rethrows it. (The upstream itself is no ShortStream, so it cannot be returned.)
                        if (mapped != null && mapped == returned.value()) {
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
                            // Mark this worker finished: previously it only broke out of the loop, so a later hasNext()
                            // pulled (and mapped) further source elements although the stream had already been closed.
                            exhausted = true;
                            cur = null;
                            mapped.close();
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
                    // Closing the returned stream also stops the sibling workers.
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
                    // Worker-owned fields (hasNext, cur) must only be mutated by the worker thread (!noMoreAdoptions),
                    // never concurrently from closeResource() on the closing thread.
                    if (!noMoreAdoptions) {
                        hasNext = false;
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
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

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link IntStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code IntStream}. Elements are consumed from the underlying iterator
     * via a shared synchronized cursor, and each thread independently expands its elements. If the
     * mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after its contents are consumed or when the resulting stream is closed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to an
     *        {@code IntStream}; may return {@code null}
     * @return a new parallel {@code IntStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public IntStream flatMapToInt(final Function<? super T, ? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToInt(mapper);
        }

        final List<IntIteratorEx> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<IntStream> returned = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new IntIteratorEx() {
                private boolean exhausted = false;
                private boolean hasNext = false;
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
                        }

                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            // A failing close of an exhausted mapped stream must stop the sibling workers too, as every other failure
                            // here does; otherwise they keep pulling from an infinite source.
                            stopped.setTrue();
                            throw e;
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped).
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        final T next;

                        try {
                            synchronized (elements) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && elements.hasNext()) {
                                    next = elements.next();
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

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read: the
                        // returned stream itself would make this worker read the buffer that only the workers fill, waiting for its own
                        // output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop (stopped) and the
                        // consumer rethrows it. (The upstream itself is no IntStream, so it cannot be returned.)
                        if (mapped != null && mapped == returned.value()) {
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
                            // Mark this worker finished: previously it only broke out of the loop, so a later hasNext()
                            // pulled (and mapped) further source elements although the stream had already been closed.
                            exhausted = true;
                            cur = null;
                            mapped.close();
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
                    // Closing the returned stream also stops the sibling workers.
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
                    // Worker-owned fields (hasNext, cur) must only be mutated by the worker thread (!noMoreAdoptions),
                    // never concurrently from closeResource() on the closing thread.
                    if (!noMoreAdoptions) {
                        hasNext = false;
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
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

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link LongStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code LongStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after its contents are consumed or when the resulting stream is closed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code LongStream}; may return {@code null}
     * @return a new parallel {@code LongStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public LongStream flatMapToLong(final Function<? super T, ? extends LongStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToLong(mapper);
        }

        final List<LongIteratorEx> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<LongStream> returned = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new LongIteratorEx() {
                private boolean exhausted = false;
                private boolean hasNext = false;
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
                        }

                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            // A failing close of an exhausted mapped stream must stop the sibling workers too, as every other failure
                            // here does; otherwise they keep pulling from an infinite source.
                            stopped.setTrue();
                            throw e;
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped).
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        final T next;

                        try {
                            synchronized (elements) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && elements.hasNext()) {
                                    next = elements.next();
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

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read: the
                        // returned stream itself would make this worker read the buffer that only the workers fill, waiting for its own
                        // output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop (stopped) and the
                        // consumer rethrows it. (The upstream itself is no LongStream, so it cannot be returned.)
                        if (mapped != null && mapped == returned.value()) {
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
                            // Mark this worker finished: previously it only broke out of the loop, so a later hasNext()
                            // pulled (and mapped) further source elements although the stream had already been closed.
                            exhausted = true;
                            cur = null;
                            mapped.close();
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
                    // Closing the returned stream also stops the sibling workers.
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
                    // Worker-owned fields (hasNext, cur) must only be mutated by the worker thread (!noMoreAdoptions),
                    // never concurrently from closeResource() on the closing thread.
                    if (!noMoreAdoptions) {
                        hasNext = false;
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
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

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link FloatStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code FloatStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after its contents are consumed or when the resulting stream is closed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code FloatStream}; may return {@code null}
     * @return a new parallel {@code FloatStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public FloatStream flatMapToFloat(final Function<? super T, ? extends FloatStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToFloat(mapper);
        }

        final List<FloatIteratorEx> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<FloatStream> returned = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new FloatIteratorEx() {
                private boolean exhausted = false;
                private boolean hasNext = false;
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
                        }

                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            // A failing close of an exhausted mapped stream must stop the sibling workers too, as every other failure
                            // here does; otherwise they keep pulling from an infinite source.
                            stopped.setTrue();
                            throw e;
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped).
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        final T next;

                        try {
                            synchronized (elements) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && elements.hasNext()) {
                                    next = elements.next();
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

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read: the
                        // returned stream itself would make this worker read the buffer that only the workers fill, waiting for its own
                        // output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop (stopped) and the
                        // consumer rethrows it. (The upstream itself is no FloatStream, so it cannot be returned.)
                        if (mapped != null && mapped == returned.value()) {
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
                            // Mark this worker finished: previously it only broke out of the loop, so a later hasNext()
                            // pulled (and mapped) further source elements although the stream had already been closed.
                            exhausted = true;
                            cur = null;
                            mapped.close();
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
                    // Closing the returned stream also stops the sibling workers.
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
                    // Worker-owned fields (hasNext, cur) must only be mutated by the worker thread (!noMoreAdoptions),
                    // never concurrently from closeResource() on the closing thread.
                    if (!noMoreAdoptions) {
                        hasNext = false;
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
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

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel {@link DoubleStream} produced by replacing each element of this stream with
     * the contents of a mapped {@code DoubleStream}. Elements are consumed from the underlying
     * iterator via a shared synchronized cursor, and each thread independently expands its elements.
     * If the mapper returns {@code null} for an element, it is treated as an empty stream. Each non-null
     * mapped stream is closed after its contents are consumed or when the resulting stream is closed.
     *
     * @param mapper a non-interfering, stateless function that maps each element to a
     *        {@code DoubleStream}; may return {@code null}
     * @return a new parallel {@code DoubleStream} of the concatenated sub-stream contents
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    @SuppressFBWarnings
    @Override
    public DoubleStream flatMapToDouble(final Function<? super T, ? extends DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (canBeSequential(maxThreadNum)) {
            return super.flatMapToDouble(mapper);
        }

        final List<DoubleIteratorEx> iters = new ArrayList<>(maxThreadNum);
        // Shared by all workers: set on close or on any worker failure so the sibling workers stop pulling from the
        // shared source (on an infinite source they would otherwise keep running forever).
        final MutableBoolean stopped = MutableBoolean.of(false);

        // deep review 2026-11-30 (round 8, F-1): the stream this method returns, for the workers' "flatMap into itself" check. It is built
        // on the workers, so it does not exist yet here: it reaches them through this holder, which is set right after the stream is
        // created and before it is returned. No worker runs before that: the workers start when the returned stream is first traversed,
        // which needs the reference returned below.
        final Holder<DoubleStream> returned = new Holder<>();

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new DoubleIteratorEx() {
                private boolean exhausted = false;
                private boolean hasNext = false;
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
                        }

                        try {
                            closeMappedStream();
                        } catch (final Throwable e) {
                            // A failing close of an exhausted mapped stream must stop the sibling workers too, as every other failure
                            // here does; otherwise they keep pulling from an infinite source.
                            stopped.setTrue();
                            throw e;
                        }

                        // Stop pulling and mapping once the stream is closed or a sibling worker failed (stopped).
                        if (stopped.isTrue() || mappedStream.isClosed()) {
                            exhausted = true;
                            cur = null;
                            break;
                        }

                        final T next;

                        try {
                            synchronized (elements) {
                                if (stopped.isFalse() && !mappedStream.isClosed() && elements.hasNext()) {
                                    next = elements.next();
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

                        // deep review 2026-11-30 (round 8, F-1): as flatMap(Function), checked before the mapped stream is read: the
                        // returned stream itself would make this worker read the buffer that only the workers fill, waiting for its own
                        // output (a hang or a lost result). Thrown as any worker failure: the sibling workers stop (stopped) and the
                        // consumer rethrows it. (The upstream itself is no DoubleStream, so it cannot be returned.)
                        if (mapped != null && mapped == returned.value()) {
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
                            // Mark this worker finished: previously it only broke out of the loop, so a later hasNext()
                            // pulled (and mapped) further source elements although the stream had already been closed.
                            exhausted = true;
                            cur = null;
                            mapped.close();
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
                    // Closing the returned stream also stops the sibling workers.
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
                    // Worker-owned fields (hasNext, cur) must only be mutated by the worker thread (!noMoreAdoptions),
                    // never concurrently from closeResource() on the closing thread.
                    if (!noMoreAdoptions) {
                        hasNext = false;
                        cur = null;
                    }

                    mappedStream.close(noMoreAdoptions);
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

        returned.setValue(result);

        return result;
    }

    /**
     * Returns a parallel stream that applies the given action to each element as it is consumed.
     * This is a lazy intermediate operation; the action is invoked concurrently by multiple threads
     * as elements are pulled through the pipeline. No ordering guarantee is provided regarding when
     * or by which thread the action is applied.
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

        final List<Iterator<T>> iters = new ArrayList<>(maxThreadNum);
        // Review 2026-11-27 (as the primitive ParallelIterator*Stream): stops the sibling workers after a source or
        // callback failure, and on close() before the upstream handlers run.
        final MutableBoolean stopped = MutableBoolean.of(false);

        for (int i = 0; i < maxThreadNum; i++) {
            iters.add(new ObjIteratorEx<>() {
                private Object next = NONE;

                @Override
                public boolean hasNext() {
                    if (next == NONE && stopped.isFalse()) {
                        synchronized (elements) {
                            if (stopped.isTrue()) {
                                return false;
                            }

                            try {
                                if (elements.hasNext()) {
                                    next = elements.next();
                                }
                            } catch (final Throwable e) {
                                stopped.setTrue();
                                throw e;
                            }
                        }
                    }

                    return next != NONE;
                }

                @Override
                public T next() throws NoSuchElementException {
                    if (next == NONE && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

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

        return new ParallelIteratorStream<>(Stream.parallelConcatIterators(iters, iters.size(), cancelUncompletedThreads, asyncExecutor), false, null,
                maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads, mergeCloseHandlers(stopped::setTrue, closeHandlersForNewStream(), true));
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

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (eHolder.value() == null) {
                        synchronized (elements) {
                            if (eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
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
            // deep review 2026-11-30 G17: the plain loop of the sequential streams, not super.forEachUntil. The inherited
            // method sees isParallel() == true and runs sequential().takeWhile(flag is false).parallel(..).forEach(action);
            // that takeWhile has to pull an element before it can test the flag, so a one-thread stream read the source
            // one element past the stop point (a sequential stream and two or more workers test the flag first).
            try {
                while (flagToBreak.isFalse() && elements.hasNext()) {
                    action.accept(elements.next());
                }
            } catch (final Throwable e) {
                closeAfterFailure(e);
                throw e;
            } finally {
                close();
            }

            return;
        }

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean onGoing = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && onGoing.isTrue() && flagToBreak.isFalse() && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (onGoing.isTrue() && flagToBreak.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (onGoing.isFalse() || flagToBreak.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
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

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        // Nested user iterables must observe peer failures too, so accepted workers can finish before source cleanup.
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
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
                                if (elements.hasNext()) {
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

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        // Nested user iterables must observe peer failures too, so accepted workers can finish before source cleanup.
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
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
                                if (elements.hasNext()) {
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

        final int windowSize = 2;

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean onGoing = MutableBoolean.of(true);
        final Holder<T> prev = new Holder<>();
        final MutableBoolean isFirst = MutableBoolean.of(true);
        // deep review 2026-11-30 (round 14, H5): as IteratorStream.forEachPair, a gap chunk that runs into the end of the
        // source ends the traversal without asking the source again: an upstream whose advance(n) is the inherited
        // next() loop is skipped by walkReportingEnd(n) (the same calls, counted), any other by advanceReportingEnd(n).
        final boolean walkGap = increment > windowSize && ObjIteratorEx.skipKind(elements) == ObjIteratorEx.SKIP_BY_NEXT;
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T first = null;
                T second = null;

                try {
                    while (onGoing.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (onGoing.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            final T f;
                            final T s;
                            final boolean hasSecond;

                            try {
                                if (!elements.hasNext()) {
                                    onGoing.setFalse();
                                    break;
                                }

                                if (isFirst.isTrue()) {
                                    f = elements.next();
                                    hasSecond = elements.hasNext();
                                    s = hasSecond ? elements.next() : null;
                                } else if (increment == 1) {
                                    f = prev.value();
                                    s = elements.next();
                                    hasSecond = true;
                                } else {
                                    int skipNum = increment - windowSize;

                                    // deep review 2026-11-30 G17: onGoing is also cleared when a sibling worker fails; without
                                    // testing it here the worker read the rest of the gap (up to increment elements) from the
                                    // source, under the lock, before the failure could be reported. Tested once per chunk, as
                                    // in slidingMap.
                                    // deep review 2026-11-30 (round 8, P-1): as IteratorStream.forEachPair (round 5, S-9), the
                                    // gap is skipped by advance(), so an upstream with a bulk advance does not read the skipped
                                    // elements (before: next() and hasNext() per skipped element). One advance() per chunk,
                                    // with the stop flag tested between two; after each chunk the source is asked once whether
                                    // it has ended (the sequential version asks once after its one advance()), so a gap that
                                    // runs past the end stops there instead of asking the ended source again per chunk.
                                    // Round 14 (H5): nor once more when the chunk itself ran into the end (see walkGap).
                                    // deep review 2026-12-04 G17: eHolder is tested per chunk too. An interrupt of the waiting caller
                                    // (StreamBase.stopWorkersOnInterrupt) and a failed worker submission are recorded in eHolder only,
                                    // without clearing onGoing, so the worker read the rest of the gap before it stopped.
                                    while (skipNum > 0 && onGoing.isTrue() && eHolder.value() == null) {
                                        final int chunk = Math.min(skipNum, SKIP_CHUNK_SIZE);
                                        skipNum -= chunk;
                                        if ((walkGap ? elements.walkReportingEnd(chunk) : elements.advanceReportingEnd(chunk)) || !elements.hasNext()) {
                                            onGoing.setFalse();
                                            break;
                                        }
                                    }

                                    if (onGoing.isFalse() || eHolder.value() != null) {
                                        break;
                                    }

                                    f = elements.next();
                                    hasSecond = elements.hasNext();
                                    s = hasSecond ? elements.next() : null;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e, onGoing);
                                break;
                            }

                            // Commit shared window state only after all source reads for this window succeed.
                            if (increment == 1) {
                                prev.setValue(s);
                            }

                            isFirst.setFalse();

                            // deep review 2026-11-30 (round 8, P-1): as IteratorStream.forEachPair (round 5, S-9) and Seq, a
                            // window that could not be filled is the last one: no worker asks the source again after it
                            // has reported its end. The workers went on, so a source that reports the end once and then
                            // delivers more made forEachPair(2) emit (0,null)(1,2)(3,4)(5,null) instead of (0,null), and
                            // forEachPair(1) (0,null)(null,1)(1,2).., which are not windows of sliding(2, increment). The
                            // window is still emitted; the flag is cleared under the lock, where the others test it.
                            if (!hasSecond) {
                                onGoing.setFalse();
                            }

                            first = f;
                            second = s;
                        }

                        action.accept(first, second);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e, onGoing);
                }
            });
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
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

        final int windowSize = 3;

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean onGoing = MutableBoolean.of(true);
        final Holder<T> prev = new Holder<>();
        final Holder<T> prev2 = new Holder<>();
        final MutableBoolean isFirst = MutableBoolean.of(true);
        // deep review 2026-11-30 (round 14, H5): see forEachPair above.
        final boolean walkGap = increment > windowSize && ObjIteratorEx.skipKind(elements) == ObjIteratorEx.SKIP_BY_NEXT;
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T first = null;
                T second = null;
                T third = null;

                try {
                    while (onGoing.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (onGoing.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            final T f;
                            final T s;
                            final T t;
                            final boolean hasThird;

                            try {
                                if (!elements.hasNext()) {
                                    onGoing.setFalse();
                                    break;
                                }

                                if (isFirst.isTrue()) {
                                    f = elements.next();
                                    final boolean hasSecond = elements.hasNext();
                                    s = hasSecond ? elements.next() : null;
                                    hasThird = hasSecond && elements.hasNext();
                                    t = hasThird ? elements.next() : null;
                                } else if (increment == 1) {
                                    f = prev2.value();
                                    s = prev.value();
                                    t = elements.next();
                                    hasThird = true;
                                } else if (increment == 2) {
                                    f = prev.value();
                                    s = elements.next();
                                    hasThird = elements.hasNext();
                                    t = hasThird ? elements.next() : null;
                                } else {
                                    int skipNum = increment - windowSize;

                                    // deep review 2026-11-30 G17: onGoing is also cleared when a sibling worker fails; without
                                    // testing it here the worker read the rest of the gap (up to increment elements) from the
                                    // source, under the lock, before the failure could be reported. Tested once per chunk, as
                                    // in slidingMap.
                                    // deep review 2026-11-30 (round 8, P-1): skipped by advance(), one per chunk, as in
                                    // forEachPair above (round 14, H5: also its end handling; 2026-12-04 G17: also its eHolder test).
                                    while (skipNum > 0 && onGoing.isTrue() && eHolder.value() == null) {
                                        final int chunk = Math.min(skipNum, SKIP_CHUNK_SIZE);
                                        skipNum -= chunk;
                                        if ((walkGap ? elements.walkReportingEnd(chunk) : elements.advanceReportingEnd(chunk)) || !elements.hasNext()) {
                                            onGoing.setFalse();
                                            break;
                                        }
                                    }

                                    if (onGoing.isFalse() || eHolder.value() != null) {
                                        break;
                                    }

                                    f = elements.next();
                                    final boolean hasSecond = elements.hasNext();
                                    s = hasSecond ? elements.next() : null;
                                    hasThird = hasSecond && elements.hasNext();
                                    t = hasThird ? elements.next() : null;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e, onGoing);
                                break;
                            }

                            // Commit shared window state only after all source reads for this window succeed.
                            if (increment == 1) {
                                prev2.setValue(s);
                                prev.setValue(t);
                            } else if (increment == 2) {
                                prev.setValue(t);
                            }

                            isFirst.setFalse();

                            // deep review 2026-11-30 (round 8, P-1): a window that could not be filled is the last one (a
                            // missing second element is never followed by a read for the third), as in forEachPair above.
                            if (!hasThird) {
                                onGoing.setFalse();
                            }

                            first = f;
                            second = s;
                            third = t;
                        }

                        action.accept(first, second, third);
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e, onGoing);
                }
            });
        }

        completeAndShutdownTempExecutor(futureList, eHolder, this, asyncExecutor, asyncExecutorToUse);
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

        // return collect(Collectors.toMap(keyMapper, valueMapper, mapFactory));

        //    final M res = mapFactory.get();
        //    res.putAll(collect(Collectors.toConcurrentMap(keyMapper, valueMapper, mergeFunction)));
        //    return res;

        final List<ContinuableFuture<M>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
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
                                if (elements.hasNext()) {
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

        if (canBeSequential(maxThreadNum)) {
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

        final List<ContinuableFuture<Map<K, Object>>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                @SuppressWarnings("rawtypes")
                final Map<K, Object> map = (Map) N.requireNonNull(mapFactory.get(), "mapFactory returned null");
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
                                if (elements.hasNext()) {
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

        final List<ContinuableFuture<Map<K, Object>>> futureList = new ArrayList<>(maxThreadNum);
        // Nested user iterables must observe peer failures too, so accepted workers can finish before source cleanup.
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                @SuppressWarnings("rawtypes")
                final Map<K, Object> map = (Map) N.requireNonNull(mapFactory.get(), "mapFactory returned null");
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
                                if (elements.hasNext()) {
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

        if (canBeSequential(maxThreadNum)) {
            return super.toMultimap(keyMapper, valueMapper, mapFactory);
        }

        // return collect(Collectors.toMultimap(keyMapper, valueMapper, mapFactory));

        final List<ContinuableFuture<M>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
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
                                if (elements.hasNext()) {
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

        if (canBeSequential(maxThreadNum)) {
            return super.reduce(accumulator);
        }

        final List<ContinuableFuture<T>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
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
                                if (elements.hasNext()) {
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

            for (final T partialResult : partialResults) {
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

        final List<ContinuableFuture<U>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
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
                                if (elements.hasNext()) {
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

        final List<ContinuableFuture<R>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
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
                                if (elements.hasNext()) {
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

        //    if (/*collector.characteristics().contains(Collector.Characteristics.CONCURRENT) == false
        //               || */ collector.characteristics().contains(Collector.Characteristics.UNORDERED) == false) {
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

        final List<ContinuableFuture<Object>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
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
                                if (elements.hasNext()) {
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
                for (final Object partialResult : partialResults) {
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
     * without a full parallel scan. Otherwise, the minimum is found via a parallel reduction using
     * a {@link Collectors#min(Comparator)} collector, and which of several minimal elements is returned
     * is unspecified.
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
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        boolean isDone = true;

        try {
            if (!elements.hasNext()) {
                return Optional.empty();
            } else if (isSorted() && isSameComparator(comparator, comparator())) {
                return Optional.of(elements.next());
            } else {
                isDone = false;
            }
        } catch (final Throwable e) {
            // Anything thrown above (an upstream hasNext()/next() failure, the sorted shortcut's documented NPE) ends
            // the operation before isDone is cleared: it must win over a failing close handler.
            closeAfterFailure(e);
            throw e;
        } finally {
            if (isDone) {
                close();
            }
        }

        return collect(Collectors.min(comparator));
    }

    /**
     * Returns the maximum element of this stream according to the given comparator, found via a
     * parallel reduction using a {@link Collectors#max(Comparator)} collector (there is no
     * sorted-stream shortcut). Which of several maximal elements is returned is unspecified.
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
        assertNotClosed();

        checkArgNotNull(comparator, cs.comparator);

        boolean isDone = true;

        try {
            // No sorted shortcut (see IteratorStream.max): draining to the last element returned the LAST of
            // several equivalent maxima, while max resolves ties to the first.
            if (!elements.hasNext()) {
                return Optional.empty();
            } else {
                isDone = false;
            }
        } catch (final Throwable e) {
            // Anything thrown above (an upstream hasNext() failure in the empty check) ends the operation before isDone
            // is cleared: it must win over a failing close handler.
            closeAfterFailure(e);
            throw e;
        } finally {
            if (isDone) {
                close();
            }
        }

        return collect(Collectors.max(comparator));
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
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        if (canBeSequential(maxThreadNum)) {
            return super.anyMatch(predicate);
        }

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(false);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (result.isFalse() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isTrue() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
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

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (result.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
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

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final MutableBoolean result = MutableBoolean.of(true);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (result.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (result.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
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

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicLong cnt = new AtomicLong(0);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (cnt.get() <= atMost && eHolder.value() == null) {
                        synchronized (elements) {
                            if (cnt.get() > atMost || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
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

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicBoolean matched = new AtomicBoolean(false);
        final MutableBoolean onGoing = MutableBoolean.of(true);
        final long[] bestPosition = { Long.MAX_VALUE };
        @SuppressWarnings("unchecked")
        final T[] bestElement = (T[]) new Object[1];
        final MutableLong index = MutableLong.of(0);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && !matched.get() && onGoing.isTrue() && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                long position = 0;
                T element = null;

                try {
                    while (!matched.get() && onGoing.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (matched.get() || onGoing.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    element = elements.next();
                                    position = index.getAndIncrement();
                                } else {
                                    onGoing.setFalse();
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e, onGoing);
                                break;
                            }
                        }

                        if (predicate.test(element)) {
                            synchronized (bestPosition) {
                                if (!matched.get() || position < bestPosition[0]) {
                                    bestPosition[0] = position;
                                    bestElement[0] = element;
                                    matched.set(true);
                                }
                            }

                            break;
                        }
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e, onGoing);
                }
            });
        }

        // Construct the Optional before cleanup: its null-result failure must take precedence over close failures.
        return completeAndFinishResult(futureList, eHolder, () -> {
            synchronized (bestPosition) {
                return !matched.get() ? Optional.empty() : Optional.of(bestElement[0]);
            }
        }, this, asyncExecutor, asyncExecutorToUse, (E) null);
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

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(maxThreadNum);
        final Holder<Throwable> eHolder = new Holder<>();
        final Holder<T> resultHolder = Holder.of((T) NONE);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                T next = null;

                try {
                    while (resultHolder.value() == NONE && eHolder.value() == null) {
                        synchronized (elements) {
                            if (resultHolder.value() != NONE || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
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

        final List<ContinuableFuture<Void>> futureList = new ArrayList<>(Math.min(maxThreadNum, 64));
        final Holder<Throwable> eHolder = new Holder<>();
        final AtomicBoolean matched = new AtomicBoolean(false);
        final MutableBoolean onGoing = MutableBoolean.of(true);
        final long[] bestPosition = { -1L };
        @SuppressWarnings("unchecked")
        final T[] bestElement = (T[]) new Object[1];
        final MutableLong index = MutableLong.of(0);
        AsyncExecutor asyncExecutorToUse = checkAsyncExecutor(asyncExecutor, maxThreadNum);

        for (int i = 0; i < maxThreadNum && onGoing.isTrue() && eHolder.value() == null; i++) {
            asyncExecutorToUse = execute(asyncExecutorToUse, maxThreadNum, i, futureList, eHolder, () -> {
                long position = 0;
                T element = null;
                boolean found = false;
                long lastMatchPosition = 0;
                T lastMatch = null;

                try {
                    while (onGoing.isTrue() && eHolder.value() == null) {
                        synchronized (elements) {
                            if (onGoing.isFalse() || eHolder.value() != null) {
                                break;
                            }

                            try {
                                if (elements.hasNext()) {
                                    element = elements.next();
                                    position = index.getAndIncrement();
                                } else {
                                    onGoing.setFalse();
                                    break;
                                }
                            } catch (final Throwable e) { // NOSONAR
                                setError(eHolder, e, onGoing);
                                break;
                            }
                        }

                        if (predicate.test(element)) {
                            found = true;
                            lastMatchPosition = position;
                            lastMatch = element;
                        }
                    }

                    if (found && eHolder.value() == null) {
                        synchronized (bestPosition) {
                            if (!matched.get() || lastMatchPosition > bestPosition[0]) {
                                bestPosition[0] = lastMatchPosition;
                                bestElement[0] = lastMatch;
                                matched.set(true);
                            }
                        }
                    }
                } catch (final Throwable e) { // NOSONAR
                    setError(eHolder, e, onGoing);
                }
            });
        }

        // Construct the Optional before cleanup: its null-result failure must take precedence over close failures.
        return completeAndFinishResult(futureList, eHolder, () -> {
            synchronized (bestPosition) {
                return !matched.get() ? Optional.empty() : Optional.of(bestElement[0]);
            }
        }, this, asyncExecutor, asyncExecutorToUse, (E) null);
    }

    /**
     * Returns a parallel stream consisting of the elements of this stream whose mapped key is
     * contained in collection {@code c}, considering multiplicity. Each key occurrence is matched
     * and consumed from the collection at most once. The mapper is applied in parallel; access to
     * the shared {@link Multiset} tracking remaining candidates is synchronized. When multiple source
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

        final Multiset<?> multiset;

        // Close this stream if inspecting or iterating c throws so close handlers do not leak.
        try {
            multiset = N.isEmpty(c) ? null : Multiset.create(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        // An empty c still walks the (lazy, iterator-backed) source and only skips the mapper, like the sequential
        // intersection: returning an empty stream at once would drop upstream side effects and upstream failures.
        // Use super.filter(value -> false) to drain sequentially without spawning idle worker threads or a queue.
        if (multiset == null || multiset.isEmpty()) {
            return super.filter(value -> false);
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
     * remain in the output. The mapper is applied in parallel; access to the shared {@link Multiset}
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

        final Multiset<?> multiset;

        // Close this stream if inspecting or iterating c throws so close handlers do not leak.
        try {
            multiset = N.isEmpty(c) ? null : Multiset.create(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        if (multiset == null || multiset.isEmpty()) {
            return newStream(elements, isSorted(), comparator());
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
     * when the shorter of the two sequences is exhausted. Pairing is done in parallel using
     * {@link Stream#parallelZip}.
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

        try {
            iterB = N.iterate(b);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        // cancelUncompletedThreads is forwarded: the parallelZip overload without it hard-codes false, which dropped this stream's setting.
        return new ParallelIteratorStream<>(Stream.parallelZip(iteratorEx(), iterB, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor), false,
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

        try {
            iterB = N.iterate(b);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        // cancelUncompletedThreads is forwarded: the parallelZip overload without it hard-codes false, which dropped this stream's setting.
        return new ParallelIteratorStream<>(
                Stream.parallelZip(iteratorEx(), iterB, valueForNoneA, valueForNoneB, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor),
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

        try {
            iterB = N.iterate(b);
            iterC = N.iterate(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        // cancelUncompletedThreads is forwarded: the parallelZip overload without it hard-codes false, which dropped this stream's setting.
        return new ParallelIteratorStream<>(Stream.parallelZip(iteratorEx(), iterB, iterC, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor),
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

        try {
            iterB = N.iterate(b);
            iterC = N.iterate(c);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        }

        // cancelUncompletedThreads is forwarded: the parallelZip overload without it hard-codes false, which dropped this stream's setting.
        return new ParallelIteratorStream<>(Stream.parallelZip(iteratorEx(), iterB, iterC, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction,
                maxThreadNum, cancelUncompletedThreads, asyncExecutor), false, null, maxThreadNum, splitStrategy, asyncExecutor, cancelUncompletedThreads,
                closeHandlersForNewStream());
    }

    /**
     * Returns a parallel stream whose elements are the result of applying {@code zipFunction} to
     * corresponding element pairs from this stream and stream {@code b}. The zip terminates when
     * the shorter of the two streams is exhausted. Pairing is done in parallel using
     * {@link Stream#parallelZip}.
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

        // cancelUncompletedThreads is forwarded: the parallelZip overload without it hard-codes false, which dropped this stream's setting.
        return new ParallelIteratorStream<>(Stream.parallelZip(this, b, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor), false, null,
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

        // cancelUncompletedThreads is forwarded: the parallelZip overload without it hard-codes false, which dropped this stream's setting.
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

        // cancelUncompletedThreads is forwarded: the parallelZip overload without it hard-codes false, which dropped this stream's setting.
        return new ParallelIteratorStream<>(Stream.parallelZip(this, b, c, zipFunction, maxThreadNum, cancelUncompletedThreads, asyncExecutor), false, null,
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

        // cancelUncompletedThreads is forwarded: the parallelZip overload without it hard-codes false, which dropped this stream's setting.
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
        //  assertNotClosed();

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
