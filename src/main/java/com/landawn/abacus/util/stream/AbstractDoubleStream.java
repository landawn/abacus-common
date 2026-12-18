/*
 * Copyright (C) 2016 HaiYang Li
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

import static com.landawn.abacus.util.function.ToDoubleFunction.UNBOX;

import java.math.BigInteger;
import java.util.Collection;
import java.util.DoubleSummaryStatistics;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.DoubleBinaryOperator;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoublePredicate;
import java.util.function.ObjDoubleConsumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collector;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.DoubleList;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.IndexedDouble;
import com.landawn.abacus.util.InternalUtil;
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
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.DoubleBiFunction;
import com.landawn.abacus.util.function.DoubleBiPredicate;
import com.landawn.abacus.util.function.DoubleMapMultiConsumer;
import com.landawn.abacus.util.function.DoubleTernaryOperator;
import com.landawn.abacus.util.function.DoubleTriPredicate;
import com.landawn.abacus.util.stream.AbstractLongStream.LongCountMap;

/**
 * Abstract base implementation of DoubleStream providing common functionality for double stream operations.
 * This class serves as the foundation for concrete double stream implementations, offering intermediate
 * and terminal operations on sequences of primitive double values.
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
 * DoubleStream stream = DoubleStream.of(1.0, 2.0, 3.0);
 * stream.filter(d -> d > 1.5).forEach(System.out::println);
 * }</pre>
 */
abstract class AbstractDoubleStream extends DoubleStream {

    // deep review 2026-11-30 G31 (stop-flag standard): mapMulti scans the source without emitting while its mapper emits
    // nothing, and reads its stop flag through a plain field, which the JIT hoists out of the scan loop: a close() from
    // another thread (the consumer of a downstream buffered() or parallel stage) was never seen and the scan kept
    // pulling the source for good. The scan now runs in batches of this many pulls and re-reads a volatile flag between
    // two batches only, so the batch loop and the per-element path stay free of volatile accesses.
    static final int SCAN_CLOSE_CHECK_INTERVAL = 4096;

