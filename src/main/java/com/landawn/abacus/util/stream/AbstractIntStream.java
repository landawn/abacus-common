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

import static com.landawn.abacus.util.function.ToIntFunction.UNBOX;

import java.math.BigInteger;
import java.util.Collection;
import java.util.IntSummaryStatistics;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.IntBinaryOperator;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.ObjIntConsumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collector;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.IndexedInt;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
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
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.function.IntBiFunction;
import com.landawn.abacus.util.function.IntBiPredicate;
import com.landawn.abacus.util.function.IntMapMultiConsumer;
import com.landawn.abacus.util.function.IntTernaryOperator;
import com.landawn.abacus.util.function.IntTriPredicate;

/**
 * Abstract base implementation of IntStream providing common functionality for int stream operations.
 * This class serves as the foundation for concrete int stream implementations, offering intermediate
 * and terminal operations on sequences of primitive int values.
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
 * IntStream stream = IntStream.of(1, 2, 3);
 * stream.filter(i -> i > 1).forEach(System.out::println);
 * }</pre>
 */
abstract class AbstractIntStream extends IntStream {

    // deep review 2026-11-30 G22 (stop-flag standard): mapMulti scans the source without emitting while its mapper emits
    // nothing, and reads its stop flag through a plain field, which the JIT hoists out of the scan loop: a close() from
    // another thread (the consumer of a downstream buffered() or parallel stage) was never seen and the scan kept
    // pulling the source for good. The scan now runs in batches of this many pulls and re-reads a volatile flag between
    // two batches only, so the batch loop and the per-element path stay free of volatile accesses.
    private static final int SCAN_CLOSE_CHECK_INTERVAL = 4096;

