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
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharSummaryStatistics;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.IndexedChar;
import com.landawn.abacus.util.Joiner;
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
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.function.CharBiFunction;
import com.landawn.abacus.util.function.CharBiPredicate;
import com.landawn.abacus.util.function.CharBinaryOperator;
import com.landawn.abacus.util.function.CharConsumer;
import com.landawn.abacus.util.function.CharFunction;
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.function.CharTernaryOperator;
import com.landawn.abacus.util.function.CharTriPredicate;
import com.landawn.abacus.util.function.ObjCharConsumer;
import com.landawn.abacus.util.function.ToCharFunction;

/**
 * Abstract base implementation of CharStream providing common functionality for char stream operations.
 * This class serves as the foundation for concrete char stream implementations, offering intermediate
 * and terminal operations on sequences of primitive char values.
 *
 * <p>This implementation includes:</p>
 * <ul>
 * <li>Rate limiting and delay operations for controlling stream processing speed</li>
 * <li>Filtering, mapping, and transformation operations</li>
 * <li>Collection and aggregation operations</li>
 * <li>Sorting, reversing, and rotation operations</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Subclasses implement concrete stream behavior
 * CharStream stream = CharStream.of('a', 'b', 'c');
 * stream.filter(c -> c > 'a').forEach(System.out::println);
 * }</pre>
 */
abstract class AbstractCharStream extends CharStream {