    /**
     * Constructs an AbstractDoubleStream with the specified sorting state and close handlers.
     *
     * @param sorted whether the stream elements are in sorted order
     * @param closeHandlers collection of handlers to execute when the stream is closed
     */
    AbstractDoubleStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);
    }

    @Override
    public DoubleStream rateLimited(final RateLimiter rateLimiter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(rateLimiter, cs.rateLimiter);

        final DoubleConsumer action = it -> rateLimiter.acquire();

        if (isParallel()) {
            //noinspection resource
            return sequential().onEach(action).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return onEach(action);
        }
    }

    @Override
    public DoubleStream delay(final Duration duration) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(duration, cs.duration);

        final long millis = duration.toMillis();

        // deep review 2026-11-30 (round 12, D6): a negative duration is rejected (it was taken as no delay), as
        // Seq.delay(Duration) rejects it and with its message; the check closes this stream. Zero still means no delay.
        checkArgNotNegative(millis, cs.duration);

        if (millis == 0) {
            return this;
        }

        final DoubleConsumer action = new DoubleConsumer() {
            private boolean isFirst = true;

            @Override
            public void accept(final double it) {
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
    public DoubleStream debounce(final Duration duration) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(duration, cs.duration);
        final long millis = duration.toMillis();
        checkArgPositive(millis, cs.duration);

        if (isParallel()) {
            return psp(s -> s.debounce(duration));
        }

        final long durationNanos = TimeUnit.MILLISECONDS.toNanos(millis);
        final DoubleIteratorEx iter = iteratorEx();

        return newStream(new DoubleIteratorEx() { //NOSONAR
            private double prev;
            private boolean hasPrev;
            private long prevTime;
            private double next;
            private byte state;

            @Override
            public boolean hasNext() {
                if (state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                // A nested read from the source could otherwise complete the same burst out of order.
                state = SELECTING;
                try {
                    int superseded = 0;
                    while (iter.hasNext()) {
                        final double value = iter.nextDouble();
                        final long now = System.nanoTime();

                        if (hasPrev) {
                            if (now - prevTime >= durationNanos) {
                                next = prev;
                                prev = value;
                                prevTime = now;
                                state = BUFFERED;
                                return true;
                            }

                            // An unending burst emits nothing. Poll for closure between batches.
                            if ((++superseded & SCAN_CLOSED_CHECK_MASK) == 0 && AbstractDoubleStream.this.isClosed()) {
                                hasPrev = false;
                                state = EXHAUSTED;
                                return false;
                            }
                        }

                        prev = value;
                        prevTime = now;
                        hasPrev = true;
                    }

                    if (hasPrev) {
                        next = prev;
                        hasPrev = false;
                        state = BUFFERED;
                        return true;
                    }

                    state = EXHAUSTED;
                    return false;
                } catch (final Throwable failure) {
                    state = UNBUFFERED;
                    throw failure;
                }
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Only the last buffered value has no following burst. Never probe past that end.
                state = hasPrev ? UNBUFFERED : EXHAUSTED;
                return next;
            }
        }, isSorted());
    }

    @Override
    public DoubleStream skipUntil(final DoublePredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return dropWhile(t -> !predicate.test(t));
    }

    @Override
    public DoubleStream flattMap(final DoubleFunction<? extends java.util.stream.DoubleStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMap(t -> DoubleStream.from(mapper.apply(t)));
    }

    @Override
    public <T> Stream<T> flatMapArrayToObj(final DoubleFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // A source read can close the pipeline before the mapper gets its argument.
        final ObjIteratorEx<T> mapped = new ObjectArrayIterator<>(iteratorEx(), mapper, (source, fn, cursor) -> {
            final double value = source.nextDouble();
            return cursor.closed ? null : fn.apply(value);
        });

        return newStream(mapped, false, null, mergeCloseHandlers(mapped::closeResource, closeHandlers(), true));
    }

    @Override
    public DoubleStream mapMulti(final DoubleMapMultiConsumer mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final DoubleFunction<DoubleStream> secondMapper = t -> {
                final SpinedBuffer.OfDouble buffer = new SpinedBuffer.OfDouble();

                mapper.accept(t, buffer);

                return DoubleStream.of(buffer.iterator());
            };

            return flatMap(secondMapper);
        }

        final DoubleIteratorEx iter = iteratorEx();
        final DoubleIteratorEx mappedIter = new MapMultiIterator() {
            @Override
            boolean readAndMap(final DoubleConsumer output) {
                if (!iter.hasNext() || stopped) {
                    return false;
                }

                final double value = iter.nextDouble();

                if (!stopped) {
                    mapper.accept(value, output);
                }

                return true;
            }
        };

        return newStream(mappedIter, false, mergeCloseHandlers(mappedIter::closeResource, closeHandlers(), true));
    }

    // Used by both DoubleStream.mapMulti and Stream.mapMultiToDouble. Only the producer mutates size and cursor.
    static abstract class MapMultiIterator extends DoubleIteratorEx {
        // The array size limit keeps this value above every valid cursor and emitted index.
        private static final int FILLING = Integer.MAX_VALUE;

        private final DoubleConsumer consumer = this::emit;
        private double[] buffer = N.EMPTY_DOUBLE_ARRAY;
        private int size;
        private int cursor;
        boolean stopped;
        private volatile boolean closeRequested;

        // The source callbacks may close this stage. Check stopped between hasNext, next and the mapper.
        abstract boolean readAndMap(DoubleConsumer output);

        private void emit(final double value) {
            double[] values = buffer;
            final int index = size;
            if (index >= values.length) {
                values = grow(values, index);
                if (values == null) {
                    return;
                }
            }

            values[index] = value;
            size = index + 1;
        }

        private double[] grow(final double[] values, final int index) {
            // A buffered consumer may close the pipeline while the mapper is still emitting.
            // An array detached on close can be shorter than the current expansion.
            if (closeRequested || index > values.length) {
                return null;
            }

            final double[] grown = growMapMultiBuffer(values);
            buffer = grown;
            if (closeRequested) { // A close can race the allocation itself.
                buffer = N.EMPTY_DOUBLE_ARRAY;
                return null;
            }
            return grown;
        }

        private boolean fillBuffer() {
            prepareBuffer();

            try {
                do {
                    for (int i = 0; i < SCAN_CLOSE_CHECK_INTERVAL; i++) {
                        if (stopped || !readAndMap(consumer) || stopped) {
                            stopped = true;
                            buffer = N.EMPTY_DOUBLE_ARRAY;
                            return false;
                        }

                        if (size != 0) {
                            cursor = 0;
                            return true;
                        }
                    }
                } while (!closeRequested);
            } catch (final Throwable e) { // NOSONAR: a failed mapper must discard its partial output even on a checked exception.
                clearBuffer();
                cursor = 0;
                throw e;
            }

            stopped = true;
            return false;
        }

        private void prepareBuffer() {
            // Keep all emissions private until their mapper returns successfully.
            checkSelection(cursor == FILLING);
            clearBuffer();
            cursor = FILLING;
        }

        private void clearBuffer() {
            // Keep normal expansions for reuse. Stale primitive slots retain no references.
            if (size > MAX_BUFFERED_SIZE) {
                buffer = N.EMPTY_DOUBLE_ARRAY;
            }

            size = 0;
        }

        @Override
        public final boolean hasNext() {
            return !stopped && (cursor < size || fillBuffer());
        }

        @Override
        public final double nextDouble() throws NoSuchElementException {
            // Keep the ready check local so a short expansion can be read without
            // another hasNext() call for every emitted value.
            if (stopped || (cursor >= size && !fillBuffer())) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final double[] values = buffer;
            final int index = cursor;

            if (index >= values.length) { // the array was detached after hasNext()
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            cursor = index + 1;
            return values[index];
        }

        @Override
        public final void closeResource() {
            stopped = true;
            closeRequested = true;
            buffer = N.EMPTY_DOUBLE_ARRAY;
        }
    }

    @Override
    public DoubleStream mapPartial(final DoubleFunction<OptionalDouble> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            //noinspection resource
            return mapToObj(mapper)
                    .psp(s -> s.filter(o -> AbstractStream.requireNonNullOptional(o, "OptionalDouble").isPresent()).mapToDouble(Fn.GET_AS_DOUBLE));
        }

        final DoubleIteratorEx iter = iteratorEx();

        return newStream(new DoubleIteratorEx() { //NOSONAR
            private double next;
            private byte state;

            @Override
            public boolean hasNext() {
                if (state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                // Reserve this slot while the source and mapper run. A failed read can be retried.
                state = SELECTING;
                try {
                    int fruitless = 0;
                    while (iter.hasNext()) {
                        final OptionalDouble opt = AbstractStream.requireNonNullOptional(mapper.apply(iter.nextDouble()), "OptionalDouble");
                        if (opt.isPresent()) {
                            next = opt.get();
                            state = BUFFERED;
                            return true;
                        }

                        // A buffered reader may keep scanning an unbounded source after its consumer closes.
                        if ((++fruitless & SCAN_CLOSED_CHECK_MASK) == 0 && AbstractDoubleStream.this.isClosed()) {
                            break;
                        }
                    }

                    // A resource may close on the first end-of-input probe.
                    state = EXHAUSTED;
                    return false;
                } catch (final Throwable failure) {
                    state = UNBUFFERED;
                    throw failure;
                }
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
            }
        }, false);
    }

    @Override
    public DoubleStream mapPartialJdk(final DoubleFunction<java.util.OptionalDouble> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            //noinspection resource
            return mapToObj(mapper).psp(
                    s -> s.filter(o -> AbstractStream.requireNonNullOptional(o, "java.util.OptionalDouble").isPresent()).mapToDouble(Fn.GET_AS_DOUBLE_JDK));
        }

        final DoubleIteratorEx iter = iteratorEx();

        return newStream(new DoubleIteratorEx() { //NOSONAR
            private double next;
            private byte state;

            @Override
            public boolean hasNext() {
                if (state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                // Reserve this slot while the source and mapper run. A failed read can be retried.
                state = SELECTING;
                try {
                    int fruitless = 0;
                    while (iter.hasNext()) {
                        final java.util.OptionalDouble opt = AbstractStream.requireNonNullOptional(mapper.apply(iter.nextDouble()), "java.util.OptionalDouble");
                        if (opt.isPresent()) {
                            next = opt.getAsDouble();
                            state = BUFFERED;
                            return true;
                        }

                        // A buffered reader may keep scanning an unbounded source after its consumer closes.
                        if ((++fruitless & SCAN_CLOSED_CHECK_MASK) == 0 && AbstractDoubleStream.this.isClosed()) {
                            break;
                        }
                    }

                    // A resource may close on the first end-of-input probe.
                    state = EXHAUSTED;
                    return false;
                } catch (final Throwable failure) {
                    state = UNBUFFERED;
                    throw failure;
                }
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
            }
        }, false);
    }

    @Override
    public DoubleStream rangeMap(final DoubleBiPredicate sameRange, final DoubleBinaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(sameRange, cs.sameRange);
        checkArgNotNull(mapper, cs.mapper);

        final GroupScan<DoubleIteratorEx> scan = new GroupScan<>(this, iteratorEx());

        return newStream(rangeIterator(scan, sameRange, mapper), false);
    }

    // Construct group iterators in a static context so an enclosing stream reference cannot
    // keep the source alive after GroupScan releases it.
    private static DoubleIteratorEx rangeIterator(final GroupScan<DoubleIteratorEx> scan, final DoubleBiPredicate sameRange,
            final DoubleBinaryOperator mapper) {
        return new DoubleIteratorEx() { //NOSONAR
            private double next;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                return scan.ready(hasNext);
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                final double left;
                double right;
                final DoubleIteratorEx iter = scan.begin();
                try {
                    left = hasNext ? next : iter.nextDouble();
                    right = left;

                    hasNext = false;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        next = iter.nextDouble();
                        hasNext = true;

                        if (sameRange.test(left, next)) {
                            right = next;
                        } else {
                            break;
                        }

                        hasNext = false;
                    }
                } finally {
                    scan.end();
                }

                return mapper.applyAsDouble(left, right);
            }
        };
    }

    @Override
    public <T> Stream<T> rangeMapToObj(final DoubleBiPredicate sameRange, final DoubleBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(sameRange, cs.sameRange);
        checkArgNotNull(mapper, cs.mapper);

        final GroupScan<DoubleIteratorEx> scan = new GroupScan<>(this, iteratorEx());

        return newStream(rangeObjectIterator(scan, sameRange, mapper), false, null);
    }

    private static <T> ObjIteratorEx<T> rangeObjectIterator(final GroupScan<DoubleIteratorEx> scan, final DoubleBiPredicate sameRange,
            final DoubleBiFunction<? extends T> mapper) {
        return new ObjIteratorEx<>() { //NOSONAR
            private double next;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                return scan.ready(hasNext);
            }

            @Override
            public T next() throws NoSuchElementException {
                final double left;
                double right;
                final DoubleIteratorEx iter = scan.begin();
                try {
                    left = hasNext ? next : iter.nextDouble();
                    right = left;

                    hasNext = false;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        next = iter.nextDouble();
                        hasNext = true;

                        if (sameRange.test(left, next)) {
                            right = next;
                        } else {
                            break;
                        }

                        hasNext = false;
                    }
                } finally {
                    scan.end();
                }

                return mapper.apply(left, right);
            }
        };
    }

    @Override
    public Stream<DoubleList> collapse(final DoubleBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);

        final GroupScan<DoubleIteratorEx> scan = new GroupScan<>(this, iteratorEx());

        return newStream(collapseIterator(scan, collapsible), false, null);
    }

    private static ObjIteratorEx<DoubleList> collapseIterator(final GroupScan<DoubleIteratorEx> scan, final DoubleBiPredicate collapsible) {
        return new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private double next = 0;

            @Override
            public boolean hasNext() {
                return scan.ready(hasNext);
            }

            @Override
            public DoubleList next() throws NoSuchElementException {
                final DoubleIteratorEx iter = scan.begin();
                try {
                    final double first = hasNext ? next : (next = iter.nextDouble());
                    final DoubleList result = new DoubleList(9);
                    result.add(first);

                    hasNext = false;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        final double previous = next;
                        next = iter.nextDouble();
                        hasNext = true;

                        if (collapsible.test(previous, next)) {
                            result.add(next);
                        } else {
                            break;
                        }

                        hasNext = false;
                    }

                    return result;
                } finally {
                    scan.end();
                }
            }
        };
    }

    @Override
    public DoubleStream collapse(final DoubleBiPredicate collapsible, final DoubleBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        final GroupScan<DoubleIteratorEx> scan = new GroupScan<>(this, iteratorEx());

        return newStream(collapseIterator(scan, collapsible, mergeFunction), false);
    }

    private static DoubleIteratorEx collapseIterator(final GroupScan<DoubleIteratorEx> scan, final DoubleBiPredicate collapsible,
            final DoubleBinaryOperator mergeFunction) {
        return new DoubleIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private double next = 0;

            @Override
            public boolean hasNext() {
                return scan.ready(hasNext);
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                final DoubleIteratorEx iter = scan.begin();
                try {
                    double res = hasNext ? next : (next = iter.nextDouble());

                    hasNext = false;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        final double previous = next;
                        next = iter.nextDouble();
                        hasNext = true;

                        if (collapsible.test(previous, next)) {
                            res = mergeFunction.applyAsDouble(res, next);
                        } else {
                            break;
                        }

                        hasNext = false;
                    }

                    return res;
                } finally {
                    scan.end();
                }
            }
        };
    }

    @Override
    public DoubleStream collapse(final DoubleTriPredicate collapsible, final DoubleBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        final GroupScan<DoubleIteratorEx> scan = new GroupScan<>(this, iteratorEx());

        return newStream(collapseIterator(scan, collapsible, mergeFunction), false);
    }

    private static DoubleIteratorEx collapseIterator(final GroupScan<DoubleIteratorEx> scan, final DoubleTriPredicate collapsible,
            final DoubleBinaryOperator mergeFunction) {
        return new DoubleIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private double next = 0;

            @Override
            public boolean hasNext() {
                return scan.ready(hasNext);
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                final DoubleIteratorEx iter = scan.begin();
                try {
                    final double first = hasNext ? next : (next = iter.nextDouble());
                    double res = first;

                    hasNext = false;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        final double previous = next;
                        next = iter.nextDouble();
                        hasNext = true;

                        if (collapsible.test(first, previous, next)) {
                            res = mergeFunction.applyAsDouble(res, next);
                        } else {
                            break;
                        }

                        hasNext = false;
                    }

                    return res;
                } finally {
                    scan.end();
                }
            }
        };
    }

    @Override
    public DoubleStream skip(final long n, final DoubleConsumer onSkip) throws IllegalStateException, IllegalArgumentException {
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

        return dropWhile(new DoublePredicate() {
            private long remaining = n;

            @Override
            public boolean test(final double value) {
                if (remaining == 0) {
                    return false;
                }

                remaining--; // The input has been consumed even if onSkip throws.
                onSkip.accept(value);
                return true;
            }
        });
    }

    @Override
    public DoubleStream filter(final DoublePredicate predicate, final DoubleConsumer onDrop) throws IllegalStateException, IllegalArgumentException {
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
    public DoubleStream dropWhile(final DoublePredicate predicate, final DoubleConsumer onDrop) throws IllegalStateException, IllegalArgumentException {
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
    public DoubleStream step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1) {
            return skip(0);
        }

        final long skip = step - 1;
        final DoubleIteratorEx input = iteratorEx();

        final class StepIterator extends DoubleIteratorEx implements PrimitiveStep {
            private final boolean resumable = ObjIteratorEx.skipKind(input) != ObjIteratorEx.SKIP_BY_OWN_ADVANCE;
            private final long[] left = resumable ? new long[1] : null;
            private long gap;
            private boolean reading;
            private boolean selected;

            @Override
            public DoubleIteratorEx selectedInput(final boolean probed) {
                // An allocation hint follows a successful probe. A seek can arrive before any
                // probe and must not open a lazy source or run a pending skip just to size it.
                return probed || selected || PrimitiveStep.canInspect(input) ? input : null;
            }

            @Override
            public long stride() {
                return skip + 1;
            }

            @Override
            public long gap() {
                return gap;
            }

            @Override
            public void gap(final long value) {
                gap = value;
            }

            @Override
            public void reading(final boolean active) {
                checkSelection(active && reading);
                reading = active;
            }

            @Override
            public boolean hasNext() {
                checkSelection(reading);
                reading = true;

                try {
                    if (gap != 0 && !skipGap()) {
                        return false;
                    }

                    if (input.hasNext()) {
                        return true;
                    }

                    gap = ObjIteratorEx.END_OF_SOURCE;
                    return false;
                } finally {
                    reading = false;
                }
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                checkSelection(reading);
                reading = true;

                try {
                    if (gap != 0 && !skipGap()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final double next = input.nextDouble();
                    if (!selected) {
                        selected = true;
                    }

                    // Defer the gap so first() and limit(n) never read past the requested value.
                    gap = skip;
                    return next;
                } finally {
                    reading = false;
                }
            }

            // Preserve partial progress and remember an exhausted resource-backed input.
            private boolean skipGap() {
                if ((gap > SCAN_CLOSED_CHECK_INTERVAL || gap < 0) && !skipLongGap(AbstractDoubleStream.this, left, resumable)) {
                    return false;
                }

                if (resumable) {
                    try {
                        input.advanceResumably(gap, left);
                    } catch (final Throwable e) {
                        gap = left[0];
                        throw e;
                    }

                    if (left[0] == ObjIteratorEx.END_OF_SOURCE) {
                        gap = ObjIteratorEx.END_OF_SOURCE;
                        return false;
                    }

                    gap = 0;
                } else {
                    final long distance = gap;

                    if (!input.supportsFailureAtomicAdvance()) {
                        // A failing non-atomic advance leaves an unknown position: never re-skip the gap on a retry.
                        gap = 0;
                    }

                    // Bulk advance, never element by element: such an upstream (a materialized result, say) advances
                    // without reading the skipped elements.
                    input.advance(distance);
                    gap = 0;
                }

                return true;
            }

            @Override
            long remainingForCount() {
                return selectedSize();
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return selectedSize() != -1;
            }

            @Override
            boolean coversPrefixForCount(final long length) {
                // A zero-length check asks only whether counting will preserve callbacks.
                return length == 0 || selectedSize() >= length;
            }

            @Override
            public void advance(final long n) {
                if (n > 0 && consume(n, 0, true, 0) < 0) {
                    super.advanceResumably(n, new long[1]);
                }
            }

            @Override
            void advanceResumably(final long n, final long[] left) {
                // An explicit override lets skipKind recognize the resumable bulk advance.
                super.advanceResumably(n, left);
            }

            @Override
            long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
                return countSelections(skipped, cap, prefix);
            }

            @Override
            public long count() {
                return ObjIteratorEx.skipKind(input) == ObjIteratorEx.SKIP_BY_NEXT ? super.count() : countSteps(this, DoubleIteratorEx::nextDouble);
            }
        }

        return newStream(new StepIterator(), isSorted());
    }

    @Override
    public DoubleStream scan(final DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(accumulator, cs.accumulator);

        return newStream(new ScanIterator(iteratorEx(), accumulator), false);
    }

    @Override
    public DoubleStream scan(final double init, final DoubleBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        return scan(init, false, accumulator);
    }

    @Override
    public DoubleStream scan(final double init, final boolean initIncluded, final DoubleBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(accumulator, cs.accumulator);

        return newStream(new ScanIterator(iteratorEx(), init, initIncluded, accumulator), false);
    }

    private static final class ScanIterator extends DoubleIteratorEx {
        private DoubleIteratorEx input;
        private DoubleBinaryOperator accumulator;
        private double prefix;
        private boolean started;
        private boolean emitInitial;
        private boolean reading;

        ScanIterator(final DoubleIteratorEx input, final DoubleBinaryOperator accumulator) {
            this.input = input;
            this.accumulator = accumulator;
        }

        ScanIterator(final DoubleIteratorEx input, final double init, final boolean initIncluded, final DoubleBinaryOperator accumulator) {
            this(input, accumulator);
            prefix = init;
            started = true;
            emitInitial = initIncluded;
        }

        @Override
        public boolean hasNext() {
            checkSelection(reading);
            if (emitInitial || input == null) {
                return emitInitial;
            }

            reading = true;
            try {
                if (input.hasNext()) {
                    return true;
                }

                input = null;
                accumulator = null;
                return false;
            } finally {
                reading = false;
            }
        }

        @Override
        public double nextDouble() throws NoSuchElementException {
            checkSelection(reading);
            if (emitInitial) {
                emitInitial = false;
                return prefix;
            }
            if (input == null) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            // A nested read from either callback could overwrite the prefix still in use.
            // Commit only after the source and, when needed, the accumulator both succeed.
            reading = true;
            try {
                final double value = input.nextDouble();
                prefix = started ? accumulator.applyAsDouble(prefix, value) : value;
                started = true;
                return prefix;
            } finally {
                reading = false;
            }
        }
    }

    @Override
    public DoubleStream intersection(final Collection<?> c) throws IllegalStateException {
        return filterByOccurrences(c, true);
    }

    // Both operations consume at most one occurrence of each right-hand key per input.
    // Keep the count loop specialized to avoid boxing and dispatch for each occurrence.
    private DoubleStream filterByOccurrences(final Collection<?> c, final boolean retainMatches) {
        assertNotClosed();

        LongCountMap counts = null;
        long total = 0;

        try {
            if (N.notEmpty(c)) {
                final var entries = InternalUtil.occurrenceEntries(c);
                if (entries != null) {
                    final int expected = entries.size();

                    for (final Multiset.Entry<?> entry : entries) {
                        final int count = entry.count();

                        if (count > 0 && entry.element() instanceof Double v) {
                            if (counts == null) {
                                counts = new LongCountMap(expected);
                            }

                            counts.add(Double.doubleToLongBits(v), count);
                            total += count;
                        }
                    }
                } else {
                    final int expected = c.size() >> 1;

                    for (final Object e : c) {
                        if (e instanceof Double v) {
                            if (counts == null) {
                                counts = new LongCountMap(expected);
                            }

                            counts.add(Double.doubleToLongBits(v), 1L);
                            total++;
                        }
                    }
                }
            }
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }

        final DoubleIteratorEx iter = iteratorEx();
        if (retainMatches) {
            return newStream(createIntersectionIterator(this, iter, counts, total), isSorted());
        }

        return total == 0 ? newStream(iter, isSorted()) : newStream(createDifferenceIterator(this, iter, counts, total), isSorted());
    }

    private static DoubleIteratorEx createIntersectionIterator(final AbstractDoubleStream owner, final DoubleIteratorEx iter, final LongCountMap counts,
            final long initialRemaining) {
        final class IntersectionIterator extends DoubleIteratorEx { //NOSONAR
            // deep review 2026-12-04 G31 (as G22-1/G35): the stream intersection(..) was called on. Its isClosed() is asked
            // once per SCAN_CLOSED_CHECK_INTERVAL elements read without a match, as filter(..) does (round 19 of the
            // 2026-11-30 review; Stream.intersection is built on filter): a reader thread of a downstream buffered() or
            // parallel stage inside this scan of an endless source read on for ever after close(). Once that check has
            // seen the close, the traversal has ended: the state is released and the source is not asked again.
            private AbstractDoubleStream ownerStream;
            private DoubleIteratorEx sourceIter;
            private LongCountMap targetCounts;
            private long remaining;
            private double next;
            private byte state;

            IntersectionIterator(final AbstractDoubleStream ownerStream, final DoubleIteratorEx sourceIter, final LongCountMap targetCounts,
                    final long remaining) {
                this.ownerStream = ownerStream;
                this.sourceIter = sourceIter;
                this.targetCounts = remaining > 0 ? targetCounts : null;
                this.remaining = remaining;
            }

            @Override
            public boolean hasNext() {
                if (state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                if (sourceIter != null) {
                    // A source callback must not re-enter and mutate shared counts or clear sourceIter mid-scan.
                    state = SELECTING;
                    boolean found = false;
                    try {
                        if (remaining > 0) {
                            scan: for (;;) {
                                // The close check runs between batches of SCAN_CLOSED_CHECK_INTERVAL pulls, outside the inner
                                // loop (as G35 for FloatStream): a counter tested inside this loop measured +10-32% on a scan
                                // that never matches, the batches +3-17% (same JVM, interleaved).
                                for (int k = 0; k < SCAN_CLOSED_CHECK_INTERVAL; k++) {
                                    if (!sourceIter.hasNext()) {
                                        break scan;
                                    }

                                    final double val = sourceIter.nextDouble();

                                    if (targetCounts.removeOne(Double.doubleToLongBits(val))) {
                                        if (--remaining == 0) {
                                            targetCounts = null;
                                        }

                                        next = val;
                                        found = true;
                                        return true;
                                    }
                                }

                                if (ownerStream.isClosed()) {
                                    break;
                                }
                            }
                        } else {
                            ownerStream.drainIntersection(sourceIter);
                        }

                        ownerStream = null;
                        sourceIter = null;
                        targetCounts = null;
                    } finally {
                        state = found ? BUFFERED : (sourceIter == null ? EXHAUSTED : UNBUFFERED);
                    }
                }

                return false;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
            }
        }

        return new IntersectionIterator(owner, iter, counts, initialRemaining);
    }

    @Override
    public DoubleStream difference(final Collection<?> c) throws IllegalStateException {
        return filterByOccurrences(c, false);
    }

    private static DoubleIteratorEx createDifferenceIterator(final AbstractDoubleStream owner, final DoubleIteratorEx iter, final LongCountMap counts,
            final long initialRemaining) {
        final class DifferenceIterator extends DoubleIteratorEx { //NOSONAR
            // deep review 2026-12-04 G31: the stream difference(..) was called on. Its isClosed() is asked once per
            // SCAN_CLOSED_CHECK_INTERVAL removed elements, as filter(..) does (Stream.difference is built on it): a run of
            // removed elements is as long as c's counts make it (a Multiset count of up to 2^31 - 1), and a reader thread
            // of a downstream buffered() or parallel stage read all of it after close(). The check rides on remaining
            // (each time it reaches a multiple of the interval, as G27): a counter of its own in this loop cost 20-30% on
            // a run of removed elements. Once the close is seen, the state is released and the source is not asked again.
            private AbstractDoubleStream ownerStream;
            private DoubleIteratorEx sourceIter;
            private LongCountMap targetCounts;
            private long remaining;
            // whether the removals planned make at least one full close-check interval (see hasNext())
            private final boolean closeCheckAtEnd;
            private double next;
            private byte state;

            DifferenceIterator(final AbstractDoubleStream ownerStream, final DoubleIteratorEx sourceIter, final LongCountMap targetCounts,
                    final long remaining) {
                this.ownerStream = ownerStream;
                this.sourceIter = sourceIter;
                this.targetCounts = targetCounts;
                this.remaining = remaining;
                this.closeCheckAtEnd = remaining >= SCAN_CLOSED_CHECK_INTERVAL;
            }

            @Override
            public boolean hasNext() {
                if (state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                if (sourceIter != null) {
                    // A source callback must not re-enter and mutate shared counts or clear sourceIter mid-scan.
                    state = SELECTING;
                    boolean found = false;
                    try {
                        while (sourceIter.hasNext()) {
                            final double val = sourceIter.nextDouble();

                            if (remaining > 0 && targetCounts.removeOne(Double.doubleToLongBits(val))) {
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
                            found = true;
                            return true;
                        }

                        ownerStream = null;
                        sourceIter = null;
                        targetCounts = null;
                    } finally {
                        state = found ? BUFFERED : (sourceIter == null ? EXHAUSTED : UNBUFFERED);
                    }
                }

                return false;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
            }
        }

        return new DifferenceIterator(owner, iter, counts, initialRemaining);
    }

    final DoubleStream withEmptyAction(final DoubleIteratorEx input, final Runnable action) {
        final EmptyAction<DoubleIteratorEx> state = new EmptyAction<>(input, DoubleIteratorEx.empty(), action);
        return newStream(new EmptyActionIterator(state), input == null || isSorted(), mergeCloseHandlers(state, closeHandlers(), true));
    }

    private static final class EmptyActionIterator extends DoubleIteratorEx implements EmptyActionCursor<DoubleIteratorEx> {
        private final EmptyAction<DoubleIteratorEx> state;

        EmptyActionIterator(final EmptyAction<DoubleIteratorEx> state) {
            this.state = state;
        }

        @Override
        public EmptyAction<DoubleIteratorEx> emptyAction() {
            return state;
        }

        @Override
        public boolean hasNext() {
            return state.hasNext();
        }

        @Override
        public double nextDouble() {
            return state.get().nextDouble();
        }

        @Override
        long remainingForCount() {
            return state.remainingForCount();
        }

        @Override
        RepeatedPrimitive<Double> repeatedSource() {
            final RepeatedPrimitive<Double> source = state.active().repeatedSource();
            return source != null && source.hasNext() ? source : null;
        }

        @Override
        long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            return prefix && skipped == 0 && cap == 0 ? 0 : state.get().tryCountCycle(skipped, cap, prefix);
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return state.get().supportsFailureAtomicAdvance();
        }

        @Override
        public void advance(final long n) {
            if (n > 0) {
                state.get().advance(n);
            }
        }

        @Override
        void advanceResumably(final long n, final long[] left) {
            state.advanceResumably(n, left);
        }

        @Override
        public long count() {
            return state.get().count();
        }

        @Override
        public double[] toArray() {
            return state.get().toArray();
        }

        @Override
        public DoubleList toList() {
            return state.get().toList();
        }

        @Override
        public void closeResource() {
            state.run();
        }
    }

    final DoubleStream withFallback(final DoubleIteratorEx input, final Supplier<? extends DoubleStream> supplier) {
        final Fallback<DoubleStream, DoubleIteratorEx> fallback = new Fallback<>(input, DoubleIteratorEx.empty(), supplier, DoubleStream::iteratorEx);
        return newStream(new FallbackIterator(fallback), false, mergeCloseHandlers(fallback, closeHandlers(), true));
    }

    // The concrete checks let the hot map loop recognize both lazy adapters
    // without an extra flag in every mapper or an interface lookup per value.
    static boolean isLazyInput(final DoubleIteratorEx input) {
        return input instanceof FallbackIterator || input instanceof DoubleIteratorEx.DeferredIterator;
    }

    private static final class FallbackIterator extends DoubleIteratorEx implements FallbackCursor<DoubleIteratorEx> {
        private final Fallback<DoubleStream, DoubleIteratorEx> fallback;

        FallbackIterator(final Fallback<DoubleStream, DoubleIteratorEx> fallback) {
            this.fallback = fallback;
        }

        @Override
        public Fallback<?, DoubleIteratorEx> choice() {
            return fallback;
        }

        @Override
        public boolean hasNext() {
            return fallback.get(this).hasNext() && !fallback.isStopped();
        }

        @Override
        public double nextDouble() {
            return fallback.forNext(this).nextDouble();
        }

        @Override
        long remainingForCount() {
            final long remaining = fallback.get(this).remainingForCount();
            return fallback.isStopped() ? 0 : remaining;
        }

        @Override
        boolean coversPrefixForCount(final long length) {
            final boolean covered = fallback.get(this).coversPrefixForCount(length);
            return fallback.isStopped() ? length == 0 : covered;
        }

        @Override
        long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
            final DoubleIteratorEx input = fallback.get(this);
            return fallback.isStopped() ? 0 : input.tryCountCycle(skipped, cap, prefix);
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return fallback.get(this).supportsFailureAtomicAdvance();
        }

        @Override
        public void advance(final long n) {
            if (n > 0) {
                fallback.get(this).advance(n);
            }
        }

        @Override
        void advanceResumably(final long n, final long[] left) {
            fallback.advanceResumably(this, n, left);
        }

        @Override
        public long count() {
            return fallback.get(this).count();
        }

        @Override
        public double[] toArray() {
            return fallback.get(this).toArray();
        }

        @Override
        public DoubleList toList() {
            return fallback.get(this).toList();
        }

        @Override
        public void closeResource() {
            fallback.stop();
        }
    }

    @Override
    public DoubleStream symmetricDifference(final Collection<? extends Double> c) throws IllegalStateException {
        assertNotClosed();

        LongCountMap counts = null;
        long initialNullCount = 0;
        long total = 0;

        // N.notEmpty(c) calls c.isEmpty(), which may throw too: close the stream on that failure as well (review 2026-11-26).
        try {
            if (N.notEmpty(c)) {
                final var entries = InternalUtil.occurrenceEntries(c);
                if (entries != null) {
                    final int expected = entries.size();

                    for (final Multiset.Entry<?> entry : entries) {
                        final int count = entry.count();

                        if (count <= 0) {
                            continue;
                        }

                        final Object elem = entry.element();

                        if (elem == null) {
                            initialNullCount += count;
                        } else {
                            if (counts == null) {
                                counts = new LongCountMap(expected);
                            }

                            counts.add(Double.doubleToLongBits((Double) elem), count);
                        }

                        total += count;
                    }
                } else {
                    final int expected = c.size() >> 1;

                    for (final Object e : c) {
                        if (e == null) {
                            initialNullCount++;
                        } else {
                            if (counts == null) {
                                counts = new LongCountMap(expected);
                            }

                            counts.add(Double.doubleToLongBits((Double) e), 1L);
                        }

                        total++;
                    }
                }
            }
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }

        final DoubleIteratorEx iter = iteratorEx();

        if (total == 0) {
            // deep review 2026-11-27 (coordinator, as G36-2): nothing to remove or append, so the result is this stream's
            // elements as they are and keeps its sorted state.
            return newStream(iter, isSorted());
        }

        return newStream(createSymmetricDifferenceIterator(this, iter, c, counts, initialNullCount, total), false);
    }

    // Extracted static factory: its local class receives all state through its constructor (no captured locals), so javac adds
    // no outer-this or synthetic val$ count-map/collection fields that clearAll() could not release.
    private static DoubleIteratorEx createSymmetricDifferenceIterator(final AbstractDoubleStream owner, final DoubleIteratorEx iter,
            final Collection<? extends Double> c, final LongCountMap targetCounts, final long startNullCount, final long initialRemaining) {
        // Inline two-phase iterator avoids .append(), which would close this stream before emitting elements from c.
        final class SymmetricDifferenceIterator extends DoubleIteratorEx implements SymmetricDifferenceCursor<Double> { //NOSONAR
            // deep review 2026-12-04 G31: the stream symmetricDifference(..) was called on, asked once per
            // SCAN_CLOSED_CHECK_INTERVAL removed source elements (on remaining, as in createDifferenceIterator(..)): once it
            // has been closed, the traversal has ended (c's unmatched elements are not emitted either) and the state is
            // released.
            private AbstractDoubleStream ownerStream;
            private DoubleIteratorEx sourceIter;
            private Collection<? extends Double> right;
            private LongCountMap remainingCounts;
            private long nullCount;
            private long remaining;
            // whether the removals planned make at least one full close-check interval (see hasNext())
            private final boolean closeCheckAtEnd;
            private java.util.Iterator<? extends Double> rightIter;
            private java.util.Iterator<? extends Multiset.Entry<? extends Double>> rightEntryIter;
            private int pendingCount;
            private boolean drainingSource = true;
            private double next;
            private byte state;

            SymmetricDifferenceIterator(final AbstractDoubleStream ownerStream, final DoubleIteratorEx sourceIter, final Collection<? extends Double> right,
                    final LongCountMap remainingCounts, final long nullCount, final long remaining) {
                this.ownerStream = ownerStream;
                this.sourceIter = sourceIter;
                this.right = right;
                this.nullCount = nullCount;
                this.remainingCounts = remainingCounts;
                this.remaining = remaining;
                this.closeCheckAtEnd = remaining >= SCAN_CLOSED_CHECK_INTERVAL;
            }

            private boolean consumeOccurrences(final int count) {
                remaining -= count;
                // Unmatched nulls still have to be unboxed, but need no per-value counts.
                if (remaining == nullCount) {
                    remainingCounts = null;
                }
                return remaining == 0;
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
                if (state != UNBUFFERED) {
                    checkSelection(state == SELECTING);
                    return state == BUFFERED;
                }

                // A callback from either input must not advance the shared frequency counts twice.
                state = SELECTING;
                boolean found = false;
                try {
                    found = findNext();
                    return found;
                } finally {
                    state = found ? BUFFERED : UNBUFFERED;
                }
            }

            private boolean findNext() {
                if (drainingSource) {
                    while (sourceIter.hasNext()) {
                        final double val = sourceIter.nextDouble();

                        if (remainingCounts != null && remainingCounts.removeOne(Double.doubleToLongBits(val))) {
                            consumeOccurrences(1);
                            if ((remaining & (SCAN_CLOSED_CHECK_INTERVAL - 1)) == 0) {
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
                        return true;
                    }

                    drainingSource = false;
                    sourceIter = null;
                    // deep review 2026-12-04 coordinator (round 2): ownerStream is kept (released by clearAll()) so that the
                    // scan of the right-hand input below, which skips the entries the source has already matched, sees a close.

                    if (remaining == 0 || right == null) {
                        clearAll();
                        return false;
                    }
                }

                // Retry a failed iterator acquisition independently of the exhausted source.
                if (right != null) {
                    final var entries = InternalUtil.occurrenceEntries(right);
                    if (entries != null) {
                        rightEntryIter = entries.iterator();
                    } else {
                        rightIter = right.iterator();
                    }

                    right = null;
                }

                if (pendingCount > 0) {
                    pendingCount--;
                    return true;
                }

                if (nextUnmatched(ownerStream, rightIter, rightEntryIter)) {
                    return true;
                }

                clearAll();
                return false;
            }

            @Override
            public boolean selectOccurrences(final Double value, final int occurrences) {
                final int take;
                if (value == null) {
                    if (nullCount == 0) {
                        return false;
                    }

                    take = (int) Math.min(occurrences, nullCount);
                    nullCount -= take;
                    next = UNBOX.applyAsDouble(null);
                } else {
                    if (remainingCounts == null) {
                        return false;
                    }

                    take = remainingCounts.removeUpTo(Double.doubleToLongBits(value), occurrences);
                    if (take == 0) {
                        return false;
                    }

                    next = value;
                }

                if (consumeOccurrences(take)) {
                    clearAll();
                }
                pendingCount = take - 1;
                return true;
            }

            @Override
            public int consumeBuffered(final long limit) {
                checkSelection(state == SELECTING);
                if (limit <= 0) {
                    return 0;
                }

                final int current = state == BUFFERED ? 1 : 0;
                state = UNBUFFERED;
                final int further = (int) Math.min(limit - current, pendingCount);
                pendingCount -= further;
                return further + current;
            }

            @Override
            long remainingForCount() {
                return ownerStream == null ? pendingCount + (state == BUFFERED ? 1L : 0L) : -1;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return ownerStream == null;
            }

            @Override
            public long count() {
                return countOccurrences();
            }

            @Override
            public void advance(final long n) {
                skipOccurrences(n, null);
            }

            @Override
            void advanceResumably(final long n, final long[] left) {
                skipOccurrences(n, left);
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
            }
        }

        return new SymmetricDifferenceIterator(owner, iter, c, targetCounts, startNullCount, initialRemaining);
    }

    @Override
    public DoubleStream reversed() throws IllegalStateException {
        assertNotClosed();

        final SeriesOrder<Double> order = reorderPrimitive(true, 0);
        return order == null ? newStream(reversedIterator(this), false) : newStream(new DoubleIteratorEx.Ordered(order), false);
    }

    private static DoubleIteratorEx reversedIterator(final AbstractDoubleStream source) {
        return new DoubleIteratorEx() { //NOSONAR
            private AbstractDoubleStream src; // set by bind(..)
            private boolean initialized = false;
            private boolean loading;

            private double[] elements;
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
            public double nextDouble() throws NoSuchElementException {
                if (!initialized) {
                    init();
                }

                if (cursor <= fromIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double ret = elements[--cursor];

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
            public double[] toArray() {
                if (!initialized) {
                    init();
                }

                final int len = cursor - fromIndex;

                if (len <= 0) {
                    elements = null;
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final double[] a = new double[len];

                for (int i = 0; i < len; i++) {
                    a[i] = elements[cursor - i - 1];
                }

                cursor = fromIndex;
                elements = null;

                return a;
            }

            @Override
            public DoubleList toList() {
                // Exactly sized copy (used by toDoubleList()) instead of the inherited element-by-element growth.
                return DoubleList.of(toArray());
            }

            private void init() {
                // The source or one of its close handlers may try to read this cursor during the load.
                checkSelection(loading);
                loading = true;
                try {
                    final Tuple3<double[], Integer, Integer> tp = src.arrayForIntermediateOp();

                    fromIndex = tp._2;
                    toIndex = tp._3;
                    elements = fromIndex < toIndex ? tp._1 : null;

                    cursor = toIndex;
                    // Set only after the load succeeds (r129 set it first): a failed upstream load leaves this iterator
                    // uninitialized, so a retry fails again instead of running on the unloaded null array (NPE).
                    initialized = true;
                    src = null;
                } finally {
                    loading = false;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            DoubleIteratorEx bind(final AbstractDoubleStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public DoubleStream rotated(final int distance) throws IllegalStateException {
        assertNotClosed();

        if (distance == 0) {
            return this;
        }

        final SeriesOrder<Double> order = reorderPrimitive(false, distance);
        return order == null ? newStream(rotatedIterator(this, distance), false) : newStream(new DoubleIteratorEx.Ordered(order), false);
    }

    private static DoubleIteratorEx rotatedIterator(final AbstractDoubleStream source, final int distance) {
        return new DoubleIteratorEx() { //NOSONAR
            private AbstractDoubleStream src; // set by bind(..)
            private boolean initialized = false;
            private boolean loading;

            private double[] elements;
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
            public double nextDouble() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // 0 <= start + cnt < 2 * len here, so a conditional subtraction replaces the per-element modulo.
                final long position = (long) start + cnt++;
                final double ret = elements[(int) (position < len ? position : position - len) + fromIndex];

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
            public double[] toArray() {
                if (!initialized) {
                    init();
                }

                if (cnt >= len) {
                    elements = null;
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final int remaining = len - cnt;
                final double[] a = new double[remaining];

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
            public DoubleList toList() {
                // Exactly sized copy (used by toDoubleList()) instead of the inherited element-by-element growth.
                return DoubleList.of(toArray());
            }

            private void init() {
                // The source or one of its close handlers may try to read this cursor during the load.
                checkSelection(loading);
                loading = true;
                try {
                    final Tuple3<double[], Integer, Integer> tp = src.arrayForIntermediateOp();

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
                } finally {
                    loading = false;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            DoubleIteratorEx bind(final AbstractDoubleStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public DoubleStream shuffled(final Random random) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(random, cs.random);

        return lazyLoad(a -> {
            N.shuffle(a, random);
            return a;
        }, false);
    }

    @Override
    public DoubleStream sorted() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return this;
        }

        final SeriesOrder<Double> order = sortPrimitive(false);
        if (order != null) {
            return newStream(new DoubleIteratorEx.Ordered(order), true);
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
    public DoubleStream reverseSorted() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return reversed();
        }

        final SeriesOrder<Double> order = sortPrimitive(true);
        return order == null ? newStream(reverseSortedIterator(this, isParallel()), false) : newStream(new DoubleIteratorEx.Ordered(order), false);
    }

    private static DoubleIteratorEx reverseSortedIterator(final AbstractDoubleStream source, final boolean parallel) {
        return new DoubleIteratorEx() { //NOSONAR
            private AbstractDoubleStream src; // set by bind(..)
            private boolean initialized = false;
            private boolean loading;
            private double[] aar;
            private int cursor;

            @Override
            public boolean hasNext() {
                if (!initialized) {
                    init();
                }

                return cursor > 0;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (!initialized) {
                    init();
                }

                if (cursor <= 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double ret = aar[--cursor];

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
            public double[] toArray() {
                if (!initialized) {
                    init();
                }

                if (cursor <= 0) {
                    aar = null;
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final double[] a;

                if (cursor == aar.length) {
                    a = aar;
                    N.reverse(a);
                } else {
                    a = new double[cursor];

                    for (int i = 0; i < cursor; i++) {
                        a[i] = aar[cursor - i - 1];
                    }
                }

                cursor = 0;
                aar = null;

                return a;
            }

            @Override
            public DoubleList toList() {
                // Exactly sized copy (used by toDoubleList()) instead of the inherited element-by-element growth.
                return DoubleList.of(toArray());
            }

            private void init() {
                if (!initialized) {
                    // The source or one of its close handlers may try to read this cursor during the load.
                    checkSelection(loading);
                    loading = true;
                    try {
                        final double[] sorted = src.toArrayForIntermediateOp();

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
                    } finally {
                        loading = false;
                    }
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            DoubleIteratorEx bind(final AbstractDoubleStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    /**
     * Creates a lazily-loaded DoubleStream by applying the given array transformation operation.
     * The stream materializes all elements into an array and applies {@code operator} when the returned
     * stream is first consumed.
     *
     * @param operator the transformation to apply to the collected element array
     * @param sorted whether the resulting stream should be marked as sorted
     * @return a new DoubleStream backed by the transformed array
     */
    private DoubleStream lazyLoad(final UnaryOperator<double[]> operator, final boolean sorted) {
        // The deferred iterator keeps the load-once and cached-failure semantics of every access. Once it has
        // loaded, toArray() transfers or copies the remaining range in one step instead of re-reading it
        // element by element into a growing list (e.g. sorted().toArray(), sorted().reversed()).
        final DoubleIteratorEx[] loaded = new DoubleIteratorEx[1];

        final DoubleIterator deferred = DoubleIterator.defer(() -> {
            final double[] a = operator.apply(toArrayForIntermediateOp());
            loaded[0] = a == null || a.length == 0 ? DoubleIteratorEx.empty() : ownedArrayIterator(a);
            return loaded[0];
        });

        // Preserve sorted state on the outer stream (see AbstractStream.lazyLoad).
        return newStream(loadedArrayIterator(deferred, loaded), sorted);
    }

    private static DoubleIteratorEx ownedArrayIterator(final double[] a) {
        return new DoubleIteratorEx() { //NOSONAR
            private double[] elements; // set by bind(..)
            private int len;
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double ret = elements[cursor++];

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
            public double[] toArray() {
                if (cursor >= len) {
                    elements = null;
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final double[] ret = cursor == 0 ? elements : N.copyOfRange(elements, cursor, len);
                cursor = len;
                elements = null;
                return ret;
            }

            @Override
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }

            // Sets the array here, not in a field initializer: an initializer reading the captured parameter makes javac
            // keep it in a synthetic val$a field, which "elements = null" does not release (review 2026-11-26).
            DoubleIteratorEx bind(final double[] array) {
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
    private static DoubleIteratorEx loadedArrayIterator(final DoubleIterator deferred, final DoubleIteratorEx[] loaded) {
        return new DoubleIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return deferred.hasNext();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return deferred.nextDouble();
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
            public double[] toArray() {
                return deferred.hasNext() ? loaded[0].toArray() : N.EMPTY_DOUBLE_ARRAY;
            }

            @Override
            public DoubleList toList() {
                return deferred.hasNext() ? loaded[0].toList() : new DoubleList();
            }
        };
    }

    // Avoid wrappers or checks on each read solely to release a cycle's cache when it closes.
    // Upstream close handlers still run; cached values follow normal iterator reachability.
    @Override
    public DoubleStream cycled() throws IllegalStateException {
        assertNotClosed();

        return newStream(cycledIterator(this), false);
    }

    @SuppressWarnings("deprecation")
    private static DoubleIteratorEx cycledIterator(final AbstractDoubleStream source) {
        final class InfiniteCycle extends CycleCursor implements UnboundedCycle {
            private AbstractDoubleStream src; // set by bind(..)
            private DoubleIteratorEx iter = null;
            private DoubleList list = null;
            private double[] a = null;
            private int len = 0;
            private int cursor = -1;

            private byte state = CYCLE_NEW;
            private CycleReplay replay;

            @Override
            public boolean hasNext() {
                if (state != CYCLE_READY) {
                    if (state == CYCLE_REPLAY) {
                        return replay.probeNext();
                    }
                    init();
                }

                if (a != null) {
                    return len > 0;
                } else if (sourceHasNext()) {
                    return true;
                } else {
                    finishFirstRound();

                    return len > 0;
                }
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return len == 0 ? readFirstRound() : readCached();
            }

            private double readCached() {
                if (cursor >= len) {
                    cursor = 0;
                }

                return a[cursor++];
            }

            private double readFirstRound() {
                if (state != CYCLE_READY) {
                    if (state == CYCLE_REPLAY) {
                        return (Double) replay.next();
                    }
                    init();
                }

                if (a != null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // Keep one guard around both calls while the next position is undecided.
                state = CYCLE_READING;
                try {
                    if (iter.hasNext()) {
                        final double value = iter.nextDouble();
                        list.add(value);
                        return value;
                    }
                } finally {
                    state = CYCLE_READY;
                }

                finishFirstRound();
                if (len == 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return readCached();
            }

            @Override
            long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
                if (!prefix) {
                    return -1;
                }
                if (replay != null || (state == CYCLE_READY && a == null && skipped > SCAN_CLOSED_CHECK_INTERVAL - cap && startReplay())) {
                    return replay.count(BigInteger.valueOf(skipped), cap, true);
                }
                if (state != CYCLE_NEW) {
                    return -1;
                }
                if (skipped == 0 && cap == 0) {
                    return 0;
                }

                final AbstractDoubleStream owner = src;
                if (!retained) {
                    // A fresh terminal count needs only the period length, even for a generator.
                    final DoubleIteratorEx input = owner.iteratorForPipeline();
                    src = null;
                    state = CYCLE_READY;
                    a = N.EMPTY_DOUBLE_ARRAY;
                    return owner.countFreshCycle(-1, skipped, cap, true, input, input.remainingForCount(), DoubleIteratorEx::nextDouble);
                }

                init();
                if (skipped > SCAN_CLOSED_CHECK_INTERVAL - cap && startReplay()) {
                    return replay.count(BigInteger.valueOf(skipped), cap, true);
                }

                final long known;
                state = CYCLE_READING;
                try {
                    known = iter.remainingForCount();
                } finally {
                    state = CYCLE_READY;
                }
                if (known == 0) {
                    a = N.EMPTY_DOUBLE_ARRAY;
                    list = null;
                    iter = null;
                    return 0;
                }
                // UNBOUNDED_SIZE (-2) denotes an infinite source (e.g. a nested cycle), which cannot be buffered either.
                if ((known == UNBOUNDED_SIZE || known > Integer.MAX_VALUE - 8L) && skipped > Integer.MAX_VALUE - 8L - cap) {
                    final DoubleIteratorEx input = iter;
                    a = N.EMPTY_DOUBLE_ARRAY;
                    list = null;
                    iter = null;
                    return owner.countFreshCycle(-1, skipped, cap, true, input, known, DoubleIteratorEx::nextDouble);
                }
                return -1;
            }

            @Override
            long remainingForCount() {
                if (replay != null) {
                    return replay.hasNext() ? UNBOUNDED_SIZE : 0;
                }
                if (a == null) {
                    // A large direct period can switch to arithmetic replay on its
                    // first seek. Small strides must not cache it a value at a time.
                    return supportsFailureAtomicAdvance() ? UNBOUNDED_SIZE : -1;
                }

                return len == 0 ? 0 : UNBOUNDED_SIZE;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return a != null || replay != null || (state != CYCLE_READING && CycleReplay.canSeek(src, iter, list != null && !list.isEmpty()));
            }

            @Override
            int firstRoundPosition() {
                return list == null ? 0 : list.size();
            }

            @Override
            public void advanceWide(final BigInteger count) {
                final BigInteger left = beginCycleAdvance(this, count, a != null || replay != null);
                if (left.signum() == 0) {
                    return;
                }
                if (replay != null) {
                    replay.count(left, 0, true);
                } else if (len > 0) {
                    advance(left.mod(BigInteger.valueOf(len)).longValue());
                }
            }

            @Override
            void advanceCycle(long n) {
                if (replay != null) {
                    replay.advance(n);
                    return;
                }
                if (n <= 0) {
                    return;
                }

                if (state != CYCLE_READY) {
                    init();
                }

                if (a == null && n > SCAN_CLOSED_CHECK_INTERVAL && startReplay()) {
                    replay.advance(n);
                    return;
                }

                if (a == null && n > 0) {
                    state = CYCLE_READING;
                    try {
                        while (n > 0 && iter.hasNext()) {
                            list.add(iter.nextDouble());
                            n--;
                        }
                    } finally {
                        state = CYCLE_READY;
                    }

                    if (n > 0) {
                        finishFirstRound();
                    }
                }

                if (len > 0 && n > 0) {
                    cursor = (int) ((cursor + (n % len)) % len);
                }
            }

            private boolean startReplay() {
                state = CYCLE_READING;
                try {
                    replay = CycleReplay.unbounded(iter, list.isEmpty() ? null : list::get, list.size());
                    if (replay == null) {
                        return false;
                    }
                    iter = null;
                    list = null;
                    return true;
                } finally {
                    state = replay == null ? CYCLE_READY : CYCLE_REPLAY;
                }
            }

            private void finishFirstRound() {
                // The cache is private, so a full backing array can be reused without a copy.
                a = list.trimToSize().internalArray();
                list = null;
                iter = null;
                len = a.length;
                cursor = 0;
            }

            private boolean sourceHasNext() {
                state = CYCLE_READING;
                try {
                    return iter.hasNext();
                } finally {
                    state = CYCLE_READY;
                }
            }

            private void init() {
                if (state == CYCLE_READING) {
                    throw new IllegalStateException("Recursive read while caching a cycle");
                }

                // A failed acquisition leaves the source available to a later attempt.
                iter = src.iteratorForPipeline();
                list = new DoubleList();
                state = CYCLE_READY;
                src = null;
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            DoubleIteratorEx bind(final AbstractDoubleStream s) {
                src = s;
                return this;
            }
        }

        return new InfiniteCycle().bind(source);
    }

    private abstract static class CycleCursor extends DoubleIteratorEx implements RetainedCycleCursor {
        boolean retained;

        abstract int firstRoundPosition();

        abstract void advanceCycle(long n);

        @Override
        public final void advance(final long n) {
            // A skip or ifEmpty around a lazy input can reveal its arithmetic
            // period only after an ordinary read has selected the source.
            if (n > SCAN_CLOSED_CHECK_INTERVAL && firstRoundPosition() == 0 && !supportsFailureAtomicAdvance()) {
                advanceCycle(1);
                advanceCycle(n - 1);
            } else {
                advanceCycle(n);
            }
        }

        @Override
        final void advanceResumably(final long n, final long[] left) {
            // A source fault can interrupt the first round. Keep the completed part of
            // the gap even when a previous failed read buffered more than it delivered.
            final int before = firstRoundPosition();
            try {
                advance(n);
            } catch (final Throwable failure) {
                left[0] = n - (firstRoundPosition() - before);
                throw failure;
            }
        }

        @Override
        public final void markRetained() {
            retained = true;
        }
    }

    @Override
    public DoubleStream cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(rounds, cs.rounds);

        if (rounds == 0) {
            return limit(0);
        } else if (rounds == 1) {
            return skip(0);
        }

        return newStream(cycledIterator(this, rounds), false);
    }

    @SuppressWarnings("deprecation")
    private static DoubleIteratorEx cycledIterator(final AbstractDoubleStream source, final long rounds) {
        final class CycleIterator extends CycleCursor implements PartialCycle { //NOSONAR
            private AbstractDoubleStream src; // set by bind(..)
            private DoubleIteratorEx iter = null;
            private DoubleList list = null;
            private ArrayCycle<double[]> cache;
            // During the first round this counts emitted or skipped elements. A failed bulk read
            // leaves the unconsumed suffix in list[cursor..size), ready for the next attempt.
            // Re-wrapping the source on each failure kept old buffers and grew the call stack.
            private int cursor;
            private boolean exhausted;

            private byte state = CYCLE_NEW;
            private CycleReplay replay;

            @Override
            public boolean hasNext() {
                if (state != CYCLE_READY) {
                    if (state == CYCLE_REPLAY) {
                        return replay.probeNext();
                    }
                    init();
                }

                if (exhausted) {
                    return false;
                }

                if (cache != null) {
                    return cache.values != null;
                } else if (cursor < list.size() || sourceHasNext()) {
                    return true;
                } else {
                    return finishFirstRound();
                }
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                return cache == null ? readFirstRound() : readCached();
            }

            private double readCached() {
                final double[] values = cache.values;
                final int index = cache.nextIndex();
                return values[index];
            }

            private double readFirstRound() {
                if (state != CYCLE_READY) {
                    if (state == CYCLE_REPLAY) {
                        return (Double) replay.next();
                    }
                    init();
                }

                if (exhausted) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                if (cursor < list.size()) {
                    return list.get(cursor++);
                }

                // Keep one guard around both calls while the next position is undecided.
                state = CYCLE_READING;
                try {
                    if (iter.hasNext()) {
                        final double value = iter.nextDouble();
                        list.add(value);
                        cursor++;
                        return value;
                    }
                } finally {
                    state = CYCLE_READY;
                }

                if (!finishFirstRound()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return readCached();
            }

            // Once the source reports exhaustion, freeze the round without another hasNext() call.
            // A bulk drain may have cached elements that still belong to the current round.
            private boolean finishFirstRound() {
                final double[] snapshot = list.trimToSize().internalArray();
                list = null;
                iter = null;

                if (snapshot.length == 0) {
                    exhausted = true;
                    return false;
                }

                cache = new ArrayCycle<>(snapshot, 0, snapshot.length, rounds);
                cache.advance(cursor);

                return true;
            }

            private boolean ensureFirstRoundCached() {
                if (state != CYCLE_READY) {
                    init();
                }

                if (exhausted) {
                    return false;
                }

                if (cache == null) {
                    state = CYCLE_READING;
                    try {
                        while (iter.hasNext()) {
                            list.add(iter.nextDouble());
                        }
                    } finally {
                        state = CYCLE_READY;
                    }

                    return finishFirstRound();
                }

                return cache.values != null;
            }

            @Override
            long remainingForCount() {
                if (replay != null) {
                    return replay.remainingForCount();
                }
                if (cache == null) {
                    if (exhausted) {
                        return 0;
                    }
                    final IteratorEx<?> input = src instanceof IteratorDoubleStream source ? source.elements : iter;
                    return state == CYCLE_READING ? -1 : knownCycleSize(input, rounds, list == null ? 0 : list.size(), cursor);
                }

                return cache.remaining();
            }

            @Override
            public BigInteger freshSizeForCount() {
                return state == CYCLE_NEW ? freshCycleSize(src, rounds) : null;
            }

            @Override
            public boolean canCountFreshPeriod() {
                return state == CYCLE_NEW && (!retained || knownRetainedPeriod(src));
            }

            @Override
            public BigInteger wideRemainingForCount() {
                final long known = remainingForCount();
                if (known >= 0 && known < Long.MAX_VALUE) {
                    return null;
                }
                if (replay != null) {
                    return replay.remaining();
                }
                if (cache == null) {
                    if (state != CYCLE_READY) {
                        init();
                    }

                    state = CYCLE_READING;
                    try {
                        // The period itself can exceed Long.MAX_VALUE. Include every cached
                        // element in each round, deducting only the values already delivered.
                        final BigInteger size = primitiveSeekableSize(iter);
                        if (size != null) {
                            return size.add(BigInteger.valueOf(list.size())).multiply(BigInteger.valueOf(rounds)).subtract(BigInteger.valueOf(cursor));
                        }
                    } finally {
                        state = CYCLE_READY;
                    }

                    if (!ensureFirstRoundCached()) {
                        return null;
                    }
                }
                return cache.wideRemaining();
            }

            @Override
            public void advanceWide(final BigInteger count) {
                final BigInteger left = beginCycleAdvance(this, count, cache != null || replay != null);
                if (left.signum() == 0) {
                    return;
                }
                if (replay != null) {
                    replay.count(left, 0, true);
                } else if (cache != null) {
                    cache.advanceWide(left);
                }
            }

            @Override
            boolean coversPrefixForCount(final long length) {
                if (replay != null) {
                    return replay.remainingForCount() >= length;
                }
                if (length == 0) {
                    // A zero-length probe only asks whether a terminal count preserves callbacks.
                    return true;
                }
                final long known = remainingForCount();
                if (known >= 0) {
                    // A cached round or known-size DirectSelection period answers prefix coverage
                    // in O(1) without materializing the first round into a backing array.
                    return known >= length;
                }
                if (state == CYCLE_NEW) {
                    init();
                    final long loaded = remainingForCount();
                    if (loaded >= 0) {
                        return loaded >= length;
                    }
                }
                return ensureFirstRoundCached() && remainingForCount() >= length;
            }

            @Override
            long tryCountCycle(final long skipped, final long cap, final boolean prefix) {
                if (replay != null) {
                    return replay.count(BigInteger.valueOf(skipped), cap, prefix);
                }
                if (cache != null) {
                    return cache.count(skipped, cap, prefix);
                }
                if (state != CYCLE_NEW) {
                    if (prefix) {
                        return skipped > SCAN_CLOSED_CHECK_INTERVAL - cap && remainingForCount() >= 0
                                ? tryCountCycleRemainder(0, cap, BigInteger.valueOf(skipped), new CycleWindow(null))
                                : -1;
                    }
                    return skipped == 0 && cap == Long.MAX_VALUE ? count() : tryCountCycleRemainder(skipped, cap, null);
                }

                final AbstractDoubleStream owner = src;
                if (prefix && skipped == 0 && cap == 0) {
                    return 0;
                }
                if (!prefix || !retained) {
                    // Only an exposed cursor can need the unread suffix after a prefix count.
                    final DoubleIteratorEx input = owner.iteratorForPipeline();
                    src = null;
                    state = CYCLE_READY;
                    exhausted = true;
                    return owner.countFreshCycle(rounds, skipped, cap, prefix, input, input.remainingForCount(), DoubleIteratorEx::nextDouble);
                }

                // Preserve a fresh cursor on limited counts so a retained iterator can still read the
                // remaining cycle elements. Use CycleReplay for large compact periods, retire only when
                // the count consumes the entire cycle or exceeds MAX_ARRAY_SIZE on a non-replayable period,
                // and otherwise fall back to advancing/buffering.
                init();
                if (skipped > SCAN_CLOSED_CHECK_INTERVAL - cap) {
                    state = CYCLE_READING;
                    try {
                        if (skipped > Integer.MAX_VALUE - 8L - cap) {
                            replay = CycleReplay.forPrefix(iter, rounds);
                        } else {
                            final IteratorEx<?> selected = CycleReplay.selected(iter, false);
                            if (CycleReplay.large(selected)) {
                                replay = new CycleReplay(selected, rounds, null, 0, 0).through(iter);
                            }
                        }
                    } finally {
                        state = replay == null ? CYCLE_READY : CYCLE_REPLAY;
                    }
                    if (replay != null) {
                        iter = null;
                        list = null;
                        return replay.count(BigInteger.valueOf(skipped), cap, true);
                    }
                }

                final long known;
                state = CYCLE_READING;
                try {
                    known = iter.remainingForCount();
                } finally {
                    state = CYCLE_READY;
                }
                if (known == UNBOUNDED_SIZE) {
                    // UNBOUNDED_SIZE (-2) denotes an infinite source (e.g. a nested cycle); avoid buffering beyond array capacity.
                    if (skipped > Integer.MAX_VALUE - 8L - cap) {
                        final DoubleIteratorEx input = iter;
                        iter = null;
                        list = null;
                        exhausted = true;
                        return owner.countFreshCycle(rounds, skipped, cap, true, input, known, DoubleIteratorEx::nextDouble);
                    }
                } else if (known >= 0) {
                    final boolean consumesAll;
                    if (known == 0) {
                        consumesAll = true;
                    } else if (known < Long.MAX_VALUE && rounds <= Long.MAX_VALUE / known) {
                        final long total = rounds * known;
                        consumesAll = skipped >= total || cap >= total - skipped;
                    } else if (known < Long.MAX_VALUE && skipped > Long.MAX_VALUE - cap) {
                        consumesAll = BigInteger.valueOf(known)
                                .multiply(BigInteger.valueOf(rounds))
                                .compareTo(BigInteger.valueOf(skipped).add(BigInteger.valueOf(cap))) <= 0;
                    } else {
                        consumesAll = false;
                    }

                    if (consumesAll || (known > Integer.MAX_VALUE - 8L && skipped > Integer.MAX_VALUE - 8L - cap)) {
                        final DoubleIteratorEx input = iter;
                        iter = null;
                        list = null;
                        exhausted = true;
                        return owner.countFreshCycle(rounds, skipped, cap, true, input, known, DoubleIteratorEx::nextDouble);
                    }
                }

                return skipped > SCAN_CLOSED_CHECK_INTERVAL - cap && remainingForCount() >= 0
                        ? tryCountCycleRemainder(0, cap, BigInteger.valueOf(skipped), new CycleWindow(null))
                        : -1;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return exhausted || cache != null || replay != null
                        || (state != CYCLE_READING && CycleReplay.canSeek(src, iter, list != null && !list.isEmpty()));
            }

            @Override
            int firstRoundPosition() {
                return cursor;
            }

            @Override
            void advanceCycle(long n) {
                if (replay != null) {
                    replay.advance(n);
                    return;
                }
                if (n <= 0) {
                    return;
                }

                if (state != CYCLE_READY) {
                    init();
                }

                if (exhausted) {
                    return;
                }

                if (cache != null) {
                    cache.advance(n);
                    return;
                }

                if (n > SCAN_CLOSED_CHECK_INTERVAL) {
                    final IteratorEx<?> input;
                    state = CYCLE_READING;
                    try {
                        input = CycleReplay.selected(iter, false);
                    } finally {
                        state = CYCLE_READY;
                    }
                    if (CycleReplay.large(input)) {
                        replay = new CycleReplay(input, rounds, list.isEmpty() ? null : list::get, list.size(), cursor).through(iter);
                        iter = null;
                        list = null;
                        state = CYCLE_REPLAY;
                        replay.advance(n);
                        return;
                    }
                }

                if (cursor < list.size()) {
                    final int buffered = (int) Math.min(n, list.size() - cursor);
                    cursor += buffered;
                    n -= buffered;
                }

                if (n > 0) {
                    state = CYCLE_READING;
                    try {
                        while (n > 0 && iter.hasNext()) {
                            list.add(iter.nextDouble());
                            cursor++;
                            n--;
                        }
                    } finally {
                        state = CYCLE_READY;
                    }

                    if (n > 0 && finishFirstRound()) {
                        cache.advance(n);
                    }
                }
            }

            @Override
            public long tryCountCycleRemainder(final long skipped, final long cap, final BigInteger wideSkip, final CycleWindow window) {
                if (replay != null) {
                    return replay.count(wideSkip == null ? BigInteger.valueOf(skipped) : wideSkip, cap, window != null);
                }
                if (state != CYCLE_READY) {
                    init();
                }
                if (exhausted) {
                    return 0;
                }
                if (cache != null) {
                    if (wideSkip != null) {
                        cache.advanceWide(wideSkip);
                    }
                    return cache.count(wideSkip == null ? skipped : 0, cap, window != null);
                }
                if (window != null && window.needsReplay(iter, rounds, list.size(), cursor, wideSkip, cap)) {
                    return countCycleWindow(this, wideSkip, cap);
                }

                // A size or capability check can itself initialize a lazy source.
                state = CYCLE_READING;
                try {
                    final long total = tryCountFirstRound(iter, rounds, list.size(), cursor, skipped, cap, wideSkip, window);
                    if (total >= 0) {
                        list = null;
                        iter = null;
                        exhausted = true;
                    }
                    return total;
                } finally {
                    state = CYCLE_READY;
                }
            }

            @Override
            public long count() {
                final long result = tryCountCycleRemainder(0, Long.MAX_VALUE, null);
                if (result >= 0) {
                    return result;
                }

                return ensureFirstRoundCached() ? cache.count(0, Long.MAX_VALUE, false) : 0;
            }

            private boolean prepareForArray() {
                if (state != CYCLE_READY) {
                    init();
                }

                // Reject an impossible result before trying to cache billions of source elements.
                // A failed size check leaves this iterator available for normal traversal.
                if (cache == null && !exhausted) {
                    state = CYCLE_READING;
                    try {
                        checkFirstRoundSize(rounds, list.size(), cursor, iter.remainingForCount());
                    } finally {
                        state = CYCLE_READY;
                    }
                }

                return ensureFirstRoundCached();
            }

            @Override
            public double[] toArray() {
                if (replay != null) {
                    final double[] result = new double[replay.arraySize()];
                    for (int i = 0; i < result.length; i++) {
                        result[i] = (Double) replay.next();
                    }
                    return result;
                }
                if (!prepareForArray()) {
                    return N.EMPTY_DOUBLE_ARRAY;
                }

                final double[] result = new double[cache.arraySize()];
                cache.copyTo(result, result.length);
                return result;
            }

            @Override
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }

            private boolean sourceHasNext() {
                state = CYCLE_READING;
                try {
                    return iter.hasNext();
                } finally {
                    state = CYCLE_READY;
                }
            }

            private void init() {
                if (state == CYCLE_READING) {
                    throw new IllegalStateException("Recursive read while caching a cycle");
                }

                // A failed acquisition leaves the source available to a later attempt.
                iter = src.iteratorForPipeline();
                list = new DoubleList();
                state = CYCLE_READING;
                src = null;
                try {
                    openPrimitivePeriod(iter);
                } finally {
                    state = CYCLE_READY;
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            DoubleIteratorEx bind(final AbstractDoubleStream s) {
                src = s;
                return this;
            }
        }

        return new CycleIterator().bind(source);
    }

    @Override
    public Stream<IndexedDouble> indexed() throws IllegalStateException {
        assertNotClosed();

        return newStream(new ObjIteratorEx.IndexedIterator<DoubleIteratorEx, IndexedDouble>(iteratorForPipeline()) {
            @Override
            IndexedDouble read() {
                return IndexedDouble.of(input.nextDouble(), commitIndex());
            }

            @Override
            void discard() {
                input.nextDouble();
            }
        }, true, INDEXED_DOUBLE_COMPARATOR);
    }

    @Override
    public Stream<Double> boxed() throws IllegalStateException {
        assertNotClosed();

        return newStream(iteratorForPipeline(), isSorted(), isSorted() ? DOUBLE_COMPARATOR : null);
    }

    @Override
    public DoubleStream prepend(final double... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return prepend(DoubleStream.of(a));
    }

    @Override
    public DoubleStream prepend(final DoubleStream stream) throws IllegalStateException {
        assertNotClosed();

        if (isParallel()) {
            return DoubleStream.concat(stream, this).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return DoubleStream.concat(stream, this);
        }
    }

    @Override
    public DoubleStream prepend(final OptionalDouble optional) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(optional, cs.optional);

        return optional.isEmpty() ? this : prepend(optional.orElseThrow());
    }

    @Override
    public DoubleStream append(final double... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return append(DoubleStream.of(a));
    }

    @Override
    public DoubleStream append(final DoubleStream stream) throws IllegalStateException {
        assertNotClosed();

        if (isParallel()) {
            return DoubleStream.concat(this, stream).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return DoubleStream.concat(this, stream);
        }
    }

    @Override
    public DoubleStream append(final OptionalDouble optional) throws IllegalStateException, IllegalArgumentException { //NOSONAR
        assertNotClosed();

        checkArgNotNull(optional, cs.optional);

        return optional.isEmpty() ? this : append(optional.orElseThrow());
    }

    @Override
    public DoubleStream appendIfEmpty(final double... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return appendIfEmpty(() -> DoubleStream.of(a));
    }

    @Override
    public DoubleStream mergeWith(final DoubleStream b, final DoubleBiFunction<MergeResult> nextSelector)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(nextSelector, cs.nextSelector);

        if (isParallel()) {
            return DoubleStream.merge(this, b, nextSelector).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return DoubleStream.merge(this, b, nextSelector);
        }
    }

    @Override
    public DoubleStream zipWith(final DoubleStream b, final DoubleBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return DoubleStream.zip(this, b, zipFunction);
    }

    @Override
    public DoubleStream zipWith(final DoubleStream b, final DoubleStream c, final DoubleTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return DoubleStream.zip(this, b, c, zipFunction);
    }

    @Override
    public DoubleStream zipWith(final DoubleStream b, final double valueForNoneA, final double valueForNoneB, final DoubleBinaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return DoubleStream.zip(this, b, valueForNoneA, valueForNoneB, zipFunction);
    }

    @Override
    public DoubleStream zipWith(final DoubleStream b, final DoubleStream c, final double valueForNoneA, final double valueForNoneB, final double valueForNoneC,
            final DoubleTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return DoubleStream.zip(this, b, c, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction);
    }

    @Override
    public DoubleStream top(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return limit(0);
        }

        return top(n, DOUBLE_COMPARATOR);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(final Throwables.DoubleFunction<? extends K, E> keyMapper,
            final Throwables.DoubleFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);

        return toMap(keyMapper, valueMapper, Suppliers.ofMap());
    }

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.DoubleFunction<? extends K, E> keyMapper,
            final Throwables.DoubleFunction<? extends V, E2> valueMapper, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return toMap(keyMapper, valueMapper, Fn.throwingMerger(), mapFactory);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(final Throwables.DoubleFunction<? extends K, E> keyMapper,
            final Throwables.DoubleFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        return toMap(keyMapper, valueMapper, mergeFunction, Suppliers.ofMap());
    }

    @Override
    public <K, D, E extends Exception> Map<K, D> groupTo(final Throwables.DoubleFunction<? extends K, E> keyMapper,
            final Collector<? super Double, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);

        return groupTo(keyMapper, downstream, Suppliers.ofMap());
    }

    @Override
    public <E extends Exception> void forEachIndexed(final Throwables.IntDoubleConsumer<E> action)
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
            return iteratorEx().drainSummation().sum();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalDouble average() throws IllegalStateException {
        assertNotClosed();

        try {
            return iteratorEx().drainSummation().average();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalDouble first() throws IllegalStateException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final DoubleIterator iter = iteratorEx();

            return iter.hasNext() ? OptionalDouble.of(iter.nextDouble()) : OptionalDouble.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalDouble last() throws IllegalStateException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final DoubleIteratorEx iter = iteratorEx();

            if (iter instanceof RankSelection source) {
                source.retainLast();
            } else {
                skipToTail(iter, 1);
            }

            if (!iter.hasNext()) {
                return OptionalDouble.empty();
            }

            double next = iter.nextDouble();

            while (iter.hasNext()) {
                next = iter.nextDouble();
            }

            return OptionalDouble.of(next);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @SuppressWarnings("DuplicateThrows")
    @Override
    public OptionalDouble onlyOne() throws IllegalStateException, TooManyElementsException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final DoubleIterator iter = iteratorEx();

            final OptionalDouble result = iter.hasNext() ? OptionalDouble.of(iter.nextDouble()) : OptionalDouble.empty();

            if (result.isPresent() && iter.hasNext()) {
                throw new TooManyElementsException("There are at least two elements: " + Strings.concat(result.get(), ", ", iter.nextDouble()));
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
    public <E extends Exception> OptionalDouble findAny(final Throwables.DoublePredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return findFirst(predicate);
    }

    @Override
    public Optional<Map<Percentage, Double>> percentiles() throws IllegalStateException {
        assertNotClosed();

        try {
            final Map<Percentage, Double> ranks = primitivePercentiles(true);
            if (ranks != null) {
                return Optional.of(ranks);
            }

            final double[] a = toArray(false);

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
    public Pair<DoubleSummaryStatistics, Optional<Map<Percentage, Double>>> summaryStatisticsAndPercentiles() throws IllegalStateException {
        assertNotClosed();

        try {
            final double[] a = toArray(false);

            if (N.isEmpty(a)) {
                return Pair.of(new DoubleSummaryStatistics(), Optional.empty());
            } else {
                // Accumulate through accept in encounter order BEFORE sorting for percentiles so Kahan summation
                // matches summaryStatistics() exactly (not sum(), which is overflow-aware) and NaN/Infinity propagation stays intact.
                final DoubleSummaryStatistics stats = new DoubleSummaryStatistics();

                for (final double e : a) {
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
            final DoubleIteratorEx iter = iteratorEx();

            while (iter.hasNext()) {
                joiner.append(iter.nextDouble());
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
            final DoubleIteratorEx iter = iteratorEx();

            while (iter.hasNext()) {
                joiner.append(iter.nextDouble());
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
    public <R> R collect(final Supplier<R> supplier, final ObjDoubleConsumer<? super R> accumulator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);

        @SuppressWarnings("UnnecessaryLocalVariable")
        final BiConsumer<R, R> combiner = collectingCombiner;

        return collect(supplier, accumulator, combiner);
    }
}