    /**
     * Constructs an AbstractIntStream with the specified sorting state and close handlers.
     *
     * @param sorted whether the stream elements are in sorted order
     * @param closeHandlers collection of handlers to execute when the stream is closed
     */
    AbstractIntStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
        super(sorted, closeHandlers);
    }

    @Override
    public IntStream rateLimited(final RateLimiter rateLimiter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(rateLimiter, cs.rateLimiter);

        final IntConsumer action = it -> rateLimiter.acquire();

        if (isParallel()) {
            //noinspection resource
            return sequential().onEach(action).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return onEach(action);
        }
    }

    @Override
    public IntStream delay(final Duration duration) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(duration, cs.duration);

        final long millis = duration.toMillis();

        // deep review 2026-11-30 (round 12, D6): a negative duration is rejected (it was taken as no delay), as
        // Seq.delay(Duration) rejects it and with its message; the check closes this stream. Zero still means no delay.
        checkArgNotNegative(millis, cs.duration);

        if (millis == 0) {
            return this;
        }

        final IntConsumer action = new IntConsumer() {
            private boolean isFirst = true;

            @Override
            public void accept(final int it) {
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
    public IntStream debounce(final Duration duration) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(duration, cs.duration);
        final long millis = duration.toMillis();
        checkArgPositive(millis, cs.duration);

        if (isParallel()) {
            return psp(s -> s.debounce(duration));
        }

        final long durationNanos = TimeUnit.MILLISECONDS.toNanos(millis);
        final IntIteratorEx iter = iteratorEx();

        return newStream(new IntIteratorEx() { //NOSONAR
            private int prev;
            private boolean hasPrev;
            private long prevTime;
            private int next;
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
                        final int value = iter.nextInt();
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
                            if ((++superseded & SCAN_CLOSED_CHECK_MASK) == 0 && AbstractIntStream.this.isClosed()) {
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
            public int nextInt() throws NoSuchElementException {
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
    public IntStream skipUntil(final IntPredicate predicate) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return dropWhile(t -> !predicate.test(t));
    }

    @Override
    public IntStream flattMap(final IntFunction<? extends java.util.stream.IntStream> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        return flatMap(t -> IntStream.from(mapper.apply(t)));
    }

    @Override
    public <T> Stream<T> flatMapArrayToObj(final IntFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        // A source read can close the pipeline before the mapper gets its argument.
        final ObjIteratorEx<T> mapped = new ObjectArrayIterator<>(iteratorEx(), mapper, (source, fn, cursor) -> {
            final int value = source.nextInt();
            return cursor.closed ? null : fn.apply(value);
        });

        return newStream(mapped, false, null, mergeCloseHandlers(mapped::closeResource, closeHandlers(), true));
    }

    @Override
    public IntStream mapMulti(final IntMapMultiConsumer mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            final IntFunction<IntStream> secondMapper = t -> {
                final SpinedBuffer.OfInt buffer = new SpinedBuffer.OfInt();

                mapper.accept(t, buffer);

                return IntStream.of(buffer.iterator());
            };

            return flatMap(secondMapper);
        }

        final IntIteratorEx iter = iteratorEx();
        final IntIteratorEx mappedIter = new MapMultiIterator() {
            @Override
            boolean readAndMap(final IntConsumer output) {
                if (!iter.hasNext() || stopped) {
                    return false;
                }

                final int value = iter.nextInt();

                if (!stopped) {
                    mapper.accept(value, output);
                }

                return true;
            }
        };

        return newStream(mappedIter, false, mergeCloseHandlers(mappedIter::closeResource, closeHandlers(), true));
    }

    // Used by both IntStream.mapMulti and Stream.mapMultiToInt. Only the producer mutates size and cursor.
    static abstract class MapMultiIterator extends IntIteratorEx {
        // The array size limit keeps this value above every valid cursor and emitted index.
        private static final int FILLING = Integer.MAX_VALUE;

        private final IntConsumer consumer = this::emit;
        private int[] buffer = N.EMPTY_INT_ARRAY;
        private int size;
        private int cursor;
        boolean stopped;
        private volatile boolean closeRequested;

        // The source callbacks may close this stage. Check stopped between hasNext, next and the mapper.
        abstract boolean readAndMap(IntConsumer output);

        private void emit(final int value) {
            int[] values = buffer;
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

        private int[] grow(final int[] values, final int index) {
            // A buffered consumer may close the pipeline while the mapper is still emitting.
            // An array detached on close can be shorter than the current expansion.
            if (closeRequested || index > values.length) {
                return null;
            }

            final int[] grown = growMapMultiBuffer(values);
            buffer = grown;
            if (closeRequested) { // A close can race the allocation itself.
                buffer = N.EMPTY_INT_ARRAY;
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
                            buffer = N.EMPTY_INT_ARRAY;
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
                buffer = N.EMPTY_INT_ARRAY;
            }

            size = 0;
        }

        @Override
        public final boolean hasNext() {
            return !stopped && (cursor < size || fillBuffer());
        }

        @Override
        public final int nextInt() throws NoSuchElementException {
            // Keep the ready check local so a short expansion can be read without
            // another hasNext() call for every emitted value.
            if (stopped || (cursor >= size && !fillBuffer())) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final int[] values = buffer;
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
            buffer = N.EMPTY_INT_ARRAY;
        }
    }

    @Override
    public IntStream mapPartial(final IntFunction<OptionalInt> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            //noinspection resource
            return mapToObj(mapper).psp(s -> s.filter(o -> AbstractStream.requireNonNullOptional(o, "OptionalInt").isPresent()).mapToInt(Fn.GET_AS_INT));
        }

        final IntIteratorEx iter = iteratorEx();

        return newStream(new IntIteratorEx() { //NOSONAR
            private int next;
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
                        final OptionalInt opt = AbstractStream.requireNonNullOptional(mapper.apply(iter.nextInt()), "OptionalInt");
                        if (opt.isPresent()) {
                            next = opt.get();
                            state = BUFFERED;
                            return true;
                        }

                        // A buffered reader may keep scanning an unbounded source after its consumer closes.
                        if ((++fruitless & SCAN_CLOSED_CHECK_MASK) == 0 && AbstractIntStream.this.isClosed()) {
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
            public int nextInt() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
            }
        }, false);
    }

    @Override
    public IntStream mapPartialJdk(final IntFunction<java.util.OptionalInt> mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(mapper, cs.mapper);

        if (isParallel()) {
            //noinspection resource
            return mapToObj(mapper)
                    .psp(s -> s.filter(o -> AbstractStream.requireNonNullOptional(o, "java.util.OptionalInt").isPresent()).mapToInt(Fn.GET_AS_INT_JDK));
        }

        final IntIteratorEx iter = iteratorEx();

        return newStream(new IntIteratorEx() { //NOSONAR
            private int next;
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
                        final java.util.OptionalInt opt = AbstractStream.requireNonNullOptional(mapper.apply(iter.nextInt()), "java.util.OptionalInt");
                        if (opt.isPresent()) {
                            next = opt.getAsInt();
                            state = BUFFERED;
                            return true;
                        }

                        // A buffered reader may keep scanning an unbounded source after its consumer closes.
                        if ((++fruitless & SCAN_CLOSED_CHECK_MASK) == 0 && AbstractIntStream.this.isClosed()) {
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
            public int nextInt() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
            }
        }, false);
    }

    @Override
    public IntStream rangeMap(final IntBiPredicate sameRange, final IntBinaryOperator mapper) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(sameRange, cs.sameRange);
        checkArgNotNull(mapper, cs.mapper);

        final GroupScan<IntIteratorEx> scan = new GroupScan<>(this, iteratorEx());

        return newStream(rangeIterator(scan, sameRange, mapper), false);
    }

    // Construct group iterators in a static context so an enclosing stream reference cannot
    // keep the source alive after GroupScan releases it.
    private static IntIteratorEx rangeIterator(final GroupScan<IntIteratorEx> scan, final IntBiPredicate sameRange, final IntBinaryOperator mapper) {
        return new IntIteratorEx() { //NOSONAR
            private int next;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                return scan.ready(hasNext);
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                final int left;
                int right;
                final IntIteratorEx iter = scan.begin();
                try {
                    left = hasNext ? next : iter.nextInt();
                    right = left;

                    hasNext = false;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        next = iter.nextInt();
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

                return mapper.applyAsInt(left, right);
            }
        };
    }

    @Override
    public <T> Stream<T> rangeMapToObj(final IntBiPredicate sameRange, final IntBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(sameRange, cs.sameRange);
        checkArgNotNull(mapper, cs.mapper);

        final GroupScan<IntIteratorEx> scan = new GroupScan<>(this, iteratorEx());

        return newStream(rangeObjectIterator(scan, sameRange, mapper), false, null);
    }

    private static <T> ObjIteratorEx<T> rangeObjectIterator(final GroupScan<IntIteratorEx> scan, final IntBiPredicate sameRange,
            final IntBiFunction<? extends T> mapper) {
        return new ObjIteratorEx<>() { //NOSONAR
            private int next;
            private boolean hasNext = false;

            @Override
            public boolean hasNext() {
                return scan.ready(hasNext);
            }

            @Override
            public T next() throws NoSuchElementException {
                final int left;
                int right;
                final IntIteratorEx iter = scan.begin();
                try {
                    left = hasNext ? next : iter.nextInt();
                    right = left;

                    hasNext = false;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        next = iter.nextInt();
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
    public Stream<IntList> collapse(final IntBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);

        final GroupScan<IntIteratorEx> scan = new GroupScan<>(this, iteratorEx());

        return newStream(collapseIterator(scan, collapsible), false, null);
    }

    private static ObjIteratorEx<IntList> collapseIterator(final GroupScan<IntIteratorEx> scan, final IntBiPredicate collapsible) {
        return new ObjIteratorEx<>() { //NOSONAR
            private boolean hasNext = false;
            private int next = 0;

            @Override
            public boolean hasNext() {
                return scan.ready(hasNext);
            }

            @Override
            public IntList next() throws NoSuchElementException {
                final IntIteratorEx iter = scan.begin();
                try {
                    final int first = hasNext ? next : (next = iter.nextInt());
                    final IntList result = new IntList(9);
                    result.add(first);

                    hasNext = false;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        final int previous = next;
                        next = iter.nextInt();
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
    public IntStream collapse(final IntBiPredicate collapsible, final IntBinaryOperator mergeFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        final GroupScan<IntIteratorEx> scan = new GroupScan<>(this, iteratorEx());

        return newStream(collapseIterator(scan, collapsible, mergeFunction), false);
    }

    private static IntIteratorEx collapseIterator(final GroupScan<IntIteratorEx> scan, final IntBiPredicate collapsible,
            final IntBinaryOperator mergeFunction) {
        return new IntIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private int next = 0;

            @Override
            public boolean hasNext() {
                return scan.ready(hasNext);
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                final IntIteratorEx iter = scan.begin();
                try {
                    int res = hasNext ? next : (next = iter.nextInt());

                    hasNext = false;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        final int previous = next;
                        next = iter.nextInt();
                        hasNext = true;

                        if (collapsible.test(previous, next)) {
                            res = mergeFunction.applyAsInt(res, next);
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
    public IntStream collapse(final IntTriPredicate collapsible, final IntBinaryOperator mergeFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(collapsible, cs.collapsible);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        final GroupScan<IntIteratorEx> scan = new GroupScan<>(this, iteratorEx());

        return newStream(collapseIterator(scan, collapsible, mergeFunction), false);
    }

    private static IntIteratorEx collapseIterator(final GroupScan<IntIteratorEx> scan, final IntTriPredicate collapsible,
            final IntBinaryOperator mergeFunction) {
        return new IntIteratorEx() { //NOSONAR
            private boolean hasNext = false;
            private int next = 0;

            @Override
            public boolean hasNext() {
                return scan.ready(hasNext);
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                final IntIteratorEx iter = scan.begin();
                try {
                    final int first = hasNext ? next : (next = iter.nextInt());
                    int res = first;

                    hasNext = false;

                    int groupSize = 0;
                    while (scan.hasNextInGroup(++groupSize)) {
                        final int previous = next;
                        next = iter.nextInt();
                        hasNext = true;

                        if (collapsible.test(first, previous, next)) {
                            res = mergeFunction.applyAsInt(res, next);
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
    public IntStream skip(final long n, final IntConsumer onSkip) throws IllegalStateException, IllegalArgumentException {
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

        return dropWhile(new IntPredicate() {
            private long remaining = n;

            @Override
            public boolean test(final int value) {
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
    public IntStream filter(final IntPredicate predicate, final IntConsumer onDrop) throws IllegalStateException, IllegalArgumentException {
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
    public IntStream dropWhile(final IntPredicate predicate, final IntConsumer onDrop) throws IllegalStateException, IllegalArgumentException {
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
    public IntStream step(final long step) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgPositive(step, cs.step);

        if (step == 1) {
            return skip(0);
        }

        final long skip = step - 1;
        final IntIteratorEx input = iteratorEx();

        final class StepIterator extends IntIteratorEx implements PrimitiveStep {
            private final boolean resumable = ObjIteratorEx.skipKind(input) != ObjIteratorEx.SKIP_BY_OWN_ADVANCE;
            private final long[] left = resumable ? new long[1] : null;
            private long gap;
            private boolean reading;
            private boolean selected;

            @Override
            public IntIteratorEx selectedInput(final boolean probed) {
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
            public int nextInt() throws NoSuchElementException {
                checkSelection(reading);
                reading = true;

                try {
                    if (gap != 0 && !skipGap()) {
                        throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                    }

                    final int next = input.nextInt();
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
                if ((gap > SCAN_CLOSED_CHECK_INTERVAL || gap < 0) && !skipLongGap(AbstractIntStream.this, left, resumable)) {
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
                return ObjIteratorEx.skipKind(input) == ObjIteratorEx.SKIP_BY_NEXT ? super.count() : countSteps(this, IntIteratorEx::nextInt);
            }
        }

        return newStream(new StepIterator(), isSorted());
    }

    @Override
    public IntStream scan(final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(accumulator, cs.accumulator);

        return newStream(new ScanIterator(iteratorEx(), accumulator), false);
    }

    @Override
    public IntStream scan(final int init, final IntBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException {
        return scan(init, false, accumulator);
    }

    @Override
    public IntStream scan(final int init, final boolean initIncluded, final IntBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(accumulator, cs.accumulator);

        return newStream(new ScanIterator(iteratorEx(), init, initIncluded, accumulator), false);
    }

    private static final class ScanIterator extends IntIteratorEx {
        private IntIteratorEx input;
        private IntBinaryOperator accumulator;
        private int prefix;
        private boolean started;
        private boolean emitInitial;
        private boolean reading;

        ScanIterator(final IntIteratorEx input, final IntBinaryOperator accumulator) {
            this.input = input;
            this.accumulator = accumulator;
        }

        ScanIterator(final IntIteratorEx input, final int init, final boolean initIncluded, final IntBinaryOperator accumulator) {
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
        public int nextInt() throws NoSuchElementException {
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
                final int value = input.nextInt();
                prefix = started ? accumulator.applyAsInt(prefix, value) : value;
                started = true;
                return prefix;
            } finally {
                reading = false;
            }
        }
    }

    @Override
    public IntStream top(final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return limit(0);
        }

        return top(n, INT_COMPARATOR);
    }

    @Override
    public IntStream intersection(final Collection<?> c) throws IllegalStateException {
        return filterByOccurrences(c, true);
    }

    // Both operations consume at most one occurrence of each right-hand key per input.
    // Keep the count loop specialized to avoid boxing and dispatch for each occurrence.
    private IntStream filterByOccurrences(final Collection<?> c, final boolean retainMatches) {
        assertNotClosed();

        IntCountMap counts = null;
        long total = 0;

        try {
            if (N.notEmpty(c)) {
                final var entries = InternalUtil.occurrenceEntries(c);
                if (entries != null) {
                    final int expected = entries.size();

                    for (final Multiset.Entry<?> entry : entries) {
                        final int count = entry.count();

                        if (count > 0 && entry.element() instanceof Integer v) {
                            if (counts == null) {
                                counts = new IntCountMap(expected);
                            }

                            counts.add(v, count);
                            total += count;
                        }
                    }
                } else {
                    final int expected = c.size() >> 1;

                    for (final Object e : c) {
                        if (e instanceof Integer v) {
                            if (counts == null) {
                                counts = new IntCountMap(expected);
                            }

                            counts.add(v, 1L);
                            total++;
                        }
                    }
                }
            }
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }

        final IntIteratorEx iter = iteratorEx();
        if (retainMatches) {
            return newStream(createIntersectionIterator(this, iter, counts, total), isSorted());
        }

        return total == 0 ? newStream(iter, isSorted()) : newStream(createDifferenceIterator(this, iter, counts, total), isSorted());
    }

    private static IntIteratorEx createIntersectionIterator(final AbstractIntStream owner, final IntIteratorEx iter, final IntCountMap counts,
            final long initialRemaining) {
        final class IntersectionIterator extends IntIteratorEx { //NOSONAR
            // deep review 2026-12-04 G22: the stream intersection(..) was called on. Its isClosed() is asked once per
            // SCAN_CLOSED_CHECK_INTERVAL elements read in a row without a match, as filter(..) does (round 19 of the
            // 2026-11-30 review; Stream.intersection is built on filter): a reader thread of a downstream buffered() or
            // parallel stage inside this scan of an endless source read on for ever after close(). Once that check has
            // seen the close, the traversal has ended: the state is released and the source is not asked again.
            private AbstractIntStream ownerStream;
            private IntIteratorEx sourceIter;
            private IntCountMap targetCounts;
            private long remaining;
            private int next;
            private byte state;

            IntersectionIterator(final AbstractIntStream ownerStream, final IntIteratorEx sourceIter, final IntCountMap targetCounts, final long remaining) {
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
                                // loop: a counter tested inside this loop measured +10-32% on a scan that never matches, the
                                // batches +3-17% (g35, same JVM, interleaved).
                                for (int k = 0; k < SCAN_CLOSED_CHECK_INTERVAL; k++) {
                                    if (!sourceIter.hasNext()) {
                                        break scan;
                                    }

                                    final int val = sourceIter.nextInt();

                                    if (targetCounts.removeOne(val)) {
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
            public int nextInt() throws NoSuchElementException {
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
    public IntStream difference(final Collection<?> c) throws IllegalStateException {
        return filterByOccurrences(c, false);
    }

    private static IntIteratorEx createDifferenceIterator(final AbstractIntStream owner, final IntIteratorEx iter, final IntCountMap counts,
            final long initialRemaining) {
        final class DifferenceIterator extends IntIteratorEx { //NOSONAR
            // deep review 2026-12-04 G31-3 (as DoubleStream/G27): the stream difference(..) was called on. Its isClosed() is
            // asked once per SCAN_CLOSED_CHECK_INTERVAL removed elements, as filter(..) does (Stream.difference is built on
            // it): a run of removed elements is as long as c's counts make it (a Multiset count of up to 2^31 - 1), and a
            // reader thread of a downstream buffered() or parallel stage read all of it after close(). The check rides on
            // remaining (each time it reaches a multiple of the interval): a counter of its own in this loop cost 20-30% on
            // a run of removed elements. Once the close is seen, the state is released and the source is not asked again.
            private AbstractIntStream ownerStream;
            private IntIteratorEx sourceIter;
            private IntCountMap targetCounts;
            private long remaining;
            // whether the removals planned make at least one full close-check interval (see hasNext())
            private final boolean closeCheckAtEnd;
            private int next;
            private byte state;

            DifferenceIterator(final AbstractIntStream ownerStream, final IntIteratorEx sourceIter, final IntCountMap targetCounts, final long remaining) {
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
                            final int val = sourceIter.nextInt();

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
            public int nextInt() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
            }
        }

        return new DifferenceIterator(owner, iter, counts, initialRemaining);
    }

    final IntStream withEmptyAction(final IntIteratorEx input, final Runnable action) {
        final EmptyAction<IntIteratorEx> state = new EmptyAction<>(input, IntIteratorEx.empty(), action);
        return newStream(new EmptyActionIterator(state), input == null || isSorted(), mergeCloseHandlers(state, closeHandlers(), true));
    }

    private static final class EmptyActionIterator extends IntIteratorEx implements EmptyActionCursor<IntIteratorEx> {
        private final EmptyAction<IntIteratorEx> state;

        EmptyActionIterator(final EmptyAction<IntIteratorEx> state) {
            this.state = state;
        }

        @Override
        public EmptyAction<IntIteratorEx> emptyAction() {
            return state;
        }

        @Override
        public boolean hasNext() {
            return state.hasNext();
        }

        @Override
        public int nextInt() {
            return state.get().nextInt();
        }

        @Override
        long remainingForCount() {
            return state.remainingForCount();
        }

        @Override
        RepeatedPrimitive<Integer> repeatedSource() {
            final RepeatedPrimitive<Integer> source = state.active().repeatedSource();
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
        public int[] toArray() {
            return state.get().toArray();
        }

        @Override
        public IntList toList() {
            return state.get().toList();
        }

        @Override
        public void closeResource() {
            state.run();
        }
    }

    final IntStream withFallback(final IntIteratorEx input, final Supplier<? extends IntStream> supplier) {
        final Fallback<IntStream, IntIteratorEx> fallback = new Fallback<>(input, IntIteratorEx.empty(), supplier, IntStream::iteratorEx);
        return newStream(new FallbackIterator(fallback), false, mergeCloseHandlers(fallback, closeHandlers(), true));
    }

    // The concrete checks let the hot map loop recognize both lazy adapters
    // without an extra flag in every mapper or an interface lookup per value.
    static boolean isLazyInput(final IntIteratorEx input) {
        return input instanceof FallbackIterator || input instanceof IntIteratorEx.DeferredIterator;
    }

    private static final class FallbackIterator extends IntIteratorEx implements FallbackCursor<IntIteratorEx> {
        private final Fallback<IntStream, IntIteratorEx> fallback;

        FallbackIterator(final Fallback<IntStream, IntIteratorEx> fallback) {
            this.fallback = fallback;
        }

        @Override
        public Fallback<?, IntIteratorEx> choice() {
            return fallback;
        }

        @Override
        public boolean hasNext() {
            return fallback.get(this).hasNext() && !fallback.isStopped();
        }

        @Override
        public int nextInt() {
            return fallback.forNext(this).nextInt();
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
            final IntIteratorEx input = fallback.get(this);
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
        public int[] toArray() {
            return fallback.get(this).toArray();
        }

        @Override
        public IntList toList() {
            return fallback.get(this).toList();
        }

        @Override
        public void closeResource() {
            fallback.stop();
        }
    }

    @Override
    public IntStream symmetricDifference(final Collection<? extends Integer> c) throws IllegalStateException {
        assertNotClosed();

        IntCountMap counts = null;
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
                                counts = new IntCountMap(expected);
                            }

                            counts.add((Integer) elem, count);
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
                                counts = new IntCountMap(expected);
                            }

                            counts.add((Integer) e, 1L);
                        }

                        total++;
                    }
                }
            }
        } catch (final Throwable e) { // NOSONAR
            closeAfterFailure(e);
            throw e;
        }

        final IntIteratorEx iter = iteratorEx();

        if (total == 0) {
            // deep review 2026-11-27 (coordinator, as G36-2): nothing to remove or append, so the result is this stream's
            // elements as they are and keeps its sorted state.
            return newStream(iter, isSorted());
        }

        return newStream(createSymmetricDifferenceIterator(this, iter, c, counts, initialNullCount, total), false);
    }

    // Extracted static factory: its local class receives all state through its constructor (no captured locals), so javac adds
    // no outer-this or synthetic val$ count-map/collection fields that clearAll() could not release.
    private static IntIteratorEx createSymmetricDifferenceIterator(final AbstractIntStream owner, final IntIteratorEx iter,
            final Collection<? extends Integer> c, final IntCountMap targetCounts, final long startNullCount, final long initialRemaining) {
        // Inline two-phase iterator avoids .append(), which would close this stream before emitting elements from c.
        final class SymmetricDifferenceIterator extends IntIteratorEx implements SymmetricDifferenceCursor<Integer> { //NOSONAR
            // deep review 2026-12-04 G31-3 (as DoubleStream/G27): the stream symmetricDifference(..) was called on, asked
            // once per SCAN_CLOSED_CHECK_INTERVAL removed source elements (on remaining, as in createDifferenceIterator(..)):
            // once it has been closed, the traversal has ended (c's unmatched elements are not emitted either) and the
            // state is released.
            private AbstractIntStream ownerStream;
            private IntIteratorEx sourceIter;
            private Collection<? extends Integer> right;
            private IntCountMap remainingCounts;
            private long nullCount;
            private long remaining;
            // whether the removals planned make at least one full close-check interval (see hasNext())
            private final boolean closeCheckAtEnd;
            private java.util.Iterator<? extends Integer> rightIter;
            private java.util.Iterator<? extends Multiset.Entry<? extends Integer>> rightEntryIter;
            private int pendingCount;
            private boolean drainingSource = true;
            private int next;
            private byte state;

            SymmetricDifferenceIterator(final AbstractIntStream ownerStream, final IntIteratorEx sourceIter, final Collection<? extends Integer> right,
                    final IntCountMap remainingCounts, final long nullCount, final long remaining) {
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
                        final int val = sourceIter.nextInt();

                        if (remainingCounts != null && remainingCounts.removeOne(val)) {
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
            public boolean selectOccurrences(final Integer value, final int occurrences) {
                final int take;
                if (value == null) {
                    if (nullCount == 0) {
                        return false;
                    }

                    take = (int) Math.min(occurrences, nullCount);
                    nullCount -= take;
                    next = UNBOX.applyAsInt(null);
                } else {
                    if (remainingCounts == null) {
                        return false;
                    }

                    take = remainingCounts.removeUpTo(value, occurrences);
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
            public int nextInt() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return next;
            }
        }

        return new SymmetricDifferenceIterator(owner, iter, c, targetCounts, startNullCount, initialRemaining);
    }

    /**
     * Open-addressed frequency table for int keys and canonical float bits. The latter distinguish signed zeros
     * and treat all NaNs as equal, in keeping with {@link Float#equals(Object)}. Long counts also accommodate multiple entries
     * from a multiset using identity comparison. Colliding keys fall back to a boxed map after bounded probing.
     */
    static final class IntCountMap {
        private long zeroCount;
        private int[] keys;
        private long[] counts;
        private int size;
        private int threshold;
        private Map<Integer, MutableLong> fallback;

        IntCountMap(final int expectedDistinct) {
            final int cap = PrimitiveHash.tableSizeFor(expectedDistinct);
            keys = new int[cap];
            counts = new long[cap];
            threshold = PrimitiveHash.threshold(cap);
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
            int slot = PrimitiveHash.mix(key) & mask;
            int probes = 0;

            while (true) {
                final int existing = ks[slot];

                if (existing == 0) {
                    ks[slot] = key;
                    counts[slot] = delta;

                    if (++size > threshold) {
                        grow();
                    }

                    return;
                }

                if (existing == key) {
                    counts[slot] += delta;
                    return;
                }

                if (++probes >= PrimitiveHash.MAX_PROBES) {
                    if (size >= (ks.length >> 2) && ks.length < PrimitiveHash.MAX_CAPACITY) {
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
            int slot = PrimitiveHash.mix(key) & mask;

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

        // A multiset entry can contribute more than one value. Find its slot just once, even when
        // its key collides. Keep the key at count zero so later slots stay reachable by probing.
        int removeUpTo(final int key, final int limit) {
            if (key == 0) {
                final int taken = (int) Math.min(zeroCount, limit);
                zeroCount -= taken;
                return taken;
            }

            if (fallback != null) {
                final MutableLong count = fallback.get(key);
                if (count == null) {
                    return 0;
                }

                final long available = count.value();
                final int taken = (int) Math.min(available, limit);
                if (taken == available) {
                    fallback.remove(key);
                } else {
                    count.setValue(available - taken);
                }

                return taken;
            }

            final int[] ks = keys;
            final int mask = ks.length - 1;
            int slot = PrimitiveHash.mix(key) & mask;

            while (true) {
                final int existing = ks[slot];

                if (existing == 0) {
                    return 0;
                }

                if (existing == key) {
                    final long available = counts[slot];
                    final int taken = (int) Math.min(available, limit);
                    counts[slot] = available - taken;
                    return taken;
                }

                slot = (slot + 1) & mask;
            }
        }

        private void grow() {
            final int[] oldKeys = keys;
            final long[] oldCounts = counts;

            if (oldKeys.length >= PrimitiveHash.MAX_CAPACITY) {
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
                    int slot = PrimitiveHash.mix(k) & mask;

                    while (nextKeys[slot] != 0) {
                        slot = (slot + 1) & mask;
                    }

                    nextKeys[slot] = k;
                    nextCounts[slot] = oldCounts[i];
                }
            }

            keys = nextKeys;
            counts = nextCounts;
            threshold = PrimitiveHash.threshold(newCap);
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
    public IntStream reversed() throws IllegalStateException {
        assertNotClosed();

        final SeriesOrder<Integer> order = reorderPrimitive(true, 0);
        return order == null ? newStream(reversedIterator(this), false) : newStream(new IntIteratorEx.Ordered(order), false);
    }

    private static IntIteratorEx reversedIterator(final AbstractIntStream source) {
        return new IntIteratorEx() { //NOSONAR
            private AbstractIntStream src; // set by bind(..)
            private boolean initialized = false;
            private boolean loading;

            private int[] elements;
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
            public int nextInt() throws NoSuchElementException {
                if (!initialized) {
                    init();
                }

                if (cursor <= fromIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int ret = elements[--cursor];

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
            public int[] toArray() {
                if (!initialized) {
                    init();
                }

                final int len = cursor - fromIndex;

                if (len <= 0) {
                    elements = null;
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] a = new int[len];

                for (int i = 0; i < len; i++) {
                    a[i] = elements[cursor - i - 1];
                }

                cursor = fromIndex;
                elements = null;

                return a;
            }

            @Override
            public IntList toList() {
                // Exactly sized copy (used by toIntList()) instead of the inherited element-by-element growth.
                return IntList.of(toArray());
            }

            private void init() {
                // The source or one of its close handlers may try to read this cursor during the load.
                checkSelection(loading);
                loading = true;
                try {
                    final Tuple3<int[], Integer, Integer> tp = src.arrayForIntermediateOp();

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
            IntIteratorEx bind(final AbstractIntStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public IntStream rotated(final int distance) throws IllegalStateException {
        assertNotClosed();

        if (distance == 0) {
            return this;
        }

        final SeriesOrder<Integer> order = reorderPrimitive(false, distance);
        return order == null ? newStream(rotatedIterator(this, distance), false) : newStream(new IntIteratorEx.Ordered(order), false);
    }

    private static IntIteratorEx rotatedIterator(final AbstractIntStream source, final int distance) {
        return new IntIteratorEx() { //NOSONAR
            private AbstractIntStream src; // set by bind(..)
            private boolean initialized = false;
            private boolean loading;

            private int[] elements;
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
            public int nextInt() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // 0 <= start + cnt < 2 * len here, so a conditional subtraction replaces the per-element modulo.
                final long position = (long) start + cnt++;
                final int ret = elements[(int) (position < len ? position : position - len) + fromIndex];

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
            public int[] toArray() {
                if (!initialized) {
                    init();
                }

                if (cnt >= len) {
                    elements = null;
                    return N.EMPTY_INT_ARRAY;
                }

                final int remaining = len - cnt;
                final int[] a = new int[remaining];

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
            public IntList toList() {
                // Exactly sized copy (used by toIntList()) instead of the inherited element-by-element growth.
                return IntList.of(toArray());
            }

            private void init() {
                // The source or one of its close handlers may try to read this cursor during the load.
                checkSelection(loading);
                loading = true;
                try {
                    final Tuple3<int[], Integer, Integer> tp = src.arrayForIntermediateOp();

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
            IntIteratorEx bind(final AbstractIntStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    @Override
    public IntStream shuffled(final Random random) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();
        checkArgNotNull(random, cs.random);

        return lazyLoad(a -> {
            N.shuffle(a, random);
            return a;
        }, false);
    }

    @Override
    public IntStream sorted() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return this;
        }

        final SeriesOrder<Integer> order = sortPrimitive(false);
        if (order != null) {
            return newStream(new IntIteratorEx.Ordered(order), true);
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
    public IntStream reverseSorted() throws IllegalStateException {
        assertNotClosed();

        if (isSorted()) {
            return reversed();
        }

        final SeriesOrder<Integer> order = sortPrimitive(true);
        return order == null ? newStream(reverseSortedIterator(this, isParallel()), false) : newStream(new IntIteratorEx.Ordered(order), false);
    }

    private static IntIteratorEx reverseSortedIterator(final AbstractIntStream source, final boolean parallel) {
        return new IntIteratorEx() { //NOSONAR
            private AbstractIntStream src; // set by bind(..)
            private boolean initialized = false;
            private boolean loading;
            private int[] sortedArray;
            private int cursor;

            @Override
            public boolean hasNext() {
                if (!initialized) {
                    init();
                }

                return cursor > 0;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!initialized) {
                    init();
                }

                if (cursor <= 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int ret = sortedArray[--cursor];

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
            public int[] toArray() {
                if (!initialized) {
                    init();
                }

                if (cursor <= 0) {
                    sortedArray = null;
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] a;

                if (cursor == sortedArray.length) {
                    a = sortedArray;
                    N.reverse(a);
                } else {
                    a = new int[cursor];

                    for (int i = 0; i < cursor; i++) {
                        a[i] = sortedArray[cursor - i - 1];
                    }
                }

                cursor = 0;
                sortedArray = null;

                return a;
            }

            @Override
            public IntList toList() {
                // Exactly sized copy (used by toIntList()) instead of the inherited element-by-element growth.
                return IntList.of(toArray());
            }

            private void init() {
                if (!initialized) {
                    // The source or one of its close handlers may try to read this cursor during the load.
                    checkSelection(loading);
                    loading = true;
                    try {
                        final int[] sorted = src.toArrayForIntermediateOp();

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
                    } finally {
                        loading = false;
                    }
                }
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            IntIteratorEx bind(final AbstractIntStream s) {
                src = s;
                return this;
            }
        }.bind(source);
    }

    /**
     * Creates a lazily-loaded IntStream by applying the given array transformation operation.
     * The stream materializes all elements into an array and applies {@code operator} when the returned
     * stream is first consumed.
     *
     * @param operator the transformation to apply to the collected element array
     * @param sorted whether the resulting stream should be marked as sorted
     * @return a new IntStream backed by the transformed array
     */
    private IntStream lazyLoad(final UnaryOperator<int[]> operator, final boolean sorted) {
        // The deferred iterator keeps the load-once and cached-failure semantics of every access. Once it has
        // loaded, toArray() transfers or copies the remaining range in one step instead of re-reading it
        // element by element into a growing list (e.g. sorted().toArray(), sorted().reversed()).
        final IntIteratorEx[] loaded = new IntIteratorEx[1];

        final IntIterator deferred = IntIterator.defer(() -> {
            final int[] a = operator.apply(toArrayForIntermediateOp());
            loaded[0] = a == null || a.length == 0 ? IntIteratorEx.empty() : ownedArrayIterator(a);
            return loaded[0];
        });

        // Preserve sorted state on the outer stream (see AbstractStream.lazyLoad).
        return newStream(loadedArrayIterator(deferred, loaded), sorted);
    }

    private static IntIteratorEx ownedArrayIterator(final int[] a) {
        return new IntIteratorEx() { //NOSONAR
            private int[] elements; // set by bind(..)
            private int len;
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int ret = elements[cursor++];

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
            public int[] toArray() {
                if (cursor >= len) {
                    elements = null;
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] ret = cursor == 0 ? elements : N.copyOfRange(elements, cursor, len);
                cursor = len;
                elements = null;
                return ret;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }

            // Sets the array here, not in a field initializer: an initializer reading the captured parameter makes javac
            // keep it in a synthetic val$a field, which "elements = null" does not release (review 2026-11-26).
            IntIteratorEx bind(final int[] array) {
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
    private static IntIteratorEx loadedArrayIterator(final IntIterator deferred, final IntIteratorEx[] loaded) {
        return new IntIteratorEx() { //NOSONAR
            @Override
            public boolean hasNext() {
                return deferred.hasNext();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                return deferred.nextInt();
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
            public int[] toArray() {
                return deferred.hasNext() ? loaded[0].toArray() : N.EMPTY_INT_ARRAY;
            }

            @Override
            public IntList toList() {
                return deferred.hasNext() ? loaded[0].toList() : new IntList();
            }
        };
    }

    // Avoid wrappers or checks on each read solely to release a cycle's cache when it closes.
    // Upstream close handlers still run; cached values follow normal iterator reachability.
    @Override
    public IntStream cycled() throws IllegalStateException {
        assertNotClosed();

        return newStream(cycledIterator(this), false);
    }

    @SuppressWarnings("deprecation")
    private static IntIteratorEx cycledIterator(final AbstractIntStream source) {
        final class InfiniteCycle extends CycleCursor implements UnboundedCycle {
            private AbstractIntStream src; // set by bind(..)
            private IntIteratorEx iter = null;
            private IntList list = null;
            private int[] a = null;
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
            public int nextInt() throws NoSuchElementException {
                return len == 0 ? readFirstRound() : readCached();
            }

            private int readCached() {
                if (cursor >= len) {
                    cursor = 0;
                }

                return a[cursor++];
            }

            private int readFirstRound() {
                if (state != CYCLE_READY) {
                    if (state == CYCLE_REPLAY) {
                        return (Integer) replay.next();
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
                        final int value = iter.nextInt();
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

                final AbstractIntStream owner = src;
                if (!retained) {
                    // A fresh terminal count needs only the period length, even for a generator.
                    final IntIteratorEx input = owner.iteratorForPipeline();
                    src = null;
                    state = CYCLE_READY;
                    a = N.EMPTY_INT_ARRAY;
                    return owner.countFreshCycle(-1, skipped, cap, true, input, input.remainingForCount(), IntIteratorEx::nextInt);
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
                    a = N.EMPTY_INT_ARRAY;
                    list = null;
                    iter = null;
                    return 0;
                }
                // UNBOUNDED_SIZE (-2) denotes an infinite source (e.g. a nested cycle), which cannot be buffered either.
                if ((known == UNBOUNDED_SIZE || known > Integer.MAX_VALUE - 8L) && skipped > Integer.MAX_VALUE - 8L - cap) {
                    final IntIteratorEx input = iter;
                    a = N.EMPTY_INT_ARRAY;
                    list = null;
                    iter = null;
                    return owner.countFreshCycle(-1, skipped, cap, true, input, known, IntIteratorEx::nextInt);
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
                            list.add(iter.nextInt());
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
                list = new IntList();
                state = CYCLE_READY;
                src = null;
            }

            // Sets src here, not in a field initializer: an initializer reading the captured parameter makes javac keep it
            // in a synthetic val$source field, which "src = null" does not release (review 2026-11-26).
            IntIteratorEx bind(final AbstractIntStream s) {
                src = s;
                return this;
            }
        }

        return new InfiniteCycle().bind(source);
    }

    private abstract static class CycleCursor extends IntIteratorEx implements RetainedCycleCursor {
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
    public IntStream cycled(final long rounds) throws IllegalStateException, IllegalArgumentException {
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
    private static IntIteratorEx cycledIterator(final AbstractIntStream source, final long rounds) {
        final class CycleIterator extends CycleCursor implements PartialCycle { //NOSONAR
            private AbstractIntStream src; // set by bind(..)
            private IntIteratorEx iter = null;
            private IntList list = null;
            private ArrayCycle<int[]> cache;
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
            public int nextInt() throws NoSuchElementException {
                return cache == null ? readFirstRound() : readCached();
            }

            private int readCached() {
                final int[] values = cache.values;
                final int index = cache.nextIndex();
                return values[index];
            }

            private int readFirstRound() {
                if (state != CYCLE_READY) {
                    if (state == CYCLE_REPLAY) {
                        return (Integer) replay.next();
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
                        final int value = iter.nextInt();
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
                final int[] snapshot = list.trimToSize().internalArray();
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
                            list.add(iter.nextInt());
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
                    final IteratorEx<?> input = src instanceof IteratorIntStream source ? source.elements : iter;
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

                final AbstractIntStream owner = src;
                if (prefix && skipped == 0 && cap == 0) {
                    return 0;
                }
                if (!prefix || !retained) {
                    // Only an exposed cursor can need the unread suffix after a prefix count.
                    final IntIteratorEx input = owner.iteratorForPipeline();
                    src = null;
                    state = CYCLE_READY;
                    exhausted = true;
                    return owner.countFreshCycle(rounds, skipped, cap, prefix, input, input.remainingForCount(), IntIteratorEx::nextInt);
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
                        final IntIteratorEx input = iter;
                        iter = null;
                        list = null;
                        exhausted = true;
                        return owner.countFreshCycle(rounds, skipped, cap, true, input, known, IntIteratorEx::nextInt);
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
                        final IntIteratorEx input = iter;
                        iter = null;
                        list = null;
                        exhausted = true;
                        return owner.countFreshCycle(rounds, skipped, cap, true, input, known, IntIteratorEx::nextInt);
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
                            list.add(iter.nextInt());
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
            public int[] toArray() {
                if (replay != null) {
                    final int[] result = new int[replay.arraySize()];
                    for (int i = 0; i < result.length; i++) {
                        result[i] = (Integer) replay.next();
                    }
                    return result;
                }
                if (!prepareForArray()) {
                    return N.EMPTY_INT_ARRAY;
                }

                final int[] result = new int[cache.arraySize()];
                cache.copyTo(result, result.length);
                return result;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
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
                list = new IntList();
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
            IntIteratorEx bind(final AbstractIntStream s) {
                src = s;
                return this;
            }
        }

        return new CycleIterator().bind(source);
    }

    @Override
    public Stream<IndexedInt> indexed() throws IllegalStateException {
        assertNotClosed();

        return newStream(new ObjIteratorEx.IndexedIterator<IntIteratorEx, IndexedInt>(iteratorForPipeline()) {
            @Override
            IndexedInt read() {
                return IndexedInt.of(input.nextInt(), commitIndex());
            }

            @Override
            void discard() {
                input.nextInt();
            }
        }, true, INDEXED_INT_COMPARATOR);
    }

    @Override
    public Stream<Integer> boxed() throws IllegalStateException {
        assertNotClosed();

        return newStream(iteratorForPipeline(), isSorted(), isSorted() ? INT_COMPARATOR : null);
    }

    @Override
    public IntStream prepend(final int... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return prepend(IntStream.of(a));
    }

    @Override
    public IntStream prepend(final IntStream stream) throws IllegalStateException {
        assertNotClosed();

        if (isParallel()) {
            return IntStream.concat(stream, this).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return IntStream.concat(stream, this);
        }
    }

    @Override
    public IntStream prepend(final OptionalInt optional) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(optional, cs.optional);

        return optional.isEmpty() ? this : prepend(optional.orElseThrow());
    }

    @Override
    public IntStream append(final int... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return append(IntStream.of(a));
    }

    @Override
    public IntStream append(final IntStream stream) throws IllegalStateException {
        assertNotClosed();

        if (isParallel()) {
            return IntStream.concat(this, stream).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return IntStream.concat(this, stream);
        }
    }

    @Override
    public IntStream append(final OptionalInt optional) throws IllegalStateException, IllegalArgumentException { //NOSONAR
        assertNotClosed();

        checkArgNotNull(optional, cs.optional);

        return optional.isEmpty() ? this : append(optional.orElseThrow());
    }

    @Override
    public IntStream appendIfEmpty(final int... a) throws IllegalStateException {
        assertNotClosed();

        if (N.isEmpty(a)) {
            return this;
        }

        return appendIfEmpty(() -> IntStream.of(a));
    }

    @Override
    public IntStream mergeWith(final IntStream b, final IntBiFunction<MergeResult> nextSelector) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(nextSelector, cs.nextSelector);

        if (isParallel()) {
            return IntStream.merge(this, b, nextSelector).parallel(maxThreadNum(), splitStrategy(), asyncExecutor(), cancelUncompletedThreads());
        } else {
            return IntStream.merge(this, b, nextSelector);
        }
    }

    @Override
    public IntStream zipWith(final IntStream b, final IntBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return IntStream.zip(this, b, zipFunction);
    }

    @Override
    public IntStream zipWith(final IntStream b, final IntStream c, final IntTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return IntStream.zip(this, b, c, zipFunction);
    }

    @Override
    public IntStream zipWith(final IntStream b, final int valueForNoneA, final int valueForNoneB, final IntBinaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return IntStream.zip(this, b, valueForNoneA, valueForNoneB, zipFunction);
    }

    @Override
    public IntStream zipWith(final IntStream b, final IntStream c, final int valueForNoneA, final int valueForNoneB, final int valueForNoneC,
            final IntTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        checkArgNotNull(b, cs.b);
        checkArgNotNull(c, cs.c);
        checkArgNotNull(zipFunction, cs.zipFunction);

        return IntStream.zip(this, b, c, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(final Throwables.IntFunction<? extends K, E> keyMapper,
            final Throwables.IntFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);

        return toMap(keyMapper, valueMapper, Suppliers.ofMap());
    }

    @Override
    public <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(final Throwables.IntFunction<? extends K, E> keyMapper,
            final Throwables.IntFunction<? extends V, E2> valueMapper, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mapFactory, cs.mapFactory);

        return toMap(keyMapper, valueMapper, Fn.throwingMerger(), mapFactory);
    }

    @Override
    public <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(final Throwables.IntFunction<? extends K, E> keyMapper,
            final Throwables.IntFunction<? extends V, E2> valueMapper, final BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2 {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(valueMapper, cs.valueMapper);
        checkArgNotNull(mergeFunction, cs.mergeFunction);

        return toMap(keyMapper, valueMapper, mergeFunction, Suppliers.ofMap());
    }

    @Override
    public <K, D, E extends Exception> Map<K, D> groupTo(final Throwables.IntFunction<? extends K, E> keyMapper,
            final Collector<? super Integer, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(keyMapper, cs.keyMapper);
        checkArgNotNull(downstream, cs.downstream);

        return groupTo(keyMapper, downstream, Suppliers.ofMap());
    }

    @Override
    public <E extends Exception> void forEachIndexed(final Throwables.IntIntConsumer<E> action)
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
    public OptionalInt first() throws IllegalStateException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final IntIterator iter = iteratorEx();

            return iter.hasNext() ? OptionalInt.of(iter.nextInt()) : OptionalInt.empty();
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @Override
    public OptionalInt last() throws IllegalStateException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final IntIteratorEx iter = iteratorEx();

            if (iter instanceof RankSelection source) {
                source.retainLast();
            } else {
                skipToTail(iter, 1);
            }

            if (!iter.hasNext()) {
                return OptionalInt.empty();
            }

            int next = iter.nextInt();

            while (iter.hasNext()) {
                next = iter.nextInt();
            }

            return OptionalInt.of(next);
        } catch (final Throwable e) {
            closeAfterFailure(e);
            throw e;
        } finally {
            close();
        }
    }

    @SuppressWarnings("DuplicateThrows")
    @Override
    public OptionalInt onlyOne() throws IllegalStateException, TooManyElementsException {
        assertNotClosed();

        try {
            @SuppressWarnings("resource")
            final IntIterator iter = iteratorEx();

            final OptionalInt result = iter.hasNext() ? OptionalInt.of(iter.nextInt()) : OptionalInt.empty();

            if (result.isPresent() && iter.hasNext()) {
                throw new TooManyElementsException("There are at least two elements: " + Strings.concat(result.get(), ", ", iter.nextInt()));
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
    public <E extends Exception> OptionalInt findAny(final Throwables.IntPredicate<E> predicate) throws IllegalStateException, IllegalArgumentException, E {
        assertNotClosed();

        checkArgNotNull(predicate, cs.predicate);

        return findFirst(predicate);
    }

    @Override
    public Optional<Map<Percentage, Integer>> percentiles() throws IllegalStateException {
        assertNotClosed();

        try {
            final Map<Percentage, Integer> ranks = primitivePercentiles(true);
            if (ranks != null) {
                return Optional.of(ranks);
            }

            final int[] a = toArray(false);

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
    public Pair<IntSummaryStatistics, Optional<Map<Percentage, Integer>>> summaryStatisticsAndPercentiles() throws IllegalStateException {
        assertNotClosed();

        try {
            // Inspect ranks before summaryStatistics consumes the original cursor.
            final Map<Percentage, Integer> ranks = primitivePercentiles(false);
            if (ranks != null) {
                return Pair.of(summaryStatistics(), Optional.of(ranks));
            }

            final int[] a = toArray(false);

            if (N.isEmpty(a)) {
                return Pair.of(new IntSummaryStatistics(), Optional.empty());
            }

            if (!isSorted()) {
                if (isParallel()) {
                    N.parallelSort(a);
                } else {
                    N.sort(a);
                }
            }

            // Compute the sum as a long locally; N.sum(int...) returns an int and throws
            // ArithmeticException on overflow, but IntSummaryStatistics's
            // 4th argument is a long and the analogous summaryStatistics() path accumulates
            // into a long without overflow. Diverging behavior here would cause one API to
            // throw on the same data the other handles cleanly.
            long s = 0;
            for (int v : a) {
                s += v;
            }
            return Pair.of(new IntSummaryStatistics(a.length, a[0], a[a.length - 1], s), Optional.of(N.percentilesOfSorted(a)));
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
            final IntIteratorEx iter = iteratorEx();

            while (iter.hasNext()) {
                joiner.append(iter.nextInt());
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
            final IntIteratorEx iter = iteratorEx();

            while (iter.hasNext()) {
                joiner.append(iter.nextInt());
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
    public <R> R collect(final Supplier<R> supplier, final ObjIntConsumer<? super R> accumulator)
            throws IllegalStateException, IllegalArgumentException, NullPointerException {
        assertNotClosed();

        checkArgNotNull(supplier, cs.supplier);
        checkArgNotNull(accumulator, cs.accumulator);

        @SuppressWarnings("UnnecessaryLocalVariable")
        final BiConsumer<R, R> combiner = collectingCombiner;

        return collect(supplier, accumulator, combiner);
    }
}
