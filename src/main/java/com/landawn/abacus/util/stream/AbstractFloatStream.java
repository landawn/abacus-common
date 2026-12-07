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

import java.util.Collection;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collector;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.FloatList;
import com.landawn.abacus.util.FloatSummaryStatistics;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.IndexedFloat;
import com.landawn.abacus.util.Joiner;
import com.landawn.abacus.util.KahanSummation;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.MutableLong;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.RateLimiter;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.function.FloatBiFunction;
import com.landawn.abacus.util.function.FloatBiPredicate;
import com.landawn.abacus.util.function.FloatBinaryOperator;
import com.landawn.abacus.util.function.FloatConsumer;
import com.landawn.abacus.util.function.FloatFunction;
import com.landawn.abacus.util.function.FloatPredicate;
import com.landawn.abacus.util.function.FloatTernaryOperator;
import com.landawn.abacus.util.function.FloatTriPredicate;
import com.landawn.abacus.util.function.ObjFloatConsumer;
import com.landawn.abacus.util.function.ToFloatFunction;

/**
 * Abstract base implementation of FloatStream providing common functionality for float stream operations.
 * This class serves as the foundation for concrete float stream implementations, offering intermediate
 * and terminal operations on sequences of primitive float values.
 *
 * <p>This implementation includes:</p>
 * <ul>
 * <li>Rate limiting and delay operations for controlling stream processing speed</li>
 * <li>Filtering, mapping, and transformation operations</li>
 * <li>Collection and aggregation operations with precision handling (using Kahan summation)</li>
 * <li>Sorting, reversing, and rotation operations</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Subclasses implement concrete stream behavior
 * FloatStream stream = FloatStream.of(1.0f, 2.0f, 3.0f);
 * stream.filter(f -> f > 1.5f).forEach(System.out::println);
 * }</pre>
 */
abstract class AbstractFloatStream extends FloatStream {