    /**
     * Constructs an AbstractCharStream with the specified sorting state and close handlers.
     *
     * @param sorted whether the stream elements are in sorted order
     * @param closeHandlers collection of handlers to execute when the stream is closed
     */
    AbstractCharStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);
    }

    @Override
    public CharStream rateLimited(final RateLimiter rateLimiter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(rateLimiter, cs.rateLimiter);

        final CharConsumer action = it -> rateLimiter.acquire();

        if (isParallel()) {
            //noinspection resource
            return sequential().onEach(action).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return onEach(action);
        }
    }

    @Override
    public CharStream delay(final Duration duration) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(duration, cs.duration);

        final long millis = duration.toMillis();

        // deep review 2026-11-30 (round 12, D6): a negative duration is rejected (it was taken as no delay), as
        // Seq.delay(Duration) rejects it and with its message; the check closes this stream. Zero still means no delay.
        checkArgNotNegative(millis, cs.duration);

        if (millis == 0) {
            return this;
        }

        final CharConsumer action = new CharConsumer() {
            private boolean isFirst = true;

            @Override
            public void accept(final char it) {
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
    public CharStream debounce(Duration duration) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(duration, cs.duration);
        checkArgPositive(duration.toMillis(), cs.duration);

        if (isParallel()) {
            return psp(s -> s.debounce(duration));
        }

        final CharIteratorEx iter = iteratorEx();

        return newStream(new CharIteratorEx() { //NOSONAR
            private final long durationNanos = TimeUnit.MILLISECONDS.toNanos(duration.toMillis());
            private char prev = 0; // the most recent element of the current burst, awaiting a quiet gap
            private boolean hasPrev = false;
            private long prevTime = 0;
            private char next = 0;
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
                    final char val = iter.nextChar();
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
                        if ((++superseded & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractCharStream.this.isClosed()) {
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return next;
            }
        }, isSorted());
    }

    @Override
    public CharStream skipUntil(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return dropWhile(t -> !predicate.test(t));
    }

    @Override
    public <T> Stream<T> flatMapArrayToObj(final CharFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            return flatMapToObj(t -> Stream.of(mapper.apply(t)));
        }

        // Sequential: read each mapped array in place instead of wrapping it in a Stream and an iterator per element.
        // Same source/mapper call sequence as flatMapToObj(t -> Stream.of(mapper.apply(t))), and the same close handlers.
        // Review 2026-11-26 (I4d, owner lifted the V6 exemption): closed flag + closeResource() as in ArrayIntStream.flatMapArray(),
        // so an iterator obtained before close() stops instead of mapping and emitting the remaining elements after close.
        final CharIteratorEx iter = iteratorEx();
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
                        // deep review 2026-11-30 G42: an upstream callback may close this stream inside iter.hasNext() (as
                        // IteratorCharStream.distinct() and Seq.flatMapArray check): no element is read after that.
                        if (closed) {
                            break;
                        }

                        final char element = iter.nextChar();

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
    public CharStream mapPartial(final CharFunction<OptionalChar> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            //noinspection resource
            return mapToObj(mapper).psp(s -> s.filter(o -> AbstractStream.requireNonNullOptional(o, "OptionalChar").isPresent()).mapToChar(Fn.GET_AS_CHAR));
        } else {
            final CharIteratorEx iter = iteratorEx();

            return newStream(new CharIteratorEx() { //NOSONAR
                private boolean hasNext = false;
                private char next = 0;

                @Override
                public boolean hasNext() {
                    if (!hasNext) {
                        int fruitless = 0;

                        while (iter.hasNext()) {
                            final OptionalChar op = AbstractStream.requireNonNullOptional(mapper.apply(iter.nextChar()), "OptionalChar");

                            if (op.isPresent()) {
                                next = op.get();
                                hasNext = true;
                                break;
                            }

                            // Nothing to emit yet. Deep review 2026-11-30 (round 19): stop once the stream is closed -
                            // a reader thread of a downstream buffered() or parallel stage runs this scan, where
                            // nothing else stops it.
                            if ((++fruitless & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0 && AbstractCharStream.this.isClosed()) {
                                return false;
                            }
                        }
                    }

                    return hasNext;
                }

                @Override
                public char nextChar() throws NoSuchElementException {
                    if (!hasNext && !hasNext()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    hasNext = false;
                    return next;
                }
            }, false);
        }
    }

    @Override
    public CharStream rangeMap(final CharBiPredicate sameRange, final CharBinaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(sameRange, cs.sameRange);
        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = iteratorEx();

        return newStream(new CharIteratorEx() { //NOSONAR
            private char left = 0, right = 0, next = 0;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                left = hasNext ? next : iter.nextChar();
                right = left;

                hasNext = false;

                while (iter.hasNext()) {
                    next = iter.nextChar();
                    hasNext = true;

                    if (sameRange.test(left, next)) {
                        right = next;
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return mapper.applyAsChar(left, right);
            }
        }, false);
    }

    @Override
    public <T> Stream<T> rangeMapToObj(final CharBiPredicate sameRange, final CharBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(sameRange, cs.sameRange);
        checkArgNotNull(mapper, cs.mapper);

        final CharIteratorEx iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private char left = 0, right = 0, next = 0;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public T next() throws NoSuchElementException {
                left = hasNext ? next : iter.nextChar();
                right = left;

                hasNext = false;

                while (iter.hasNext()) {
                    next = iter.nextChar();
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
    public Stream<CharList> collapse(final CharBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);

        final CharIteratorEx iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private char next = 0;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public CharList next() throws NoSuchElementException {
                final char first = hasNext ? next : (next = iter.nextChar());
                final CharList result = new CharList(9);
                result.add(first);

                hasNext = false;

                while (iter.hasNext()) {
                    final char previous = next;
                    next = iter.nextChar();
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
    public CharStream collapse(final CharBiPredicate collapsible, final CharBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        final CharIteratorEx iter = iteratorEx();

        return newStream(new CharIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private char next = 0;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                char merged = hasNext ? next : (next = iter.nextChar());

                hasNext = false;

                while (iter.hasNext()) {
                    final char previous = next;
                    next = iter.nextChar();
                    hasNext = true;

                    if (collapsible.test(previous, next)) {
                        merged = mergeFunction.applyAsChar(merged, next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return merged;
            }
        }, false);
    }

    @Override
    public CharStream collapse(final CharTriPredicate collapsible, final CharBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        final CharIteratorEx iter = iteratorEx();

        return newStream(new CharIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private char next = 0;

            @Override
            public boolean hasNext() {
                return hasNext || iter.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                final char first = hasNext ? next : (next = iter.nextChar());
                char merged = first;

                hasNext = false;

                while (iter.hasNext()) {
                    final char previous = next;
                    next = iter.nextChar();
                    hasNext = true;

                    if (collapsible.test(first, previous, next)) {
                        merged = mergeFunction.applyAsChar(merged, next);
                    } else {
                        break;
                    }

                    hasNext = false;
                }

                return merged;
            }
        }, false);
    }

    @Override
    public CharStream skip(final long n, final CharConsumer onSkip) throws IllegalStateException, IllegalArgumentException {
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

        final CharPredicate filter = new CharPredicate() {
            final MutableLong cnt = MutableLong.of(n);

            @Override
            public boolean test(final char value) {
                return cnt.getAndDecrement() > 0;
            }
        };

        return dropWhile(filter, onSkip);
    }

    @Override
    public CharStream filter(final CharPredicate predicate, final CharConsumer onDrop) throws IllegalStateException, IllegalArgumentException {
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
    public CharStream dropWhile(final CharPredicate predicate, final CharConsumer onDrop) throws IllegalStateException, IllegalArgumentException {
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
    public CharStream step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1) {
            return skip(0);
        }

        final long skip = step - 1;
        final CharIteratorEx iter = iteratorEx();

        final CharIterator charIterator = new CharIteratorEx() {
            // The gap is skipped on the way *in* to the next element, not on the way out of the previous one (as in
            // Seq.step). Skipping eagerly inside nextChar() made step(n).first()/limit(k) pull the whole trailing gap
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
            public char nextChar() throws NoSuchElementException {
                if (remainingGap != 0 && !skipGap()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char next = iter.nextChar();
                remainingGap = skip;
                return next;
            }

            // deep review 2026-11-30 (round 8, T-2): as Stream.step (round 7, step) and Seq.step, a call retried after a
            // source failure inside the gap skips the unfinished rest of it. (Formerly the gap was dropped before a
            // non-atomic advance: the retried call skipped nothing more, and every later element came from a shifted
            // stride.) The gap is still skipped by ONE call into the upstream, which reads exactly what its own advance(n)
            // reads and reports how much of the gap is left: an array or another failure-atomic upstream advances in bulk,
            // a plain CharIterator counts its skipped elements in its wrapper's own loop, map/filter/... keep their
            // nextChar() loop, now counted. An upstream with an advance(n) of its own and no resumable one (cycled(), a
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

                    if (AbstractCharStream.this.isClosed() || !iter.hasNext()) {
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

        return newStream(charIterator, isSorted());
    }

    @Override
    public CharStream scan(final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        final CharIteratorEx iter = iteratorEx();

        return newStream(new CharIteratorEx() { //NOSONAR
            private char accumulated = 0;
            private boolean isFirst = true;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (isFirst) {
                    accumulated = iter.nextChar();
                    isFirst = false;
                    return accumulated;
                } else {
                    return (accumulated = accumulator.applyAsChar(accumulated, iter.nextChar()));
                }
            }
        }, false);
    }

    @Override
    public CharStream scan(final char init, final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        final CharIteratorEx iter = iteratorEx();

        return newStream(new CharIteratorEx() { //NOSONAR
            private char accumulated = init;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                return (accumulated = accumulator.applyAsChar(accumulated, iter.nextChar()));
            }
        }, false);
    }

    @Override
    public CharStream scan(final char init, final boolean initIncluded, final CharBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(accumulator, cs.accumulator);

        if (!initIncluded) {
            return scan(init, accumulator);
        }

        final CharIteratorEx iter = iteratorEx();

        return newStream(new CharIteratorEx() { //NOSONAR
            private boolean isFirst = true;
            private char accumulated = init;

            @Override
            public boolean hasNext() {
                return isFirst || iter.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (isFirst) {
                    isFirst = false;
                    return init;
                }

                return (accumulated = accumulator.applyAsChar(accumulated, iter.nextChar()));
            }
        }, false);
    }

    /**
     * Demand-paged 65,536-slot {@code long} count table indexed directly by {@code char} without boxing.
     * Allocates only the 256-entry pages ({@code ch >>> 8}) actually present in the collection.
     */
    private static final class CharCountTable {
        private final long[][] pages = new long[256][];
        /**
         * Sum of all counts added by {@link #of(Collection)}; not maintained by the remove methods.
         */
        long total;

        /**
         * Counts the {@code Character} elements of {@code c}: a {@code Multiset} by its entry counts, any other collection
         * element by element. {@code null} and elements of another type are ignored (they never equal a {@code char}).
         * Shared by {@code intersection} and {@code difference} (deep review 2026-11-30 G42: was duplicated in both).
         *
         * @param c the collection to count, may be {@code null}
         * @return the table, or {@code null} if {@code c} has no {@code Character} element
         */
        static CharCountTable of(final Collection<?> c) {
            CharCountTable counts = null;

            if (N.notEmpty(c)) {
                if (c instanceof Multiset<?> ms) {
                    for (final Multiset.Entry<?> entry : ms.entrySet()) {
                        final int count = entry.count();

                        if (count > 0 && entry.element() instanceof Character chObj) {
                            if (counts == null) {
                                counts = new CharCountTable();
                            }

                            counts.add(chObj, count);
                            counts.total += count;
                        }
                    }
                } else {
                    for (final Object e : c) {
                        if (e instanceof Character chObj) {
                            if (counts == null) {
                                counts = new CharCountTable();
                            }

                            counts.add(chObj, 1L);
                            counts.total++;
                        }
                    }
                }
            }

            return counts;
        }

        void add(final char ch, final long delta) {
            final int hi = ch >>> 8;
            long[] page = pages[hi];
            if (page == null) {
                page = new long[256];
                pages[hi] = page;
            }
            page[ch & 0xFF] += delta;
        }

        boolean removeOne(final char ch) {
            final long[] page = pages[ch >>> 8];
            if (page == null) {
                return false;
            }
            final int lo = ch & 0xFF;
            final long cur = page[lo];
            if (cur <= 0) {
                return false;
            }
            page[lo] = cur - 1;
            return true;
        }

        int removeUpTo(final char ch, final int maxToRemove) {
            final long[] page = pages[ch >>> 8];
            if (page == null) {
                return 0;
            }
            final int lo = ch & 0xFF;
            final long avail = page[lo];
            if (avail <= 0) {
                return 0;
            }
            final int take = (int) Math.min(maxToRemove, avail);
            page[lo] = avail - take;
            return take;
        }
    }

    @Override
    public CharStream intersection(final Collection<?> c) throws IllegalStateException {
        assertNotClosed();

        final CharCountTable counts;

        // N.notEmpty(c) calls c.size(), which may throw too: close the stream on that failure as well (review 2026-11-26).
        try {
            counts = CharCountTable.of(c);
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }

        final long total = counts == null ? 0 : counts.total;

        return newStream(createIntersectionIterator(this, iteratorEx(), counts, total), isSorted());
    }

    private static CharIteratorEx createIntersectionIterator(final AbstractCharStream owner, final CharIteratorEx iter, final CharCountTable counts,
            final long initialRemaining) {
        final class IntersectionIterator extends CharIteratorEx { //NOSONAR
            // deep review 2026-12-04 G42 (as G22-1/G35, Int/FloatStream): the stream intersection(..) was called on. Its
            // isClosed() is asked once per SCAN_CLOSED_CHECK_INTERVAL elements read without a match, as filter(..) does
            // (round 19 of the 2026-11-30 review; Stream.intersection is built on filter): a reader thread of a downstream
            // buffered() or parallel stage inside this scan of an endless source read on for ever after close(). Once that
            // check has seen the close, the traversal has ended: the state is released and the source is not asked again.
            private AbstractCharStream ownerStream;
            private CharIteratorEx sourceIter;
            private CharCountTable targetCounts;
            private long remaining;
            private char next;
            private boolean hasNext;

            IntersectionIterator(final AbstractCharStream ownerStream, final CharIteratorEx sourceIter, final CharCountTable targetCounts,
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
                            // loop (G35's shape): a counter tested inside this loop measured 2.4-2.6x slower on a char scan
                            // that never matches (the count-table lookup is cheap), the batches +11-28% (same JVM).
                            for (int k = 0; k < SCAN_CLOSED_CHECK_INTERVAL; k++) {
                                if (!sourceIter.hasNext()) {
                                    break scan;
                                }

                                final char val = sourceIter.nextChar();

                                if (targetCounts.removeOne(val)) {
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
                        // deep review 2026-11-30 G42: nothing can match any more (the collection had no Character, or every
                        // occurrence has been matched). The rest of the source is still consumed until it reports no more
                        // elements, as before, but by bulk advance: sources without a bulk advance() (map, onEach,
                        // filter ...) read it element by element exactly as the former loop did, array-backed ones
                        // skip it in O(1).
                        // deep review 2026-12-04 G42 (as G22-1/G35): a source that is not failure-atomic (one that reads what
                        // it skips) is advanced SCAN_CLOSED_CHECK_INTERVAL elements at a time, and the walk stops once this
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
            public char nextChar() throws NoSuchElementException {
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
    public CharStream difference(final Collection<?> c) throws IllegalStateException {
        assertNotClosed();

        final CharCountTable counts;

        // N.notEmpty(c) calls c.size(), which may throw too: close the stream on that failure as well (review 2026-11-26).
        try {
            counts = CharCountTable.of(c);
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }

        final long total = counts == null ? 0 : counts.total;

        final CharIteratorEx iter = iteratorEx();

        if (total == 0) {
            return newStream(iter, isSorted());
        }

        return newStream(createDifferenceIterator(this, iter, counts, total), isSorted());
    }

    private static CharIteratorEx createDifferenceIterator(final AbstractCharStream owner, final CharIteratorEx iter, final CharCountTable counts,
            final long initialRemaining) {
        final class DifferenceIterator extends CharIteratorEx { //NOSONAR
            // deep review 2026-12-04 G42 (as G31-3/G27, Double/LongStream): the stream difference(..) was called on. Its
            // isClosed() is asked once per SCAN_CLOSED_CHECK_INTERVAL removed elements, as filter(..) does (Stream.difference
            // is built on it): a run of removed elements is as long as c's counts make it (a Multiset count of up to
            // 2^31 - 1), and a reader thread of a downstream buffered() or parallel stage read all of it after close(). The
            // check rides on remaining (each time it reaches a multiple of the interval): a counter of its own in this loop
            // cost 20-30% on a run of removed elements (G27). Once the close is seen, the state is released and the source
            // is not asked again.
            private AbstractCharStream ownerStream;
            private CharIteratorEx sourceIter;
            private CharCountTable targetCounts;
            private long remaining;
            // whether the removals planned make at least one full close-check interval (see hasNext())
            private final boolean closeCheckAtEnd;
            private char next;
            private boolean hasNext;

            DifferenceIterator(final AbstractCharStream ownerStream, final CharIteratorEx sourceIter, final CharCountTable targetCounts, final long remaining) {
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
                        final char val = sourceIter.nextChar();

                        if (remaining > 0 && targetCounts.removeOne(val)) {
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
            public char nextChar() throws NoSuchElementException {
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
    public CharStream symmetricDifference(final Collection<? extends Character> c) throws IllegalStateException {
        assertNotClosed();

        CharCountTable counts = null;
        long initialNullCount = 0;
        long total = 0;

        // N.notEmpty(c) calls c.size(), which may throw too: close the stream on that failure as well (review 2026-11-26).
        try {
            if (N.notEmpty(c)) {
                if (c instanceof Multiset<?> ms) {
                    for (final Multiset.Entry<?> entry : ms.entrySet()) {
                        final int count = entry.count();

                        if (count <= 0) {
                            continue;
                        }

                        final Object elem = entry.element();

                        if (elem == null) {
                            initialNullCount += count;
                        } else {
                            final Character chObj = (Character) elem;
                            if (counts == null) {
                                counts = new CharCountTable();
                            }

                            counts.add(chObj, count);
                        }

                        total += count;
                    }
                } else {
                    for (final Character e : c) {
                        if (e == null) {
                            initialNullCount++;
                        } else {
                            if (counts == null) {
                                counts = new CharCountTable();
                            }

                            counts.add(e, 1L);
                        }

                        total++;
                    }
                }
            }
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }

        final CharIteratorEx iter = iteratorEx();

        if (total == 0) {
            // deep review 2026-11-27 G36: nothing to remove or append (a null element of c counts in total), so the result is
            // this stream's elements as they are and keeps its sorted state.
            return newStream(iter, isSorted());
        }

        return newStream(createSymmetricDifferenceIterator(this, iter, c, counts, initialNullCount, total), false);
    }

    // Extracted static factory with a named local class so javac does not retain outer-this or synthetic val$ array/multiset fields.
    private static CharIteratorEx createSymmetricDifferenceIterator(final AbstractCharStream owner, final CharIteratorEx iter,
            final Collection<? extends Character> c, final CharCountTable targetCounts, final long startNullCount, final long initialRemaining) {
        // Inline two-phase iterator avoids .append(), which would close this stream before emitting elements from c.
        final class SymmetricDifferenceIterator extends CharIteratorEx { //NOSONAR
            // deep review 2026-12-04 G42 (as G31-3/G27, Double/LongStream): the stream symmetricDifference(..) was called on,
            // asked once per SCAN_CLOSED_CHECK_INTERVAL removed source elements, as in difference(..): once it has been
            // closed, the traversal has ended (c's unmatched elements are not emitted either) and the state is released.
            private AbstractCharStream ownerStream;
            private CharIteratorEx sourceIter;
            private Collection<? extends Character> right;
            private CharCountTable remainingCounts;
            private long nullCount;
            private long remaining;
            // whether the removals planned make at least one full close-check interval (see hasNext())
            private final boolean closeCheckAtEnd;
            private java.util.Iterator<? extends Character> rightIter;
            private java.util.Iterator<? extends Multiset.Entry<? extends Character>> rightEntryIter;
            private boolean pendingNull;
            private char pendingChar;
            private int pendingCount;
            private boolean drainingSource = true;
            private char next;
            private boolean hasNext;

            SymmetricDifferenceIterator(final AbstractCharStream ownerStream, final CharIteratorEx sourceIter, final Collection<? extends Character> right,
                    final CharCountTable remainingCounts, final long nullCount, final long remaining) {
                this.ownerStream = ownerStream;
                this.sourceIter = sourceIter;
                this.right = right;
                this.remainingCounts = remainingCounts;
                this.nullCount = nullCount;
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
                    while (sourceIter != null && sourceIter.hasNext()) {
                        final char val = sourceIter.nextChar();

                        if (remaining > 0 && remainingCounts != null && remainingCounts.removeOne(val)) {
                            // Nothing to emit yet: the close check rides on remaining, as in createDifferenceIterator(..).
                            if ((--remaining & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0) {
                                if (remaining == 0) {
                                    remainingCounts = null;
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

                    if (remaining > 0 && right != null) {
                        if (right instanceof Multiset<?>) {
                            @SuppressWarnings("unchecked")
                            final Multiset<? extends Character> ms = (Multiset<? extends Character>) right;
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

                            final Multiset.Entry<? extends Character> entry = rightEntryIter.next();
                            final int entryCount = entry.count();

                            if (entryCount <= 0) {
                                continue;
                            }

                            final Character elem = entry.element();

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
                                final char ch = elem;
                                final int take = remainingCounts != null ? remainingCounts.removeUpTo(ch, entryCount) : 0;

                                if (take <= 0) {
                                    continue;
                                }

                                remaining -= take;
                                pendingNull = false;
                                pendingChar = ch;
                                pendingCount = take;
                            }

                            if (remaining == 0) {
                                remainingCounts = null;
                                rightEntryIter = null;
                            }
                        }

                        pendingCount--;
                        next = pendingNull ? ToCharFunction.UNBOX.applyAsChar(null) : pendingChar;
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

                        final Character e = rightIter.next();

                        if (e == null) {
                            if (nullCount > 0) {
                                nullCount--;

                                if (--remaining == 0) {
                                    clearAll();
                                }

                                next = ToCharFunction.UNBOX.applyAsChar(null);
                                hasNext = true;
                                return true;
                            }
                        } else {
                            final char ch = e;

                            if (remainingCounts != null && remainingCounts.removeOne(ch)) {
                                if (--remaining == 0) {
                                    clearAll();
                                }

                                next = ch;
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return next;
            }
        }

        return new SymmetricDifferenceIterator(owner, iter, c, targetCounts, startNullCount, initialRemaining);
    }

    @Override
    public CharStream reversed() throws IllegalStateException {
        assertNotClosed();

        return newStream(reversedIterator(this), false);
    }

    private static CharIteratorEx reversedIterator(final AbstractCharStream source) {
        return new CharIteratorEx() { //NOSONAR
            private AbstractCharStream src; // set by bind(..)
            private boolean initialized = false;

            private char[] elements;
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
            public char nextChar() throws NoSuchElementException {
                if (!initialized) {
                    init();
                }

                if (cursor <= fromIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char ret = elements[--cursor];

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
            public char[] toArray() {
                if (!initialized) {
                    init();
                }

                final int len = cursor - fromIndex;

                if (len <= 0) {
                    elements = null;
                    return N.EMPTY_CHAR_ARRAY;
                }

                final char[] a = new char[len];

                for (int i = 0; i < len; i++) {
                    a[i] = elements[cursor - i - 1];
                }

                cursor = fromIndex;
                elements = null;

                return a;
            }

            @Override
            public CharList toList() {
                // Exactly sized copy (used by toCharList()) instead of the inherited element-by-element growth.
                return CharList.of(toArray());
            }

            private void init() {
                if (!initialized) {
                    final Tuple3<char[], Integer, Integer> tp = src.arrayForIntermediateOp();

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
            CharIteratorEx bind(final AbstractCharStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public CharStream rotated(final int distance) throws IllegalStateException {
        assertNotClosed();

        if (distance == 0) {
            return this;
        }

        return newStream(rotatedIterator(this, distance), false);
    }

    private static CharIteratorEx rotatedIterator(final AbstractCharStream source, final int distance) {
        return new CharIteratorEx() { //NOSONAR
            private AbstractCharStream src; // set by bind(..)
            private boolean initialized = false;

            private char[] elements;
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // 0 <= start + cnt < 2 * len here, so a conditional subtraction replaces the per-element modulo.
                final long position = (long) start + cnt++;
                final char ret = elements[(int) (position < len ? position : position - len) + fromIndex];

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
            public char[] toArray() {
                if (!initialized) {
                    init();
                }

                if (cnt >= len) {
                    elements = null;
                    return N.EMPTY_CHAR_ARRAY;
                }

                final int remaining = len - cnt;
                final char[] a = new char[remaining];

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
            public CharList toList() {
                // Exactly sized copy (used by toCharList()) instead of the inherited element-by-element growth.
                return CharList.of(toArray());
            }

            private void init() {
                if (!initialized) {
                    final Tuple3<char[], Integer, Integer> tp = src.arrayForIntermediateOp();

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
            CharIteratorEx bind(final AbstractCharStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public CharStream shuffled(final Random random) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(random, cs.random);

        return lazyLoad(a -> {
            N.shuffle(a, random);
            return a;
        }, false);
    }

    @Override
    public CharStream sorted() throws IllegalStateException {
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
    public CharStream reverseSorted() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return reversed();
        }

        return newStream(reverseSortedIterator(this, isParallel()), false);
    }

    private static CharIteratorEx reverseSortedIterator(final AbstractCharStream source, final boolean parallel) {
        return new CharIteratorEx() { //NOSONAR
            private AbstractCharStream src; // set by bind(..)
            private boolean initialized = false;
            private char[] sortedArray;
            private int cursor;

            @Override
            public boolean hasNext() {
                if (!initialized) {
                    init();
                }

                return cursor > 0;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (!initialized) {
                    init();
                }

                if (cursor <= 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char ret = sortedArray[--cursor];

                if (cursor == 0) {
                    sortedArray = null;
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
                sortedArray = null;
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
                    sortedArray = null;
                }
            }

            @Override
            public char[] toArray() {
                if (!initialized) {
                    init();
                }

                if (cursor <= 0) {
                    sortedArray = null;
                    return N.EMPTY_CHAR_ARRAY;
                }

                final char[] a;

                if (cursor == sortedArray.length) {
                    a = sortedArray;
                    N.reverse(a);
                } else {
                    a = new char[cursor];

                    for (int i = 0; i < cursor; i++) {
                        a[i] = sortedArray[cursor - i - 1];
                    }
                }

                cursor = 0;
                sortedArray = null;

                return a;
            }

            @Override
            public CharList toList() {
                // Exactly sized copy (used by toCharList()) instead of the inherited element-by-element growth.
                return CharList.of(toArray());
            }

            private void init() {
                if (!initialized) {
                    final char[] sorted = src.toArrayForIntermediateOp();

                    if (parallel) {
                        N.parallelSort(sorted);
                    } else {
                        N.sort(sorted);
                    }

                    cursor = sorted.length;
                    sortedArray = cursor > 0 ? sorted : null;
                    // Set only after the load and sort succeed (r129 set it first): a failed upstream load leaves this
                    // iterator uninitialized, so a retry fails again instead of silently reporting an empty stream.
                    initialized = true;
                    src = null;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            CharIteratorEx bind(final AbstractCharStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    /**
     * Creates a lazily-loaded CharStream by applying the given array transformation operation.
     * The stream materializes all elements into an array and applies {@code operator} when the returned
     * stream is first consumed.
     *
     * @param operator the transformation to apply to the collected element array
     * @param sorted whether the resulting stream should be marked as sorted
     * @return a new CharStream backed by the transformed array
     */
    private CharStream lazyLoad(final UnaryOperator<char[]> operator, final boolean sorted) {
        // The deferred iterator keeps the load-once and cached-failure semantics of every access. Once it has
        // loaded, toArray() transfers or copies the remaining range in one step instead of re-reading it
        // element by element into a growing list (e.g. sorted().toArray(), sorted().reversed()).
        final CharIteratorEx[] loaded = new CharIteratorEx[1];

        final CharIterator deferred = CharIterator.defer(() -> {
            final char[] a = operator.apply(toArrayForIntermediateOp());
            loaded[0] = a == null || a.length == 0 ? CharIteratorEx.empty() : ownedArrayIterator(a);
            return loaded[0];
        });

        // Preserve sorted state on the outer stream (see AbstractStream.lazyLoad).
        return newStream(loadedArrayIterator(deferred, loaded), sorted);
    }

    private static CharIteratorEx ownedArrayIterator(final char[] a) {
        return new CharIteratorEx() { //NOSONAR
            private char[] elements; // set by bind(..)
            private int len;
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char ret = elements[cursor++];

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
            public char[] toArray() {
                if (cursor >= len) {
                    elements = null;
                    return N.EMPTY_CHAR_ARRAY;
                }

                final char[] ret = cursor == 0 ? elements : N.copyOfRange(elements, cursor, len);
                cursor = len;
                elements = null;
                return ret;
            }

            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }

            // Sets the array here, not in a field initializer: an initializer reading the captured parameter makes javac
            // keep it in a synthetic val$a field, which "elements = null" does not release (review 2026-11-26).
            CharIteratorEx bind(final char[] array) {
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
    private static CharIteratorEx loadedArrayIterator(final CharIterator deferred, final CharIteratorEx[] loaded) {
        return new CharIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return deferred.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                return deferred.nextChar();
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
            public char[] toArray() {
                return deferred.hasNext() ? loaded[0].toArray() : N.EMPTY_CHAR_ARRAY;
            }

            @Override
            public CharList toList() {
                return deferred.hasNext() ? loaded[0].toList() : new CharList();
            }
        };
    }

    // Avoid wrappers or checks on each read solely to release a cycle's cache when it closes.
    // Upstream close handlers still run; cached values follow normal iterator reachability.
    @Override
    public CharStream cycled() throws IllegalStateException {
        assertNotClosed();

        return newStream(cycledIterator(this), false);
    }

    private static CharIteratorEx cycledIterator(final AbstractCharStream source) {
        return new CharIteratorEx() { //NOSONAR
            private AbstractCharStream src; // set by bind(..)
            private CharIterator iter = null;
            private CharList list = null;
            private char[] a = null;
            private int len = 0;
            private int cursor = -1;
            private char e = 0;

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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (len > 0) {
                    if (cursor >= len) {
                        cursor = 0;
                    }

                    return a[cursor++];
                } else {
                    e = iter.nextChar();
                    list.add(e);

                    return e;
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
                        list.add(iter.nextChar());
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
                    list = new CharList();
                    // Set only after iteratorEx() succeeds (r129 set it first): if it fails, a retry re-enters init() and
                    // fails again instead of dereferencing the null iter (NPE).
                    initialized = true;
                    src = null;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            CharIteratorEx bind(final AbstractCharStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public CharStream cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(rounds, cs.rounds);

        if (rounds == 0) {
            return limit(0);
        } else if (rounds == 1) {
            return skip(0);
        }

        return newStream(cycledIterator(this, rounds), false);
    }

    private static CharIteratorEx cycledIterator(final AbstractCharStream source, final long rounds) {
        return new CharIteratorEx() { //NOSONAR
            private AbstractCharStream src; // set by bind(..)
            private CharIterator iter = null;
            private CharList list = null;
            private char[] a = null;
            private int len = 0;
            private int cursor = -1;
            private char e = 0;
            private long m = 0;

            private boolean initialized = false;

            @Override
            public boolean hasNext() {
                if (!initialized) {
                    init();
                }

                if (m >= rounds) {
                    return false;
                }

                if (a != null) {
                    // a is only assigned when snapshot.length > 0 and is cleared on exhaustion;
                    // return true while the current or a remaining round still has elements.
                    if (len > 0 && (cursor < len || rounds - m > 1)) {
                        return true;
                    }

                    a = null;
                    len = 0;
                    m = rounds;
                    return false;
                } else if (iter.hasNext()) {
                    return true;
                } else {
                    final char[] snapshot = list.toArray();
                    list = null; // The immutable cycle snapshot now owns the cached values.
                    iter = null;
                    m++;

                    if (m < rounds && snapshot.length > 0) {
                        a = snapshot;
                        len = snapshot.length;
                        cursor = 0;
                        return true;
                    }

                    m = rounds;
                    return false;
                }
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                if (len > 0) {
                    if (cursor >= len) {
                        cursor = 0;
                        m++;
                    }

                    final char ret = a[cursor++];

                    // Release the cached snapshot immediately on the final element of the last round.
                    if (cursor >= len && rounds - m <= 1) {
                        a = null;
                        len = 0;
                        m = rounds;
                    }

                    return ret;
                } else {
                    e = iter.nextChar();
                    list.add(e);

                    return e;
                }
            }

            private boolean ensureFirstRoundCached() {
                if (!initialized) {
                    init();
                }

                if (m >= rounds) {
                    return false;
                }

                if (a == null) {
                    final int alreadyEmitted = list.size();

                    try {
                        while (iter.hasNext()) {
                            list.add(iter.nextChar());
                        }
                    } catch (final Throwable e) { // NOSONAR
                        // deep review 2026-11-30 G42: this bulk drain cached elements that were never handed out. Without
                        // this, a retry (or a later nextChar()/hasNext()) took list.size() as the emitted count and dropped
                        // them from the first round only. Put them back in front of the source and out of the cache, which
                        // is the state element-by-element traversal would have reached; no cost on the per-element path.
                        final int cached = list.size();

                        if (cached > alreadyEmitted) {
                            iter = pendingThenSource(list.copy(alreadyEmitted, cached).toArray(), iter);
                            list.removeRange(alreadyEmitted, cached);
                        }

                        throw e;
                    }

                    final char[] snapshot = list.toArray();
                    list = null;
                    iter = null;

                    if (snapshot.length == 0) {
                        m = rounds;
                        return false;
                    }

                    if (alreadyEmitted < snapshot.length) {
                        a = snapshot;
                        len = snapshot.length;
                        cursor = alreadyEmitted;
                    } else {
                        m++;
                        if (m >= rounds) {
                            return false;
                        }
                        a = snapshot;
                        len = snapshot.length;
                        cursor = 0;
                    }
                } else if (cursor >= len) {
                    cursor = 0;
                    m++;
                    if (m >= rounds) {
                        a = null;
                        len = 0;
                        return false;
                    }
                }

                return true;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return m >= rounds || a != null;
            }

            @Override
            public void advance(long n) {
                if (n <= 0) {
                    return;
                }

                if (!initialized) {
                    init();
                }

                if (m >= rounds) {
                    return;
                }

                while (a == null && n > 0) {
                    if (iter.hasNext()) {
                        list.add(iter.nextChar());
                        n--;
                    } else {
                        ensureFirstRoundCached();
                        break;
                    }
                }

                if (m >= rounds || n <= 0 || len == 0) {
                    return;
                }

                if (cursor >= len) {
                    cursor = 0;
                    m++;
                    if (m >= rounds) {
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
                final long remainingFullRounds = rounds - m - 1;
                final long fullRoundsSkipped = afterCurRound / len;

                if (fullRoundsSkipped >= remainingFullRounds) {
                    a = null;
                    len = 0;
                    m = rounds;
                } else {
                    m += 1 + fullRoundsSkipped;
                    cursor = (int) (afterCurRound % len);
                }
            }

            @Override
            public long count() {
                if (!ensureFirstRoundCached()) {
                    return 0L;
                }

                final long remInCurRound = len - cursor;
                final long remainingFullRounds = rounds - m - 1;
                final long total = Math.addExact(remInCurRound, Math.multiplyExact(remainingFullRounds, (long) len));
                a = null;
                len = 0;
                m = rounds;
                return total;
            }

            @Override
            public char[] toArray() {
                if (!ensureFirstRoundCached()) {
                    return N.EMPTY_CHAR_ARRAY;
                }

                final int remInCurRound = len - cursor;
                final long fullRoundsRemaining = rounds - m - 1;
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
                final char[] result = new char[total];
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
                m = rounds;
                return result;
            }

            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }

            private void init() {
                if (!initialized) {
                    iter = src.iteratorEx();
                    list = new CharList();
                    // Set only after iteratorEx() succeeds (r129 set it first): if it fails, a retry re-enters init() and
                    // fails again instead of dereferencing the null iter (NPE).
                    initialized = true;
                    src = null;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            CharIteratorEx bind(final AbstractCharStream s) {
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
    private static CharIterator pendingThenSource(final char[] pending, final CharIterator source) {
        return new CharIterator() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < pending.length || source.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                return idx < pending.length ? pending[idx++] : source.nextChar();
            }
        };
    }

    @Override
    public Stream<IndexedChar> indexed() throws IllegalStateException {
        assertNotClosed();

        final CharIteratorEx iter = iteratorEx();

        return newStream(new ObjIteratorEx<>() {
            private long idx = 0;

            @Override
            public boolean hasNext() {
                return iter.hasNext();
            }

            @Override
            public IndexedChar next() throws NoSuchElementException {
                return IndexedChar.of(iter.nextChar(), idx++);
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
                        iter.nextChar();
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
        }, true, INDEXED_CHAR_COMPARATOR);
    }

    @Override
    public Stream<Character> boxed() throws IllegalStateException {
        assertNotClosed();

        return newStream(iteratorEx(), isSorted(), isSorted() ? CHAR_COMPARATOR : null);
    }

    @Override
    public CharStream prepend(final char... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return prepend(CharStream.of(a));
    }

    @Override
    public CharStream prepend(final CharStream stream) throws IllegalStateException {
        assertNotClosed();

        if (isParallel()) {
            return CharStream.concat(stream, this).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return CharStream.concat(stream, this);
        }
    }

    @Override
    public CharStream prepend(final OptionalChar optional) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(optional, cs.optional);

        // return prepend(op.stream());
        return optional.isEmpty() ? this : prepend(optional.orElseThrow());
    }

    @Override
    public CharStream append(final char... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return append(CharStream.of(a));
    }

    @Override
    public CharStream append(final CharStream stream) throws IllegalStateException {
        assertNotClosed();

        if (isParallel()) {
            return CharStream.concat(this, stream).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return CharStream.concat(this, stream);
        }
    }

    @Override
    public CharStream append(final OptionalChar optional) throws IllegalStateException, IllegalArgumentException { //NOSONAR
        assertNotClosed();

        checkArgNotNull(optional, cs.optional);

        // return append(op.stream());
        return optional.isEmpty() ? this : append(optional.orElseThrow());
    }

    @Override
    public CharStream appendIfEmpty(final char... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return appendIfEmpty(() -> CharStream.of(a));
    }

    @Override
    public CharStream mergeWith(final CharStream b, final CharBiFunction<MergeResult> nextSelector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(nextSelector, cs.nextSelector);

        if (isParallel()) {
            return CharStream.merge(this, b, nextSelector).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return CharStream.merge(this, b, nextSelector);
        }
    }

    @Override
    public CharStream zipWith(final CharStream b, final CharBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return CharStream.zip(this, b, zipFunction);
    }

    @Override
    public CharStream zipWith(final CharStream b, final CharStream c, final CharTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return CharStream.zip(this, b, c, zipFunction);
    }

    @Override
    public CharStream zipWith(final CharStream b, final char valueForNoneA, final char valueForNoneB, final CharBinaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return CharStream.zip(this, b, valueForNoneA, valueForNoneB, zipFunction);
    }

    @Override
    public CharStream zipWith(final CharStream b, final CharStream c, final char valueForNoneA, final char valueForNoneB, final char valueForNoneC,
            final CharTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return CharStream.zip(this, b, c, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(final Throwables.CharFunction<? extends K, E> keyMapper,
            final Throwables.CharFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);

        return toMap(keyMapper, valueMapper, Suppliers.ofMap());
    }

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.CharFunction<? extends K, E> keyMapper,
            final Throwables.CharFunction<? extends V, E2> valueMapper, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return toMap(keyMapper, valueMapper, Fn.throwingMerger(), mapFactory);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(final Throwables.CharFunction<? extends K, E> keyMapper,
            final Throwables.CharFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        return toMap(keyMapper, valueMapper, mergeFunction, Suppliers.ofMap());
    }

    @Override
    public <K, D, E extends Exception> Map<K, D> groupTo(final Throwables.CharFunction<? extends K, E> keyMapper,
            final Collector<? super Character, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);

        return groupTo(keyMapper, downstream, Suppliers.ofMap());
    }

    @Override
    public <E extends Exception> void forEachIndexed(final Throwables.IntCharConsumer<E> action)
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
    public OptionalChar first() throws IllegalStateException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final CharIterator iter = iteratorEx();

            return iter.hasNext() ? OptionalChar.of(iter.nextChar()) : OptionalChar.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalChar last() throws IllegalStateException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final CharIterator iter = iteratorEx();

            if (!iter.hasNext()) {
                return OptionalChar.empty();
            }

            char next = iter.nextChar();

            while (iter.hasNext()) {
                next = iter.nextChar();
            }

            return OptionalChar.of(next);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @SuppressWarnings("DuplicateThrows")
    @Override
    public OptionalChar onlyOne() throws IllegalStateException, TooManyElementsException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final CharIterator iter = iteratorEx();

            final OptionalChar result = iter.hasNext() ? OptionalChar.of(iter.nextChar()) : OptionalChar.empty();

            if (result.isPresent() && iter.hasNext()) {
                throw new TooManyElementsException("There are at least two elements: " + Strings.concat(result.get(), ", ", iter.nextChar()));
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
    public <E extends Exception> OptionalChar findAny(final Throwables.CharPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return findFirst(predicate);
    }

    @Override
    public Optional<Map<Percentage, Character>> percentiles() throws IllegalStateException {
        assertNotClosed();

        try {
            final char[] a = toArray(false);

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
    public Pair<CharSummaryStatistics, Optional<Map<Percentage, Character>>> summaryStatisticsAndPercentiles() throws IllegalStateException {
        assertNotClosed();

        try {
            final char[] a = toArray(false);

            if (N.isEmpty(a)) {
                return Pair.of(new CharSummaryStatistics(), Optional.empty());
            }

            if (!isSorted()) {
                if (isParallel()) {
                    N.parallelSort(a);
                } else {
                    N.sort(a);
                }
            }

            // Compute sum as a long locally; StreamBase.sum(char[]) wraps the result in
            // toIntExact and throws ArithmeticException on overflow, but CharSummaryStatistics's
            // 4th argument is a long and the analogous summaryStatistics() path accumulates
            // into a long without overflow. Diverging behavior here would cause one API to
            // throw on the same data the other handles cleanly.
            long s = 0;
            for (char v : a) {
                s += v;
            }
            return Pair.of(new CharSummaryStatistics(a.length, a[0], a[a.length - 1], s), Optional.of(N.percentilesOfSorted(a)));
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
            final CharIteratorEx iter = iteratorEx();

            while (iter.hasNext()) {
                joiner.append(iter.nextChar());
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
            final CharIteratorEx iter = iteratorEx();

            while (iter.hasNext()) {
                joiner.append(iter.nextChar());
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
    public <R> R collect(final Supplier<R> supplier, final ObjCharConsumer<? super R> accumulator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);

        @SuppressWarnings("UnnecessaryLocalVariable")
        final BiConsumer<R, R> combiner = collectingCombiner;

        return collect(supplier, accumulator, combiner);
    }
}