    /**
     * Constructs an AbstractFloatStream with the specified sorting state and close handlers.
     *
     * @param sorted whether the stream elements are in sorted order
     * @param closeHandlers collection of handlers to execute when the stream is closed
     */
    AbstractFloatStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);
    }

    @Override
    public FloatStream rateLimited(final RateLimiter rateLimiter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(rateLimiter, cs.rateLimiter);

        final FloatConsumer action = it -> rateLimiter.acquire();

        if (isParallel()) {
            //noinspection resource
            return sequential().onEach(action).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return onEach(action);
        }
    }

    @Override
    public FloatStream delay(final Duration duration) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(duration, cs.duration);

        final long millis = duration.toMillis();

        // deep review 2026-11-30 (round 12, D6): a negative duration is rejected (it was taken as no delay), as
        // Seq.delay(Duration) rejects it and with its message; the check closes this stream. Zero still means no delay.
        checkArgNotNegative(millis, cs.duration);

        if (millis == 0) {
            return this;
        }

        final FloatConsumer action = new FloatConsumer() {
            private boolean isFirst = true;

            @Override
            public void accept(final float it) {
                if (isFirst) {
                    isFirst = false;
                } else {
                    N.sleepUninterruptibly(millis);
                }
            }
        };

        if (isParallel()) {
            //noinspection resource
            return sequential().onEach(action).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return onEach(action);
        }
    }

    @Override
    public FloatStream debounce(Duration duration) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(duration, cs.duration);
        checkArgPositive(duration.toMillis(), cs.duration);

        if (isParallel()) {
            return psp(s -> s.debounce(duration));
        }

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new FloatIteratorEx() { //NOSONAR
            private final long durationNanos = TimeUnit.MILLISECONDS.toNanos(duration.toMillis());
            private float prev = 0; // the most recent element of the current burst, awaiting a quiet gap
            private boolean hasPrev = false;
            private long prevTime = 0;
            private float next = 0;
            private boolean hasNext = false;
            // deep review 2026-12-04 coordinator (round 2): set when the close check below ends the traversal, so that a later
            // hasNext() reports the end again instead of reading the source (and possibly emitting) once more.
            private boolean ended = false;

            @Override
            public boolean hasNext() {
                if (hasNext) {
                    return true;
                }

                if (ended) {
                    return false;
                }

                int superseded = 0;

                while (iter.hasNext()) {
                    final float val = iter.nextFloat();
                    // nanoTime, not currentTimeMillis: a monotonic clock, so wall-clock adjustments can't open or close the window.
                    final long now = System.nanoTime();

                    if (!hasPrev) {
                        prev = val;
                        prevTime = now;
                        hasPrev = true;
                    } else if (now - prevTime >= durationNanos) {
                        // prev was followed by a quiet gap >= duration -> emit it; val starts the next burst.
                        next = prev;
                        hasNext = true;
                        prev = val;
                        prevTime = now;
                        return true;
                    } else {
                        // val arrived within the quiet window -> it supersedes prev.
                        prev = val;
                        prevTime = now;

                        // deep review 2026-12-04 coordinator (from G12, G22): nothing to emit yet - as the scans of
                        // filter/dropWhile/mapPartial, stop once this stream is closed, checked once per
                        // SCAN_CLOSED_CHECK_INTERVAL superseded elements: a reader thread of a downstream buffered() or
                        // parallel stage runs this loop, and a burst from an endless source never ends it.
                        if ((++superseded & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractFloatStream.this.isClosed()) {
                            ended = true;
                            hasPrev = false; // the pending element is dropped with the rest of the traversal
                            return false;
                        }
                    }
                }

                // Source exhausted: the most recent pending element is always emitted.
                if (hasPrev) {
                    next = prev;
                    hasNext = true;
                    hasPrev = false;
                    return true;
                }

                return false;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return next;
            }
        }, isSorted());
    }

    @Override
    public FloatStream skipUntil(final FloatPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return dropWhile(t -> !predicate.test(t));
    }

    @Override
    public <T> Stream<T> flatMapArrayToObj(final FloatFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return flatMapToObj(t -> Stream.of(mapper.apply(t)));
        }

        // Sequential: read each mapped array in place instead of wrapping it in a Stream and an iterator per element.
        // Same source/mapper call sequence as flatMapToObj(t -> Stream.of(mapper.apply(t))), and the same close handlers.
        // Review 2026-11-26 (I4d, owner lifted the V6 exemption): closed flag + closeResource() as in ArrayFloatStream.flatMapArray(),
        // so an iterator obtained before close() stops instead of mapping and emitting the remaining elements after close.
        final FloatIteratorEx iter = iteratorEx();
        final ObjIteratorEx<T> mappedIter = new ObjIteratorEx<>() {
            private T[] cur = null;
            private int len = 0;
            private int idx = 0;
            // Set by closeResource(). Deliberately a plain field (no per-element volatile read): a close() from another
            // thread is seen on a best-effort basis.
            private boolean closed = false;

            @Override
            public boolean hasNext() {
                while (idx >= len && !closed) {
                    cur = null;

                    if (iter.hasNext()) {
                        // deep review 2026-11-30 G35 (S14): an upstream callback may close this stream inside iter.hasNext() (as
                        // IteratorFloatStream.distinct() and Seq.flatMapArray check): no element is read after that.
                        if (closed) {
                            break;
                        }

                        final float element = iter.nextFloat();

                        if (closed) { // closed while the element was taken (e.g. by an upstream callback): do not map it
                            break;
                        }

                        cur = mapper.apply(element);
                        len = N.len(cur);
                        idx = 0;
                    } else {
                        return false;
                    }
                }

                if (closed) {
                    // Closed before this call or by the mapper: drop the mapped array and stop.
                    cur = null;
                    idx = 0;
                    len = 0;
                    return false;
                }

                return true;
            }

            @Override
            public T next() throws NoSuchElementException {
                if (closed || (idx >= len && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T[] a = cur;
                final int i = idx;
                if (closed || a == null || i >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                idx = i + 1;
                if (i + 1 >= len) {
                    cur = null;
                }
                return a[i];
            }

            @Override
            public void closeResource() {
                // The mapped array is not cleared here: close() may come from another thread while next() reads it.
                closed = true;
            }
        };

        return newStream(mappedIter, false, null, mergeCloseHandlers(mappedIter::closeResource, closeHandlers(), true));
    }

    @Override
    public FloatStream mapPartial(final FloatFunction<OptionalFloat> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            //noinspection resource
            return mapToObj(mapper).psp(s -> s.filter(o -> AbstractStream.requireNonNullOptional(o, "OptionalFloat").isPresent()).mapToFloat(Fn.GET_AS_FLOAT));
        }

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new FloatIteratorEx() { //NOSONAR
            private float next = 0;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                if (hasNext) {
                    return true;
                }

                int fruitless = 0;

                while (iter.hasNext()) {
                    final OptionalFloat opt = AbstractStream.requireNonNullOptional(mapper.apply(iter.nextFloat()), "OptionalFloat");

                    if (opt.isPresent()) {
                        next = opt.get();
                        hasNext = true;
                        return true;
                    }

                    // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed - a reader
                    // thread of a downstream buffered() or parallel stage runs this scan, where nothing else stops it.
                    if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractFloatStream.this.isClosed()) {
                        return false;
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
                return next;
            }
        }, false);
    }

    @Override
    public FloatStream rangeMap(final FloatBiPredicate sameRange, final FloatBinaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(sameRange, cs.sameRange);
        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new FloatIteratorEx() { //NOSONAR
            private float left = 0, right = 0, next = 0;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                left = hasNext ? next : iter.nextFloat();
                right = left;

                hasNext = false;

                while (iter.hasNext()) {
                    next = iter.nextFloat();
                    hasNext = true;

                    if (sameRange.test(left, next)) {
                        right = next;
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return mapper.applyAsFloat(left, right);
            }
        }, false);
    }

    @Override
    public <T> Stream<T> rangeMapToObj(final FloatBiPredicate sameRange, final FloatBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(sameRange, cs.sameRange);
        checkArgNotNull(mapper, cs.mapper);

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private float left = 0, right = 0, next = 0;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                left = hasNext ? next : iter.nextFloat();
                right = left;

                hasNext = false;

                while (iter.hasNext()) {
                    next = iter.nextFloat();
                    hasNext = true;

                    if (sameRange.test(left, next)) {
                        right = next;
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return mapper.apply(left, right);
            }
        }, false, null);
    }

    @Override
    public Stream<FloatList> collapse(final FloatBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private float next = 0;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public FloatList next() throws NoSuchElementException {
                final float first = hasNext ? next : (next = iter.nextFloat());
                final FloatList result = new FloatList(9);
                result.add(first);

                hasNext = false;

                while (iter.hasNext()) {
                    final float previous = next;
                    next = iter.nextFloat();
                    hasNext = true;

                    if (collapsible.test(previous, next)) {
                        result.add(next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return result;
            }
        }, false, null);
    }

    @Override
    public FloatStream collapse(final FloatBiPredicate collapsible, final FloatBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new FloatIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private float next = 0;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                float res = hasNext ? next : (next = iter.nextFloat());

                hasNext = false;

                while (iter.hasNext()) {
                    final float previous = next;
                    next = iter.nextFloat();
                    hasNext = true;

                    if (collapsible.test(previous, next)) {
                        res = mergeFunction.applyAsFloat(res, next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return res;
            }
        }, false);
    }

    @Override
    public FloatStream collapse(final FloatTriPredicate collapsible, final FloatBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new FloatIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private float next = 0;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                final float first = hasNext ? next : (next = iter.nextFloat());
                float res = first;

                hasNext = false;

                while (iter.hasNext()) {
                    final float previous = next;
                    next = iter.nextFloat();
                    hasNext = true;

                    if (collapsible.test(first, previous, next)) {
                        res = mergeFunction.applyAsFloat(res, next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return res;
            }
        }, false);
    }

    @Override
    public FloatStream skip(final long n, final FloatConsumer onSkip) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNegative(n, cs.n);
        checkArgNotNull(onSkip, cs.onSkip);

        if (n == 0) {
            return this;
        }

        if (isParallel()) {
            // A skip is a prefix operation: run it on the sequential view (as rateLimited/delay do), so the remaining
            // elements keep encounter order and onSkip is called one element at a time, then restore this stream's
            // parallel settings for the downstream stages. The former parallel dropWhile stage emitted the kept
            // elements in completion order and serialised every element under its lock (about 6x slower) - C-133.
            //noinspection resource
            return sequential().skip(n, onSkip).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        }

        final FloatPredicate filter = new FloatPredicate() {
            final MutableLong cnt = MutableLong.of(n);

            @Override
            public boolean test(final float value) {
                return cnt.getAndDecrement() > 0;
            }
        };

        return dropWhile(filter, onSkip);
    }

    @Override
    public FloatStream filter(final FloatPredicate predicate, final FloatConsumer onDrop) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(onDrop, cs.onDrop);

        return filter(value -> {
            if (!predicate.test(value)) {
                onDrop.accept(value);
                return false;
            }

            return true;
        });
    }

    @Override
    public FloatStream dropWhile(final FloatPredicate predicate, final FloatConsumer onDrop) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);
        checkArgNotNull(onDrop, cs.onDrop);

        return dropWhile(value -> {
            if (predicate.test(value)) {
                onDrop.accept(value);
                return true;
            }

            return false;
        });
    }

    @Override
    public FloatStream step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1) {
            return skip(0);
        }

        final long skip = step - 1;
        final FloatIteratorEx iter = iteratorEx();

        final FloatIterator floatIterator = new FloatIteratorEx() {
            // The gap is skipped on the way *in* to the next element, not on the way out of the previous one (as in
            // Seq.step). Skipping eagerly inside nextFloat() made step(n).first()/limit(k) pull the whole trailing gap
            // from the source - unbounded work or blocking on an infinite/timed source - and fail on elements never needed.
            private long remainingGap = 0;
            private final long[] gapLeft = new long[1];
            // deep review 2026-11-30 (round 8, T-2): see skipGap(); looked up once, it is too slow for the per-gap path.
            private final boolean resumableUpstream = ObjIteratorEx.skipKind(iter) != ObjIteratorEx.SKIP_BY_OWN_ADVANCE;

            @Override
            public boolean hasNext() {
                if (remainingGap != 0 && !skipGap()) {
                    return false;
                }

                return iter.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (remainingGap != 0 && !skipGap()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float next = iter.nextFloat();
                remainingGap = skip;
                return next;
            }

            // deep review 2026-11-30 (round 8, T-2): as Stream.step (round 7, step) and Seq.step, a call retried after a
            // source failure inside the gap skips the unfinished rest of it. (Formerly the gap was dropped before a
            // non-atomic advance: the retried call skipped nothing more, and every later element came from a shifted
            // stride.) The gap is still skipped by ONE call into the upstream, which reads exactly what its own advance(n)
            // reads and reports how much of the gap is left: an array or another failure-atomic upstream advances in bulk,
            // a plain FloatIterator counts its skipped elements in its wrapper's own loop, map/filter/... keep their
            // nextFloat() loop, now counted. An upstream with an advance(n) of its own and no resumable one (cycled(), a
            // sorted/reversed/top result, a conversion such as asXxxStream(), ... - see ObjIteratorEx.skipKind) is skipped
            // by that advance exactly as before: one call per gap, a failure drops the gap unless the upstream is
            // failure-atomic. The "is there a gap" test stays here, in the per-element path; gapLeft is written and read
            // only after a failure.
            private boolean skipGap() {
                if ((remainingGap > SCAN_CLOSED_CHECK_INTERVAL || remainingGap < 0) && !skipLongGap()) {
                    return false; // round 21: see skipLongGap()
                }

                if (resumableUpstream) {
                    try {
                        iter.advanceResumably(remainingGap, gapLeft);
                    } catch (final Throwable e) {
                        remainingGap = gapLeft[0];
                        throw e;
                    }

                    remainingGap = 0;
                } else {
                    final long gap = remainingGap;

                    if (!iter.supportsFailureAtomicAdvance()) {
                        // A failing non-atomic advance leaves an unknown position: never re-skip the gap on a retry.
                        remainingGap = 0;
                    }

                    // Bulk advance, never element by element: such an upstream (a materialized result, say) advances
                    // without reading the skipped elements.
                    iter.advance(gap);
                    remainingGap = 0;
                }

                return true;
            }

            // deep review 2026-11-30 (round 21): a gap of more than SCAN_CLOSED_CHECK_INTERVAL elements over an
            // upstream that skips by reading them (not failure-atomic, and skipped by next() or resumably; an upstream
            // with an advance(n) of its own is still skipped by it in one call) is skipped in parts, and after each
            // part this method checks whether this stream has been closed - a reader thread of a downstream buffered()
            // or parallel stage runs the skip, where nothing else stops it (step(n) with a huge n over an endless
            // source read on for ever after close()) - and whether the source has ended. Either latches remainingGap =
            // -1: the stream has ended, and the source is not asked again. A part is SCAN_CLOSED_CHECK_INTERVAL
            // elements and doubles after every SCAN_CLOSED_CHECK_INTERVAL parts, so that an upstream that skips without
            // reading (and does not say it is failure-atomic) still takes only a few thousand parts for a gap of
            // Long.MAX_VALUE. A failure inside a part leaves the rest of the gap for the next call, as for a whole gap.
            // Returns false if the stream has ended.
            private boolean skipLongGap() {
                if (remainingGap < 0) {
                    return false;
                }

                if (!resumableUpstream) {
                    return true;
                }

                long part = SCAN_CLOSED_CHECK_INTERVAL;
                long parts = 0;
                // The first part ends where the rest of the gap is a multiple of SCAN_CLOSED_CHECK_INTERVAL, the later
                // ones are multiples of it: the walk of the default advanceResumably(..) re-checks at those points
                // whether the upstream has become failure-atomic (round 7), so it switches to its bulk advance where it
                // did before.
                long next = remainingGap & (SCAN_CLOSED_CHECK_INTERVAL - 1);

                if (next == 0) {
                    next = part;
                }

                while (remainingGap > next && !iter.supportsFailureAtomicAdvance()) {
                    final long rest = remainingGap - next;

                    try {
                        iter.advanceResumably(next, gapLeft);
                    } catch (final Throwable e) {
                        remainingGap = rest + gapLeft[0];
                        throw e;
                    }

                    remainingGap = rest;

                    if (AbstractFloatStream.this.isClosed() || !iter.hasNext()) {
                        remainingGap = -1;
                        return false;
                    }

                    if ((++parts & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && part <= Long.MAX_VALUE / 2) {
                        part <<= 1;
                    }

                    next = part;
                }

                return true;
            }
        };

        return newStream(floatIterator, isSorted());
    }

    @Override
    public FloatStream scan(final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new FloatIteratorEx() { //NOSONAR
            private float res = 0;
            private boolean isFirst = true;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (isFirst) {
                    res = iter.nextFloat();
                    isFirst = false;
                    return res;
                } else {
                    return (res = accumulator.applyAsFloat(res, iter.nextFloat()));
                }
            }
        }, false);
    }

    @Override
    public FloatStream scan(final float init, final FloatBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new FloatIteratorEx() { //NOSONAR
            private float res = init;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return (res = accumulator.applyAsFloat(res, iter.nextFloat()));
            }
        }, false);
    }

    @Override
    public FloatStream scan(final float init, final boolean initIncluded, final FloatBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (!initIncluded) {
            return scan(init, accumulator);
        }

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new FloatIteratorEx() { //NOSONAR
            private boolean isFirst = true;
            private float res = init;

            @Override
            public boolean hasNext() {
                return isFirst || iter.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (isFirst) {
                    isFirst = false;
                    return init;
                }

                return (res = accumulator.applyAsFloat(res, iter.nextFloat()));
            }
        }, false);
    }

    @Override
    public FloatStream top(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return limit(0);
        }

        return top(n, FLOAT_COMPARATOR);
    }

    @Override
    public FloatStream intersection(final Collection<?> c) throws IllegalStateException {
        assertNotClosed();

        IntCountMap counts = null;
        long total = 0;

        try {
            if (N.notEmpty(c)) {
                if (c instanceof Multiset<?> ms) {
                    final int expected = ms.countOfDistinctElements();

                    for (final Multiset.Entry<?> entry : ms.entrySet()) {
                        final int count = entry.count();

                        if (count > 0 && entry.element() instanceof Float v) {
                            if (counts == null) {
                                counts = new IntCountMap(expected);
                            }

                            counts.add(Float.floatToIntBits(v), count);
                            total += count;
                        }
                    }
                } else {
                    final int expected = c.size() >> 1;

                    for (final Object e : c) {
                        if (e instanceof Float v) {
                            if (counts == null) {
                                counts = new IntCountMap(expected);
                            }

                            counts.add(Float.floatToIntBits(v), 1L);
                            total++;
                        }
                    }
                }
            }
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }

        return newStream(createIntersectionIterator(this, iteratorEx(), counts, total), isSorted());
    }

    private static FloatIteratorEx createIntersectionIterator(final AbstractFloatStream owner, final FloatIteratorEx iter, final IntCountMap counts,
            final long initialRemaining) {
        final class IntersectionIterator extends FloatIteratorEx { //NOSONAR
            // deep review 2026-12-04 G35 (as G22-1): the stream intersection(..) was called on. Its isClosed() is asked
            // once per SCAN_CLOSED_CHECK_INTERVAL elements read without a match, as filter(..) does (round 19 of the
            // 2026-11-30 review; Stream.intersection is built on filter): a reader thread of a downstream buffered() or
            // parallel stage inside this scan of an endless source read on for ever after close(). Once that check has
            // seen the close, the traversal has ended: the state is released and the source is not asked again.
            private AbstractFloatStream ownerStream;
            private FloatIteratorEx sourceIter;
            private IntCountMap targetCounts;
            private long remaining;
            private float next;
            private boolean hasNext;

            IntersectionIterator(final AbstractFloatStream ownerStream, final FloatIteratorEx sourceIter, final IntCountMap targetCounts,
                    final long remaining) {
                this.ownerStream = ownerStream;
                this.sourceIter = sourceIter;
                this.targetCounts = remaining > 0 ? targetCounts : null;
                this.remaining = remaining;
            }

            @Override
            public boolean hasNext() {
                if (!hasNext && sourceIter != null) {
                    if (remaining > 0) {
                        scan: for (;;) {
                            // The close check runs between batches of SCAN_CLOSED_CHECK_INTERVAL pulls, outside the inner
                            // loop: a counter tested inside this loop measured +12-32% on a scan that never matches, the
                            // batches +3-17% (same JVM, interleaved).
                            for (int k = 0; k < SCAN_CLOSED_CHECK_INTERVAL; k++) {
                                if (!sourceIter.hasNext()) {
                                    break scan;
                                }

                                final float val = sourceIter.nextFloat();

                                if (targetCounts.removeOne(Float.floatToIntBits(val))) {
                                    if (--remaining == 0) {
                                        targetCounts = null;
                                    }

                                    next = val;
                                    hasNext = true;
                                    return true;
                                }
                            }

                            if (ownerStream.isClosed()) {
                                break;
                            }
                        }
                    } else {
                        // deep review 2026-11-30 G35: nothing can match any more (the collection had no Float, or every
                        // occurrence has been matched). The rest of the source is still consumed until it reports no
                        // more elements, as before, but by bulk advance: sources without a bulk advance() (map, onEach,
                        // filter ...) read it element by element exactly as the former loop did, array-backed ones
                        // skip it in O(1).
                        // deep review 2026-12-04 G35 (as G22-1): a source that is not failure-atomic (one that reads what it
                        // skips) is advanced SCAN_CLOSED_CHECK_INTERVAL elements at a time, and the walk stops once this
                        // stream has been closed, as the scan above. The check follows a bulk advance too: an endless
                        // failure-atomic source (cycled() once its first round is cached) is never exhausted by it.
                        while (sourceIter.hasNext()) {
                            if (sourceIter.supportsFailureAtomicAdvance()) {
                                sourceIter.advance(Long.MAX_VALUE);
                            } else {
                                sourceIter.advance(SCAN_CLOSED_CHECK_INTERVAL);
                            }

                            if (ownerStream.isClosed()) {
                                break;
                            }
                        }
                    }

                    ownerStream = null;
                    sourceIter = null;
                    targetCounts = null;
                }

                return hasNext;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return next;
            }
        }

        return new IntersectionIterator(owner, iter, counts, initialRemaining);
    }

    @Override
    public FloatStream difference(final Collection<?> c) throws IllegalStateException {
        assertNotClosed();

        IntCountMap counts = null;
        long total = 0;

        try {
            if (N.notEmpty(c)) {
                if (c instanceof Multiset<?> ms) {
                    final int expected = ms.countOfDistinctElements();

                    for (final Multiset.Entry<?> entry : ms.entrySet()) {
                        final int count = entry.count();

                        if (count > 0 && entry.element() instanceof Float v) {
                            if (counts == null) {
                                counts = new IntCountMap(expected);
                            }

                            counts.add(Float.floatToIntBits(v), count);
                            total += count;
                        }
                    }
                } else {
                    final int expected = c.size() >> 1;

                    for (final Object e : c) {
                        if (e instanceof Float v) {
                            if (counts == null) {
                                counts = new IntCountMap(expected);
                            }

                            counts.add(Float.floatToIntBits(v), 1L);
                            total++;
                        }
                    }
                }
            }
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }

        final FloatIteratorEx iter = iteratorEx();

        if (total == 0) {
            return newStream(iter, isSorted());
        }

        return newStream(createDifferenceIterator(this, iter, counts, total), isSorted());
    }

    private static FloatIteratorEx createDifferenceIterator(final AbstractFloatStream owner, final FloatIteratorEx iter, final IntCountMap counts,
            final long initialRemaining) {
        final class DifferenceIterator extends FloatIteratorEx { //NOSONAR
            // deep review 2026-12-04 G35 (from G31, shape of G27): the stream difference(..) was called on. Its isClosed() is
            // asked once per SCAN_CLOSED_CHECK_INTERVAL removed elements, as filter(..) does (Stream.difference is built on
            // it): the removals are bounded by c's counts only, and a Multiset count can be up to 2^31 - 1, so a reader
            // thread of a downstream buffered() or parallel stage (or a hasNext() after close()) read that many elements
            // after close(). The check rides on remaining (each time it reaches a multiple of the interval): a counter of
            // its own in this loop cost 20-30% on a run of removed elements. Once the close is seen, the state is released
            // and the source is not asked again.
            private AbstractFloatStream ownerStream;
            private FloatIteratorEx sourceIter;
            private IntCountMap targetCounts;
            private long remaining;
            // whether the removals planned make at least one full close-check interval (see hasNext())
            private final boolean closeCheckAtEnd;
            private float next;
            private boolean hasNext;

            DifferenceIterator(final AbstractFloatStream ownerStream, final FloatIteratorEx sourceIter, final IntCountMap targetCounts, final long remaining) {
                this.ownerStream = ownerStream;
                this.sourceIter = sourceIter;
                this.targetCounts = targetCounts;
                this.remaining = remaining;
                this.closeCheckAtEnd = remaining >= SCAN_CLOSED_CHECK_INTERVAL;
            }

            @Override
            public boolean hasNext() {
                if (!hasNext && sourceIter != null) {
                    while (sourceIter.hasNext()) {
                        final float val = sourceIter.nextFloat();

                        if (remaining > 0 && targetCounts.removeOne(Float.floatToIntBits(val))) {
                            if ((--remaining & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0) {
                                if (remaining == 0) {
                                    targetCounts = null;
                                }

                                // deep review 2026-12-04 coordinator (round 2): checked also when this removal was the last one
                                // (remaining == 0) of at least a full interval of removals: such a run that ended at a multiple of the
                                // interval hid a close. A shorter run is not cut short, as before.
                                if ((remaining != 0 || closeCheckAtEnd) && ownerStream.isClosed()) {
                                    break;
                                }
                            }

                            continue;
                        }

                        next = val;
                        hasNext = true;
                        return true;
                    }

                    ownerStream = null;
                    sourceIter = null;
                    targetCounts = null;
                }

                return hasNext;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return next;
            }
        }

        return new DifferenceIterator(owner, iter, counts, initialRemaining);
    }

    @Override
    public FloatStream symmetricDifference(final Collection<? extends Float> c) throws IllegalStateException {
        assertNotClosed();

        IntCountMap counts = null;
        long initialNullCount = 0;
        long total = 0;

        // N.notEmpty(c) calls c.isEmpty(), which may throw too: close the stream on that failure as well (review 2026-11-26).
        try {
            if (N.notEmpty(c)) {
                if (c instanceof Multiset<?> ms) {
                    final int expected = ms.countOfDistinctElements();

                    for (final Multiset.Entry<?> entry : ms.entrySet()) {
                        final int count = entry.count();

                        if (count <= 0) {
                            continue;
                        }

                        final Object elem = entry.element();

                        if (elem == null) {
                            initialNullCount += count;
                        } else {
                            if (counts == null) {
                                counts = new IntCountMap(expected);
                            }

                            counts.add(Float.floatToIntBits((Float) elem), count);
                        }

                        total += count;
                    }
                } else {
                    final int expected = c.size() >> 1;

                    for (final Float e : c) {
                        if (e == null) {
                            initialNullCount++;
                        } else {
                            if (counts == null) {
                                counts = new IntCountMap(expected);
                            }

                            counts.add(Float.floatToIntBits(e), 1L);
                        }

                        total++;
                    }
                }
            }
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }

        final FloatIteratorEx iter = iteratorEx();

        if (total == 0) {
            // deep review 2026-11-27 (coordinator, as G36-2): nothing to remove or append, so the result is this stream's
            // elements as they are and keeps its sorted state.
            return newStream(iter, isSorted());
        }

        return newStream(createSymmetricDifferenceIterator(this, iter, c, counts, initialNullCount, total), false);
    }

    // Extracted static factory: its local class receives all state through its constructor (no captured locals), so javac adds
    // no outer-this or synthetic val$ count-map/collection fields that clearAll() could not release.
    private static FloatIteratorEx createSymmetricDifferenceIterator(final AbstractFloatStream owner, final FloatIteratorEx iter,
            final Collection<? extends Float> c, final IntCountMap targetCounts, final long startNullCount, final long initialRemaining) {
        // Inline two-phase iterator avoids .append(), which would close this stream before emitting elements from c.
        final class SymmetricDifferenceIterator extends FloatIteratorEx { //NOSONAR
            // deep review 2026-12-04 G35 (from G31, shape of G27): the stream symmetricDifference(..) was called on, asked
            // once per SCAN_CLOSED_CHECK_INTERVAL source elements removed against c's counts, as in difference(..) (the
            // check rides on remaining). Once it has been closed, the traversal has ended: the collection's remaining
            // elements are not emitted either, and the state is released.
            private AbstractFloatStream ownerStream;
            private FloatIteratorEx sourceIter;
            private Collection<? extends Float> right;
            private IntCountMap remainingCounts;
            private long nullCount;
            private long nonNullRemaining;
            private long remaining;
            // whether the removals planned make at least one full close-check interval (see hasNext())
            private final boolean closeCheckAtEnd;
            private java.util.Iterator<? extends Float> rightIter;
            private java.util.Iterator<? extends Multiset.Entry<? extends Float>> rightEntryIter;
            private boolean pendingNull;
            private float pendingFloat;
            private int pendingCount;
            private boolean drainingSource = true;
            private float next;
            private boolean hasNext;

            SymmetricDifferenceIterator(final AbstractFloatStream ownerStream, final FloatIteratorEx sourceIter, final Collection<? extends Float> right,
                    final IntCountMap remainingCounts, final long nullCount, final long remaining) {
                this.ownerStream = ownerStream;
                this.sourceIter = sourceIter;
                this.right = right;
                this.nullCount = nullCount;
                this.nonNullRemaining = remaining - nullCount;
                this.remainingCounts = this.nonNullRemaining > 0 ? remainingCounts : null;
                this.remaining = remaining;
                this.closeCheckAtEnd = remaining >= SCAN_CLOSED_CHECK_INTERVAL;
            }

            private void clearAll() {
                ownerStream = null;
                sourceIter = null;
                right = null;
                remainingCounts = null;
                rightIter = null;
                rightEntryIter = null;
                pendingCount = 0;
            }

            @Override
            public boolean hasNext() {
                if (hasNext) {
                    return true;
                }

                if (drainingSource) {
                    while (sourceIter.hasNext()) {
                        final float val = sourceIter.nextFloat();

                        if (remainingCounts != null && remainingCounts.removeOne(Float.floatToIntBits(val))) {
                            if (--nonNullRemaining == 0) {
                                remainingCounts = null;
                            }

                            if ((--remaining & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0) {
                                if (remaining == 0) {
                                    right = null;
                                }

                                // deep review 2026-12-04 coordinator (round 2): checked also when this removal was the last one
                                // (remaining == 0) of at least a full interval of removals: such a run that ended at a multiple of the
                                // interval hid a close. A shorter run is not cut short, as before.
                                if ((remaining != 0 || closeCheckAtEnd) && ownerStream.isClosed()) {
                                    drainingSource = false;
                                    clearAll();
                                    return false;
                                }
                            }

                            continue;
                        }

                        next = val;
                        hasNext = true;
                        return true;
                    }

                    drainingSource = false;
                    sourceIter = null;
                    // deep review 2026-12-04 coordinator (round 2): ownerStream is kept (released by clearAll()) so that the
                    // scan of the right-hand input below, which skips the entries the source has already matched, sees a close.

                    if (remaining > 0) {
                        if (right instanceof Multiset<?>) {
                            @SuppressWarnings("unchecked")
                            final Multiset<? extends Float> ms = (Multiset<? extends Float>) right;
                            rightEntryIter = ms.entrySet().iterator();
                        } else {
                            rightIter = right.iterator();
                        }

                        right = null;
                    } else {
                        clearAll();
                        return false;
                    }
                }

                int scanned = 0; // right-hand entries read by this call: all but the last one are skipped

                if (pendingCount > 0 || rightEntryIter != null) {
                    while (pendingCount > 0 || (rightEntryIter != null && remaining > 0 && rightEntryIter.hasNext())) {
                        if (pendingCount == 0) {
                            if ((++scanned & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && ownerStream.isClosed()) {
                                clearAll();
                                return false;
                            }

                            final Multiset.Entry<? extends Float> entry = rightEntryIter.next();
                            final int entryCount = entry.count();

                            if (entryCount <= 0) {
                                continue;
                            }

                            final Float elem = entry.element();

                            if (elem == null) {
                                if (nullCount <= 0) {
                                    continue;
                                }

                                final int take = (int) Math.min(entryCount, nullCount);
                                nullCount -= take;
                                remaining -= take;
                                pendingNull = true;
                                pendingCount = take;
                            } else {
                                final float f = elem;
                                final int bits = Float.floatToIntBits(f);
                                final long avail = remainingCounts != null ? remainingCounts.getCount(bits) : 0L;

                                if (avail <= 0) {
                                    continue;
                                }

                                final int take = (int) Math.min(entryCount, avail);
                                remainingCounts.remove(bits, take);
                                remaining -= take;
                                pendingNull = false;
                                pendingFloat = f;
                                pendingCount = take;
                            }

                            if (remaining == 0) {
                                remainingCounts = null;
                                rightEntryIter = null;
                            }
                        }

                        pendingCount--;
                        next = pendingNull ? ToFloatFunction.UNBOX.applyAsFloat(null) : pendingFloat;
                        hasNext = true;
                        return true;
                    }

                    clearAll();
                } else if (rightIter != null) {
                    while (remaining > 0 && rightIter.hasNext()) {
                        if ((++scanned & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && ownerStream.isClosed()) {
                            clearAll();
                            return false;
                        }

                        final Float e = rightIter.next();

                        if (e == null) {
                            if (nullCount > 0) {
                                nullCount--;

                                if (--remaining == 0) {
                                    clearAll();
                                }

                                next = ToFloatFunction.UNBOX.applyAsFloat(null);
                                hasNext = true;
                                return true;
                            }
                        } else {
                            final float f = e;

                            if (remainingCounts != null && remainingCounts.removeOne(Float.floatToIntBits(f))) {
                                if (--remaining == 0) {
                                    clearAll();
                                }

                                next = f;
                                hasNext = true;
                                return true;
                            }
                        }
                    }

                    clearAll();
                }

                return false;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return next;
            }
        }

        return new SymmetricDifferenceIterator(owner, iter, c, targetCounts, startNullCount, initialRemaining);
    }

    // Keyed by Float.floatToIntBits(v): preserves Float.equals semantics (-0.0f != +0.0f and all NaNs canonicalized).
    private static final class IntCountMap {
        private static final int MAX_TABLE_CAPACITY = 1 << 29;
        private static final int MAX_PROBES = 64;

        private long zeroCount;
        private int[] keys;
        private long[] counts;
        private int size;
        private int threshold;
        private Map<Integer, MutableLong> fallback;

        IntCountMap(final int expectedDistinct) {
            final int cap = tableSizeFor(expectedDistinct);
            keys = new int[cap];
            counts = new long[cap];
            threshold = (cap >> 1) + (cap >> 2);
        }

        private static int tableSizeFor(final int expectedDistinct) {
            // Review 2026-11-28: no lower clamp, so up to 12 expected keys get the 16-slot table (a clamp of 16 always
            // grew it to 32, since 16 slots hold at most 12 before the 3/4 threshold).
            final int clamped = Math.min(expectedDistinct, 256);
            int cap = 16;

            while (cap < MAX_TABLE_CAPACITY && (cap >> 1) + (cap >> 2) < clamped) {
                cap <<= 1;
            }

            return cap;
        }

        private static int mix(int x) {
            x ^= x >>> 16;
            x *= 0x7feb352d;
            x ^= x >>> 15;
            x *= 0x846ca68b;
            return x ^ (x >>> 16);
        }

        void add(final int key, final long delta) {
            if (key == 0) {
                zeroCount += delta;
                return;
            }

            if (fallback != null) {
                final MutableLong c = fallback.get(key);

                if (c == null) {
                    fallback.put(key, MutableLong.of(delta));
                } else {
                    c.setValue(c.value() + delta);
                }

                return;
            }

            final int[] ks = keys;
            final int mask = ks.length - 1;
            int slot = mix(key) & mask;
            int probes = 0;

            while (true) {
                final int existing = ks[slot];

                if (existing == 0) {
                    ks[slot] = key;
                    counts[slot] = delta;

                    if (++size >= threshold) {
                        grow();
                    }

                    return;
                }

                if (existing == key) {
                    counts[slot] += delta;
                    return;
                }

                if (++probes >= MAX_PROBES) {
                    if (size >= (ks.length >> 2) && ks.length < MAX_TABLE_CAPACITY) {
                        grow();
                        add(key, delta);
                        return;
                    }

                    migrateToFallback();
                    add(key, delta);
                    return;
                }

                slot = (slot + 1) & mask;
            }
        }

        boolean removeOne(final int key) {
            if (key == 0) {
                if (zeroCount > 0) {
                    zeroCount--;
                    return true;
                }

                return false;
            }

            if (fallback != null) {
                final MutableLong c = fallback.get(key);

                if (c == null || c.value() <= 0) {
                    return false;
                }

                final long nextVal = c.value() - 1;

                if (nextVal == 0) {
                    fallback.remove(key);
                } else {
                    c.setValue(nextVal);
                }

                return true;
            }

            final int[] ks = keys;
            final int mask = ks.length - 1;
            int slot = mix(key) & mask;

            while (true) {
                final int existing = ks[slot];

                if (existing == 0) {
                    return false;
                }

                if (existing == key) {
                    final long avail = counts[slot];

                    if (avail > 0) {
                        counts[slot] = avail - 1;
                        return true;
                    }

                    return false;
                }

                slot = (slot + 1) & mask;
            }
        }

        long getCount(final int key) {
            if (key == 0) {
                return zeroCount;
            }

            if (fallback != null) {
                final MutableLong c = fallback.get(key);
                return c == null ? 0L : c.value();
            }

            final int[] ks = keys;
            final int mask = ks.length - 1;
            int slot = mix(key) & mask;

            while (true) {
                final int existing = ks[slot];

                if (existing == 0) {
                    return 0L;
                }

                if (existing == key) {
                    return counts[slot];
                }

                slot = (slot + 1) & mask;
            }
        }

        void remove(final int key, final long delta) {
            if (key == 0) {
                zeroCount = delta >= zeroCount ? 0L : zeroCount - delta;
                return;
            }

            if (fallback != null) {
                final MutableLong c = fallback.get(key);

                if (c != null) {
                    final long nextVal = c.value() - delta;

                    if (nextVal <= 0) {
                        fallback.remove(key);
                    } else {
                        c.setValue(nextVal);
                    }
                }

                return;
            }

            final int[] ks = keys;
            final int mask = ks.length - 1;
            int slot = mix(key) & mask;

            while (true) {
                final int existing = ks[slot];

                if (existing == 0) {
                    return;
                }

                if (existing == key) {
                    final long avail = counts[slot];
                    counts[slot] = delta >= avail ? 0L : avail - delta;
                    return;
                }

                slot = (slot + 1) & mask;
            }
        }

        private void grow() {
            final int[] oldKeys = keys;
            final long[] oldCounts = counts;

            if (oldKeys.length >= MAX_TABLE_CAPACITY) {
                migrateToFallback();
                return;
            }

            final int newCap = oldKeys.length << 1;
            final int[] nextKeys = new int[newCap];
            final long[] nextCounts = new long[newCap];
            final int mask = newCap - 1;

            for (int i = 0; i < oldKeys.length; i++) {
                final int k = oldKeys[i];

                if (k != 0) {
                    int slot = mix(k) & mask;

                    while (nextKeys[slot] != 0) {
                        slot = (slot + 1) & mask;
                    }

                    nextKeys[slot] = k;
                    nextCounts[slot] = oldCounts[i];
                }
            }

            keys = nextKeys;
            counts = nextCounts;
            threshold = (newCap >> 1) + (newCap >> 2);
        }

        private void migrateToFallback() {
            final Map<Integer, MutableLong> map = N.newHashMap(size + 16);
            final int[] oldKeys = keys;
            final long[] oldCounts = counts;

            for (int i = 0; i < oldKeys.length; i++) {
                final int k = oldKeys[i];

                if (k != 0 && oldCounts[i] > 0) {
                    map.put(k, MutableLong.of(oldCounts[i]));
                }
            }

            keys = null;
            counts = null;
            fallback = map;
        }
    }

    @Override
    public FloatStream reversed() throws IllegalStateException {
        assertNotClosed();

        return newStream(reversedIterator(this), false);
    }

    private static FloatIteratorEx reversedIterator(final AbstractFloatStream source) {
        return new FloatIteratorEx() { //NOSONAR
            private AbstractFloatStream src; // set by bind(..)
            private boolean initialized = false;

            private float[] elements;
            private int fromIndex = 0;
            private int toIndex = 0;

            private int cursor = 0;

            @Override
            public boolean hasNext() {
                if (!initialized) {
                    init();
                }

                return cursor > fromIndex;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!initialized) {
                    init();
                }

                if (cursor <= fromIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float ret = elements[--cursor];

                if (cursor == fromIndex) {
                    elements = null;
                }

                return ret;
            }

            @Override
            public long count() {
                if (!initialized) {
                    init();
                }

                final long ret = cursor - fromIndex;
                cursor = fromIndex;
                elements = null;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                if (!initialized) {
                    init();
                }

                cursor = n < cursor - fromIndex ? cursor - (int) n : fromIndex;

                if (cursor == fromIndex) {
                    elements = null;
                }
            }

            @Override
            public float[] toArray() {
                if (!initialized) {
                    init();
                }

                final int len = cursor - fromIndex;

                if (len <= 0) {
                    elements = null;
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final float[] a = new float[len];

                for (int i = 0; i < len; i++) {
                    a[i] = elements[cursor - i - 1];
                }

                cursor = fromIndex;
                elements = null;

                return a;
            }

            @Override
            public FloatList toList() {
                // Exactly sized copy (used by toFloatList()) instead of the inherited element-by-element growth.
                return FloatList.of(toArray());
            }

            private void init() {
                if (!initialized) {
                    final Tuple3<float[], Integer, Integer> tp = src.arrayForIntermediateOp();

                    fromIndex = tp._2;
                    toIndex = tp._3;
                    elements = fromIndex < toIndex ? tp._1 : null;

                    cursor = toIndex;
                    // Set only after the load succeeds (r129 set it first): a failed upstream load leaves this iterator
                    // uninitialized, so a retry fails again instead of running on the unloaded null array (NPE).
                    initialized = true;
                    src = null;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            FloatIteratorEx bind(final AbstractFloatStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public FloatStream rotated(final int distance) throws IllegalStateException {
        assertNotClosed();

        if (distance == 0) {
            return this;
        }

        return newStream(rotatedIterator(this, distance), false);
    }

    private static FloatIteratorEx rotatedIterator(final AbstractFloatStream source, final int distance) {
        return new FloatIteratorEx() { //NOSONAR
            private AbstractFloatStream src; // set by bind(..)
            private boolean initialized = false;

            private float[] elements;
            private int fromIndex = -1;
            private int toIndex = -1;

            private int len;
            private int start;
            private int cnt = 0;

            @Override
            public boolean hasNext() {
                if (!initialized) {
                    init();
                }

                return cnt < len;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // 0 <= start + cnt < 2 * len here, so a conditional subtraction replaces the per-element modulo.
                final long position = (long) start + cnt++;
                final float ret = elements[(int) (position < len ? position : position - len) + fromIndex];

                if (cnt >= len) {
                    elements = null;
                }

                return ret;
            }

            @Override
            public long count() {
                if (!initialized) {
                    init();
                }

                final long ret = len - cnt;
                cnt = len;
                elements = null;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                if (!initialized) {
                    init();
                }

                cnt = n < len - cnt ? cnt + (int) n : len;

                if (cnt >= len) {
                    elements = null;
                }
            }

            @Override
            public float[] toArray() {
                if (!initialized) {
                    init();
                }

                if (cnt >= len) {
                    elements = null;
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final int remaining = len - cnt;
                final float[] a = new float[remaining];

                // The remaining rotated elements are at most two contiguous runs of the backing range:
                // [head, len) followed by [0, remaining - headLength). Copy each run in bulk.
                final long first = (long) start + cnt;
                final int head = (int) (first < len ? first : first - len);
                final int headLength = Math.min(len - head, remaining);

                System.arraycopy(elements, fromIndex + head, a, 0, headLength);
                System.arraycopy(elements, fromIndex, a, headLength, remaining - headLength);

                cnt = len;
                elements = null;

                return a;
            }

            @Override
            public FloatList toList() {
                // Exactly sized copy (used by toFloatList()) instead of the inherited element-by-element growth.
                return FloatList.of(toArray());
            }

            private void init() {
                if (!initialized) {
                    final Tuple3<float[], Integer, Integer> tp = src.arrayForIntermediateOp();

                    fromIndex = tp._2;
                    toIndex = tp._3;
                    len = toIndex - fromIndex;
                    elements = len > 0 ? tp._1 : null;

                    if (len > 0) {
                        start = distance % len;

                        if (start < 0) {
                            start += len;
                        }

                        start = len - start;
                    }

                    // Set only after the load succeeds (r129 set it first): a failed upstream load leaves this iterator
                    // uninitialized, so a retry fails again instead of silently reporting an empty stream.
                    initialized = true;
                    src = null;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            FloatIteratorEx bind(final AbstractFloatStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public FloatStream shuffled(final Random random) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(random, cs.random);

        return lazyLoad(a -> {
            N.shuffle(a, random);
            return a;
        }, false);
    }

    @Override
    public FloatStream sorted() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            // return newStream(iteratorEx(), isSorted());
            return this;
        }

        return lazyLoad(a -> {
            if (isParallel()) {
                N.parallelSort(a);
            } else {
                N.sort(a);
            }

            return a;
        }, true);
    }

    @Override
    public FloatStream reverseSorted() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return reversed();
        }

        return newStream(reverseSortedIterator(this, isParallel()), false);
    }

    private static FloatIteratorEx reverseSortedIterator(final AbstractFloatStream source, final boolean parallel) {
        return new FloatIteratorEx() { //NOSONAR
            private AbstractFloatStream src; // set by bind(..)
            private boolean initialized = false;
            private float[] aar;
            private int cursor;

            @Override
            public boolean hasNext() {
                if (!initialized) {
                    init();
                }

                return cursor > 0;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!initialized) {
                    init();
                }

                if (cursor <= 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float ret = aar[--cursor];

                if (cursor == 0) {
                    aar = null;
                }

                return ret;
            }

            @Override
            public long count() {
                if (!initialized) {
                    init();
                }

                final long ret = cursor;
                cursor = 0;
                aar = null;
                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                if (!initialized) {
                    init();
                }

                cursor = n < cursor ? cursor - (int) n : 0;

                if (cursor == 0) {
                    aar = null;
                }
            }

            @Override
            public float[] toArray() {
                if (!initialized) {
                    init();
                }

                if (cursor <= 0) {
                    aar = null;
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final float[] a;

                if (cursor == aar.length) {
                    a = aar;
                    N.reverse(a);
                } else {
                    a = new float[cursor];

                    for (int i = 0; i < cursor; i++) {
                        a[i] = aar[cursor - i - 1];
                    }
                }

                cursor = 0;
                aar = null;

                return a;
            }

            @Override
            public FloatList toList() {
                // Exactly sized copy (used by toFloatList()) instead of the inherited element-by-element growth.
                return FloatList.of(toArray());
            }

            private void init() {
                if (!initialized) {
                    final float[] sorted = src.toArrayForIntermediateOp();

                    if (parallel) {
                        N.parallelSort(sorted);
                    } else {
                        N.sort(sorted);
                    }

                    cursor = sorted.length;
                    aar = cursor > 0 ? sorted : null;
                    // Set only after the load and sort succeed (r129 set it first): a failed upstream load leaves this
                    // iterator uninitialized, so a retry fails again instead of silently reporting an empty stream.
                    initialized = true;
                    src = null;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            FloatIteratorEx bind(final AbstractFloatStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    /**
     * Creates a lazily-loaded FloatStream by applying the given array transformation operation.
     * The stream materializes all elements into an array and applies {@code operator} when the returned
     * stream is first consumed.
     *
     * @param operator the transformation to apply to the collected element array
     * @param sorted whether the resulting stream should be marked as sorted
     * @return a new FloatStream backed by the transformed array
     */
    private FloatStream lazyLoad(final UnaryOperator<float[]> operator, final boolean sorted) {
        // The deferred iterator keeps the load-once and cached-failure semantics of every access. Once it has
        // loaded, toArray() transfers or copies the remaining range in one step instead of re-reading it
        // element by element into a growing list (e.g. sorted().toArray(), sorted().reversed()).
        final FloatIteratorEx[] loaded = new FloatIteratorEx[1];

        final FloatIterator deferred = FloatIterator.defer(() -> {
            final float[] a = operator.apply(toArrayForIntermediateOp());
            loaded[0] = a == null || a.length == 0 ? FloatIteratorEx.empty() : ownedArrayIterator(a);
            return loaded[0];
        });

        // Preserve sorted state on the outer stream (see AbstractStream.lazyLoad).
        return newStream(loadedArrayIterator(deferred, loaded), sorted);
    }

    private static FloatIteratorEx ownedArrayIterator(final float[] a) {
        return new FloatIteratorEx() { //NOSONAR
            private float[] elements; // set by bind(..)
            private int len;
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float ret = elements[cursor++];

                if (cursor >= len) {
                    elements = null;
                }

                return ret;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n <= 0 || cursor >= len) {
                    return;
                }

                cursor = n < len - cursor ? cursor + (int) n : len;

                if (cursor >= len) {
                    elements = null;
                }
            }

            @Override
            public long count() {
                final long ret = len - cursor;
                cursor = len;
                elements = null;
                return ret;
            }

            @Override
            public float[] toArray() {
                if (cursor >= len) {
                    elements = null;
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final float[] ret = cursor == 0 ? elements : N.copyOfRange(elements, cursor, len);
                cursor = len;
                elements = null;
                return ret;
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }

            // Sets the array here, not in a field initializer: an initializer reading the captured parameter makes javac
            // keep it in a synthetic val$a field, which "elements = null" does not release (review 2026-11-26).
            FloatIteratorEx bind(final float[] array) {
                elements = array;
                len = array.length;
                return this;
            }
        }.bind(a);
    }

    /**
     * Wraps the deferred iterator built by {@code lazyLoad} so that, once it has loaded, bulk operations
     * ({@code advance}, {@code count}, {@code toArray}, and {@code toList}) operate directly on the remaining
     * range of the loaded array.
     *
     * <p>Static on purpose: an anonymous class created in an instance method keeps a reference to the enclosing stream
     * under ECJ even when it does not use it. Built here, the wrapper holds only {@code deferred} and {@code loaded},
     * so, as with the deferred iterator alone, a held iterator retains neither this stream nor the operator (nor the
     * upstream source) once it has loaded.</p>
     *
     * @param deferred the deferred iterator, whose supplier sets {@code loaded[0]} on first access
     * @param loaded the holder of the loaded iterator
     * @return the wrapping iterator
     */
    private static FloatIteratorEx loadedArrayIterator(final FloatIterator deferred, final FloatIteratorEx[] loaded) {
        return new FloatIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return deferred.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return deferred.nextFloat();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n > 0 && deferred.hasNext()) {
                    loaded[0].advance(n);
                }
            }

            @Override
            public long count() {
                return deferred.hasNext() ? loaded[0].count() : 0L;
            }

            @Override
            public float[] toArray() {
                return deferred.hasNext() ? loaded[0].toArray() : N.EMPTY_FLOAT_ARRAY;
            }

            @Override
            public FloatList toList() {
                return deferred.hasNext() ? loaded[0].toList() : new FloatList();
            }
        };
    }

    // Avoid wrappers or checks on each read solely to release a cycle's cache when it closes.
    // Upstream close handlers still run; cached values follow normal iterator reachability.
    @Override
    public FloatStream cycled() throws IllegalStateException {
        assertNotClosed();

        return newStream(cycledIterator(this), false);
    }

    private static FloatIteratorEx cycledIterator(final AbstractFloatStream source) {
        return new FloatIteratorEx() { //NOSONAR
            private AbstractFloatStream src; // set by bind(..)
            private FloatIterator iter = null;
            private FloatList list = null;
            private float[] a = null;
            private int len = 0;
            private int cursor = -1;
            private float currentElement = 0;

            private boolean initialized = false;

            @Override
            public boolean hasNext() {
                if (!initialized) {
                    init();
                }

                if (a != null) {
                    return len > 0;
                } else if (iter.hasNext()) {
                    return true;
                } else {
                    a = list.toArray();
                    list = null; // The immutable cycle snapshot now owns the cached values.
                    iter = null;
                    len = a.length;
                    cursor = 0;

                    return len > 0;
                }
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (len > 0) {
                    if (cursor >= len) {
                        cursor = 0;
                    }

                    return a[cursor++];
                } else {
                    currentElement = iter.nextFloat();
                    list.add(currentElement);

                    return currentElement;
                }
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return a != null;
            }

            @Override
            public void advance(long n) {
                if (n <= 0) {
                    return;
                }

                if (!initialized) {
                    init();
                }

                while (a == null && n > 0) {
                    if (iter.hasNext()) {
                        list.add(iter.nextFloat());
                        n--;
                    } else {
                        a = list.toArray();
                        list = null;
                        iter = null;
                        len = a.length;
                        cursor = 0;
                        break;
                    }
                }

                if (len > 0 && n > 0) {
                    cursor = (int) ((cursor + (n % len)) % len);
                }
            }

            private void init() {
                if (!initialized) {
                    iter = src.iteratorEx();
                    list = new FloatList();
                    // Set only after iteratorEx() succeeds (r129 set it first): if it fails, a retry re-enters init() and
                    // fails again instead of dereferencing the null iter (NPE).
                    initialized = true;
                    src = null;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            FloatIteratorEx bind(final AbstractFloatStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public FloatStream cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(rounds, cs.rounds);

        if (rounds == 0) {
            return limit(0);
        } else if (rounds == 1) {
            return skip(0);
        }

        return newStream(cycledIterator(this, rounds), false);
    }

    private static FloatIteratorEx cycledIterator(final AbstractFloatStream source, final long rounds) {
        return new FloatIteratorEx() { //NOSONAR
            private AbstractFloatStream src; // set by bind(..)
            private FloatIterator iter = null;
            private FloatList list = null;
            private float[] a = null;
            private int len = 0;
            private int cursor = -1;
            private float currentElement = 0;
            private long roundsCompleted = 0;

            private boolean initialized = false;

            @Override
            public boolean hasNext() {
                if (!initialized) {
                    init();
                }

                if (roundsCompleted >= rounds) {
                    return false;
                }

                if (a != null) {
                    // a is only assigned when snapshot.length > 0 and is cleared on exhaustion;
                    // return true while the current or a remaining round still has elements.
                    if (len > 0 && (cursor < len || rounds - roundsCompleted > 1)) {
                        return true;
                    }

                    a = null;
                    len = 0;
                    roundsCompleted = rounds;
                    return false;
                } else if (iter.hasNext()) {
                    return true;
                } else {
                    final float[] snapshot = list.toArray();
                    list = null; // The immutable cycle snapshot now owns the cached values.
                    iter = null;
                    roundsCompleted++;

                    if (roundsCompleted < rounds && snapshot.length > 0) {
                        a = snapshot;
                        len = snapshot.length;
                        cursor = 0;
                        return true;
                    }

                    roundsCompleted = rounds;
                    return false;
                }
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (len > 0) {
                    if (cursor >= len) {
                        cursor = 0;
                        roundsCompleted++;
                    }

                    final float ret = a[cursor++];

                    if (cursor >= len && rounds - roundsCompleted <= 1) {
                        a = null;
                        len = 0;
                        roundsCompleted = rounds;
                    }

                    return ret;
                } else {
                    currentElement = iter.nextFloat();
                    list.add(currentElement);

                    return currentElement;
                }
            }

            private boolean ensureFirstRoundCached() {
                if (!initialized) {
                    init();
                }

                if (roundsCompleted >= rounds) {
                    return false;
                }

                if (a == null) {
                    final int alreadyEmitted = list.size();

                    try {
                        while (iter.hasNext()) {
                            list.add(iter.nextFloat());
                        }
                    } catch (final Throwable e) { // NOSONAR
                        // deep review 2026-11-30 G35 (S20, as G22): this bulk drain cached elements that were never handed out.
                        // Without this, a retry (or a later nextFloat()/hasNext()) took list.size() as the emitted count and
                        // dropped them from the first round only. Put them back in front of the source and out of the cache,
                        // which is the state element-by-element traversal would have reached; no cost on the per-element path.
                        final int cached = list.size();

                        if (cached > alreadyEmitted) {
                            iter = pendingThenSource(list.copy(alreadyEmitted, cached).toArray(), iter);
                            list.removeRange(alreadyEmitted, cached);
                        }

                        throw e;
                    }

                    final float[] snapshot = list.toArray();
                    list = null;
                    iter = null;

                    if (snapshot.length == 0) {
                        roundsCompleted = rounds;
                        return false;
                    }

                    if (alreadyEmitted < snapshot.length) {
                        a = snapshot;
                        len = snapshot.length;
                        cursor = alreadyEmitted;
                    } else {
                        roundsCompleted++;
                        if (roundsCompleted >= rounds) {
                            return false;
                        }
                        a = snapshot;
                        len = snapshot.length;
                        cursor = 0;
                    }
                } else if (cursor >= len) {
                    cursor = 0;
                    roundsCompleted++;
                    if (roundsCompleted >= rounds) {
                        a = null;
                        len = 0;
                        return false;
                    }
                }

                return true;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return roundsCompleted >= rounds || a != null;
            }

            @Override
            public void advance(long n) {
                if (n <= 0) {
                    return;
                }

                if (!initialized) {
                    init();
                }

                if (roundsCompleted >= rounds) {
                    return;
                }

                while (a == null && n > 0) {
                    if (iter.hasNext()) {
                        list.add(iter.nextFloat());
                        n--;
                    } else {
                        ensureFirstRoundCached();
                        break;
                    }
                }

                if (roundsCompleted >= rounds || n <= 0 || len == 0) {
                    return;
                }

                if (cursor >= len) {
                    cursor = 0;
                    roundsCompleted++;
                    if (roundsCompleted >= rounds) {
                        a = null;
                        len = 0;
                        return;
                    }
                }

                final int remInCurRound = len - cursor;
                if (n < remInCurRound) {
                    cursor += (int) n;
                    return;
                }

                final long afterCurRound = n - remInCurRound;
                final long remainingFullRounds = rounds - roundsCompleted - 1;
                final long fullRoundsSkipped = afterCurRound / len;

                if (fullRoundsSkipped >= remainingFullRounds) {
                    a = null;
                    len = 0;
                    roundsCompleted = rounds;
                } else {
                    roundsCompleted += 1 + fullRoundsSkipped;
                    cursor = (int) (afterCurRound % len);
                }
            }

            @Override
            public long count() {
                if (!ensureFirstRoundCached()) {
                    return 0L;
                }

                final long remInCurRound = len - cursor;
                final long remainingFullRounds = rounds - roundsCompleted - 1;
                final long total = Math.addExact(remInCurRound, Math.multiplyExact(remainingFullRounds, (long) len));
                a = null;
                len = 0;
                roundsCompleted = rounds;
                return total;
            }

            @Override
            public float[] toArray() {
                if (!ensureFirstRoundCached()) {
                    return N.EMPTY_FLOAT_ARRAY;
                }

                final int remInCurRound = len - cursor;
                final long fullRoundsRemaining = rounds - roundsCompleted - 1;
                final long totalLong;

                try {
                    totalLong = Math.addExact(remInCurRound, Math.multiplyExact(fullRoundsRemaining, (long) len));
                } catch (final ArithmeticException ex) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE", ex);
                }

                if (totalLong > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + totalLong);
                }

                final int total = (int) totalLong;
                final float[] result = new float[total];
                int pos = 0;

                if (remInCurRound > 0) {
                    System.arraycopy(a, cursor, result, 0, remInCurRound);
                    pos = remInCurRound;
                }

                if (pos < total) {
                    System.arraycopy(a, 0, result, pos, len);
                    final int patternStart = pos;
                    int copied = len;
                    pos += len;

                    while (pos < total) {
                        final int chunk = Math.min(copied, total - pos);
                        System.arraycopy(result, patternStart, result, pos, chunk);
                        pos += chunk;
                        copied += chunk;
                    }
                }

                a = null;
                len = 0;
                roundsCompleted = rounds;
                return result;
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }

            private void init() {
                if (!initialized) {
                    iter = src.iteratorEx();
                    list = new FloatList();
                    // Set only after iteratorEx() succeeds (r129 set it first): if it fails, a retry re-enters init() and
                    // fails again instead of dereferencing the null iter (NPE).
                    initialized = true;
                    src = null;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            FloatIteratorEx bind(final AbstractFloatStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    /**
     * Returns an iterator over {@code pending} followed by the rest of {@code source}. Used by the
     * {@code cycled(rounds)} iterator after a failed bulk drain of its first round, to hand back the elements
     * that the drain had read from {@code source} but not yet emitted.
     *
     * @param pending the elements already read from {@code source} that have not been emitted
     * @param source the source iterator, positioned after {@code pending}
     * @return an iterator over {@code pending} and then the remaining elements of {@code source}
     */
    private static FloatIterator pendingThenSource(final float[] pending, final FloatIterator source) {
        return new FloatIterator() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < pending.length || source.hasNext();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                return idx < pending.length ? pending[idx++] : source.nextFloat();
            }
        };
    }

    @Override
    public Stream<IndexedFloat> indexed() throws IllegalStateException {
        assertNotClosed();

        final FloatIteratorEx iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() {
            private long idx = 0;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public IndexedFloat next() throws NoSuchElementException {
                return IndexedFloat.of(iter.nextFloat(), idx++);
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return iter.supportsFailureAtomicAdvance();
            }

            @Override
            public void advance(final long n) {
                if (n <= 0) {
                    return;
                }

                if (iter.supportsFailureAtomicAdvance()) {
                    iter.advance(n);
                    idx += n;
                } else {
                    for (long i = 0; i < n && iter.hasNext(); i++) {
                        iter.nextFloat();
                        idx++;
                    }
                }
            }

            @Override
            public long count() {
                final long ret = iter.count();
                idx += ret;
                return ret;
            }
        }, true, INDEXED_FLOAT_COMPARATOR);
    }

    @Override
    public Stream<Float> boxed() throws IllegalStateException {
        assertNotClosed();

        return newStream(iteratorEx(), isSorted(), isSorted() ? FLOAT_COMPARATOR : null);
    }

    @Override
    public FloatStream prepend(final float... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return prepend(FloatStream.of(a));
    }

    @Override
    public FloatStream prepend(final FloatStream stream) throws IllegalStateException {
        assertNotClosed();

        if (isParallel()) {
            return FloatStream.concat(stream, this).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return FloatStream.concat(stream, this);
        }
    }

    @Override
    public FloatStream prepend(final OptionalFloat optional) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(optional, cs.optional);

        // return prepend(op.stream());
        return optional.isEmpty() ? this : prepend(optional.orElseThrow());
    }

    @Override
    public FloatStream append(final float... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return append(FloatStream.of(a));
    }

    @Override
    public FloatStream append(final FloatStream stream) throws IllegalStateException {
        assertNotClosed();

        if (isParallel()) {
            return FloatStream.concat(this, stream).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return FloatStream.concat(this, stream);
        }
    }

    @Override
    public FloatStream append(final OptionalFloat optional) throws IllegalStateException, IllegalArgumentException { //NOSONAR
        assertNotClosed();

        checkArgNotNull(optional, cs.optional);

        // return append(op.stream());
        return optional.isEmpty() ? this : append(optional.orElseThrow());
    }

    @Override
    public FloatStream appendIfEmpty(final float... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return appendIfEmpty(() -> FloatStream.of(a));
    }

    @Override
    public FloatStream mergeWith(final FloatStream b, final FloatBiFunction<MergeResult> nextSelector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(nextSelector, cs.nextSelector);

        if (isParallel()) {
            return FloatStream.merge(this, b, nextSelector).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return FloatStream.merge(this, b, nextSelector);
        }
    }

    @Override
    public FloatStream zipWith(final FloatStream b, final FloatBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return FloatStream.zip(this, b, zipFunction);
    }

    @Override
    public FloatStream zipWith(final FloatStream b, final FloatStream c, final FloatTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return FloatStream.zip(this, b, c, zipFunction);
    }

    @Override
    public FloatStream zipWith(final FloatStream b, final float valueForNoneA, final float valueForNoneB, final FloatBinaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return FloatStream.zip(this, b, valueForNoneA, valueForNoneB, zipFunction);
    }

    @Override
    public FloatStream zipWith(final FloatStream b, final FloatStream c, final float valueForNoneA, final float valueForNoneB, final float valueForNoneC,
            final FloatTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return FloatStream.zip(this, b, c, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(final Throwables.FloatFunction<? extends K, E> keyMapper,
            final Throwables.FloatFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);

        return toMap(keyMapper, valueMapper, Suppliers.ofMap());
    }

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.FloatFunction<? extends K, E> keyMapper,
            final Throwables.FloatFunction<? extends V, E2> valueMapper, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return toMap(keyMapper, valueMapper, Fn.throwingMerger(), mapFactory);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(final Throwables.FloatFunction<? extends K, E> keyMapper,
            final Throwables.FloatFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        return toMap(keyMapper, valueMapper, mergeFunction, Suppliers.ofMap());
    }

    @Override
    public <K, D, E extends Exception> Map<K, D> groupTo(final Throwables.FloatFunction<? extends K, E> keyMapper,
            final Collector<? super Float, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);

        return groupTo(keyMapper, downstream, Suppliers.ofMap());
    }

    @Override
    public <E extends Exception> void forEachIndexed(final Throwables.IntFloatConsumer<E> action)
            throws IllegalStateException, IllegalArgumentException, ArithmeticException, E {
        assertNotClosed();

        checkArgNotNull(action, cs.action);

        if (isParallel()) {
            final AtomicLong idx = new AtomicLong(0);

            forEach(t -> action.accept(Math.toIntExact(idx.getAndIncrement()), t));
        } else {
            final MutableLong idx = MutableLong.of(0);

            forEach(t -> action.accept(Math.toIntExact(idx.getAndIncrement()), t));
        }
    }

    @Override
    public double sum() throws IllegalStateException {
        assertNotClosed();

        try {
            return summation().sum();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    /**
     * Accumulates all elements of this stream into a {@link KahanSummation} for
     * numerically-stable sum and average computation.
     * The stream's elements are fully drained by this call; callers are responsible for closing the stream.
     *
     * @return a {@link KahanSummation} containing the accumulated values
     */
    private KahanSummation summation() {
        final KahanSummation summation = new KahanSummation();

        // not thread safe
        // final FloatConsumer action = summation::add;
        // this.forEach(action);

        final FloatIterator iter = iteratorEx();

        while (iter.hasNext()) {
            summation.add(iter.nextFloat());
        }

        return summation;
    }

    @Override
    public OptionalDouble average() throws IllegalStateException {
        assertNotClosed();

        try {
            return summation().average();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalFloat first() throws IllegalStateException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final FloatIterator iter = iteratorEx();

            return iter.hasNext() ? OptionalFloat.of(iter.nextFloat()) : OptionalFloat.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalFloat last() throws IllegalStateException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final FloatIterator iter = iteratorEx();

            if (!iter.hasNext()) {
                return OptionalFloat.empty();
            }

            float next = iter.nextFloat();

            while (iter.hasNext()) {
                next = iter.nextFloat();
            }

            return OptionalFloat.of(next);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @SuppressWarnings("DuplicateThrows")
    @Override
    public OptionalFloat onlyOne() throws IllegalStateException, TooManyElementsException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final FloatIterator iter = iteratorEx();

            final OptionalFloat result = iter.hasNext() ? OptionalFloat.of(iter.nextFloat()) : OptionalFloat.empty();

            if (result.isPresent() && iter.hasNext()) {
                throw new TooManyElementsException("There are at least two elements: " + Strings.concat(result.get(), ", ", iter.nextFloat()));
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
    public <E extends Exception> OptionalFloat findAny(final Throwables.FloatPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return findFirst(predicate);
    }

    @Override
    public Optional<Map<Percentage, Float>> percentiles() throws IllegalStateException {
        assertNotClosed();

        try {
            final float[] a = toArray(false);

            if (a.length == 0) {
                return Optional.empty();
            }

            if (!isSorted()) {
                if (isParallel()) {
                    N.parallelSort(a);
                } else {
                    N.sort(a);
                }
            }

            return Optional.of(N.percentilesOfSorted(a));
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Pair<FloatSummaryStatistics, Optional<Map<Percentage, Float>>> summaryStatisticsAndPercentiles() throws IllegalStateException {
        assertNotClosed();

        try {
            final float[] a = toArray(false);

            if (N.isEmpty(a)) {
                return Pair.of(new FloatSummaryStatistics(), Optional.empty());
            } else {
                // Accumulate through accept in encounter order BEFORE sorting for percentiles so compensated summation
                // matches summaryStatistics() exactly (not sum(), which is overflow-aware) and NaN/Infinity propagation stays intact.
                final FloatSummaryStatistics stats = new FloatSummaryStatistics();

                for (final float e : a) {
                    stats.accept(e);
                }

                if (!isSorted()) {
                    if (isParallel()) {
                        N.parallelSort(a);
                    } else {
                        N.sort(a);
                    }
                }

                return Pair.of(stats, Optional.of(N.percentilesOfSorted(a)));
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public String join(final CharSequence delimiter, final CharSequence prefix, final CharSequence suffix)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        try (final Joiner joiner = Joiner.with(delimiter, prefix, suffix).reuseBuffer()) {
            @SuppressWarnings("resource")
            final FloatIteratorEx iter = iteratorEx();

            while (iter.hasNext()) {
                joiner.append(iter.nextFloat());
            }

            return joiner.toString();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public Joiner joinTo(final Joiner joiner) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(joiner, cs.joiner);

        try {
            @SuppressWarnings("resource")
            final FloatIteratorEx iter = iteratorEx();

            while (iter.hasNext()) {
                joiner.append(iter.nextFloat());
            }
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }

        return joiner;
    }

    @Override
    public <R> R collect(final Supplier<R> supplier, final ObjFloatConsumer<? super R> accumulator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);

        @SuppressWarnings("UnnecessaryLocalVariable")
        final BiConsumer<R, R> combiner = collectingCombiner;

        return collect(supplier, accumulator, combiner);
    }
}
